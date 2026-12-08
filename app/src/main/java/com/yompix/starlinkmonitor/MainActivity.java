package com.yompix.starlinkmonitor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.RouteInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.net.Inet4Address;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    // ---------- дані ----------
    static final class Status {
        boolean ok; String err = ""; String state = "—"; int color = Color.GRAY;
        float ping = Float.NaN, drop = 0, down = 0, up = 0, obstr = 0; boolean obstructedNow;
        long uptime; int snrOk = -1; boolean gpsKnown, gpsInhibit, gpsValid; int gpsSats; String alerts = "";
    }
    static final class Dev {
        String key, mac, ip, name, iface = "—"; int signal; boolean hasBytes; long rx, tx;
        float down = -1, up = -1;
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private final Object lock = new Object();
    private Status status = new Status();
    private final List<float[]> totalHist = new ArrayList<>();
    private List<Dev> devs = new ArrayList<>();
    private final Map<String, List<float[]>> devHist = new HashMap<>();
    private final Map<String, long[]> prevBytes = new HashMap<>();   // key -> rx, tx, time
    private String routerStatus = "роутер ще не опитано";
    private int routerFails = 0;
    private String selectedKey = null;
    private int sortMode = 0; private boolean sortAsc = true;
    private final Set<String> alerted = new HashSet<>();
    private SharedPreferences prefs;
    private boolean busyGps = false;
    private boolean darkMode;
    private int cBg, cCard, cText, cGrey, cBad, cBadText;
    // трафік: key -> {день(yyyymmdd), ↓день, ↑день, місяць(yyyymm), ↓міс, ↑міс}
    private final Map<String, double[]> traffic = new HashMap<>();
    private long lastTrafficSave = 0;

    // ---------- UI ----------
    private float dp;
    private TextView tState, tPing, tDrop, tDown, tUp, tObstr, tUptime, tSignal, tGps, tAlerts, tUnknown, tRouter;
    private Button bGps, bTotal, bAll;
    private GraphView graph;
    private LinearLayout list, sortRow;

    private int px(float v) { return (int) (v * dp + 0.5f); }
    private TextView tv(float sp, int color, boolean bold) {
        TextView t = new TextView(this); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD); return t;
    }
    private LinearLayout col(TextView label, TextView value) {
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL);
        l.addView(label); l.addView(value);
        l.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1)); return l;
    }
    private GradientDrawable card(int color) {
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(px(12)); return g;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("devices", MODE_PRIVATE);
        darkMode = prefs.getBoolean("dark", false); GraphView.dark = darkMode;
        if (darkMode) { cBg = Color.rgb(24,26,31); cCard = Color.rgb(34,37,44); cText = Color.rgb(230,232,236); cGrey = Color.rgb(150,156,166); cBad = Color.rgb(90,30,34); cBadText = Color.rgb(255,170,170); }
        else { cBg = Color.rgb(244,245,248); cCard = Color.WHITE; cText = Color.rgb(25,28,35); cGrey = Color.rgb(110,115,125); cBad = Color.rgb(255,228,228); cBadText = Color.rgb(150,0,0); }
        if (darkMode) getWindow().setStatusBarColor(cBg);
        int grey = cGrey, dark = cText;

        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(cBg);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(px(12), px(12), px(12), px(24)); sv.addView(root);

        // картка стану
        LinearLayout c1 = new LinearLayout(this); c1.setOrientation(LinearLayout.VERTICAL); c1.setBackground(card(cCard)); c1.setPadding(px(14), px(12), px(14), px(12));
        tState = tv(26, grey, true); c1.addView(tState);
        LinearLayout r1 = new LinearLayout(this);
        tPing = tv(20, dark, true); tDrop = tv(20, dark, true);
        TextView lp = tv(13, grey, false); lp.setText("Пінг"); TextView ld = tv(13, grey, false); ld.setText("Втрати пакетів");
        r1.addView(col(lp, tPing)); r1.addView(col(ld, tDrop)); c1.addView(r1);
        LinearLayout r2 = new LinearLayout(this);
        tDown = tv(20, dark, true); tUp = tv(20, dark, true);
        TextView l1 = tv(13, Color.rgb(30,110,220), false); l1.setText("▼ Завантаження"); TextView l2 = tv(13, Color.rgb(20,150,90), false); l2.setText("▲ Віддача");
        r2.addView(col(l1, tDown)); r2.addView(col(l2, tUp)); c1.addView(r2);
        tObstr = tv(14, dark, false); tUptime = tv(14, dark, false); tSignal = tv(14, dark, false);
        c1.addView(tObstr); c1.addView(tUptime); c1.addView(tSignal);
        LinearLayout gr = new LinearLayout(this); gr.setGravity(Gravity.CENTER_VERTICAL);
        tGps = tv(14, dark, false); tGps.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        bGps = new Button(this); bGps.setText("GPS: ..."); bGps.setAllCaps(false); bGps.setOnClickListener(v -> toggleGps());
        gr.addView(tGps); gr.addView(bGps); c1.addView(gr);
        tAlerts = tv(14, Color.rgb(200,120,0), false); c1.addView(tAlerts);
        LinearLayout br = new LinearLayout(this);
        Button bMap = new Button(this); bMap.setText("Карта перешкод"); bMap.setAllCaps(false); bMap.setOnClickListener(v -> showObstructionMap());
        Button bTheme = new Button(this); bTheme.setText(darkMode ? "Світла тема" : "Темна тема"); bTheme.setAllCaps(false);
        bTheme.setOnClickListener(v -> { prefs.edit().putBoolean("dark", !darkMode).apply(); recreate(); });
        br.addView(bMap); br.addView(bTheme); c1.addView(br);
        root.addView(c1);

        // графік
        graph = new GraphView(this, false);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(190)); gp.topMargin = px(10);
        graph.setLayoutParams(gp); graph.setOnClickListener(v -> { selectedKey = null; render(); });
        root.addView(graph);
        bTotal = new Button(this); bTotal.setText("◀ Загальний графік"); bTotal.setAllCaps(false); bTotal.setVisibility(View.GONE);
        bTotal.setOnClickListener(v -> { selectedKey = null; render(); }); root.addView(bTotal);

        // пристрої
        tUnknown = tv(18, dark, true); tUnknown.setPadding(0, px(12), 0, 0); root.addView(tUnknown);
        tRouter = tv(13, grey, false); root.addView(tRouter);
        bAll = new Button(this); bAll.setText("Усі, що зараз у мережі, — мої"); bAll.setAllCaps(false);
        bAll.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Підтвердження")
                .setMessage("Позначити ВСІ пристрої, які зараз у мережі, як ваші?\nРобіть це, лише коли впевнені, що чужих немає.")
                .setPositiveButton("Так", (d, w) -> { SharedPreferences.Editor e = prefs.edit(); synchronized (lock) { for (Dev x : devs) e.putBoolean("t:" + x.key, true); } e.apply(); render(); })
                .setNegativeButton("Ні", null).show());
        root.addView(bAll);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        sortRow = new LinearLayout(this); hs.addView(sortRow); root.addView(hs);
        String[] sorts = { "Статус", "Ім'я", "IP", "▼ Швидкість", "▲ Швидкість", "Підключення", "Трафік за місяць" };
        for (int i = 0; i < sorts.length; i++) {
            final int m = i; TextView ch = tv(14, dark, false); ch.setText(sorts[i]);
            ch.setPadding(px(12), px(6), px(12), px(6));
            LinearLayout.LayoutParams lpc = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT); lpc.rightMargin = px(6); lpc.topMargin = px(6);
            ch.setLayoutParams(lpc);
            ch.setOnClickListener(v -> { if (sortMode == m) sortAsc = !sortAsc; else { sortMode = m; sortAsc = true; } render(); });
            sortRow.addView(ch);
        }
        list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); root.addView(list);
        setContentView(sv);
        render();
    }

    @Override protected void onResume() { super.onResume(); running = true; new Thread(this::loop).start(); }
    @Override protected void onPause() { super.onPause(); running = false; }

    // ---------- фоновий цикл ----------
    private void loop() {
        int tick = 0;
        while (running) {
            pollStatus();
            if (tick % 3 == 0 && routerFails < 3) pollRouter();
            ui.post(this::render);
            tick++;
            for (int i = 0; i < 20 && running; i++) try { Thread.sleep(100); } catch (InterruptedException e) { return; }
        }
    }

    private void pollStatus() {
        Status s = new Status();
        try {
            Proto top = Proto.parse(Net.grpcWeb(Net.DISH, 9201, Proto.request(Proto.REQ_GET_STATUS)));
            Proto st = top.msg(2004);   // dish_get_status
            if (st == null) throw new Exception("незрозуміла відповідь");
            s.ok = true;
            int state = st.has(1006) ? (int) st.u(1006) : 1;
            if (state == 1) { s.state = "Підключено"; s.color = Color.rgb(20,150,60); }
            else if (state == 2) { s.state = "Шукає супутники"; s.color = Color.rgb(220,140,0); }
            else if (state == 3) { s.state = "Завантажується"; s.color = Color.rgb(220,140,0); }
            else s.state = "Невідомо";
            s.drop = nz(st.fl(1003)); s.down = nz(st.fl(1007)) / 1e6f; s.up = nz(st.fl(1008)) / 1e6f; s.ping = st.fl(1009);
            Proto ds = st.msg(2); if (ds != null) s.uptime = ds.u(1);
            Proto ob = st.msg(1004); if (ob != null) { s.obstr = nz(ob.fl(1)); s.obstructedNow = ob.u(5) != 0; }
            Proto gs = st.msg(1015); s.gpsKnown = true;
            if (gs != null) { s.gpsValid = gs.u(1) != 0; s.gpsSats = (int) gs.u(2); s.gpsInhibit = gs.u(4) != 0; }
            s.snrOk = st.u(1018) != 0 ? 1 : 0;
            Proto al = st.msg(1005);
            if (al != null) {
                String[] n = { "", "мотори заклинило", "вимкнення через перегрів", "тротлінг через нагрів", "незвичне місце", "щогла не вертикальна", "повільний Ethernet" };
                StringBuilder sb = new StringBuilder();
                for (int f = 1; f <= 6; f++) if (al.u(f) != 0) { if (sb.length() > 0) sb.append(", "); sb.append(n[f]); }
                s.alerts = sb.toString();
            }
        } catch (Exception e) { s.ok = false; s.err = String.valueOf(e.getMessage()); }
        synchronized (lock) {
            status = s;
            if (s.ok) { totalHist.add(new float[]{ s.down, s.up }); if (totalHist.size() > 300) totalHist.remove(0); }
        }
    }
    private static float nz(float v) { return Float.isNaN(v) ? 0 : v; }

    private String gateway() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork(); LinkProperties lp = cm.getLinkProperties(n);
            if (lp != null) for (RouteInfo r : lp.getRoutes())
                if (r.isDefaultRoute() && r.getGateway() instanceof Inet4Address) return r.getGateway().getHostAddress();
        } catch (Exception ignored) { }
        return "192.168.1.1";
    }

    private static String normMac(byte[] raw) {
        if (raw == null) return "";
        if (raw.length == 6) return String.format(Locale.US, "%02X:%02X:%02X:%02X:%02X:%02X", raw[0], raw[1], raw[2], raw[3], raw[4], raw[5]);
        return new String(raw, java.nio.charset.StandardCharsets.UTF_8).toUpperCase(Locale.US).replace('-', ':');
    }

    private void pollRouter() {
        List<Dev> list = new ArrayList<>(); String src;
        byte[] msg = null; String why = "";
        try { msg = Net.grpcH2c(gateway(), 9000, Proto.request(Proto.REQ_WIFI_GET_CLIENTS)); src = "роутер Starlink"; }
        catch (Exception e) { why = "роутер: " + e.getMessage(); src = null; }
        if (msg == null) {
            try { msg = Net.grpcWeb(Net.DISH, 9201, Proto.request(Proto.REQ_WIFI_GET_CLIENTS)); src = "тарілку"; }
            catch (Exception e) { why += "; тарілка: " + e.getMessage(); }
        }
        Proto wc = msg == null ? null : Proto.parse(msg).msg(3002);
        if (wc == null) {
            synchronized (lock) { routerFails++; routerStatus = "Список пристроїв недоступний (" + why + ")" + (routerFails >= 3 ? " — опитування зупинено" : ""); }
            return;
        }
        long now = System.currentTimeMillis();
        for (Proto.F f : wc.all(1)) {
            Proto c = Proto.parse(f.b); Dev d = new Dev();
            d.name = c.s(1); d.mac = normMac(c.bytes(2)); d.ip = c.s(3);
            Proto.F sf = c.get(4);
            if (sf != null) d.signal = sf.wt == 5 ? Math.round(nz(c.fl(4))) : (int) sf.v;
            long ifc = c.u(9); d.iface = ifc == 1 ? "Кабель" : ifc == 2 ? "Wi-Fi 2.4 ГГц" : ifc == 3 ? "Wi-Fi 5 ГГц" : "—";
            Proto rxs = c.msg(5), txs = c.msg(6);
            if (rxs != null && txs != null) { d.rx = rxs.u(1); d.tx = txs.u(1); d.hasBytes = true; }
            else if (c.has(13) && c.has(14)) { d.rx = c.u(13); d.tx = c.u(14); d.hasBytes = true; }
            d.key = d.mac + "|" + (d.name.isEmpty() ? d.ip : d.name);
            list.add(d);
        }
        synchronized (lock) {
            routerFails = 0; routerFails = 0;
            routerStatus = "✔ Пристрої отримано через " + (src == null ? "тарілку" : src) + " (" + list.size() + ")";
            Set<String> seen = new HashSet<>();
            for (Dev d : list) {
                seen.add(d.key);
                if (!d.hasBytes) continue;
                long[] p = prevBytes.get(d.key);
                if (p != null) {
                    double dt = (now - p[2]) / 1000.0;
                    if (dt > 0.5 && d.rx >= p[0] && d.tx >= p[1]) {
                        d.down = (float) ((d.tx - p[1]) * 8.0 / dt / 1e6); d.up = (float) ((d.rx - p[0]) * 8.0 / dt / 1e6);
                        addTraffic(d.key, d.tx - p[1], d.rx - p[0]);
                        List<float[]> h = devHist.computeIfAbsent(d.key, k -> new ArrayList<>());
                        h.add(new float[]{ d.down, d.up }); if (h.size() > 120) h.remove(0);
                    }
                }
                prevBytes.put(d.key, new long[]{ d.rx, d.tx, now });
            }
            devHist.keySet().retainAll(seen);
            if (now - lastTrafficSave > 30000) { saveTraffic(); lastTrafficSave = now; }
            devs = list;
        }
    }

    // ---------- трафік ----------
    private static long[] todayMon() { java.util.Calendar c = java.util.Calendar.getInstance(); long d = c.get(java.util.Calendar.YEAR) * 10000L + (c.get(java.util.Calendar.MONTH) + 1) * 100 + c.get(java.util.Calendar.DAY_OF_MONTH); return new long[]{ d, d / 100 }; }
    private double[] traf(String key) {   // викликати під lock
        double[] t = traffic.get(key);
        if (t == null) {
            t = new double[6];
            String s = prefs.getString("tr:" + key, null);
            if (s != null) { String[] p = s.split(","); for (int i = 0; i < 6 && i < p.length; i++) try { t[i] = Double.parseDouble(p[i]); } catch (Exception ignored) { } }
            traffic.put(key, t);
        }
        long[] tm = todayMon();
        if ((long) t[0] != tm[0]) { t[0] = tm[0]; t[1] = 0; t[2] = 0; }
        if ((long) t[3] != tm[1]) { t[3] = tm[1]; t[4] = 0; t[5] = 0; }
        return t;
    }
    private void addTraffic(String key, double down, double up) { double[] t = traf(key); t[1] += down; t[2] += up; t[4] += down; t[5] += up; }
    private void saveTraffic() {
        SharedPreferences.Editor e = prefs.edit();
        for (Map.Entry<String, double[]> x : traffic.entrySet()) { double[] t = x.getValue(); e.putString("tr:" + x.getKey(), (long) t[0] + "," + t[1] + "," + t[2] + "," + (long) t[3] + "," + t[4] + "," + t[5]); }
        e.apply();
    }
    @Override protected void onStop() { super.onStop(); synchronized (lock) { saveTraffic(); } }
    private static String gb(double bytes) { double g = bytes / 1e9; return g < 0.0005 ? "0 ГБ" : String.format(Locale.US, g < 10 ? "%.2f ГБ" : "%.1f ГБ", g); }

    // ---------- карта перешкод ----------
    private void showObstructionMap() {
        ObstructionView v = new ObstructionView(this);
        TextView legend = tv(13, cText, false);
        legend.setText("■ синє — чисте небо, сигнал проходить\n■ червоне — перешкода (дерево, стіна, дах)\n■ сіре — тарілка ще не бачила цю ділянку");
        legend.setPadding(px(16), px(8), px(16), px(8));
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setBackgroundColor(cBg);
        box.addView(v); box.addView(legend);
        new AlertDialog.Builder(this).setTitle("Карта перешкод").setView(box).setPositiveButton("Закрити", null).show();
        new Thread(() -> {
            try {
                Proto om = Proto.parse(Net.grpcWeb(Net.DISH, 9201, Proto.request(Proto.REQ_OBSTRUCTION_MAP))).msg(2008);
                if (om == null) throw new Exception("тарілка не віддала карту");
                int rows = (int) om.u(1), cols = (int) om.u(2), frame = (int) om.u(6);
                List<Float> vals = new ArrayList<>();
                for (Proto.F f : om.all(3)) {
                    if (f.wt == 2) { java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(f.b).order(java.nio.ByteOrder.LITTLE_ENDIAN); while (bb.remaining() >= 4) vals.add(bb.getFloat()); }
                    else if (f.wt == 5) vals.add(Float.intBitsToFloat((int) f.v));
                }
                if (rows <= 0 || rows * cols != vals.size()) throw new Exception("карта ще не накопичена тарілкою");
                float[] arr = new float[vals.size()]; for (int i = 0; i < arr.length; i++) arr[i] = vals.get(i);
                ui.post(() -> v.set(arr, rows, cols, frame));
            } catch (Exception e) { String m = "Не вдалося: " + e.getMessage(); ui.post(() -> v.error(m)); }
        }).start();
    }

    // ---------- дії ----------
    private boolean trusted(Dev d) { return prefs.getBoolean("t:" + d.key, false); }
    private String nick(Dev d) { return prefs.getString("n:" + d.key, ""); }
    private String shown(Dev d) { String n = nick(d); return !n.isEmpty() ? n : !d.name.isEmpty() ? d.name : "(ім'я невідоме)"; }

    private void toggleGps() {
        Status s; synchronized (lock) { s = status; }
        if (!s.ok || !s.gpsKnown || busyGps) { Toast.makeText(this, "Стан GPS ще невідомий", Toast.LENGTH_SHORT).show(); return; }
        final boolean want = !s.gpsInhibit;
        new AlertDialog.Builder(this).setTitle("Налаштування тарілки")
            .setMessage(want ? "Вимкнути GPS на тарілці (ігнорувати GPS)?\n\nКорисно, коли GPS глушать або підміняють. Після перезавантаження тарілки GPS увімкнеться знову."
                             : "Знову увімкнути GPS на тарілці?")
            .setPositiveButton("Так", (dlg, w) -> {
                busyGps = true;
                new Thread(() -> {
                    String res;
                    try {
                        Proto top = Proto.parse(Net.grpcWeb(Net.DISH, 9201, Proto.inhibitGps(want)));
                        Proto r = top.msg(2013);
                        boolean now = r != null && r.u(1) != 0;
                        res = r != null && now == want ? (want ? "Готово: GPS ігнорується" : "Готово: GPS увімкнено") : "Тарілка не підтвердила зміну";
                    } catch (Exception e) { res = "Не вдалося: " + e.getMessage(); }
                    final String m = res; busyGps = false;
                    ui.post(() -> Toast.makeText(this, m, Toast.LENGTH_LONG).show());
                }).start();
            })
            .setNegativeButton("Ні", null).show();
    }

    private void deviceMenu(Dev d) {
        boolean t = trusted(d);
        String[] items = { t ? "Позначити як невідоме" : "✔ Це мій пристрій", "Дати своє ім'я...", "Показати графік" };
        new AlertDialog.Builder(this).setTitle(shown(d) + "  " + d.ip).setItems(items, (dlg, w) -> {
            if (w == 0) { prefs.edit().putBoolean("t:" + d.key, !t).apply(); render(); }
            else if (w == 1) {
                EditText e = new EditText(this); e.setInputType(InputType.TYPE_CLASS_TEXT); e.setText(nick(d));
                new AlertDialog.Builder(this).setTitle("Ім'я пристрою").setView(e)
                    .setPositiveButton("Зберегти", (a, b) -> { prefs.edit().putString("n:" + d.key, e.getText().toString().trim()).apply(); render(); })
                    .setNegativeButton("Скасувати", null).show();
            } else { selectedKey = d.key; render(); }
        }).show();
    }

    // ---------- відмальовування ----------
    private static String num(float v, String fmt) { return Float.isNaN(v) ? "—" : String.format(Locale.US, fmt, v); }
    private static String dur(long s) { return s >= 86400 ? (s / 86400) + " д " + (s % 86400) / 3600 + " год" : s >= 3600 ? (s / 3600) + " год " + (s % 3600) / 60 + " хв" : (s / 60) + " хв"; }
    private static int ipNum(String ip) { try { String[] p = ip.split("\\."); return (Integer.parseInt(p[2]) << 8) | Integer.parseInt(p[3]); } catch (Exception e) { return 99999; } }

    private void render() {
        Status s; List<Dev> ds; List<float[]> hist; String rs; List<float[]> selHist = null; String selTitle = null;
        synchronized (lock) {
            s = status; ds = new ArrayList<>(devs); hist = new ArrayList<>(totalHist); rs = routerStatus;
            if (selectedKey != null) {
                for (Dev d : ds) if (d.key.equals(selectedKey)) { selTitle = shown(d) + " (" + d.ip + ")"; List<float[]> h = devHist.get(d.key); selHist = h == null ? new ArrayList<>() : new ArrayList<>(h); }
                if (selTitle == null) selectedKey = null;
            }
        }
        int grey = cGrey, dark = cText, red = Color.rgb(220,50,50), green = Color.rgb(30,160,70);
        if (!s.ok) { tState.setText("Тарілка не відповідає"); tState.setTextColor(red); tPing.setText("—"); tDrop.setText("—"); tDown.setText("—"); tUp.setText("—");
                     tObstr.setText("Підключіться до Wi-Fi Starlink (" + s.err + ")"); tUptime.setText(""); tSignal.setText(""); tGps.setText(""); }
        else {
            tState.setText(s.state); tState.setTextColor(s.color);
            tPing.setText(num(s.ping, "%.0f мс")); tDrop.setText(num(s.drop * 100, "%.1f %%"));
            tDown.setText(num(s.down, "%.1f Мбіт/с")); tUp.setText(num(s.up, "%.1f Мбіт/с"));
            tObstr.setText("Перешкоди: " + num(s.obstr * 100, "%.1f %%") + (s.obstructedNow ? "  (зараз є!)" : ""));
            tObstr.setTextColor(s.obstructedNow ? red : dark);
            tUptime.setText("Працює: " + (s.uptime > 0 ? dur(s.uptime) : "—"));
            tSignal.setText("Сигнал: " + (s.snrOk == 1 ? "добрий (вище рівня шуму)" : "слабкий (на рівні шуму)")); tSignal.setTextColor(s.snrOk == 1 ? green : red);
            if (s.gpsInhibit) { tGps.setText("GPS: ІГНОРУЄТЬСЯ"); tGps.setTextColor(Color.rgb(220,120,0)); }
            else if (s.gpsValid) { tGps.setText("GPS: працює (" + s.gpsSats + " суп.)"); tGps.setTextColor(green); }
            else { tGps.setText("GPS: без фіксації (" + s.gpsSats + " суп.)"); tGps.setTextColor(red); }
        }
        bGps.setText(!s.ok ? "GPS: ..." : s.gpsInhibit ? "Увімкнути GPS" : "Ігнорувати GPS");
        tAlerts.setText(s.alerts.isEmpty() ? "" : "Попередження: " + s.alerts);
        tAlerts.setVisibility(s.alerts.isEmpty() ? View.GONE : View.VISIBLE);

        graph.left = selectedKey != null ? "10 хв тому" : "10 хв тому";
        if (selectedKey != null) graph.set(selHist, 120, selTitle); else graph.set(hist, 300, "Уся мережа Starlink");
        bTotal.setVisibility(selectedKey != null ? View.VISIBLE : View.GONE);

        // сортування
        final int sm = sortMode; final boolean asc = sortAsc;
        Collections.sort(ds, (a, b) -> {
            int r;
            switch (sm) {
                case 1: r = shown(a).compareToIgnoreCase(shown(b)); break;
                case 2: r = Integer.compare(ipNum(a.ip), ipNum(b.ip)); break;
                case 3: r = -Float.compare(a.down, b.down); break;
                case 4: r = -Float.compare(a.up, b.up); break;
                case 5: r = a.iface.compareTo(b.iface); break;
                case 6: { double ta, tb; synchronized (lock) { double[] x = traf(a.key), y = traf(b.key); ta = x[4] + x[5]; tb = y[4] + y[5]; } r = -Double.compare(ta, tb); break; }
                default: r = Boolean.compare(trusted(a), trusted(b)); if (r == 0) r = Integer.compare(ipNum(a.ip), ipNum(b.ip)); return asc ? r : -r;
            }
            if (r == 0) r = Integer.compare(ipNum(a.ip), ipNum(b.ip));
            return asc ? r : -r;
        });
        for (int i = 0; i < sortRow.getChildCount(); i++) {
            TextView ch = (TextView) sortRow.getChildAt(i);
            ch.setBackground(card(i == sm ? Color.rgb(30,110,220) : cCard));
            ch.setTextColor(i == sm ? Color.WHITE : dark);
        }

        int unknown = 0; double totalToday = 0;
        list.removeAllViews();
        List<String> newcomers = new ArrayList<>();
        for (Dev d : ds) {
            boolean t = trusted(d);
            if (!t) { unknown++; if (!alerted.contains(d.key)) { alerted.add(d.key); newcomers.add(shown(d)); } }
            LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(card(t ? cCard : cBad));
            if (d.key.equals(selectedKey)) { GradientDrawable g = card(t ? cCard : cBad); g.setStroke(px(2), Color.rgb(30,110,220)); row.setBackground(g); }
            row.setPadding(px(12), px(8), px(12), px(8));
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT); rl.topMargin = px(8);
            row.setLayoutParams(rl);
            LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
            TextView nm = tv(16, t ? dark : cBadText, true); nm.setText((t ? "✔ " : "⚠ ") + shown(d));
            nm.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            TextView sp = tv(14, dark, false); sp.setText("▼" + (d.down < 0 ? "—" : String.format(Locale.US, "%.2f", d.down)) + "  ▲" + (d.up < 0 ? "—" : String.format(Locale.US, "%.2f", d.up)));
            top.addView(nm); top.addView(sp); row.addView(top);
            TextView info = tv(13, grey, false);
            info.setText(d.ip + "  •  " + d.iface + (d.signal != 0 ? ", " + d.signal + " дБм" : "") + "  •  " + d.mac);
            row.addView(info);
            double[] tr; synchronized (lock) { tr = traf(d.key).clone(); }
            totalToday += tr[1] + tr[2];
            TextView tinfo = tv(13, grey, false); tinfo.setText("Сьогодні: " + gb(tr[1] + tr[2]) + "  •  За місяць: " + gb(tr[4] + tr[5]) + "  (▼" + gb(tr[4]) + " ▲" + gb(tr[5]) + ")");
            row.addView(tinfo);
            GraphView mini = new GraphView(this, true);
            List<float[]> h; synchronized (lock) { List<float[]> x = devHist.get(d.key); h = x == null ? new ArrayList<>() : new ArrayList<>(x); }
            mini.set(h, 120, "");
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(34)); ml.topMargin = px(4);
            mini.setLayoutParams(ml); row.addView(mini);
            row.setOnClickListener(v -> { selectedKey = d.key; render(); });
            row.setOnLongClickListener(v -> { deviceMenu(d); return true; });
            list.addView(row);
        }
        tUnknown.setText(ds.isEmpty() ? "Пристрої" : unknown > 0 ? "⚠ Невідомих пристроїв: " + unknown + " з " + ds.size() : "✔ Усі " + ds.size() + " пристроїв — ваші");
        tUnknown.setTextColor(unknown > 0 ? red : dark);
        tRouter.setText(rs + "\nСьогодні вся мережа: " + gb(totalToday) + "\nНатисніть пристрій — його графік, утримуйте — дії.");
        tRouter.setTextColor(rs.startsWith("✔") ? green : grey);
        if (!newcomers.isEmpty() && prefs.getBoolean("seenBefore", false))
            Toast.makeText(this, "Новий невідомий пристрій: " + newcomers.get(0), Toast.LENGTH_LONG).show();
        if (!ds.isEmpty()) prefs.edit().putBoolean("seenBefore", true).apply();
    }
}

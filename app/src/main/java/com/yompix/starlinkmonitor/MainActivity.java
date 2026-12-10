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
    /** «Класична» збірка — вигляд як раніше; «Дизайн» — новий вигляд. Логіка однакова. */
    // На Android старше 5.0 вбудований браузер не тягне новий дизайн — там автоматично класичний вигляд.
    // Новий дизайн потребує сучасного вбудованого браузера (WebView/Chrome 61+). Інакше — класичний вигляд, усі функції ті самі.
    static boolean DESIGN = false;
    private static boolean webOk(android.content.Context c) {
        if (android.os.Build.VERSION.SDK_INT < 21) return false;
        try {
            String ua = android.webkit.WebSettings.getDefaultUserAgent(c);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Chrome/(\\d+)").matcher(ua);
            return m.find() && Integer.parseInt(m.group(1)) >= 61;
        } catch (Throwable t) { return false; }
    }
    // ---------- дані ----------
    static final class Status {
        boolean ok; String err = ""; String state = "—"; int color = Color.GRAY;
        float ping = Float.NaN, drop = 0, down = 0, up = 0, obstr = 0; boolean obstructedNow;
        long uptime; int snrOk = -1; boolean gpsKnown, gpsInhibit, gpsValid, stowed; int gpsSats; String alerts = ""; String diag = "{}"; String sw = ""; int swState; boolean swReady; int rebootHour = -1, deferral = -1;
    }
    static final class Dev {
        String key, oldKey, mac, ip, name, iface = "—"; int signal; boolean hasBytes; long rx, tx; long clientId; boolean blocked;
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
    private int routerFails = 0; private volatile long routerNext = 0; private long routerBack = 0;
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
    private volatile boolean syncSoon = true;
    private long lastSync = 0, lastFullScan = 0;
    private String syncStatus = "";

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
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(px(DESIGN ? 16 : 12));
        if (DESIGN && darkMode) g.setStroke(px(1), Color.rgb(40,43,50));
        return g;
    }
    /** Кнопка-«пігулка» як у застосунку Starlink */
    private Button pill(String text, boolean primary, View.OnClickListener l) {
        Button b = new Button(this); b.setText(text); b.setAllCaps(false);
        if (!DESIGN) { b.setOnClickListener(l); return b; }
        b.setTextSize(14);
        GradientDrawable g = new GradientDrawable(); g.setCornerRadius(px(22));
        if (primary) { g.setColor(darkMode ? Color.rgb(240,242,245) : Color.rgb(20,22,26)); b.setTextColor(darkMode ? Color.rgb(10,10,12) : Color.WHITE); }
        else { g.setColor(cCard); g.setStroke(px(1), darkMode ? Color.rgb(52,56,64) : Color.rgb(210,214,220)); b.setTextColor(cText); }
        b.setBackgroundDrawable(g); if (android.os.Build.VERSION.SDK_INT >= 21) b.setStateListAnimator(null);
        b.setPadding(px(16), 0, px(16), 0); b.setMinHeight(px(40)); b.setMinimumHeight(px(40));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, px(42)); lp.rightMargin = px(8); lp.topMargin = px(8);
        b.setLayoutParams(lp); b.setOnClickListener(l);
        return b;
    }
    private Button bAuto;
    private TextView label(String t) { if (!DESIGN) { TextView c = tv(13, cGrey, false); c.setText(t); return c; } TextView v = tv(11, cGrey, true); v.setText(t.toUpperCase(Locale.getDefault())); if (android.os.Build.VERSION.SDK_INT >= 21) v.setLetterSpacing(0.08f); return v; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((th, ex) -> {
            java.io.StringWriter sw = new java.io.StringWriter(); ex.printStackTrace(new java.io.PrintWriter(sw));
            getSharedPreferences("devices", MODE_PRIVATE).edit().putString("lastCrash", sw.toString()).commit();
            if (prev != null) prev.uncaughtException(th, ex);
        });
        dp = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("devices", MODE_PRIVATE);
        DESIGN = BuildConfig.DESIGN && !prefs.getBoolean("forceClassic", false) && webOk(this);
        startPhoneServer();
        if (android.os.Build.VERSION.SDK_INT >= 33) try { PermApi33.ask(this); } catch (Throwable ignored) { }
        { String d = prefs.getString("dishIp", ""), r = prefs.getString("routerIp", ""); Net.DISH = d.isEmpty() ? "192.168.100.1" : d; Net.ROUTER = r; }
        loadEvents();
        darkMode = prefs.getBoolean("dark", DESIGN); GraphView.dark = darkMode;
        if (darkMode && DESIGN) { cBg = Color.rgb(8,9,11); cCard = Color.rgb(22,24,28); cText = Color.rgb(240,242,245); cGrey = Color.rgb(138,143,152); cBad = Color.rgb(70,22,26); cBadText = Color.rgb(255,150,150); }
        else if (darkMode) { cBg = Color.rgb(24,26,31); cCard = Color.rgb(34,37,44); cText = Color.rgb(230,232,236); cGrey = Color.rgb(150,156,166); cBad = Color.rgb(90,30,34); cBadText = Color.rgb(255,170,170); }
        else { cBg = Color.rgb(244,245,248); cCard = Color.WHITE; cText = Color.rgb(25,28,35); cGrey = Color.rgb(110,115,125); cBad = Color.rgb(255,228,228); cBadText = Color.rgb(150,0,0); }
        if (darkMode && android.os.Build.VERSION.SDK_INT >= 21) getWindow().setStatusBarColor(cBg);
        if (DESIGN) { setupWeb(); return; }
        int grey = cGrey, dark = cText;

        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(cBg);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(px(12), px(12), px(12), px(24)); sv.addView(root);
        {   // шеврон 11 окремої бригади «Херсон»
            LinearLayout u = new LinearLayout(this); u.setOrientation(LinearLayout.HORIZONTAL); u.setGravity(android.view.Gravity.CENTER_VERTICAL); u.setPadding(px(4), 0, 0, px(10));
            android.widget.ImageView iv = new android.widget.ImageView(this); iv.setImageResource(R.drawable.chevron); iv.setAdjustViewBounds(true);
            u.addView(iv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, px(40)));
            root.addView(u);
        }

        // картка стану
        LinearLayout c1 = new LinearLayout(this); c1.setOrientation(LinearLayout.VERTICAL); c1.setBackground(card(cCard)); c1.setPadding(px(14), px(12), px(14), px(12));
        tState = DESIGN ? tv(28, grey, false) : tv(26, grey, true); if (DESIGN) tState.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); c1.addView(tState);
        LinearLayout r1 = new LinearLayout(this);
        tPing = tv(DESIGN ? 24 : 20, dark, !DESIGN); tDrop = tv(DESIGN ? 24 : 20, dark, !DESIGN);
        TextView lp = label("Пінг"); TextView ld = label("Втрати пакетів");
        r1.addView(col(lp, tPing)); r1.addView(col(ld, tDrop)); c1.addView(r1);
        LinearLayout r2 = new LinearLayout(this);
        tDown = tv(DESIGN ? 24 : 20, dark, !DESIGN); tUp = tv(DESIGN ? 24 : 20, dark, !DESIGN);
        TextView l1 = label("▼ Завантаження"); l1.setTextColor(Color.rgb(61,139,253)); TextView l2 = label("▲ Віддача"); l2.setTextColor(Color.rgb(52,199,120));
        r2.addView(col(l1, tDown)); r2.addView(col(l2, tUp)); c1.addView(r2);
        tObstr = tv(14, dark, false); tUptime = tv(14, dark, false); tSignal = tv(14, dark, false);
        c1.addView(tObstr); c1.addView(tUptime); c1.addView(tSignal);
        LinearLayout gr = new LinearLayout(this); gr.setGravity(Gravity.CENTER_VERTICAL);
        tGps = tv(14, dark, false); tGps.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        bGps = pill("GPS: ...", false, v -> toggleGps());
        gr.addView(tGps); gr.addView(bGps); c1.addView(gr);
        bAuto = pill("", false, v -> {
            if (autoOn()) { setAutoGps(false); return; }
            new AlertDialog.Builder(this).setTitle("Авто-GPS")
                .setMessage("Програма сама вимикатиме GPS на тарілці щоразу, коли тарілка його ввімкне (наприклад, після перезапуску). Працює, поки програма відкрита. Увімкнути?")
                .setPositiveButton("Увімкнути", (d2, w2) -> setAutoGps(true)).setNegativeButton("Скасувати", null).show(); });
        c1.addView(bAuto);
        tAlerts = tv(14, Color.rgb(200,120,0), false); c1.addView(tAlerts);
        LinearLayout br = new LinearLayout(this);
        Button bMap = pill("Карта перешкод", false, v -> showObstructionMap());
        Button bSync = pill("Синхронізація з ПК", false, v -> pairDialog());
        Button bEv = pill("Події", false, v -> showEventsDialog());
        Button bDiag = pill("Діагностика", false, v -> showDiagDialog());
        Button bUpd = pill("Оновлення", false, v -> showUpdateDialog());
        Button bSpeed = pill("Тест швидкості", false, v -> showSpeedDialog());
        Button bTheme = pill(darkMode ? "Світла тема" : "Темна тема", false, v -> { prefs.edit().putBoolean("dark", !darkMode).apply(); recreate(); });
        HorizontalScrollView bs = new HorizontalScrollView(this); bs.setHorizontalScrollBarEnabled(false);
        br.addView(bSpeed); br.addView(bEv); br.addView(bDiag); br.addView(bUpd); br.addView(bMap); br.addView(bSync);
        if (BuildConfig.DESIGN && webOk(this)) br.addView(pill("Новий дизайн", false, v -> { prefs.edit().putBoolean("forceClassic", false).commit(); recreate(); })); br.addView(bTheme); bs.addView(br); c1.addView(bs);
        root.addView(c1);

        // графік
        graph = new GraphView(this, false);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(190)); gp.topMargin = px(10);
        graph.setLayoutParams(gp); graph.setOnClickListener(v -> { selectedKey = null; render(); });
        root.addView(graph);
        bTotal = pill("◀  Загальний графік", false, null); bTotal.setVisibility(View.GONE);
        bTotal.setOnClickListener(v -> { selectedKey = null; render(); }); root.addView(bTotal);

        // пристрої
        tUnknown = tv(18, dark, true); tUnknown.setPadding(0, px(12), 0, 0); root.addView(tUnknown);
        tRouter = tv(13, grey, false); root.addView(tRouter);
        bAll = pill("Усі в мережі — мої", true, null);
        bAll.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Підтвердження")
                .setMessage("Позначити ВСІ пристрої, які зараз у мережі, як ваші?\nРобіть це, лише коли впевнені, що чужих немає.")
                .setPositiveButton("Так", (d, w) -> { List<Dev> all; synchronized (lock) { all = new ArrayList<>(devs); } for (Dev x : all) setLabel(x, nick(x), true); render(); })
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
        String crash = prefs.getString("lastCrash", "");
        if (!crash.isEmpty()) {
            prefs.edit().remove("lastCrash").apply();
            TextView ct = tv(11, cText, false); ct.setText(crash); ct.setTextIsSelectable(true); ct.setPadding(px(16), px(8), px(16), px(8));
            ScrollView cs = new ScrollView(this); cs.addView(ct);
            new AlertDialog.Builder(this).setTitle("Минулого разу програма впала").setMessage("Зробіть скріншот і надішліть розробнику:")
                .setView(cs).setPositiveButton("OK", null).show();
        }
        render();
    }

    @Override protected void onResume() { super.onResume(); running = true; gen++; new Thread(this::loop).start(); }
    @Override protected void onPause() { super.onPause(); running = false; gen++; }

    // ---------- фоновий цикл ----------
    // Два незалежні потоки з рівним кроком: тарілка щосекунди, роутер кожні 2 с.
    private volatile int gen = 0;
    private static void sleepUntil(long t, int myGen, MainActivity a) {
        while (a.gen == myGen) { long d = t - android.os.SystemClock.elapsedRealtime(); if (d <= 0) return; try { Thread.sleep(Math.min(d, 100)); } catch (InterruptedException e) { return; } }
    }
    private void loop() {
        final int my = gen;
        new Thread(() -> {   // роутер + синхронізація
            long next = android.os.SystemClock.elapsedRealtime();
            while (gen == my) {
                if (android.os.SystemClock.elapsedRealtime() >= routerNext) pollRouter();
                if (!prefs.getString("pairCode", "").isEmpty() && (syncSoon || System.currentTimeMillis() - lastSync > 15000)) { syncSoon = false; lastSync = System.currentTimeMillis(); syncWithPc(); }
                ui.post(DESIGN ? this::pushWeb : this::render);
                next += 2000; long now = android.os.SystemClock.elapsedRealtime(); if (now > next + 2000) next = now;
                sleepUntil(next, my, this);
            }
        }).start();
        long next = android.os.SystemClock.elapsedRealtime();
        while (gen == my) {
            pollStatus();
            ui.post(DESIGN ? this::pushWeb : this::render);
            next += 1000; long now = android.os.SystemClock.elapsedRealtime(); if (now > next + 1000) next = now;
            sleepUntil(next, my, this);
        }
    }

    private long wifiCheck = 0;
    private void pollStatus() {
        if (android.os.SystemClock.elapsedRealtime() - wifiCheck > 5000) { wifiCheck = android.os.SystemClock.elapsedRealtime(); gateway(); }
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
            s.stowed = st.u(1010) != 0;
            Proto gs = st.msg(1015); s.gpsKnown = true;
            if (gs != null) { s.gpsValid = gs.u(1) != 0; s.gpsSats = (int) gs.u(2); s.gpsInhibit = gs.u(4) != 0; }
            s.snrOk = st.u(1018) != 0 ? 1 : 0;
            Proto al = st.msg(1005);
            String infoAl = ""; boolean heating = false;
            if (al != null) {
                int[] af = { 1, 2, 3, 4, 5, 6, 18, 10, 16, 17, 20, 21, 22, 23, 7 };
                String[] an = { "мотори заклинило", "вимкнення через перегрів", "тротлінг через нагрів", "незвичне місце", "щогла не вертикальна", "повільний Ethernet", "Ethernet лише 100 Мбіт/с",
                    "перегрів блока живлення", "слабкий струм моторів", "сигнал слабший за очікуваний", "вода в тарілці", "вода в роутері", "повільний порт роутера", "немає Ethernet-з'єднання", "роумінг" };
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < af.length; i++) if (al.u(af[i]) != 0) { if (sb.length() > 0) sb.append(", "); sb.append(an[i]); }
                s.alerts = sb.toString();
                int[] inf = { 9, 11, 8, 19 }; String[] inn = { "працює підігрів (тане сніг)", "режим енергозбереження", "чекає встановлення оновлення", "карту перешкод скинуто" };
                StringBuilder ib = new StringBuilder();
                for (int i = 0; i < inf.length; i++) if (al.u(inf[i]) != 0) { if (ib.length() > 0) ib.append(", "); ib.append(inn[i]); if (inf[i] == 9) heating = true; }
                infoAl = ib.toString();
            }
            s.diag = diagJson(st, s, infoAl, heating);
            Proto di0 = st.msg(1); if (di0 != null) s.sw = di0.s(3);
            s.swState = (int) st.u(1021); s.swReady = st.u(1030) != 0;
            Proto cf0 = st.msg(2000); if (cf0 != null) { s.rebootHour = (int) cf0.u(9); s.deferral = cf0.u(7) != 0 ? 1 : 0; }
        } catch (Exception e) { s.ok = false; s.err = String.valueOf(e.getMessage()); }
        dishEvents(s);
        autoGps(s);
        synchronized (lock) {
            status = s;
            if (s.ok) { totalHist.add(new float[]{ s.down, s.up }); if (totalHist.size() > 600) totalHist.remove(0); }
        }
    }
    // ---------- авто-GPS: якщо увімкнено, програма сама вимикає GPS, коли тарілка знову його вмикає (перезапуск, оновлення) ----------
    private volatile boolean autoBusy; private volatile long autoNext; private int autoFails;
    private boolean autoOn() { return prefs.getBoolean("autoGps", false); }
    private void setAutoGps(boolean on) {
        prefs.edit().putBoolean("autoGps", on).apply(); autoNext = 0; autoFails = 0; setLocal("autoGps");
        addEvent(EV_DISH, on ? "Увімкнено авто-GPS: програма сама вимикатиме GPS, якщо тарілка його ввімкне" : "Авто-GPS вимкнено");
        ui.post(DESIGN ? this::pushWeb : this::render);
    }
    private void autoGps(Status s) {
        if (!autoOn() || !s.ok || !s.gpsKnown || s.gpsInhibit || autoBusy) return;
        if (android.os.SystemClock.elapsedRealtime() < autoNext) return;
        autoBusy = true;
        new Thread(() -> {
            boolean ok = false;
            try { Proto r = Proto.parse(Net.grpcWeb(Net.DISH, 9201, Proto.inhibitGps(true))).msg(2013); ok = r != null && r.u(1) != 0; } catch (Exception ignored) { }
            if (ok) { autoFails = 0; autoNext = android.os.SystemClock.elapsedRealtime() + 20000; addEvent(EV_DISH, "GPS автоматично вимкнено — тарілка знову його увімкнула (перезапуск або оновлення)"); }
            else { autoFails++; autoNext = android.os.SystemClock.elapsedRealtime() + (autoFails < 3 ? 30000 : 300000); if (autoFails == 1) addEvent(EV_ALERT, "Не вдалося автоматично вимкнути GPS — спробую ще"); }
            autoBusy = false;
        }).start();
    }
    private static String en(long v, String... l) { return v >= 0 && v < l.length ? l[(int) v] : "код " + v; }
    private static String lim(long v) { if (v <= 1) return "немає"; if (v == 2) return "обмеження тарифу"; if (v == 3) return "ваш ліміт"; if (v == 5) return "перевищено ліміт даних"; if (v == 6) return "низька швидкість за тарифом"; return "код " + v; }
    /** Технічні дані тарілки для «Діагностики» і звіту */
    private static String diagJson(Proto st, Status s, String infoAl, boolean heating) {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            Proto di = st.msg(1);
            String id = di != null ? di.s(1) : "";
            o.put("hw", di != null ? di.s(2) : ""); o.put("sw", di != null ? di.s(3) : "");
            o.put("id", id.length() > 8 ? id.substring(0, 4) + "…" + id.substring(id.length() - 4) : id);
            o.put("country", di != null ? di.s(4) : ""); o.put("bootcount", di != null ? di.u(8) : 0);
            o.put("uptime", s.uptime); o.put("eth", st.u(1016));
            o.put("mobility", en(st.u(1017), "стаціонарна", "переносна", "мобільна (в русі)"));
            o.put("service", en(st.u(1020), "невідомо", "домашній", "бізнес", "бізнес+", "авіація"));
            o.put("update", en(st.u(1021), "невідомо", "актуальна", "завантажує", "перевіряє", "записує", "перевіряє після запису", "потрібен перезапуск", "вимкнено", "помилка"));
            o.put("rebootReason", en(st.u(1032), "—", "вручну", "втрата зв'язку", "оновлення (одразу)", "оновлення (за розкладом)", "із застосунку", "EMC", "скидання до заводських", "тест", "перегрів / живлення", "збій процесу", "радіочастина не готова", "втрата зв'язку (відкладено)", "оновлення", "збій", "збій", "збій", "збій ядра"));
            o.put("dlLimit", lim(st.u(1044))); o.put("ulLimit", lim(st.u(1045)));
            long dis = st.u(1024);
            o.put("disabled", dis <= 1 ? "ні" : en(dis, "—", "ні", "немає активного акаунта", "задалеко від адреси", "в океані", "код 5", "країна заблокована", "перевищено дані", "сота вимкнена", "код 9", "роумінг обмежено", "невідоме місце", "акаунт вимкнено", "застаріла версія", "рухається надто швидко", "обмеження над авіацією", "зона заблокована"));
            o.put("snrLow", st.u(1022) != 0 ? "так — сигнал постійно слабкий" : "ні");
            o.put("heating", heating ? "працює" : "не працює");
            Proto cf = st.msg(2000);
            if (cf != null) { o.put("snowMelt", en(cf.u(1), "авто", "завжди увімкнений", "вимкнений")); o.put("powerSave", cf.u(6) != 0 ? "увімкнено" : "вимкнено"); o.put("rebootHour", cf.u(9) + ":00 (UTC)"); }
            o.put("alerts", s.alerts.isEmpty() ? "немає" : s.alerts); o.put("info", infoAl.isEmpty() ? "—" : infoAl);
        } catch (Exception ignored) { }
        return o.toString();
    }
    // ---------- перевірка інтернету ----------
    private static String httpGet(String url, int[] ms) {
        long t0 = System.currentTimeMillis();
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(4000); c.setReadTimeout(5000);
            if (c.getResponseCode() != 200) return null;
            java.io.InputStream in = c.getInputStream(); java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream(); byte[] buf = new byte[4096]; int n;
            while ((n = in.read(buf)) > 0 && b.size() < 65536) b.write(buf, 0, n);
            return new String(b.toByteArray(), Proto.UTF8);
        } catch (Exception e) { return null; } finally { ms[0] = (int) (System.currentTimeMillis() - t0); }
    }
    private String netCheck() {
        org.json.JSONObject o = new org.json.JSONObject(); int[] ms = { 0 };
        try {
            boolean inet = false;
            try { java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL("http://connectivitycheck.gstatic.com/generate_204").openConnection(); c.setConnectTimeout(4000); c.setReadTimeout(4000); long t0 = System.currentTimeMillis(); inet = c.getResponseCode() == 204; ms[0] = (int) (System.currentTimeMillis() - t0); } catch (Exception ignored) { }
            o.put("internet", inet); o.put("internetMs", ms[0]);
            long t0 = System.currentTimeMillis(); boolean dns; try { java.net.InetAddress.getByName("starlink.com"); dns = true; } catch (Exception e) { dns = false; }
            o.put("dns", dns); o.put("dnsMs", System.currentTimeMillis() - t0);
            String v6 = httpGet("https://api6.ipify.org/", ms); o.put("ipv6", v6 != null); o.put("ipv6Addr", v6 != null ? v6.trim() : "");
            String info = httpGet("https://ipinfo.io/json", ms);
            if (info != null) {
                org.json.JSONObject j = new org.json.JSONObject(info); String org = j.optString("org");
                o.put("ip", j.optString("ip")); o.put("org", org); o.put("where", j.optString("city") + (j.optString("country").isEmpty() ? "" : ", " + j.optString("country")));
                o.put("viaStarlink", org.contains("14593") || org.contains("SpaceX") || org.contains("Space Exploration"));
            } else o.put("viaStarlink", org.json.JSONObject.NULL);
        } catch (Exception ignored) { }
        return o.toString();
    }
    private String exportJson() {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("app", "Starlink Monitor " + BuildConfig.VERSION_NAME);
            o.put("time", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new java.util.Date()));
            Status s; synchronized (lock) { s = status; }
            o.put("diag", new org.json.JSONObject(s != null ? s.diag : "{}"));
            if (s != null) { o.put("state", s.state); o.put("down", s.down); o.put("up", s.up); o.put("ping", s.ping); o.put("obstructionPct", s.obstr * 100); o.put("gpsInhibit", s.gpsInhibit); }
            o.put("events", new org.json.JSONArray(eventsJson()));
            return o.toString(2);
        } catch (Exception e) { return "{}"; }
    }
    // ---------- сповіщення ----------
    private void notifyUser(String title, String text) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            android.app.Notification.Builder b;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new android.app.NotificationChannel("updates", "Оновлення і події", android.app.NotificationManager.IMPORTANCE_DEFAULT));
                b = NotifApi26.builder(this);
            } else b = new android.app.Notification.Builder(this);
            android.content.Intent open = new android.content.Intent(this, MainActivity.class);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this, 0, open, android.os.Build.VERSION.SDK_INT >= 23 ? 0x04000000 /* FLAG_IMMUTABLE */ : 0);
            b.setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle(title).setContentText(text).setContentIntent(pi).setAutoCancel(true);
            nm.notify((int) (System.currentTimeMillis() & 0xffff), b.getNotification());
        } catch (Exception ignored) { }
    }
    @android.annotation.TargetApi(33) private static final class PermApi33 { static void ask(android.app.Activity a) { if (a.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0) a.requestPermissions(new String[]{ "android.permission.POST_NOTIFICATIONS" }, 7); } }
    @android.annotation.TargetApi(26) private static final class NotifApi26 { static android.app.Notification.Builder builder(android.content.Context c) { return new android.app.Notification.Builder(c, "updates"); } }
    // ---------- оновлення програми: version.json на GitHub ----------
    private volatile String newVer = "", newNotes = "", updStatus = "";
    private static int verCmp(String a, String b) {
        String[] x = a.split("\\D+"), y = b.split("\\D+");
        for (int i = 0; i < Math.max(x.length, y.length); i++) { int p = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0, q = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0; if (p != q) return p < q ? -1 : 1; }
        return 0;
    }
    private void checkAppUpdate(boolean notify) {
        int[] ms = { 0 };
        String j = httpGet("https://raw.githubusercontent.com/Yompix/yompix.github.io/starlink-monitor/version.json?t=" + System.currentTimeMillis(), ms);
        if (j == null) { updStatus = "Не вдалося перевірити оновлення (немає інтернету?)"; return; }
        try {
            org.json.JSONObject o = new org.json.JSONObject(j); String v = o.optString("version"), n = o.optString("notes");
            String mine = BuildConfig.VERSION_NAME.replace(" дизайн", "");
            boolean newer = !v.isEmpty() && verCmp(v, mine) > 0;
            newVer = newer ? v : ""; newNotes = newer ? n : ""; updStatus = newer ? "Доступна нова версія " + v : "У вас найновіша версія";
            if (newer && notify && !v.equals(prefs.getString("notifiedVer", ""))) {
                prefs.edit().putString("notifiedVer", v).apply();
                addEvent(EV_DISH, "Доступне оновлення програми: " + v + (n.isEmpty() ? "" : " — " + n));
                notifyUser("Оновлення Starlink Monitor " + v, n.isEmpty() ? "Відкрийте програму → Налаштування → «Оновити»." : n);
            }
        } catch (Exception ignored) { }
    }
    private volatile long lastUpdCheck = 0;
    private void maybeCheckUpdate() {
        if (!prefs.getBoolean("checkUpd", true)) return;
        long now = System.currentTimeMillis();
        if (now - lastUpdCheck < 6L * 3600 * 1000 && lastUpdCheck != 0) return;
        lastUpdCheck = now;
        new Thread(() -> { checkAppUpdate(true); ui.post(DESIGN ? this::pushWeb : this::render); }).start();
    }
    private void openAppUpdate() {
        String url = "https://github.com/Yompix/yompix.github.io/releases/download/starlink-monitor/" + (BuildConfig.DESIGN ? "StarlinkMonitor-Design.apk" : "StarlinkMonitor.apk");
        try { startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))); } catch (Exception ignored) { }
    }
    private void dishSet(byte[] req, String okMsg, String event) {
        new Thread(() -> {
            boolean ok = false; String err = "";
            try {
                Proto r = Proto.parse(Net.grpcWeb(Net.DISH, 9201, req)); ok = r.has(2010);
                if (!ok) {   // причина: Response.status(2) { code(1), message(2) }
                    Proto stt = r.msg(2); long code = stt != null ? stt.u(1) : -1; String m = stt != null ? stt.s(2) : "";
                    if (code == 7 || code == 16) { err = "тарілка дозволяє це лише через застосунок Starlink (потрібен вхід в акаунт)"; prefs.edit().putBoolean("cfgLocked", true).apply(); }
                    else if (code == 12) err = "ця тарілка не підтримує таку зміну";
                    else err = code < 0 ? "тарілка відповіла без підтвердження" : "код " + code + (m.isEmpty() ? "" : ": " + m);
                }
            } catch (Exception e) { err = String.valueOf(e.getMessage()); }
            if (ok) addEvent(EV_DISH, event);
            final String m = ok ? okMsg : "Не змінено: " + err;
            ui.post(() -> Toast.makeText(MainActivity.this, m, Toast.LENGTH_LONG).show());
        }).start();
    }
    // ---------- тест швидкості (speed.cloudflare.com) ----------
    private final Object spLock = new Object();
    private volatile boolean spRun, spStop;
    private final java.util.concurrent.atomic.AtomicLong spBytes = new java.util.concurrent.atomic.AtomicLong();
    private String spPhase = "idle", spErr = ""; private double spPing, spJit, spDown, spUp, spLive, spProg;
    private String speedJson() {
        synchronized (spLock) {
            try { org.json.JSONObject o = new org.json.JSONObject(); o.put("phase", spPhase); o.put("ping", spPing); o.put("jitter", spJit); o.put("down", spDown); o.put("up", spUp); o.put("live", spLive); o.put("progress", spProg); o.put("err", spErr); return o.toString(); }
            catch (Exception e) { return "{}"; }
        }
    }
    private TextView spText;   // простий вигляд: текст у діалозі
    private void spPush() { final String j = speedJson(); ui.post(() -> { if (DESIGN) js("SM.speed&&SM.speed(" + j + ")"); else if (spText != null) spText.setText(spClassicText()); }); }
    private String spClassicText() {
        synchronized (spLock) {
            String ph = "ping".equals(spPhase) ? "Вимірюю затримку…" : "down".equals(spPhase) ? String.format(Locale.US, "Завантаження: %.1f Мбіт/с", spLive) : "up".equals(spPhase) ? String.format(Locale.US, "Віддача: %.1f Мбіт/с", spLive) : "done".equals(spPhase) ? "Готово" : "error".equals(spPhase) ? "Помилка: " + spErr : "Натисніть «Почати»";
            return ph + "\n\nЗатримка: " + (spPing > 0 ? Math.round(spPing) + " мс" : "—") + "\nЗавантаження: " + (spDown > 0 ? String.format(Locale.US, "%.1f Мбіт/с", spDown) : "—") + "\nВіддача: " + (spUp > 0 ? String.format(Locale.US, "%.1f Мбіт/с", spUp) : "—")
                + "\n\nТест триває ~25 с і використовує 100–500 МБ трафіку.";
        }
    }
    private void showSpeedDialog() {
        spText = new TextView(this); spText.setTextSize(17); spText.setTextColor(cText); spText.setPadding(px(20), px(14), px(20), px(10)); spText.setText(spClassicText());
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Тест швидкості").setView(spText)
            .setPositiveButton("Почати", null).setNegativeButton("Закрити", (x, w) -> { spStop = true; spText = null; }).create();
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> { if (!spRun) { spRun = true; spStop = false; new Thread(this::speedTest, "speedtest").start(); } }));
        d.show();
    }
    private static java.net.HttpURLConnection spConn(String path, String method) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL("https://speed.cloudflare.com" + path).openConnection();
        c.setConnectTimeout(5000); c.setReadTimeout(10000); c.setRequestMethod(method); c.setUseCaches(false); return c;
    }
    private double spPhaseRun(final boolean upload, int threads, int durMs, double p0, double p1) {
        spBytes.set(0); final boolean[] done = { false }; List<Thread> th = new ArrayList<>();
        for (int k = 0; k < threads; k++) { Thread t = new Thread(() -> {
            byte[] buf = new byte[1 << 16];
            while (!done[0] && !spStop) {
                try {
                    if (upload) {
                        java.net.HttpURLConnection c = spConn("/__up", "POST"); int total = 8 << 20; c.setDoOutput(true); c.setFixedLengthStreamingMode(total);
                        java.io.OutputStream o = c.getOutputStream(); int sent = 0;
                        while (sent < total && !done[0] && !spStop) { int n = Math.min(buf.length, total - sent); o.write(buf, 0, n); sent += n; spBytes.addAndGet(n); }
                        if (sent >= total) { o.close(); c.getResponseCode(); } c.disconnect();
                    } else {
                        java.net.HttpURLConnection c = spConn("/__down?bytes=25000000", "GET"); java.io.InputStream in = c.getInputStream(); int n;
                        while (!done[0] && !spStop && (n = in.read(buf)) > 0) spBytes.addAndGet(n);
                        in.close(); c.disconnect();
                    }
                } catch (Exception e) { try { Thread.sleep(200); } catch (InterruptedException ignored) { } }
            } }); th.add(t); t.start(); }
        long t0 = android.os.SystemClock.elapsedRealtime(), warmT = 0, warmB = 0; java.util.ArrayDeque<long[]> win = new java.util.ArrayDeque<>();
        while (!spStop) {
            try { Thread.sleep(150); } catch (InterruptedException ignored) { }
            long t = android.os.SystemClock.elapsedRealtime() - t0, b = spBytes.get();
            win.add(new long[]{ t, b }); while (win.size() > 1 && t - win.peekFirst()[0] > 1000) win.pollFirst();
            double live = win.size() > 1 ? (b - win.peekFirst()[1]) * 8.0 / 1e6 / ((t - win.peekFirst()[0]) / 1000.0) : 0;
            if (warmT == 0 && t >= 1500) { warmT = t; warmB = b; }
            synchronized (spLock) { spLive = live; spProg = p0 + (p1 - p0) * Math.min(1.0, t / (double) durMs); }
            spPush();
            if (t >= durMs) break;
        }
        done[0] = true;
        long tEnd = android.os.SystemClock.elapsedRealtime() - t0, bEnd = spBytes.get();
        for (Thread t : th) try { t.join(3000); } catch (InterruptedException ignored) { }
        if (warmT == 0 || tEnd <= warmT) return 0;
        return (bEnd - warmB) * 8.0 / 1e6 / ((tEnd - warmT) / 1000.0);
    }
    private void speedTest() {
        synchronized (spLock) { spPhase = "ping"; spErr = ""; spPing = spJit = spDown = spUp = spLive = spProg = 0; }
        spPush();
        List<Double> pings = new ArrayList<>();
        for (int k = 0; k < 13 && !spStop; k++) {
            try { long t0 = System.nanoTime(); java.net.HttpURLConnection c = spConn("/__down?bytes=0", "GET"); c.getResponseCode(); c.getInputStream().close(); double ms = (System.nanoTime() - t0) / 1e6; if (k > 0) pings.add(ms);
                synchronized (spLock) { spLive = ms; spProg = 0.08 * k / 13; } spPush(); } catch (Exception ignored) { }
        }
        if (pings.isEmpty()) { synchronized (spLock) { spPhase = spStop ? "idle" : "error"; spErr = "немає з'єднання з сервером тесту"; } spPush(); spRun = false; return; }
        java.util.Collections.sort(pings); double med = pings.get(pings.size() / 2), jit = 0; for (int k = 1; k < pings.size(); k++) jit += Math.abs(pings.get(k) - pings.get(k - 1)); jit /= Math.max(1, pings.size() - 1);
        synchronized (spLock) { spPing = med; spJit = jit; spPhase = "down"; spLive = 0; } spPush();
        double d = spPhaseRun(false, 4, 10000, 0.08, 0.54);
        synchronized (spLock) { spDown = d; spPhase = spStop ? "idle" : "up"; spLive = 0; } spPush();
        if (!spStop) { double u = spPhaseRun(true, 3, 9000, 0.54, 1.0); synchronized (spLock) { spUp = u; } }
        synchronized (spLock) { spPhase = spStop ? "idle" : "done"; spLive = 0; spProg = spStop ? 0 : 1; }
        if (!spStop) addEvent(EV_CONN, String.format(Locale.US, "Тест швидкості: ↓ %.1f  ↑ %.1f Мбіт/с, затримка %.0f мс", spDown, spUp, spPing));
        spPush(); spRun = false;
    }
    private void shareReport() {
        String t = exportJson();
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND);
        i.setType("text/plain"); i.putExtra(android.content.Intent.EXTRA_SUBJECT, "Звіт Starlink"); i.putExtra(android.content.Intent.EXTRA_TEXT, t);
        startActivity(android.content.Intent.createChooser(i, "Надіслати звіт"));
    }
    private void dishCmd(String what, boolean flag) {
        new Thread(() -> {
            boolean ok = false; String err = "";
            try {
                if ("reboot-dish".equals(what)) { Proto r = Proto.parse(Net.grpcWeb(Net.DISH, 9201, Proto.reboot())); ok = true; }
                else if ("reboot-router".equals(what)) { String gw = Net.ROUTER.isEmpty() ? gateway() : Net.ROUTER; Net.grpcH2c(gw, 9000, Proto.reboot()); ok = true; }
                else if ("rf".equals(what)) { Proto r = Proto.parse(Net.grpcWeb(Net.DISH, 9201, Proto.inhibitRf(flag))); ok = r.has(2026); if (!ok) err = "тарілка не підтримує"; }
            } catch (Exception e) { err = String.valueOf(e.getMessage()); }
            String label = "reboot-dish".equals(what) ? "перезавантажити тарілку" : "reboot-router".equals(what) ? "перезавантажити роутер" : flag ? "вимкнути випромінювання" : "увімкнути випромінювання";
            addEvent(EV_DISH, ok ? "Команда: " + label : "Не вдалося " + label + (err.isEmpty() ? "" : " (" + err + ")"));
            final String msg = ok ? ("rf".equals(what) ? (flag ? "Випромінювання вимкнено." : "Випромінювання увімкнено.") : "Команду надіслано. Зв'язок повернеться за кілька хвилин.") : "Не вийшло" + (err.isEmpty() ? "" : ": " + err) + ". Можна зробити це в застосунку Starlink.";
            ui.post(() -> Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show());
        }).start();
    }
    private static float nz(float v) { return Float.isNaN(v) ? 0 : v; }

    /** Знаходимо мережу Wi-Fi і її шлюз (роутер). */
    private String gateway() {
        try {
            if (android.os.Build.VERSION.SDK_INT < 21) {   // старі Android: шлюз з DHCP Wi-Fi
                android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                int g = wm.getDhcpInfo().gateway;
                if (g != 0) return (g & 255) + "." + (g >> 8 & 255) + "." + (g >> 16 & 255) + "." + (g >>> 24);
                return "192.168.1.1";
            }
            return GwApi21.gateway(this);
        } catch (Exception ignored) { }
        return "192.168.1.1";
    }
    @android.annotation.TargetApi(21) private static final class GwApi21 { static String gateway(android.content.Context ctx) throws Exception {
        {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(CONNECTIVITY_SERVICE);
            Network wifiNet = null;
            for (Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) { wifiNet = n; break; }
            }
            Net.wifi = wifiNet;
            LinkProperties lp = cm.getLinkProperties(wifiNet != null ? wifiNet : android.os.Build.VERSION.SDK_INT >= 23 ? cm.getActiveNetwork() : null);
            if (lp != null) for (RouteInfo r : lp.getRoutes())
                if (r.isDefaultRoute() && r.getGateway() instanceof Inet4Address) return r.getGateway().getHostAddress();
        }
        return "192.168.1.1";
    } }

    private static String normMac(byte[] raw) {
        if (raw == null) return "";
        if (raw.length == 6) return String.format(Locale.US, "%02X:%02X:%02X:%02X:%02X:%02X", raw[0], raw[1], raw[2], raw[3], raw[4], raw[5]);
        return new String(raw, Proto.UTF8).toUpperCase(Locale.US).replace('-', ':');
    }

    private void pollRouter() {
        List<Dev> list = new ArrayList<>(); String src;
        byte[] msg = null; String why = "";
        try { msg = Net.grpcH2c(Net.ROUTER.isEmpty() ? gateway() : Net.ROUTER, 9000, Proto.request(Proto.REQ_WIFI_GET_CLIENTS)); src = "роутер Starlink"; }
        catch (Exception e) { why = "роутер: " + e.getMessage(); src = null; }
        if (msg == null) {
            try { msg = Net.grpcWeb(Net.DISH, 9201, Proto.request(Proto.REQ_WIFI_GET_CLIENTS)); src = "тарілку"; }
            catch (Exception e) { why += "; тарілка: " + e.getMessage(); }
        }
        Proto wc = msg == null ? null : Proto.parse(msg).msg(3002);
        if (wc == null) {
            // Не здаємося: повтор через 2, 4, 8 ... 30 с. Список лишаємо останній відомий.
            routerBack = routerBack == 0 ? 2000 : Math.min(30000, routerBack * 2);
            routerNext = android.os.SystemClock.elapsedRealtime() + routerBack;
            String hint = Net.wifi == null ? "Телефон не підключений до Wi-Fi Starlink" : "Немає зв'язку з роутером Starlink";
            synchronized (lock) { routerFails++; routerStatus = hint + " — повторю через " + (routerBack / 1000) + " с"; }
            if (routerUp == 1) addEvent(EV_ROUTER, "Немає зв'язку з роутером Starlink"); routerUp = 0;
            return;
        }
        long now = android.os.SystemClock.elapsedRealtime();   // монотонний годинник — точний інтервал
        for (Proto.F f : wc.all(1)) {
            Proto c = Proto.parse(f.b); Dev d = new Dev();
            d.name = c.s(1); d.mac = normMac(c.bytes(2)); d.ip = c.s(3);
            if (d.ip.isEmpty()) continue;   // запис без IP (порт / застарілий) — як на ПК, не показуємо, щоб списки збігались
            Proto.F sf = c.get(4);
            if (sf != null) d.signal = sf.wt == 5 ? Math.round(nz(c.fl(4))) : (int) sf.v;
            d.clientId = c.u(43); d.blocked = c.u(42) != 0;
            long ifc = c.u(9); d.iface = ifc == 1 ? "Кабель" : ifc == 2 ? "Wi-Fi 2.4 ГГц" : ifc == 3 ? "Wi-Fi 5 ГГц" : "—";
            Proto rxs = c.msg(5), txs = c.msg(6);
            if (rxs != null && txs != null) { d.rx = rxs.u(1); d.tx = txs.u(1); d.hasBytes = true; }
            else if (c.has(13) && c.has(14)) { d.rx = c.u(13); d.tx = c.u(14); d.hasBytes = true; }
            d.oldKey = d.mac + "|" + (d.name.isEmpty() ? d.ip : d.name);
            d.key = (d.mac.length() >= 8 ? d.mac.substring(0, 8) : d.mac).toLowerCase(Locale.US) + "|" + (d.name.isEmpty() ? d.ip : d.name).toLowerCase(Locale.US);
            boolean dup = false;
            for (Dev x : list) if (x.key.equals(d.key)) { dup = true; if (!x.hasBytes && d.hasBytes) { x.hasBytes = true; x.rx = d.rx; x.tx = d.tx; } break; }
            if (!dup) list.add(d);   // роутер іноді віддає той самий пристрій двічі
        }
        synchronized (lock) {
            routerFails = 0; routerBack = 0; routerNext = 0;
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
                        List<float[]> h = devHist.get(d.key); if (h == null) { h = new ArrayList<>(); devHist.put(d.key, h); }
                        h.add(new float[]{ d.down, d.up }); if (h.size() > 300) h.remove(0);
                    }
                }
                prevBytes.put(d.key, new long[]{ d.rx, d.tx, now });
            }
            devHist.keySet().retainAll(seen);
            if (now - lastTrafficSave > 30000) { saveTraffic(); lastTrafficSave = now; }
            devs = list;
        }
        if (routerUp == 0) addEvent(EV_ROUTER, "Зв'язок з роутером Starlink відновлено"); routerUp = 1;
        deviceEvents(list);
    }

    // ---------- журнал подій («Події») ----------
    static final int EV_CONN = 1, EV_OBSTR = 2, EV_DEV = 3, EV_DISH = 4, EV_ROUTER = 5, EV_ALERT = 6;
    static final class Ev { long t; int type; String text; Ev(long t, int type, String text) { this.t = t; this.type = type; this.text = text; } }
    private final List<Ev> events = new ArrayList<>();   // від старих до нових; доступ під events
    private volatile boolean eventsDirty = true;
    private java.io.File evFile() { return new java.io.File(getFilesDir(), "events.txt"); }
    private void loadEvents() {
        synchronized (events) {
            events.clear();
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(evFile()), Proto.UTF8))) {
                String l; while ((l = r.readLine()) != null) { String[] p = l.split("\t", 3); if (p.length == 3) try { events.add(new Ev(Long.parseLong(p[0]), Integer.parseInt(p[1]), p[2])); } catch (NumberFormatException ignored) { } }
            } catch (Exception ignored) { }
            if (events.size() > 1000) { events.subList(0, events.size() - 1000).clear(); rewriteEvents(); }
        }
    }
    private void rewriteEvents() {
        try (java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(evFile()), Proto.UTF8)) {
            for (Ev e : events) w.write(e.t + "\t" + e.type + "\t" + e.text + "\n");
        } catch (Exception ignored) { }
    }
    private void addEvent(int type, String text) {
        text = text.replace('\t', ' ').replace('\n', ' ');
        Ev e = new Ev(System.currentTimeMillis() / 1000, type, text);
        synchronized (events) {
            events.add(e);
            if (events.size() > 1200) { events.subList(0, 200).clear(); rewriteEvents(); }
            else try (java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(evFile(), true), Proto.UTF8)) { w.write(e.t + "\t" + e.type + "\t" + e.text + "\n"); } catch (Exception ignored) { }
        }
        eventsDirty = true;
    }
    private static String evDur(long s) {
        if (s < 60) return s + " с";
        if (s < 3600) return (s / 60) + " хв " + (s % 60) + " с";
        return (s / 3600) + " год " + (s % 3600 / 60) + " хв";
    }
    // стан для відстеження змін
    private boolean evInit, pOk, pObs, pStow; private String pState = "", pAlerts = ""; private int pInh = -1, pValid = -1;
    private long offSince, obsSince, lossSince; private int routerUp = -1;
    private String pSw = ""; private int pSwState = -1; private boolean pReady;
    private final Map<String, String> lastName = new HashMap<>(); private final Set<String> present = new HashSet<>(); private final Map<String, Integer> miss = new HashMap<>(); private boolean devInit;
    private static Set<String> splitAlerts(String a) { Set<String> r = new HashSet<>(); for (String x : a.split(", ")) if (!x.isEmpty()) r.add(x); return r; }
    private void dishEvents(Status s) {
        long now = System.currentTimeMillis() / 1000;
        if (!evInit) {
            evInit = true; pOk = s.ok; pState = s.state; pAlerts = s.alerts; pObs = s.obstructedNow; pStow = s.stowed;
            pInh = s.ok ? (s.gpsInhibit ? 1 : 0) : -1; pValid = s.ok ? (s.gpsValid ? 1 : 0) : -1;
            addEvent(EV_DISH, s.ok ? "Програму запущено, тарілка на зв'язку" : "Програму запущено, тарілка не відповідає");
            return;
        }
        if (pOk && !s.ok) { offSince = now; addEvent(EV_CONN, "Тарілка перестала відповідати"); }
        if (!pOk && s.ok) addEvent(EV_CONN, "Тарілка знову відповідає" + (offSince > 0 ? " — не було " + evDur(now - offSince) : ""));
        if (s.ok && pOk && !s.state.equals(pState)) {
            boolean was = "Підключено".equals(pState), is = "Підключено".equals(s.state);
            if (was && !is) { lossSince = now; addEvent(EV_CONN, "Зв'язок із супутниками пропав: " + s.state); }
            else if (!was && is) addEvent(EV_CONN, "Зв'язок із супутниками відновлено" + (lossSince > 0 ? " — не було " + evDur(now - lossSince) : ""));
            else addEvent(EV_DISH, "Стан тарілки: " + s.state);
        }
        if (s.ok) {
            if (!pObs && s.obstructedNow) obsSince = now;
            if (pObs && !s.obstructedNow && obsSince > 0 && now - obsSince >= 3) addEvent(EV_OBSTR, "Перешкода на шляху сигналу тривала " + evDur(now - obsSince));
            if (!s.alerts.equals(pAlerts)) {
                Set<String> a = splitAlerts(pAlerts), b = splitAlerts(s.alerts);
                for (String x : b) if (!a.contains(x)) addEvent(EV_ALERT, "Попередження тарілки: " + x);
                for (String x : a) if (!b.contains(x)) addEvent(EV_DISH, "Попередження зникло: " + x);
            }
            int inh = s.gpsInhibit ? 1 : 0, val = s.gpsValid ? 1 : 0;
            if (pInh != -1 && inh != pInh) addEvent(EV_DISH, s.gpsInhibit ? "GPS вимкнено — тарілка його ігнорує" : "GPS знову увімкнено");
            else if (!s.gpsInhibit && pValid != -1 && val != pValid) addEvent(s.gpsValid ? EV_DISH : EV_ALERT, s.gpsValid ? "GPS знову визначає положення" : "GPS втратив фіксацію (можливо, глушіння)");
            if (s.stowed != pStow) addEvent(EV_DISH, s.stowed ? "Тарілку складено" : "Тарілку розкладено");
            if (!pSw.isEmpty() && !s.sw.isEmpty() && !s.sw.equals(pSw)) { addEvent(EV_DISH, "Прошивку тарілки оновлено: " + pSw + " → " + s.sw); notifyUser("Тарілку оновлено", "Нова прошивка: " + s.sw); }
            if (pSwState != -1 && s.swState != pSwState) { if (s.swState == 2) addEvent(EV_DISH, "Тарілка завантажує оновлення прошивки"); if (s.swState == 8) addEvent(EV_ALERT, "Помилка оновлення прошивки тарілки"); }
            if (s.swReady && !pReady) { addEvent(EV_DISH, "Оновлення прошивки готове до встановлення"); notifyUser("Оновлення для тарілки", "Нова прошивка завантажена. Встановиться у вибраний час."); }
            if (!s.sw.isEmpty()) pSw = s.sw; pSwState = s.swState; pReady = s.swReady;
            pState = s.state; pAlerts = s.alerts; pObs = s.obstructedNow; pInh = inh; pValid = val; pStow = s.stowed;
        }
        pOk = s.ok;
    }
    private void deviceEvents(List<Dev> list) {
        Set<String> cur = new HashSet<>(); for (Dev d : list) cur.add(d.key);
        if (!devInit) { devInit = true; present.addAll(cur); for (Dev d : list) lastName.put(d.key, shown(d)); for (Dev d : list) prefs.edit().putBoolean("seen:" + d.key, true).apply(); return; }
        for (Dev d : list) {
            miss.put(d.key, 0); lastName.put(d.key, shown(d));
            if (present.contains(d.key)) continue;
            present.add(d.key);
            boolean ever = prefs.getBoolean("seen:" + d.key, false);
            if (!ever) prefs.edit().putBoolean("seen:" + d.key, true).apply();
            String who = shown(d) + " (" + d.ip + ")";
            if (!ever) addEvent(trusted(d) ? EV_DEV : EV_ALERT, "Новий пристрій у мережі: " + who + (trusted(d) ? "" : " — невідомий"));
            else addEvent(EV_DEV, "Підключився: " + who);
        }
        for (java.util.Iterator<String> it = present.iterator(); it.hasNext(); ) {
            String k = it.next(); if (cur.contains(k)) continue;
            Integer m = miss.get(k); m = m == null ? 1 : m + 1; miss.put(k, m);
            if (m >= 20) {   // ~40 с поспіль немає в списку роутера
                String nm = lastName.get(k); if (nm == null) nm = k;
                addEvent(EV_DEV, "Відключився: " + nm); miss.remove(k); it.remove();
            }
        }
    }
    private String eventsJson() {
        org.json.JSONArray a = new org.json.JSONArray();
        synchronized (events) {
            for (int i = events.size() - 1, n = 0; i >= 0 && n < 400; i--, n++) {
                Ev e = events.get(i);
                try { org.json.JSONObject o = new org.json.JSONObject(); o.put("t", e.t); o.put("type", e.type); o.put("text", e.text); a.put(o); } catch (Exception ignored) { }
            }
        }
        return a.toString();
    }
    private void showUpdateDialog() {
        Status s; synchronized (lock) { s = status; }
        final int tz = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 3600000;
        String[] st = { "невідомо", "актуальна", "завантажує оновлення", "перевіряє", "записує", "перевіряє після запису", "потрібен перезапуск", "вимкнено", "помилка" };
        String fw = s == null || !s.ok ? "тарілка не відповідає" : s.sw + "\n" + (s.swReady ? "оновлення готове — тарілка встановить сама" : (s.swState >= 0 && s.swState < st.length ? st[s.swState] : "—"));
        String msg = "Прошивка тарілки: " + fw;
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Оновлення тарілки").setMessage(msg).setNegativeButton("Закрити", null);
        b.show();
    }
    private void showDiagDialog() {
        final TextView t = new TextView(this); t.setTextSize(14); t.setTextColor(cText); t.setPadding(px(18), px(10), px(18), px(10));
        StringBuilder sb = new StringBuilder();
        try {
            String d; synchronized (lock) { d = status != null ? status.diag : "{}"; }
            org.json.JSONObject o = new org.json.JSONObject(d);
            String[][] L = { {"hw","Модель"},{"sw","Прошивка"},{"id","Номер"},{"country","Країна"},{"bootcount","Вмикалась разів"},{"rebootReason","Останній перезапуск"},{"update","Оновлення"},{"eth","Кабель, Мбіт/с"},{"service","Тариф"},{"dlLimit","Обмеження ↓"},{"ulLimit","Обмеження ↑"},{"disabled","Обслуговування вимкнено"},{"snrLow","Слабкий сигнал"},{"heating","Підігрів"},{"snowMelt","Танення снігу"},{"alerts","Попередження"},{"info","Стан"} };
            for (String[] k : L) if (o.has(k[0])) sb.append(k[1]).append(": ").append(o.optString(k[0])).append("\n");
        } catch (Exception ignored) { }
        t.setText(sb.length() == 0 ? "Тарілка не відповідає" : sb.toString());
        ScrollView sv = new ScrollView(this); sv.addView(t);
        new AlertDialog.Builder(this).setTitle("Діагностика").setView(sv)
            .setPositiveButton("Перевірити інтернет", (d, w) -> new Thread(() -> {
                String r = netCheck(); String msg;
                try { org.json.JSONObject n = new org.json.JSONObject(r);
                    msg = "Інтернет: " + (n.optBoolean("internet") ? "є" : "немає") + "\nDNS: " + (n.optBoolean("dns") ? "працює" : "не працює") + "\nIPv6: " + (n.optBoolean("ipv6") ? "є" : "немає")
                        + "\nЧерез Starlink: " + (n.isNull("viaStarlink") ? "невідомо" : n.optBoolean("viaStarlink") ? "так" : "ні") + (n.optString("ip").isEmpty() ? "" : "\nАдреса: " + n.optString("ip"));
                } catch (Exception e) { msg = "Не вдалося перевірити"; }
                final String m = msg; ui.post(() -> new AlertDialog.Builder(this).setTitle("Перевірка інтернету").setMessage(m).setPositiveButton("OK", null).show());
            }).start())
            .setNeutralButton("Надіслати звіт", (d, w) -> shareReport())
            .setNegativeButton("Закрити", null).show();
    }
    private void showEventsDialog() {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("dd.MM HH:mm", Locale.US);
        StringBuilder sb = new StringBuilder();
        synchronized (events) { for (int i = events.size() - 1, n = 0; i >= 0 && n < 300; i--, n++) { Ev e = events.get(i); sb.append(f.format(new java.util.Date(e.t * 1000))).append("  ").append(e.text).append("\n\n"); } }
        TextView t = new TextView(this); t.setText(sb.length() == 0 ? "Подій поки немає. Програма записує їх, поки відкрита." : sb.toString());
        t.setTextSize(14); t.setTextColor(cText); t.setPadding(px(18), px(10), px(18), px(10));
        ScrollView sv = new ScrollView(this); sv.addView(t);
        new AlertDialog.Builder(this).setTitle("Події").setView(sv).setPositiveButton("Закрити", null).show();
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

    // ---------- синхронізація підписів з ПК (порт 47810, код з програми на ПК) ----------
    private static String http(String ip, String method, String path, String code, String body) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) Net.open(new java.net.URL("http://" + ip + ":47810" + path));
        c.setConnectTimeout(700); c.setReadTimeout(3000); c.setRequestMethod(method);
        if (code != null) c.setRequestProperty("X-Code", code);
        if (body != null) { byte[] b = body.getBytes(Proto.UTF8); c.setDoOutput(true); c.setFixedLengthStreamingMode(b.length); try (java.io.OutputStream o = c.getOutputStream()) { o.write(b); } }
        int rc = c.getResponseCode();
        if (rc == 401) throw new Exception("невірний код");
        if (rc != 200) throw new Exception("HTTP " + rc);
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); byte[] buf = new byte[4096]; int n;
        try (java.io.InputStream in = c.getInputStream()) { while ((n = in.read(buf)) > 0) o.write(buf, 0, n); }
        return new String(o.toByteArray(), Proto.UTF8);
    }
    private String myIp() {
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            int a = wm.getConnectionInfo().getIpAddress();
            if (a != 0) return (a & 255) + "." + (a >> 8 & 255) + "." + (a >> 16 & 255) + "." + (a >>> 24);
        } catch (Exception ignored) { }
        return null;
    }
    private String findPc() {
        String cached = prefs.getString("pcIp", "");
        if (!cached.isEmpty()) try { if (http(cached, "GET", "/hello", null, null).startsWith("STARLINKMON")) return cached; } catch (Exception ignored) { }
        List<String> ips = new ArrayList<>(); synchronized (lock) { for (Dev d : devs) if (!d.ip.isEmpty()) ips.add(d.ip); }
        // плюс уся локальна підмережа телефону (x.x.x.1–254), якщо список роутера порожній або ПК у ньому немає
        String my = myIp();
        boolean full = System.currentTimeMillis() - lastFullScan > 120000;   // повний перебір не частіше ніж раз на 2 хв
        if (full) lastFullScan = System.currentTimeMillis();
        if (my != null && full) { String pre = my.substring(0, my.lastIndexOf('.') + 1); for (int i = 1; i < 255; i++) { String ip = pre + i; if (!ip.equals(my) && !ips.contains(ip)) ips.add(ip); } }
        final String[] found = { null };
        java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(32);
        for (String ip : ips) ex.execute(() -> { try { if (found[0] == null && http(ip, "GET", "/hello", null, null).startsWith("STARLINKMON")) found[0] = ip; } catch (Exception ignored) { } });
        ex.shutdown(); try { ex.awaitTermination(20, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        if (found[0] != null) prefs.edit().putString("pcIp", found[0]).apply();
        return found[0];
    }
    private String setVal(String k) {
        if (k.equals("autoGps")) return autoOn() ? "1" : "0";
        if (k.equals("dishIp")) return prefs.getString("dishIp", "");
        return prefs.getString("routerIp", "");
    }
    private void applySet(String k, String v) {
        v = v == null ? "" : v.trim();
        if (k.equals("autoGps")) { prefs.edit().putBoolean("autoGps", v.equals("1")).apply(); autoNext = 0; autoFails = 0; }
        else if (k.equals("dishIp")) { prefs.edit().putString("dishIp", v).apply(); Net.DISH = v.isEmpty() ? "192.168.100.1" : v; }
        else if (k.equals("routerIp")) { prefs.edit().putString("routerIp", v).apply(); Net.ROUTER = v; }
    }
    private void setLocal(String k) { prefs.edit().putLong("sts:" + k, System.currentTimeMillis()).apply(); lastSync = 0; }
    private boolean mergeEvent(long t, int type, String text) {
        if (text.startsWith("Програму запущено")) return false;
        synchronized (events) {
            for (Ev e : events) if (e.text.equals(text) && Math.abs(e.t - t) <= 120) return false;
            int i = events.size(); while (i > 0 && events.get(i - 1).t > t) i--;
            events.add(i, new Ev(t, type, text));
            if (events.size() > 1200) events.subList(0, 200).clear();
        }
        return true;
    }
    private String sharedLines() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (!e.getKey().startsWith("ts:")) continue;
            String k = e.getKey().substring(3);
            String n = prefs.getString("n:" + k, "").replace('\t', ' ').replace('\n', ' ');
            sb.append(k).append('\t').append(n).append('\t').append(prefs.getBoolean("t:" + k, false) ? "1" : "0").append('\t').append(prefs.getLong("ts:" + k, 0)).append('\n');
        }
        // події: E\tчас\tтип\tтекст (останні 200)
        synchronized (events) {
            for (int i = Math.max(0, events.size() - 200); i < events.size(); i++) { Ev e = events.get(i); if (e.text.startsWith("Програму запущено")) continue;
                sb.append("E\t").append(e.t).append('\t').append(e.type).append('\t').append(e.text.replace('\t', ' ').replace('\n', ' ')).append('\n'); }
        }
        // спільні налаштування: S\tключ\tзначення\tчас
        for (String k : new String[]{ "autoGps", "dishIp", "routerIp" }) {
            long ts = prefs.getLong("sts:" + k, 0); if (ts == 0) continue;
            sb.append("S\t").append(k).append('\t').append(setVal(k)).append('\t').append(ts).append('\n');
        }
        // трафік: T\tключ\tдень\t↓\t↑\tмісяць\t↓\t↑
        synchronized (lock) {
            saveTraffic();
            Set<String> keys = new HashSet<>(traffic.keySet());
            for (String pk : prefs.getAll().keySet()) if (pk.startsWith("tr:")) keys.add(pk.substring(3));
            for (String k : keys) {
                double[] t = traf(k); if (t[1] + t[2] + t[4] + t[5] <= 0) continue;
                sb.append("T\t").append(k).append('\t').append((long) t[0]).append('\t').append((long) t[1]).append('\t').append((long) t[2])
                  .append('\t').append((long) t[3]).append('\t').append((long) t[4]).append('\t').append((long) t[5]).append('\n');
            }
        }
        return sb.toString();
    }
    private synchronized int mergeLines(String resp) {
        SharedPreferences.Editor ed = prefs.edit(); int changed = 0;
        boolean evAdded = false;
        for (String line : resp.split("\n")) {
            if (line.startsWith("E\t")) {   // подія з ПК: додаємо, якщо такої ж (±2 хв) ще немає
                String[] q = line.split("\t", 4); if (q.length < 4) continue;
                try { if (mergeEvent(Long.parseLong(q[1].trim()), Integer.parseInt(q[2].trim()), q[3].trim())) { evAdded = true; changed++; } } catch (Exception ignored) { }
                continue;
            }
            if (line.startsWith("S\t")) {   // налаштування з ПК — новіше перемагає
                String[] q = line.split("\t", 4); if (q.length < 4) continue;
                String k = q[1]; if (!k.equals("autoGps") && !k.equals("dishIp") && !k.equals("routerIp")) continue;
                try { long ts = Long.parseLong(q[3].trim()); if (ts > prefs.getLong("sts:" + k, 0)) { applySet(k, q[2]); prefs.edit().putLong("sts:" + k, ts).apply(); changed++; } } catch (Exception ignored) { }
                continue;
            }
            if (line.startsWith("T\t")) {   // трафік з ПК: обидва рахують ті самі лічильники роутера — беремо більше, не додаємо
                String[] q = line.trim().split("\t"); if (q.length < 8) continue;
                try {
                    long day = Long.parseLong(q[2]), mon = Long.parseLong(q[5]);
                    double dd = Double.parseDouble(q[3]), du = Double.parseDouble(q[4]), md = Double.parseDouble(q[6]), mu = Double.parseDouble(q[7]);
                    synchronized (lock) {
                        double[] t = traf(q[1]); boolean c = false;
                        if (day == (long) t[0]) { if (dd > t[1]) { t[1] = dd; c = true; } if (du > t[2]) { t[2] = du; c = true; } }
                        if (mon == (long) t[3]) { if (md > t[4]) { t[4] = md; c = true; } if (mu > t[5]) { t[5] = mu; c = true; } }
                        if (c) { changed++; saveTraffic(); }
                    }
                } catch (Exception ignored) { }
                continue;
            }
            String[] p = line.split("\t", -1); if (p.length < 4) continue;
            long ts; try { ts = Long.parseLong(p[3].trim()); } catch (Exception ex) { continue; }
            if (ts > prefs.getLong("ts:" + p[0], 0)) { ed.putString("n:" + p[0], p[1]).putBoolean("t:" + p[0], p[2].equals("1")).putLong("ts:" + p[0], ts); changed++; }
        }
        ed.commit();
        if (evAdded) synchronized (events) { rewriteEvents(); eventsDirty = true; }
        if (changed > 0) { eventsDirty = true; ui.post(DESIGN ? this::pushWeb : this::render); }
        return changed;
    }
    // Телефон теж слухає (порт 47812): тоді ПК сам знаходить телефон і надсилає підписи, навіть якщо брандмауер Windows не пускає телефон до ПК.
    private static volatile java.net.ServerSocket phoneServer;
    private void startPhoneServer() {
        if (phoneServer != null) return;
        new Thread(() -> {
            try (java.net.ServerSocket ss = new java.net.ServerSocket(47812)) {
                phoneServer = ss;
                while (true) {
                    try (java.net.Socket c = ss.accept()) {
                        byte[] ab = c.getInetAddress().getAddress();
                        int o1 = ab[0] & 255, o2 = ab.length > 1 ? ab[1] & 255 : 0;
                        boolean lan = ab.length == 4 && (o1 == 192 && o2 == 168 || o1 == 10 || o1 == 172 && o2 >= 16 && o2 <= 31);
                        c.setSoTimeout(4000);
                        java.io.InputStream in = c.getInputStream(); java.io.ByteArrayOutputStream req = new java.io.ByteArrayOutputStream(); byte[] buf = new byte[4096];
                        int hdrEnd = -1, need = 0;
                        while (req.size() < 1000000) {
                            int n = in.read(buf); if (n <= 0) break; req.write(buf, 0, n);
                            String sofar = new String(req.toByteArray(), Proto.UTF8);
                            if (hdrEnd < 0 && (hdrEnd = sofar.indexOf("\r\n\r\n")) >= 0) {
                                java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)content-length:\\s*(\\d+)").matcher(sofar.substring(0, hdrEnd));
                                need = m.find() ? Integer.parseInt(m.group(1)) : 0;
                            }
                            if (hdrEnd >= 0 && req.toByteArray().length >= hdrEnd + 4 + need) break;
                        }
                        String r = new String(req.toByteArray(), Proto.UTF8);
                        String status = "200 OK", body = "";
                        if (!lan) status = "403 Forbidden";
                        else if (r.startsWith("GET /hello")) body = "SMPHONE 1\n";
                        else if (r.startsWith("POST /sync") && hdrEnd >= 0) {
                            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)x-code:\\s*(\\S+)").matcher(r.substring(0, hdrEnd));
                            String mine = prefs.getString("pairCode", "");
                            if (mine.isEmpty() || !m.find() || !m.group(1).equals(mine)) status = "401 Unauthorized";
                            else {
                                int ch = mergeLines(r.substring(hdrEnd + 4)); body = sharedLines();
                                String time = new java.text.SimpleDateFormat("HH:mm", Locale.US).format(new java.util.Date());
                                String pc = c.getInetAddress().getHostAddress();
                                prefs.edit().putString("pcIp", pc).apply();
                                synchronized (lock) { syncStatus = "✔ Синхронізовано з ПК (" + pc + ") о " + time + (ch > 0 ? ", оновлено " + ch : ""); }
                            }
                        } else status = "404 Not Found";
                        byte[] bb = body.getBytes(Proto.UTF8);
                        java.io.OutputStream o = c.getOutputStream();
                        o.write(("HTTP/1.0 " + status + "\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: " + bb.length + "\r\nConnection: close\r\n\r\n").getBytes(Proto.UTF8)); o.write(bb); o.flush();
                    } catch (Exception ignored) { }
                }
            } catch (Exception e) { phoneServer = null; }
        }, "phone-sync-server").start();
    }
    private void syncWithPc() {
        String code = prefs.getString("pairCode", "");
        try {
            String pc = findPc();
            if (pc == null) throw new Exception("ПК не відповідає. Якщо ПК увімкнений і програма запущена, він сам знайде телефон за хвилину");
            String resp = http(pc, "POST", "/sync", code, sharedLines());
            int changed = mergeLines(resp);
            String time = new java.text.SimpleDateFormat("HH:mm", Locale.US).format(new java.util.Date());
            synchronized (lock) { syncStatus = "✔ Синхронізовано з ПК (" + pc + ") о " + time + (changed > 0 ? ", оновлено " + changed : ""); }
        } catch (Exception e) {
            if (e.getMessage() != null && e.getMessage().contains("код")) prefs.edit().remove("pcIp").apply();
            synchronized (lock) { syncStatus = "Синхронізація з ПК: " + e.getMessage(); }
        }
    }
    private void pairDialog() {
        EditText e = new EditText(this); e.setInputType(InputType.TYPE_CLASS_NUMBER); e.setHint("6 цифр"); e.setText(prefs.getString("pairCode", ""));
        new AlertDialog.Builder(this).setTitle("Синхронізація з ПК")
            .setMessage("На комп'ютері: Starlink Monitor → «☰ Меню» → «Синхронізація з телефоном». Введіть код, який там показано. Телефон і ПК мають бути в мережі Starlink.")
            .setView(e)
            .setPositiveButton("Зберегти", (a, b) -> { prefs.edit().putString("pairCode", e.getText().toString().trim()).remove("pcIp").apply(); syncSoon = true; })
            .setNegativeButton("Скасувати", null).show();
    }

    // ---------- дії ----------
    // Підписи зберігаються під ключем «перші 3 байти MAC + ім'я від роутера» — так само, як на ПК.
    private boolean trusted(Dev d) { return prefs.contains("t:" + d.key) ? prefs.getBoolean("t:" + d.key, false) : prefs.getBoolean("t:" + d.oldKey, false); }
    private String nick(Dev d) { return prefs.contains("n:" + d.key) ? prefs.getString("n:" + d.key, "") : prefs.getString("n:" + d.oldKey, ""); }
    private void setLabel(Dev d, String nick, boolean trusted) {
        prefs.edit().putString("n:" + d.key, nick).putBoolean("t:" + d.key, trusted).putLong("ts:" + d.key, System.currentTimeMillis()).apply();
        syncSoon = true;
    }
    private String shown(Dev d) { String n = nick(d); return !n.isEmpty() ? n : !d.name.isEmpty() ? d.name : "(ім'я невідоме)"; }

    private void toggleGps() {
        Status s; synchronized (lock) { s = status; }
        if (!s.ok || !s.gpsKnown || busyGps) { Toast.makeText(this, "Стан GPS ще невідомий", Toast.LENGTH_SHORT).show(); return; }
        final boolean want = !s.gpsInhibit;
        new AlertDialog.Builder(this).setTitle("Налаштування тарілки")
            .setMessage(want ? "Вимкнути GPS на тарілці (ігнорувати GPS)?\n\nКорисно, коли GPS глушать або підміняють. Після перезавантаження тарілки GPS увімкнеться знову."
                             : "Знову увімкнути GPS на тарілці?")
            .setPositiveButton("Так", (dlg, w) -> {
                if (!want && autoOn()) setAutoGps(false);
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
            if (w == 0) { setLabel(d, nick(d), !t); render(); }
            else if (w == 1) {
                EditText e = new EditText(this); e.setInputType(InputType.TYPE_CLASS_TEXT); e.setText(nick(d));
                new AlertDialog.Builder(this).setTitle("Ім'я пристрою").setView(e)
                    .setPositiveButton("Зберегти", (a, b) -> { setLabel(d, e.getText().toString().trim(), trusted(d)); render(); })
                    .setNegativeButton("Скасувати", null).show();
            } else { selectedKey = d.key; render(); }
        }).show();
    }


    // ================= Інтерфейс «Дизайн»: HTML у WebView =================
    private android.webkit.WebView web;
    @android.annotation.TargetApi(21) private void setupWeb() {
        getWindow().setStatusBarColor(Color.BLACK); getWindow().setNavigationBarColor(Color.BLACK);   // сюди потрапляємо лише на Android 5.0+
        web = new android.webkit.WebView(this);
        web.setBackgroundColor(Color.BLACK);
        android.webkit.WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true); ws.setAllowFileAccess(true); ws.setDomStorageEnabled(true);
        ws.setTextZoom(Math.min(ws.getTextZoom(), 110));
        web.addJavascriptInterface(new Bridge(), "Native");
        web.setWebViewClient(new android.webkit.WebViewClient());
        web.loadUrl("file:///android_asset/ui.html");
        setContentView(web);
        String crash = prefs.getString("lastCrash", "");
        if (!crash.isEmpty()) {
            prefs.edit().remove("lastCrash").apply();
            TextView ct = new TextView(this); ct.setText(crash); ct.setTextSize(11); ct.setTextIsSelectable(true); ct.setPadding(px(16), px(8), px(16), px(8));
            ScrollView cs = new ScrollView(this); cs.addView(ct);
            new AlertDialog.Builder(this).setTitle("Минулого разу програма впала").setMessage("Зробіть скріншот і надішліть розробнику:").setView(cs).setPositiveButton("OK", null).show();
        }
    }
    @Override public void onBackPressed() {
        if (web != null && android.os.Build.VERSION.SDK_INT >= 21) { web.evaluateJavascript("(function(){var s=document.getElementById('sheet');if(s&&s.classList.contains('on')){closeSheet();return 1}return 0})()",
            v -> { if (!"1".equals(v)) MainActivity.super.onBackPressed(); }); return; }
        super.onBackPressed();
    }
    @android.annotation.TargetApi(21) private void js(String code) { if (web != null) ui.post(() -> web.evaluateJavascript(code, null)); }
    @android.annotation.TargetApi(21) private void pushWeb() {
        if (web == null) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            Status s; List<Dev> ds; String ss;
            synchronized (lock) { s = status; ds = new ArrayList<>(devs); ss = syncStatus; }
            o.put("dishOk", s.ok); o.put("state", s.ok ? s.state : "Тарілка не відповідає");
            o.put("uptime", s.uptime); o.put("down", s.down); o.put("up", s.up);
            o.put("ping", Float.isNaN(s.ping) ? 0 : s.ping); o.put("drop", s.drop); o.put("snrOk", s.snrOk == 1);
            o.put("obstr", s.obstr); o.put("obstructedNow", s.obstructedNow);
            o.put("gpsInhibit", s.gpsInhibit); o.put("gpsValid", s.gpsValid); o.put("gpsSats", s.gpsSats); o.put("stowed", s.stowed); o.put("autoGps", autoOn());
            o.put("sw", s.sw); o.put("swState", s.swState); o.put("swReady", s.swReady); o.put("rebootHour", s.rebootHour); o.put("deferral", s.deferral);
            o.put("ver", BuildConfig.VERSION_NAME.replace(" дизайн", "")); o.put("newVer", newVer); o.put("updNotes", newNotes); o.put("checkUpd", false); o.put("cfgLocked", prefs.getBoolean("cfgLocked", false)); o.put("updStatus", updStatus);
            o.put("alerts", s.alerts); o.put("syncStatus", ss);
            org.json.JSONArray arr = new org.json.JSONArray(); double todayAll = 0; Set<String> seen = new HashSet<>();
            for (Dev d : ds) {
                if (!seen.add(d.key)) continue;
                double[] tr; synchronized (lock) { tr = traf(d.key).clone(); }
                todayAll += tr[1] + tr[2];
                org.json.JSONObject j = new org.json.JSONObject();
                j.put("key", d.key); j.put("name", shown(d)); j.put("nick", nick(d)); j.put("ip", d.ip);
                j.put("conn", d.iface + (d.signal != 0 ? ", " + d.signal + " дБм" : "")); j.put("mac", d.mac);
                j.put("trusted", trusted(d)); j.put("down", d.down); j.put("up", d.up);
                j.put("today", tr[1] + tr[2]); j.put("month", tr[4] + tr[5]);
                j.put("blocked", d.blocked); j.put("canBlock", d.clientId != 0);
                arr.put(j);
            }
            o.put("devices", arr); o.put("todayBytes", todayAll);
            if (s.ok) synchronized (lock) { } // нічого
            String routerLine; synchronized (lock) { routerLine = routerStatus; }
            if (!routerLine.startsWith("✔")) o.put("syncStatus", routerLine + (ss.isEmpty() ? "" : "\n" + ss));
            web.evaluateJavascript("SM.update(" + o + ")", null);
            if (eventsDirty) { eventsDirty = false; web.evaluateJavascript("SM.events&&SM.events(" + eventsJson() + ")", null); }
        } catch (Exception ignored) { }
    }
    private Dev findDev(String key) { synchronized (lock) { for (Dev d : devs) if (d.key.equals(key)) return d; } return null; }
    private final class Bridge {
        @android.webkit.JavascriptInterface public void setLabel(String key, String nick, String tr) {
            Dev d = findDev(key); if (d != null) MainActivity.this.setLabel(d, nick, "true".equals(tr)); ui.post(MainActivity.this::pushWeb); }
        @android.webkit.JavascriptInterface public void trustAll() {
            List<Dev> all; synchronized (lock) { all = new ArrayList<>(devs); } for (Dev d : all) MainActivity.this.setLabel(d, nick(d), true); ui.post(MainActivity.this::pushWeb); }
        @android.webkit.JavascriptInterface public String getPairCode() { return prefs.getString("pairCode", ""); }
        @android.webkit.JavascriptInterface public void setPairCode(String c) { prefs.edit().putString("pairCode", c).remove("pcIp").apply(); syncSoon = true; }
        @android.webkit.JavascriptInterface public void setClassic(String v) {
            if (!"true".equals(v)) return;
            prefs.edit().putBoolean("forceClassic", true).putBoolean("dark", false).commit();
            ui.postDelayed(MainActivity.this::recreate, 250); }
        @android.webkit.JavascriptInterface public void setAutoGps(String on) { MainActivity.this.setAutoGps("true".equals(on)); }
        @android.webkit.JavascriptInterface public void setGps(String want) {
            final boolean w = "true".equals(want);
            if (!w && autoOn()) MainActivity.this.setAutoGps(false);   // інакше авто-режим одразу вимкне GPS знову
            new Thread(() -> {
                String res;
                try {
                    Proto r = Proto.parse(Net.grpcWeb(Net.DISH, 9201, Proto.inhibitGps(w))).msg(2013);
                    res = r != null && (r.u(1) != 0) == w ? (w ? "Готово: GPS ігнорується" : "Готово: GPS увімкнено") : "Тарілка не підтвердила зміну";
                } catch (Exception e) { res = "Не вдалося: " + e.getMessage(); }
                final String m = res; ui.post(() -> Toast.makeText(MainActivity.this, m, Toast.LENGTH_LONG).show());
            }).start();
        }
        @android.webkit.JavascriptInterface public void stow(String what) {
            final boolean un = "unstow".equals(what);
            new Thread(() -> {
                String res;
                try {
                    Proto r = Proto.parse(Net.grpcWeb(Net.DISH, 9201, Proto.stow(un)));
                    res = r.has(2002) ? (un ? "Тарілка розкладається. Це займе до хвилини." : "Тарілка складається. Інтернет пропаде, доки ви її не розкладете.") : "Тарілка не прийняла команду. Можливо, ваша модель не вміє складатися сама.";
                } catch (Exception e) { res = un ? "Не вдалося: " + e.getMessage() : "Команду надіслано. Тарілка складається."; }
                final String m = res; ui.post(() -> Toast.makeText(MainActivity.this, m, Toast.LENGTH_LONG).show());
            }).start();
        }
        @android.webkit.JavascriptInterface public void setUpdateHour(String h, String label) { int x = ((Integer.parseInt(h) % 24) + 24) % 24; dishSet(Proto.setUpdateHour(x), "Час оновлень змінено на " + label, "Змінено час встановлення оновлень тарілки (" + label + ")"); }
        @android.webkit.JavascriptInterface public void setDeferral(String on) { boolean v = "true".equals(on); dishSet(Proto.setDeferral(v), v ? "Оновлення відкладатимуться на 3 дні" : "Відкладання вимкнено", v ? "Оновлення тарілки відкладаються на 3 дні" : "Оновлення тарілки — без відкладання"); }
        @android.webkit.JavascriptInterface public void checkUpdate() { new Thread(() -> { checkAppUpdate(false); ui.post(MainActivity.this::pushWeb); }).start(); }
        @android.webkit.JavascriptInterface public void installUpdate() { ui.post(MainActivity.this::openAppUpdate); }
        @android.webkit.JavascriptInterface public void setCheckUpd(String on) { prefs.edit().putBoolean("checkUpd", "true".equals(on)).apply(); ui.post(MainActivity.this::pushWeb); }
        @android.webkit.JavascriptInterface public void speedStart() { if (spRun) return; spRun = true; spStop = false; new Thread(MainActivity.this::speedTest, "speedtest").start(); }
        @android.webkit.JavascriptInterface public void speedStop() { spStop = true; }
        @android.webkit.JavascriptInterface public void checkDishUpdate() { new Thread(() -> {
            String r = "{\"ok\":false}";
            try { Proto st = Proto.parse(Net.grpcWeb(Net.DISH, 9201, Proto.request(Proto.REQ_GET_STATUS))).msg(2004);
                if (st != null) { Proto di = st.msg(1); org.json.JSONObject o = new org.json.JSONObject(); o.put("ok", true); o.put("sw", di != null ? di.s(3) : ""); o.put("swState", st.u(1021)); o.put("swReady", st.u(1030) != 0); r = o.toString(); }
            } catch (Exception ignored) { }
            final String j = r; ui.post(() -> js("SM.swcheck&&SM.swcheck(" + j + ")")); }).start(); }
        @android.webkit.JavascriptInterface public void requestDiag() { final String d; synchronized (lock) { d = status != null ? status.diag : "{}"; } ui.post(() -> js("SM.diag&&SM.diag(" + d + ")")); }
        @android.webkit.JavascriptInterface public void netCheck() { new Thread(() -> { final String r = MainActivity.this.netCheck(); ui.post(() -> js("SM.net&&SM.net(" + r + ")")); }).start(); }
        @android.webkit.JavascriptInterface public void shareReport() { ui.post(MainActivity.this::shareReport); }
        @android.webkit.JavascriptInterface public void reboot(String what) { dishCmd("router".equals(what) ? "reboot-router" : "reboot-dish", false); }
        @android.webkit.JavascriptInterface public void inhibitRf(String on) { dishCmd("rf", "true".equals(on)); }
        @android.webkit.JavascriptInterface public void requestIps() { final String d = Net.DISH, r = Net.ROUTER; ui.post(() -> js("SM.ips&&SM.ips(" + org.json.JSONObject.quote(d) + "," + org.json.JSONObject.quote(r) + ")")); }
        @android.webkit.JavascriptInterface public void setIps(String d, String r) {
            d = d == null ? "" : d.trim(); r = r == null ? "" : r.trim();
            java.util.regex.Pattern ip = java.util.regex.Pattern.compile("^((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)$");
            final boolean ok = (d.isEmpty() || ip.matcher(d).matches()) && (r.isEmpty() || ip.matcher(r).matches());
            if (ok) { prefs.edit().putString("dishIp", d).putString("routerIp", r).apply(); Net.DISH = d.isEmpty() ? "192.168.100.1" : d; Net.ROUTER = r; setLocal("dishIp"); setLocal("routerIp"); }
            ui.post(() -> Toast.makeText(MainActivity.this, ok ? "Адреси збережено" : "Неправильна адреса. Приклад: 192.168.1.1", Toast.LENGTH_LONG).show());
        }
        @android.webkit.JavascriptInterface public void requestEvents() { eventsDirty = true; ui.post(MainActivity.this::pushWeb); }
        @android.webkit.JavascriptInterface public void requestSky() {
            new Thread(() -> {
                try {
                    Proto om = Proto.parse(Net.grpcWeb(Net.DISH, 9201, Proto.request(Proto.REQ_OBSTRUCTION_MAP))).msg(2008);
                    if (om == null) return;
                    org.json.JSONObject o = new org.json.JSONObject();
                    o.put("rows", om.u(1)); o.put("cols", om.u(2)); o.put("frame", om.u(6));
                    float me = om.fl(4); o.put("minEl", Float.isNaN(me) ? 25 : me);
                    StringBuilder sb = new StringBuilder("[");
                    for (Proto.F f : om.all(3)) {
                        if (f.wt == 2) { java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(f.b).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                            while (bb.remaining() >= 4) { if (sb.length() > 1) sb.append(','); float v = bb.getFloat(); sb.append(Float.isNaN(v) ? "-1" : String.format(Locale.US, "%.2f", v)); } }
                        else if (f.wt == 5) { if (sb.length() > 1) sb.append(','); sb.append(String.format(Locale.US, "%.2f", Float.intBitsToFloat((int) f.v))); }
                    }
                    sb.append(']');
                    String json = o.toString(); json = json.substring(0, json.length() - 1) + ",\"snr\":" + sb + "}";
                    js("SM.sky(" + json + ")");
                } catch (Exception ignored) { }
            }).start();
        }
    }

    // ---------- рядок пристрою ----------
    private static final class Row { LinearLayout root; TextView name, speed, info, traffic; GraphView mini; int state = -1; }
    private final Map<String, Row> rows = new HashMap<>();
    private List<String> rowOrder = new ArrayList<>();
    private static void setIfChanged(TextView v, String t) { if (!t.contentEquals(v.getText())) v.setText(t); }
    private Row newRow() {
        Row r = new Row();
        r.root = new LinearLayout(this); r.root.setOrientation(LinearLayout.VERTICAL);
        r.root.setPadding(px(12), px(8), px(12), px(8));
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT); rl.topMargin = px(8);
        r.root.setLayoutParams(rl);
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
        r.name = tv(16, cText, true); r.name.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.speed = tv(14, cText, false);
        top.addView(r.name); top.addView(r.speed); r.root.addView(top);
        r.info = tv(13, cGrey, false); r.root.addView(r.info);
        r.traffic = tv(13, cGrey, false); r.root.addView(r.traffic);
        r.mini = new GraphView(this, true);
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(34)); ml.topMargin = px(4);
        r.mini.setLayoutParams(ml); r.root.addView(r.mini);
        return r;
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
        if (bAuto != null) bAuto.setText(autoOn() ? "Авто-GPS: увімкнено" : "Авто-GPS: вимкнено");
        bGps.setText(!s.ok ? "GPS: ..." : s.gpsInhibit ? "Увімкнути GPS" : "Ігнорувати GPS");
        tAlerts.setText(s.alerts.isEmpty() ? "" : "Попередження: " + s.alerts);
        tAlerts.setVisibility(s.alerts.isEmpty() ? View.GONE : View.VISIBLE);

        graph.left = selectedKey != null ? "10 хв тому" : "10 хв тому";
        if (selectedKey != null) graph.set(selHist, 300, selTitle); else graph.set(hist, 600, "Уся мережа Starlink");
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
        List<String> newcomers = new ArrayList<>();
        // Рядки не перестворюються щоразу (від цього все «стрибало») — оновлюємо наявні
        Set<String> present = new HashSet<>();
        List<String> order = new ArrayList<>();
        for (Dev d : ds) {
            if (present.contains(d.key)) continue;
            boolean t = trusted(d);
            if (!t) { unknown++; if (!alerted.contains(d.key)) { alerted.add(d.key); newcomers.add(shown(d)); } }
            Row r = rows.get(d.key);
            if (r == null) { r = newRow(); rows.put(d.key, r); }
            final Dev dd = d;
            r.root.setOnClickListener(v -> { selectedKey = dd.key; render(); });
            r.root.setOnLongClickListener(v -> { deviceMenu(dd); return true; });
            boolean sel = d.key.equals(selectedKey);
            int state = (t ? 1 : 0) | (sel ? 2 : 0);
            if (r.state != state) {
                GradientDrawable g = card(t ? cCard : cBad); if (sel) g.setStroke(px(2), Color.rgb(61,139,253));
                r.root.setBackground(g); r.state = state;
            }
            setIfChanged(r.name, (t ? "✔ " : "⚠ ") + shown(d)); r.name.setTextColor(t ? dark : cBadText);
            setIfChanged(r.speed, "▼" + (d.down < 0 ? "—" : String.format(Locale.US, "%.2f", d.down)) + "  ▲" + (d.up < 0 ? "—" : String.format(Locale.US, "%.2f", d.up)));
            setIfChanged(r.info, (d.blocked ? "⛔ заблоковано  •  " : "") + d.ip + "  •  " + d.iface + (d.signal != 0 ? ", " + d.signal + " дБм" : "") + "  •  " + d.mac);
            double[] tr; synchronized (lock) { tr = traf(d.key).clone(); }
            totalToday += tr[1] + tr[2];
            setIfChanged(r.traffic, "Сьогодні: " + gb(tr[1] + tr[2]) + "  •  За місяць: " + gb(tr[4] + tr[5]) + "  (▼" + gb(tr[4]) + " ▲" + gb(tr[5]) + ")");
            List<float[]> h; synchronized (lock) { List<float[]> x = devHist.get(d.key); h = x == null ? new ArrayList<>() : new ArrayList<>(x); }
            r.mini.set(h, 300, "");
            present.add(d.key); order.add(d.key);
        }
        rows.keySet().retainAll(present);
        if (!order.equals(rowOrder)) {
            list.removeAllViews();
            for (String k : order) list.addView(rows.get(k).root);
            rowOrder = order;
        }
        tUnknown.setText(ds.isEmpty() ? "Пристрої" : unknown > 0 ? "⚠ Невідомих пристроїв: " + unknown + " з " + ds.size() : "✔ Усі " + ds.size() + " пристроїв — ваші");
        tUnknown.setTextColor(unknown > 0 ? red : dark);
        String ss; synchronized (lock) { ss = syncStatus; }
        tRouter.setText(rs + "\nСьогодні вся мережа: " + gb(totalToday) + (ss.isEmpty() ? "" : "\n" + ss) + "\nНатисніть пристрій — його графік, утримуйте — дії.");
        tRouter.setTextColor(rs.startsWith("✔") ? green : grey);
        if (!newcomers.isEmpty() && prefs.getBoolean("seenBefore", false))
            Toast.makeText(this, "Новий невідомий пристрій: " + newcomers.get(0), Toast.LENGTH_LONG).show();
        if (!ds.isEmpty()) prefs.edit().putBoolean("seenBefore", true).apply();
    }
}

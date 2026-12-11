package com.yompix.shield;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.bluetooth.BluetoothAdapter;
import android.content.ActivityNotFoundException;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.Uri;
import android.net.VpnService;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.NetworkInterface;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;

public class MainActivity extends Activity {
    static final int BG = 0xFF000000, SURF = 0xFF121418, RAISE = 0xFF1B1E23, LINE = 0xFF262A31, TEXT = 0xFFF2F4F5, MUTED = 0xFF8A9099,
        ACC = 0xFF5B9BFF, GREEN = 0xFF4FD1A5, YEL = 0xFFF2C14E, RED = 0xFFFF5C5C;
    private float dp; private LinearLayout list; private ShieldView shield; private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs; private String ipInfo = null; private boolean ipBusy = false;

    static boolean safeDns(Context c) { return c.getSharedPreferences("z", MODE_PRIVATE).getBoolean("safe", true); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density; prefs = getSharedPreferences("z", MODE_PRIVATE);
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(BG); sv.setFillViewport(true);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(px(16), px(18), px(16), px(28));
        sv.addView(root);
        shield = new ShieldView(this); root.addView(shield, new LinearLayout.LayoutParams(-1, px(250)));
        list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); root.addView(list);
        setContentView(sv);
        if (Build.VERSION.SDK_INT >= 23 && !Api23.hasLoc(this)) Api23.askLoc(this);
    }
    @Override protected void onResume() { super.onResume(); render(); checkIp(); tick(); }
    @Override protected void onPause() { super.onPause(); ui.removeCallbacksAndMessages(null); }
    private void tick() { ui.postDelayed(() -> { render(); tick(); }, 3000); }
    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] r) { render(); }
    @Override protected void onActivityResult(int rc, int res, Intent d) { if (rc == 7 && res == RESULT_OK) startDns(); }

    private int px(float v) { return Math.round(v * dp); }
    private TextView tv(String t, float sp, int c, boolean bold) {
        TextView v = new TextView(this); v.setText(t); v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); v.setTextColor(c);
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); v.setLineSpacing(0, 1.15f); return v;
    }
    private GradientDrawable round(int c, float r) { GradientDrawable g = new GradientDrawable(); g.setColor(c); g.setCornerRadius(px(r)); return g; }
    private TextView btn(String t, boolean primary, View.OnClickListener l) {
        TextView b = tv(t, 14, primary ? 0xFF000000 : TEXT, true); b.setGravity(Gravity.CENTER); b.setPadding(px(16), px(11), px(16), px(11));
        GradientDrawable g = round(primary ? TEXT : 0x00000000, 22); if (!primary) g.setStroke(px(1), LINE); b.setBackgroundDrawable(g); b.setOnClickListener(l); return b;
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private void open(Intent i) { try { startActivity(i); } catch (ActivityNotFoundException e) { toast("На цьому телефоні немає такого екрана налаштувань"); } }
    private void store(String pkg) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg))); }
        catch (ActivityNotFoundException e) { open(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + pkg))); }
    }

    // ================= перевірки =================
    static final class Check { String title, text; int level; Check(String t, String x, int l) { title = t; text = x; level = l; } }   // 0 добре, 1 увага, 2 погано
    private boolean vpnOn() {
        if (Build.VERSION.SDK_INT >= 23) { Boolean v = Api23.vpn(this); if (v != null) return v; }
        try { for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) { String s = n.getName(); if (n.isUp() && (s.startsWith("tun") || s.startsWith("ppp") || s.startsWith("wg"))) return true; } } catch (Exception ignored) { }
        return false;
    }
    private boolean realVpn() { return vpnOn() && !DnsVpn.running; }
    private String privateDns() { if (Build.VERSION.SDK_INT < 28) return null; return Api17.privDns(this); }
    private boolean dnsSafe() { return DnsVpn.running || privateDns() != null || realVpn(); }

    static final class WifiState { boolean on, connected; String ssid = "", security = "невідомо"; int open = -1; }
    @SuppressWarnings("deprecation")
    private WifiState wifi() {
        WifiState w = new WifiState();
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            w.on = wm.isWifiEnabled();
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm.getNetworkInfo(ConnectivityManager.TYPE_WIFI); w.connected = ni != null && ni.isConnected();
            if (!w.connected) return w;
            WifiInfo info = wm.getConnectionInfo(); String s = info.getSSID(); if (s != null && !s.contains("unknown ssid")) w.ssid = s.replace("\"", "");
            String bssid = info.getBSSID(); List<ScanResult> sr = null; try { sr = wm.getScanResults(); } catch (SecurityException ignored) { }
            if (sr != null) for (ScanResult r : sr) if (r.BSSID != null && r.BSSID.equalsIgnoreCase(bssid)) {
                String cap = r.capabilities == null ? "" : r.capabilities;
                if (cap.contains("SAE")) { w.security = "WPA3"; w.open = 0; } else if (cap.contains("WPA2") || cap.contains("RSN")) { w.security = "WPA2"; w.open = 0; }
                else if (cap.contains("WPA")) { w.security = "WPA (застарілий)"; w.open = 0; } else if (cap.contains("WEP")) { w.security = "WEP (зламується за хвилини)"; w.open = 2; }
                else if (cap.contains("OWE")) { w.security = "Enhanced Open (шифрований)"; w.open = 0; } else { w.security = "без пароля"; w.open = 1; }
                break;
            }
        } catch (Exception ignored) { }
        return w;
    }
    private List<Check> phoneChecks() {
        List<Check> l = new ArrayList<>();
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        boolean lock = km != null && km.isKeyguardSecure();
        l.add(new Check("Блокування екрана", lock ? "Є PIN, пароль або візерунок" : "Немає — будь-хто, хто візьме телефон, побачить усе", lock ? 0 : 2));
        int adb = 0; try { adb = Build.VERSION.SDK_INT >= 17 ? Api17.adb(this) : Settings.Secure.getInt(getContentResolver(), "adb_enabled", 0); } catch (Exception ignored) { }
        l.add(new Check("Налагодження USB", adb == 1 ? "Увімкнено — через кабель можна дістатися до даних. Вимкніть, якщо не користуєтесь" : "Вимкнено", adb == 1 ? 1 : 0));
        if (Build.VERSION.SDK_INT < 26) { int us = 0; try { us = Settings.Secure.getInt(getContentResolver(), "install_non_market_apps", 0); } catch (Exception ignored) { }
            l.add(new Check("Невідомі джерела", us == 1 ? "Дозволено ставити програми не з Play Маркету. Вимикайте після встановлення" : "Вимкнено", us == 1 ? 1 : 0)); }
        boolean bt = false; try { BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter(); bt = a != null && a.isEnabled(); } catch (Exception ignored) { }
        l.add(new Check("Bluetooth", bt ? "Увімкнено. У людних місцях краще вимикати, коли не потрібен" : "Вимкнено", bt ? 1 : 0));
        if (Build.VERSION.SDK_INT >= 23) { String patch = Api23.patch(); int lvl = 0; String t = "Оновлення безпеки: " + patch;
            try { long age = (System.currentTimeMillis() - new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(patch).getTime()) / 86400000L;
                if (age > 365) { lvl = 1; t += " — старіше року, перевірте оновлення системи"; } } catch (Exception ignored) { }
            l.add(new Check("Оновлення Android", t, lvl)); }
        else l.add(new Check("Оновлення Android", "Android " + Build.VERSION.RELEASE + " більше не отримує оновлень безпеки. Тим важливіше VPN і шифрування DNS", 1));
        return l;
    }

    // ================= екран =================
    private void render() {
        list.removeAllViews();
        WifiState w = wifi(); boolean vpn = realVpn(), dns = dnsSafe(); String pd = privateDns();
        List<Check> ph = phoneChecks();
        // загальна оцінка
        int score = 0, max = 0;
        max += 4; if (vpn) score += 4;
        max += 2; if (dns) score += 2;
        if (w.connected) { max += 2; if (w.open == 0 || vpn) score += 2; }
        for (Check c : ph) { max += 1; if (c.level == 0) score += 1; }
        int pct = Math.round(100f * score / max);
        String head, sub; int col;
        if (vpn) { head = "Під захистом"; sub = "Увімкнено VPN — ні Starlink, ні кафе не бачать, що ви робите в інтернеті"; col = GREEN; }
        else if (w.open >= 1) { head = "Небезпечна мережа"; sub = "Wi-Fi без надійного пароля. Увімкніть VPN, перш ніж кудись входити"; col = RED; }
        else if (dns) { head = "Частковий захист"; sub = "Сайти, які ви відкриваєте, зашифровані від сторонніх. Для повного захисту увімкніть VPN"; col = YEL; }
        else { head = "Вас видно"; sub = "Провайдер (Starlink) і власник Wi-Fi бачать, які сайти ви відкриваєте"; col = RED; }
        shield.set(pct, col, head, sub);

        // 1. VPN
        LinearLayout c1 = card("Повний захист — VPN", vpn ? 0 : 2);
        c1.addView(body(vpn ? "VPN працює. Весь інтернет іде зашифрованим тунелем: Starlink і власник Wi-Fi бачать лише, що ви підключені до VPN — ні сайтів, ні того, що ви качаєте."
            : "Лише VPN ховає все: які сайти, що скачуєте, що надсилаєте. Без нього Starlink і власник Wi-Fi бачать, куди ви ходите. Обидва варіанти безкоштовні й не продають ваші дані:"));
        if (!vpn) {
            c1.addView(option("Proton VPN", "Швейцарія, без журналів, безкоштовно без обмежень трафіку. Найкращий для приватності.", "Встановити", v -> store("ch.protonvpn.android")));
            c1.addView(option("Cloudflare 1.1.1.1 + WARP", "Дуже швидкий, одна кнопка. Ховає від Starlink і кафе, але не змінює країну.", "Встановити", v -> store("com.cloudflare.onedotonedotonedotone")));
            if (Build.VERSION.SDK_INT < 23) c1.addView(note("На старих Android ці програми можуть не встановитися. Тоді увімкніть хоча б шифрування DNS нижче."));
        }
        list.addView(c1);

        // 2. DNS
        LinearLayout c2 = card("Шифрування адрес сайтів (DNS)", dns ? 0 : 1);
        if (vpn) c2.addView(body("Не потрібне — VPN уже ховає й це."));
        else if (pd != null) c2.addView(body("Увімкнено системний захищений DNS: " + pd + ". Starlink і кафе не бачать, які сайти ви відкриваєте."));
        else {
            c2.addView(body(DnsVpn.running ? "Працює. Запити «яка адреса в сайту» йдуть зашифровано до Cloudflare — Starlink і кафе їх не бачать. Зашифровано запитів: " + DnsVpn.queries + (DnsVpn.failed > 0 ? " · без відповіді: " + DnsVpn.failed : "") + "."
                : "Коли ви відкриваєте сайт, телефон питає його адресу відкритим текстом — це бачить кожен у мережі. Увімкніть, і ці запити шифруватимуться. Інтернет не гальмує."));
            LinearLayout row = new LinearLayout(this); row.setPadding(0, px(12), 0, 0);
            row.addView(btn(DnsVpn.running ? "Вимкнути" : "Увімкнути", !DnsVpn.running, v -> { if (DnsVpn.running) stopDns(); else askDns(); }));
            TextView safe = btn((safeDns(this) ? "✓ " : "") + "Блокувати шкідливі сайти", false, v -> { prefs.edit().putBoolean("safe", !safeDns(this)).apply(); render(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.leftMargin = px(8); row.addView(safe, lp);
            c2.addView(row);
            if (Build.VERSION.SDK_INT >= 28) c2.addView(link("Або увімкніть системний захищений DNS (працює разом із VPN) →", v -> privateDnsHelp()));
            c2.addView(note("Android дозволяє лише один VPN одночасно. Якщо ввімкнете Proton чи WARP — це шифрування вимкнеться само, і так має бути."));
        }
        list.addView(c2);

        // 3. Wi-Fi
        int wl = !w.connected ? 0 : w.open == 2 ? 2 : w.open == 1 ? (vpn ? 1 : 2) : 0;
        LinearLayout c3 = card("Wi-Fi", wl);
        if (!w.connected) c3.addView(body(w.on ? "Ви не підключені до Wi-Fi." : "Wi-Fi вимкнено. Мобільний інтернет безпечніший за чужий Wi-Fi."));
        else {
            c3.addView(kv("Мережа", w.ssid.isEmpty() ? "назву приховано — дайте програмі доступ до місцеположення" : w.ssid));
            c3.addView(kv("Захист мережі", w.security));
            if (w.open == 1) c3.addView(body("Мережа без пароля: усе, що йде без шифрування, можуть бачити сусіди. Не вводьте паролі й банківські дані без VPN."));
            if (w.open == 2) c3.addView(body("WEP зламується за кілька хвилин — вважайте, що мережа відкрита."));
        }
        c3.addView(kv("MAC-адреса", Build.VERSION.SDK_INT >= 29 ? "випадкова для кожної мережі (Android сам міняє)" : "постійна — Android " + Build.VERSION.RELEASE + " не вміє міняти її без root"));
        if (Build.VERSION.SDK_INT >= 29) c3.addView(note("Перевірте: Налаштування → Wi-Fi → ваша мережа → Конфіденційність → «Випадкова MAC-адреса». Щоб отримати нову MAC і IP — «Забути мережу» і підключитися знову."));
        LinearLayout r3 = new LinearLayout(this); r3.setPadding(0, px(12), 0, 0);
        r3.addView(btn("Налаштування Wi-Fi", false, v -> open(new Intent(Settings.ACTION_WIFI_SETTINGS))));
        if (Build.VERSION.SDK_INT < 29 && w.on) { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.leftMargin = px(8); r3.addView(btn("Нова IP-адреса", false, v -> renewIp()), lp); }
        c3.addView(r3);
        list.addView(c3);

        // 4. Що бачить інтернет
        LinearLayout c4 = card("Що бачать сайти й провайдер", ipInfo == null ? -1 : 0);
        c4.addView(body(ipInfo == null ? (ipBusy ? "Перевіряю…" : "Натисніть «Перевірити».") : ipInfo));
        LinearLayout r4 = new LinearLayout(this); r4.setPadding(0, px(12), 0, 0); r4.addView(btn("Перевірити", false, v -> { ipInfo = null; checkIp(); render(); })); c4.addView(r4);
        list.addView(c4);

        // 5. Телефон
        int worst = 0; for (Check c : ph) worst = Math.max(worst, c.level);
        LinearLayout c5 = card("Телефон", worst);
        for (Check c : ph) c5.addView(checkRow(c));
        LinearLayout r5 = new LinearLayout(this); r5.setPadding(0, px(12), 0, 0); r5.addView(btn("Налаштування безпеки", false, v -> open(new Intent(Settings.ACTION_SECURITY_SETTINGS)))); c5.addView(r5);
        list.addView(c5);

        // 6. Поради
        LinearLayout c6 = card("Коротко, як не дати себе обікрасти", -1);
        c6.addView(body("• У кафе — спершу VPN, потім усе інше.\n• Не підключайтеся до мереж із назвою, схожою на справжню («Free_WiFi_Kafe»), — це може бути пастка.\n• Вимкніть автопідключення до відкритих мереж.\n• Замочок у браузері — обов'язково на сайтах, де вводите пароль.\n• Двофакторний вхід для пошти, банку й Telegram."));
        list.addView(c6);
        TextView foot = tv("Захист 1.0 · Yompix", 12, 0xFF555B63, false); foot.setGravity(Gravity.CENTER); foot.setPadding(0, px(18), 0, 0); list.addView(foot);
    }
    private LinearLayout card(String title, int level) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(px(18), px(16), px(18), px(18)); c.setBackgroundDrawable(round(SURF, 18));
        LinearLayout h = new LinearLayout(this); h.setGravity(Gravity.CENTER_VERTICAL);
        if (level >= 0) { View dot = new View(this); dot.setBackgroundDrawable(round(level == 0 ? GREEN : level == 1 ? YEL : RED, 5)); LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(px(10), px(10)); dl.rightMargin = px(10); h.addView(dot, dl); }
        h.addView(tv(title, 17, TEXT, true)); c.addView(h);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = px(12); c.setLayoutParams(lp);
        return c;
    }
    private TextView body(String t) { TextView v = tv(t, 14.5f, 0xFFC9CDD3, false); v.setPadding(0, px(8), 0, 0); return v; }
    private TextView note(String t) { TextView v = tv(t, 12.5f, MUTED, false); v.setPadding(0, px(10), 0, 0); return v; }
    private TextView link(String t, View.OnClickListener l) { TextView v = tv(t, 14, ACC, false); v.setPadding(0, px(12), 0, px(2)); v.setOnClickListener(l); return v; }
    private View kv(String k, String v) {
        LinearLayout r = new LinearLayout(this); r.setPadding(0, px(8), 0, 0);
        TextView a = tv(k, 14, MUTED, false); r.addView(a, new LinearLayout.LayoutParams(px(118), -2));
        r.addView(tv(v, 14, TEXT, false), new LinearLayout.LayoutParams(0, -2, 1)); return r;
    }
    private View checkRow(Check c) {
        LinearLayout r = new LinearLayout(this); r.setPadding(0, px(10), 0, 0);
        TextView m = tv(c.level == 0 ? "✓" : "!", 15, c.level == 0 ? GREEN : c.level == 1 ? YEL : RED, true); r.addView(m, new LinearLayout.LayoutParams(px(22), -2));
        LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL); t.addView(tv(c.title, 14.5f, TEXT, true)); t.addView(tv(c.text, 13, MUTED, false));
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1)); return r;
    }
    private View option(String name, String desc, String action, View.OnClickListener l) {
        LinearLayout o = new LinearLayout(this); o.setGravity(Gravity.CENTER_VERTICAL); o.setPadding(px(14), px(12), px(10), px(12)); o.setBackgroundDrawable(round(RAISE, 14));
        LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL); t.addView(tv(name, 15, TEXT, true)); t.addView(tv(desc, 12.5f, MUTED, false));
        o.addView(t, new LinearLayout.LayoutParams(0, -2, 1)); LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2); bl.leftMargin = px(10); o.addView(btn(action, true, l), bl);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = px(10); o.setLayoutParams(lp); return o;
    }

    // ================= дії =================
    private void askDns() { Intent i = VpnService.prepare(this); if (i != null) { try { startActivityForResult(i, 7); } catch (ActivityNotFoundException e) { toast("Цей телефон не підтримує VPN-служби"); } } else startDns(); }
    private void startDns() { startService(new Intent(this, DnsVpn.class)); toast("Шифрування DNS увімкнено. У рядку стану з'явиться значок ключа — це воно."); ui.postDelayed(this::render, 800); }
    private void stopDns() { startService(new Intent(this, DnsVpn.class).setAction("stop")); ui.postDelayed(this::render, 500); }
    private void privateDnsHelp() {
        String host = safeDns(this) ? "security.cloudflare-dns.com" : "one.one.one.one";
        ClipboardManager cb = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE); cb.setText(host);
        new AlertDialog.Builder(this).setTitle("Системний захищений DNS")
            .setMessage("Адресу скопійовано: " + host + "\n\n1. Відкриється екран «Мережа та інтернет».\n2. Знайдіть «Приватний DNS» (буває в «Додатково»).\n3. Оберіть «Ім'я хоста постачальника» і вставте адресу.\n\nПісля цього шифрування працює завжди, навіть разом із VPN.")
            .setPositiveButton("Відкрити налаштування", (d, x) -> open(new Intent(Settings.ACTION_WIRELESS_SETTINGS))).setNegativeButton("Закрити", null).show();
    }
    @SuppressWarnings("deprecation")
    private void renewIp() {
        final WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        try { wm.setWifiEnabled(false); ui.postDelayed(() -> { try { wm.setWifiEnabled(true); } catch (Exception ignored) { } toast("Wi-Fi перепідключається — мережа видасть нову адресу"); }, 2500); }
        catch (Exception e) { open(new Intent(Settings.ACTION_WIFI_SETTINGS)); }
    }
    private void checkIp() {
        if (ipBusy) return; ipBusy = true;
        new Thread(() -> {
            String res;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL("https://ipinfo.io/json").openConnection();
                if (Build.VERSION.SDK_INT < 21 && c instanceof HttpsURLConnection) ((HttpsURLConnection) c).setSSLSocketFactory(DnsVpn.Tls12.get());
                c.setConnectTimeout(6000); c.setReadTimeout(6000); c.setRequestProperty("Accept", "application/json");
                InputStream is = c.getInputStream(); ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] b = new byte[4096]; int n; while ((n = is.read(b)) > 0) bo.write(b, 0, n); is.close();
                JSONObject j = new JSONObject(bo.toString("UTF-8"));
                String org = j.optString("org", "").replaceFirst("^AS\\d+\\s*", ""), ip = j.optString("ip", ""), country = j.optString("country", ""), city = j.optString("city", "");
                boolean starlink = org.toLowerCase(Locale.US).contains("spacex") || org.toLowerCase(Locale.US).contains("starlink");
                res = "Сайти бачать адресу " + ip + "\nПровайдер: " + (org.isEmpty() ? "невідомо" : org) + "\nМісце: " + (city.isEmpty() ? "" : city + ", ") + country + "\n\n"
                    + (realVpn() ? "Це адреса VPN — сайти не знають вашої справжньої адреси, а Starlink не бачить, що ви робите."
                    : starlink ? "Ви виходите в інтернет напряму через Starlink. Він бачить, які сайти ви відкриваєте (але не вміст сторінок із замочком). Щоб сховати — увімкніть VPN."
                    : "Ви виходите в інтернет напряму. Провайдер бачить, які сайти ви відкриваєте. Щоб сховати — увімкніть VPN.");
            } catch (Exception e) { res = "Не вдалося перевірити: немає інтернету або сайт перевірки недоступний."; }
            final String r = res; ui.post(() -> { ipInfo = r; ipBusy = false; render(); });
        }).start();
    }

    @TargetApi(17) static final class Api17 {
        static int adb(Context c) { return Settings.Global.getInt(c.getContentResolver(), "adb_enabled", 0); }
        static String privDns(Context c) { String m = Settings.Global.getString(c.getContentResolver(), "private_dns_mode"); if (!"hostname".equals(m)) return null; return Settings.Global.getString(c.getContentResolver(), "private_dns_specifier"); }
    }
    @TargetApi(23) static final class Api23 {
        static boolean hasLoc(Activity a) { return a.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") == PackageManager.PERMISSION_GRANTED; }
        static void askLoc(Activity a) { a.requestPermissions(new String[]{ "android.permission.ACCESS_FINE_LOCATION" }, 3); }
        static String patch() { return Build.VERSION.SECURITY_PATCH; }
        static Boolean vpn(Context c) {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(CONNECTIVITY_SERVICE); if (cm == null) return null;
            for (Network n : cm.getAllNetworks()) { NetworkCapabilities nc = cm.getNetworkCapabilities(n); if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true; }
            return false;
        }
    }

    // ================= великий щит з оцінкою =================
    static final class ShieldView extends View {
        private int pct = 0, col = ACC; private String head = "", sub = ""; private float shown = 0; private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); private long t0 = System.currentTimeMillis();
        ShieldView(Context c) { super(c); if (Build.VERSION.SDK_INT < 18) setLayerType(LAYER_TYPE_SOFTWARE, null); }
        void set(int pct, int col, String head, String sub) { this.pct = pct; this.col = col; this.head = head; this.sub = sub; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density, W = getWidth(), cx = W / 2, top = 10 * d, h = 130 * d, w = h * .82f;
            shown += (pct - shown) * .12f; if (Math.abs(pct - shown) > .3f) postInvalidateDelayed(16);
            float t = (System.currentTimeMillis() - t0) / 1000f, pulse = .5f + .5f * (float) Math.sin(t * 2);
            Path s = new Path(); float l = cx - w / 2, r = cx + w / 2;
            s.moveTo(cx, top); s.cubicTo(cx + w * .2f, top + h * .08f, r - w * .05f, top + h * .12f, r, top + h * .12f); s.lineTo(r, top + h * .48f);
            s.cubicTo(r, top + h * .78f, cx + w * .22f, top + h * .93f, cx, top + h); s.cubicTo(cx - w * .22f, top + h * .93f, l, top + h * .78f, l, top + h * .48f);
            s.lineTo(l, top + h * .12f); s.cubicTo(l + w * .05f, top + h * .12f, cx - w * .2f, top + h * .08f, cx, top); s.close();
            // сяйво
            p.setStyle(Paint.Style.FILL); p.setShader(null);
            for (int i = 4; i >= 1; i--) { p.setColor((col & 0x00FFFFFF) | ((int) (14 + 10 * pulse) << 24)); c.save(); c.scale(1 + i * .05f, 1 + i * .05f, cx, top + h / 2); c.drawPath(s, p); c.restore(); }
            // заповнення щита знизу вгору відповідно до оцінки
            p.setColor(0xFF1B1E23); c.drawPath(s, p);
            c.save(); c.clipPath(s); float fy = top + h - h * shown / 100f;
            p.setShader(new LinearGradient(0, top, 0, top + h, col | 0xFF000000, darker(col), Shader.TileMode.CLAMP)); c.drawRect(l, fy, r, top + h, p); p.setShader(null);
            p.setColor(0x33FFFFFF); float wave = 3 * d; Path wv = new Path(); wv.moveTo(l, fy);
            for (float x = l; x <= r; x += 4) wv.lineTo(x, fy + wave * (float) Math.sin(x / (14 * d) + t * 3)); wv.lineTo(r, fy - 2 * d); wv.lineTo(l, fy - 2 * d); wv.close(); c.drawPath(wv, p);
            c.restore();
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * d); p.setColor(col); c.drawPath(s, p);
            p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); p.setTextAlign(Paint.Align.CENTER); p.setTextSize(34 * d); p.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            c.drawText(Math.round(shown) + "%", cx, top + h * .58f, p);
            p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); p.setTextSize(22 * d); p.setColor(TEXT);
            c.drawText(head, cx, top + h + 34 * d, p);
            p.setTypeface(Typeface.DEFAULT); p.setTextSize(13.5f * d); p.setColor(MUTED);
            // перенос підзаголовка на 2 рядки
            String[] words = sub.split(" "); StringBuilder line = new StringBuilder(); float y = top + h + 58 * d, maxW = W - 40 * d; List<String> lines = new ArrayList<>();
            for (String wd : words) { String tryL = line.length() == 0 ? wd : line + " " + wd; if (p.measureText(tryL) > maxW && line.length() > 0) { lines.add(line.toString()); line = new StringBuilder(wd); } else { line = new StringBuilder(tryL); } }
            if (line.length() > 0) lines.add(line.toString());
            for (String ln : lines) { c.drawText(ln, cx, y, p); y += 18 * d; }
            postInvalidateDelayed(50);
        }
        static int darker(int c) { return 0xFF000000 | ((int) (((c >> 16) & 255) * .55f) << 16) | ((int) (((c >> 8) & 255) * .55f) << 8) | (int) ((c & 255) * .55f); }
    }
}

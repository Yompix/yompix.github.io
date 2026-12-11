package com.yompix.battery;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.bluetooth.BluetoothManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.location.LocationManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.nfc.NfcAdapter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {
    static final int BG = 0xFF000000, SURF = 0xFF121418, RAISE = 0xFF1B1E23, LINE = 0xFF262A31, TEXT = 0xFFF2F4F5, MUTED = 0xFF8A9099,
        ACC = 0xFF5B9BFF, GREEN = 0xFF4FD1A5, YEL = 0xFFF2C14E, RED = 0xFFFF5C5C;
    private float dp; private SharedPreferences prefs; private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout list; private Gauge gauge; private TextView liveInfo;
    private final ArrayList<Float> drain = new ArrayList<>();   // історія струму, мА
    private List<AppUse> apps = null; private boolean appsBusy = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density; prefs = getSharedPreferences("b", MODE_PRIVATE);
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(px(16), px(16), px(16), px(28)); sv.addView(root);
        gauge = new Gauge(this); root.addView(gauge, new LinearLayout.LayoutParams(-1, px(240)));
        liveInfo = tv("", 13.5f, MUTED, false); liveInfo.setGravity(Gravity.CENTER); root.addView(liveInfo);
        list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); root.addView(list);
        setContentView(sv);
    }
    private final BroadcastReceiver batt = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { updateLive(i); } };
    @Override protected void onResume() {
        super.onResume(); registerReceiver(batt, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        render(); if (hasUsage()) loadApps(); poll();
    }
    @Override protected void onPause() { super.onPause(); try { unregisterReceiver(batt); } catch (Exception ignored) { } ui.removeCallbacksAndMessages(null); }
    private void poll() { ui.postDelayed(() -> { Intent i = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); if (i != null) updateLive(i); poll(); }, 2000); }

    private int px(float v) { return Math.round(v * dp); }
    private TextView tv(String t, float sp, int c, boolean bold) {
        TextView v = new TextView(this); v.setText(t); v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); v.setTextColor(c);
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); v.setLineSpacing(0, 1.15f); return v;
    }
    private GradientDrawable round(int c, float r) { GradientDrawable g = new GradientDrawable(); g.setColor(c); g.setCornerRadius(px(r)); return g; }
    private TextView btn(String t, boolean primary, View.OnClickListener l) {
        TextView b = tv(t, 14, primary ? 0xFF000000 : TEXT, true); b.setGravity(Gravity.CENTER); b.setPadding(px(16), px(10), px(16), px(10));
        GradientDrawable g = round(primary ? TEXT : 0, 22); if (!primary) g.setStroke(px(1), LINE); b.setBackground(g); b.setOnClickListener(l); return b;
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private boolean tryOpen(Intent i) { try { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i); return true; } catch (Exception e) { return false; } }
    private void open(Intent... cands) { for (Intent i : cands) if (tryOpen(i)) return; toast("Не знайшов цей екран. Пошукайте в Налаштуваннях через пошук угорі"); }
    private Intent comp(String pkg, String cls) { return new Intent().setComponent(new ComponentName(pkg, cls)); }
    // сторінки HyperOS «Батарея» з запасними варіантами
    private void openBattery() { open(comp("com.miui.securitycenter", "com.miui.powercenter.PowerSettings"), comp("com.miui.securitycenter", "com.miui.powercenter.PowerMainActivity"), new Intent(Intent.ACTION_POWER_USAGE_SUMMARY), new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)); }

    // ================= живі дані батареї =================
    private int level = -1, temp = 0, health = 0, plugged = 0, status = 0; private int cycles = -1;
    private void updateLive(Intent i) {
        int l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        level = l < 0 ? -1 : Math.round(100f * l / s); temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0); health = i.getIntExtra(BatteryManager.EXTRA_HEALTH, 0);
        plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0); status = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
        if (Build.VERSION.SDK_INT >= 34) cycles = Api34.cycles(i);
        BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
        long cur = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW), cnt = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
        float ma = Math.abs(cur) > 20000 ? Math.abs(cur) / 1000f : Math.abs(cur);   // різні телефони звітують у мкА або мА
        boolean charging = plugged != 0;
        if (cur != Long.MIN_VALUE && cur != 0 && !charging) { drain.add(ma); if (drain.size() > 60) drain.remove(0); }
        float avg = 0; for (float f : drain) avg += f; avg = drain.isEmpty() ? 0 : avg / drain.size();
        float mah = Math.abs(cnt) > 100000 ? Math.abs(cnt) / 1000f : Math.abs(cnt);
        String left = "";
        if (!charging && avg > 30 && mah > 0) { float h = mah / avg; left = h >= 1 ? String.format("≈ %d год %d хв", (int) h, (int) ((h % 1) * 60)) : String.format("≈ %d хв", (int) (h * 60)); }
        gauge.set(level, charging, left, charging ? "заряджається" : "залишилось при такому використанні");
        StringBuilder sb = new StringBuilder();
        if (cur != Long.MIN_VALUE && cur != 0) sb.append(charging ? "Заряд: " : "Розхід зараз: ").append(Math.round(ma)).append(" мА");
        sb.append("  ·  ").append(temp / 10f).append(" °C");
        if (temp >= 400) sb.append(" — гарячий!");
        liveInfo.setText(sb.toString()); liveInfo.setTextColor(temp >= 420 ? RED : MUTED);
    }
    @TargetApi(34) static final class Api34 { static int cycles(Intent i) { return i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1); } }

    // ================= екран =================
    private void render() {
        list.removeAllViews();
        // 1. Економія одним дотиком
        boolean on = prefs.getBoolean("eco", false);
        LinearLayout c1 = card("Економія одним дотиком", on ? GREEN : -1);
        c1.addView(body(on ? "Увімкнено: екран гасне через 30 с, автояскравість, без вібрації й звуків дотику."
            : "Програма сама змінить те, що Android дозволяє: екран гасне через 30 с, автояскравість, вимкнуться вібрація і звук під час дотиків. Можна повернути як було."));
        LinearLayout r1 = row();
        r1.addView(btn(on ? "Повернути як було" : "Увімкнути економію", !on, v -> { if (!Settings.System.canWrite(this)) askWrite(); else if (prefs.getBoolean("eco", false)) restore(); else applyEco(); }));
        c1.addView(r1);
        boolean sync = ContentResolver.getMasterSyncAutomatically();
        c1.addView(toggleRow("Автосинхронізація акаунтів", sync ? "Увімкнена: пошта, Google, хмари постійно оновлюються у фоні" : "Вимкнена: пошта прийде, коли відкриєте програму", !sync, v -> { ContentResolver.setMasterSyncAutomatically(!ContentResolver.getMasterSyncAutomatically()); render(); }, sync ? "Вимкнути" : "Увімкнути"));
        list.addView(c1);

        // 2. Найбільші пожирачі на HyperOS
        LinearLayout c2 = card("Що найбільше їсть батарею", -1);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean saver = pm.isPowerSaveMode();
        c2.addView(item("Режим економії енергії", saver ? "Увімкнено" : "Вимкнено. Вмикайте, коли до розетки далеко — HyperOS обмежить фон", saver ? 0 : 1, "Відкрити", v -> open(new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), new Intent(Intent.ACTION_POWER_USAGE_SUMMARY))));
        float hz = 60; try { Display d = getWindowManager().getDefaultDisplay(); hz = d.getRefreshRate(); } catch (Exception ignored) { }
        c2.addView(item("Частота екрана", Math.round(hz) + " Гц" + (hz > 70 ? ". 120 Гц — плавно, але з'їдає до 15–20% заряду. Поставте «Стандартна (60 Гц)»" : " — економно"), hz > 70 ? 1 : 0, "Екран", v -> open(new Intent(Settings.ACTION_DISPLAY_SETTINGS))));
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        c2.addView(item("Темна тема", dark ? "Увімкнена — на AMOLED-екрані POCO чорне не світиться і не тратить заряд" : "Вимкнена. На вашому AMOLED-екрані темна тема помітно економить", dark ? 0 : 1, "Екран", v -> open(new Intent(Settings.ACTION_DISPLAY_SETTINGS))));
        c2.addView(item("Завжди увімкнений екран (AOD)", "Годинник на вимкненому екрані тратить 1–2% на годину. Вимкніть або залиште «лише при дотику»", 1, "Відкрити", v -> open(comp("com.android.settings", "com.android.settings.Settings$LockScreenSettingsActivity"), comp("com.miui.aod", "com.miui.aod.settings.AODSettingActivity"), new Intent(Settings.ACTION_DISPLAY_SETTINGS))));
        c2.addView(item("5G", "Де 5G слабкий, телефон постійно шукає вежу і гріється. Поставте «Бажаний тип мережі: 4G»", 1, "Мережа", v -> open(new Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS), new Intent(Settings.ACTION_DATA_ROAMING_SETTINGS), new Intent(Settings.ACTION_WIRELESS_SETTINGS))));
        boolean scan = false; try { scan = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE)).isScanAlwaysAvailable(); } catch (Exception ignored) { }
        boolean loc = false; try { LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE); loc = Build.VERSION.SDK_INT >= 28 ? Api28.locOn(lm) : lm.isProviderEnabled(LocationManager.GPS_PROVIDER); } catch (Exception ignored) { }
        c2.addView(item("Місцезнаходження і пошук мереж", (loc ? "Геолокація увімкнена" : "Геолокація вимкнена") + (scan ? ". Телефон ще й постійно сканує Wi-Fi і Bluetooth для точності — вимкніть «Пошук Wi-Fi/Bluetooth»" : ""), scan ? 1 : 0, "Відкрити", v -> open(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))));
        boolean bt = false; try { BluetoothManager b = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE); bt = b != null && b.getAdapter() != null && b.getAdapter().isEnabled(); } catch (Exception ignored) { }
        c2.addView(item("Bluetooth", bt ? "Увімкнено. Якщо навушники чи годинник не потрібні — вимкніть" : "Вимкнено", bt ? 1 : 0, "Відкрити", v -> open(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS))));
        boolean nfc = false; try { NfcAdapter n = NfcAdapter.getDefaultAdapter(this); nfc = n != null && n.isEnabled(); } catch (Exception ignored) { }
        c2.addView(item("NFC", nfc ? "Увімкнено. Потрібен лише для оплати телефоном" : "Вимкнено", nfc ? 1 : 0, "Відкрити", v -> open(new Intent(Settings.ACTION_NFC_SETTINGS))));
        list.addView(c2);

        // 3. Програми
        LinearLayout c3 = card("Хто розряджав за добу", -1);
        if (!hasUsage()) {
            c3.addView(body("Щоб показати, які програми працюють у фоні й тратять заряд, дайте доступ «Історія використання» для «Батарея»."));
            LinearLayout r = row(); r.addView(btn("Дати доступ", true, v -> open(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)))); c3.addView(r);
        } else if (apps == null) c3.addView(body("Рахую…"));
        else if (apps.isEmpty()) c3.addView(body("За добу немає даних."));
        else {
            c3.addView(note("Натисніть на програму → «Економія заряду» → «Обмежувати» (для тих, яким не треба працювати у фоні: соцмережі, магазини, ігри)."));
            int n = 0; for (AppUse a : apps) { if (n++ >= 14) break; c3.addView(appRow(a)); }
        }
        LinearLayout r3 = row(); r3.addView(btn("Звіт HyperOS про батарею", false, v -> openBattery())); c3.addView(r3);
        list.addView(c3);

        // 4. Здоров'я батареї
        LinearLayout c4 = card("Здоров'я батареї", -1);
        String h = health == BatteryManager.BATTERY_HEALTH_GOOD ? "добре" : health == BatteryManager.BATTERY_HEALTH_OVERHEAT ? "перегрів!" : health == BatteryManager.BATTERY_HEALTH_DEAD ? "зношена" : health == 0 ? "—" : "є проблеми";
        c4.addView(kv("Стан", h));
        if (cycles >= 0) c4.addView(kv("Цикли заряду", cycles + (cycles < 300 ? " — як нова" : cycles < 700 ? " — нормально" : " — помітний знос")));
        c4.addView(kv("Температура", temp / 10f + " °C" + (temp >= 400 ? " — зніміть чохол, не грайте на зарядці" : "")));
        c4.addView(body("Щоб батарея прожила довше: заряджайте до 80% (у HyperOS: Батарея → Захист батареї / Розумна зарядка) і не розряджайте нижче 15%. Найбільше шкодить спека і гра під час зарядки."));
        LinearLayout r4 = row(); r4.addView(btn("Налаштування батареї", false, v -> openBattery())); c4.addView(r4);
        list.addView(c4);

        TextView foot = tv("Батарея 1.0 · Yompix", 12, 0xFF555B63, false); foot.setGravity(Gravity.CENTER); foot.setPadding(0, px(18), 0, 0); list.addView(foot);
    }
    @TargetApi(28) static final class Api28 { static boolean locOn(LocationManager lm) { return lm.isLocationEnabled(); } }

    private LinearLayout card(String title, int dotColor) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(px(18), px(16), px(18), px(16)); c.setBackground(round(SURF, 18));
        LinearLayout h = new LinearLayout(this); h.setGravity(Gravity.CENTER_VERTICAL);
        if (dotColor != -1) { View dot = new View(this); dot.setBackground(round(dotColor, 5)); LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(px(10), px(10)); dl.rightMargin = px(10); h.addView(dot, dl); }
        h.addView(tv(title, 17, TEXT, true)); c.addView(h);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = px(12); c.setLayoutParams(lp); return c;
    }
    private LinearLayout row() { LinearLayout r = new LinearLayout(this); r.setPadding(0, px(12), 0, 0); return r; }
    private TextView body(String t) { TextView v = tv(t, 14.5f, 0xFFC9CDD3, false); v.setPadding(0, px(8), 0, 0); return v; }
    private TextView note(String t) { TextView v = tv(t, 12.5f, MUTED, false); v.setPadding(0, px(8), 0, px(4)); return v; }
    private View kv(String k, String v) { LinearLayout r = new LinearLayout(this); r.setPadding(0, px(8), 0, 0); r.addView(tv(k, 14, MUTED, false), new LinearLayout.LayoutParams(px(120), -2)); r.addView(tv(v, 14, TEXT, false), new LinearLayout.LayoutParams(0, -2, 1)); return r; }
    private View item(String title, String text, int level, String action, View.OnClickListener l) {
        LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(0, px(12), 0, 0);
        TextView m = tv(level == 0 ? "✓" : "!", 15, level == 0 ? GREEN : YEL, true); r.addView(m, new LinearLayout.LayoutParams(px(22), -2));
        LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL); t.addView(tv(title, 14.5f, TEXT, true)); t.addView(tv(text, 13, MUTED, false));
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        TextView b = btn(action, false, l); b.setPadding(px(12), px(7), px(12), px(7)); b.setTextSize(12.5f); LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2); bl.leftMargin = px(8); r.addView(b, bl);
        return r;
    }
    private View toggleRow(String title, String text, boolean good, View.OnClickListener l, String action) { return item(title, text, good ? 0 : 1, action, l); }

    // ================= «Економія» і повернення =================
    private void askWrite() {
        new AlertDialog.Builder(this).setTitle("Потрібен дозвіл").setMessage("Щоб змінювати тайм-аут екрана, яскравість і вібрацію, увімкніть для «Батарея» дозвіл «Змінювати системні налаштування».")
            .setPositiveButton("Відкрити", (d, w) -> open(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName())))).setNegativeButton("Скасувати", null).show();
    }
    private static final String[] KEYS = { Settings.System.SCREEN_OFF_TIMEOUT, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.HAPTIC_FEEDBACK_ENABLED, Settings.System.SOUND_EFFECTS_ENABLED };
    private static final int[] ECO = { 30000, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC, 0, 0 };
    private void applyEco() {
        SharedPreferences.Editor e = prefs.edit(); ContentResolver cr = getContentResolver(); int ok = 0;
        for (int i = 0; i < KEYS.length; i++) {
            try { e.putInt("old_" + KEYS[i], Settings.System.getInt(cr, KEYS[i])); } catch (Exception ignored) { }
            try { if (Settings.System.putInt(cr, KEYS[i], ECO[i])) ok++; } catch (Exception ignored) { }
        }
        e.putBoolean("eco", true).apply(); toast(ok > 0 ? "Економію увімкнено" : "HyperOS не дозволила змінити налаштування"); render();
    }
    private void restore() {
        ContentResolver cr = getContentResolver();
        for (String k : KEYS) if (prefs.contains("old_" + k)) try { Settings.System.putInt(cr, k, prefs.getInt("old_" + k, 0)); } catch (Exception ignored) { }
        prefs.edit().putBoolean("eco", false).apply(); toast("Повернув як було"); render();
    }

    // ================= програми: екран і фон за 24 год =================
    static final class AppUse { String pkg, label; long fg, bg; Drawable icon; }
    private boolean hasUsage() {
        AppOpsManager ao = (AppOpsManager) getSystemService(APP_OPS_SERVICE);
        int m = Build.VERSION.SDK_INT >= 29 ? Api29.mode(ao, getPackageName()) : legacyMode(ao);
        return m == AppOpsManager.MODE_ALLOWED;
    }
    @SuppressWarnings("deprecation") private int legacyMode(AppOpsManager ao) { return ao.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), getPackageName()); }
    @TargetApi(29) static final class Api29 {
        static int mode(AppOpsManager ao, String pkg) { return ao.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), pkg); }
        // час роботи «служб переднього плану» — так працюють у фоні музика, навігація, месенджери, завантаження
        static Map<String, Long> fgs(UsageStatsManager um, long from, long to) {
            Map<String, Long> start = new HashMap<>(), sum = new HashMap<>();
            UsageEvents ev = um.queryEvents(from, to); UsageEvents.Event e = new UsageEvents.Event();
            while (ev.hasNextEvent()) { ev.getNextEvent(e); String p = e.getPackageName();
                if (e.getEventType() == UsageEvents.Event.FOREGROUND_SERVICE_START) { if (!start.containsKey(p)) start.put(p, e.getTimeStamp()); }
                else if (e.getEventType() == UsageEvents.Event.FOREGROUND_SERVICE_STOP) { Long s = start.remove(p); if (s != null) sum.put(p, sum.getOrDefault(p, 0L) + e.getTimeStamp() - s); } }
            for (Map.Entry<String, Long> s : start.entrySet()) sum.put(s.getKey(), sum.getOrDefault(s.getKey(), 0L) + to - s.getValue());
            return sum;
        }
    }
    private void loadApps() {
        if (appsBusy) return; appsBusy = true;
        new Thread(() -> {
            List<AppUse> res = new ArrayList<>();
            try {
                UsageStatsManager um = (UsageStatsManager) getSystemService(USAGE_STATS_SERVICE); long to = System.currentTimeMillis(), from = to - 24 * 3600 * 1000L;
                Map<String, Long> fg = new HashMap<>();
                for (UsageStats s : um.queryUsageStats(UsageStatsManager.INTERVAL_BEST, from, to)) if (s.getLastTimeUsed() >= from) fg.put(s.getPackageName(), fg.getOrDefault(s.getPackageName(), 0L) + s.getTotalTimeInForeground());
                Map<String, Long> bg = Build.VERSION.SDK_INT >= 29 ? Api29.fgs(um, from, to) : new HashMap<>();
                PackageManager pm = getPackageManager(); java.util.Set<String> all = new java.util.HashSet<>(fg.keySet()); all.addAll(bg.keySet());
                for (String p : all) {
                    if (p.equals(getPackageName())) continue;
                    AppUse a = new AppUse(); a.pkg = p; a.fg = fg.getOrDefault(p, 0L); a.bg = bg.getOrDefault(p, 0L);
                    if (a.fg + a.bg < 60000) continue;
                    try { ApplicationInfo ai = pm.getApplicationInfo(p, 0);
                        if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0 && pm.getLaunchIntentForPackage(p) == null) continue;   // системні служби без іконки пропускаємо
                        a.label = String.valueOf(ai.loadLabel(pm)); a.icon = ai.loadIcon(pm); } catch (Exception e) { continue; }
                    res.add(a);
                }
                Collections.sort(res, (x, y) -> Long.compare(y.bg * 2 + y.fg, x.bg * 2 + x.fg));   // фонова робота важить більше
            } catch (Exception ignored) { }
            ui.post(() -> { apps = res; appsBusy = false; render(); });
        }).start();
    }
    private static String dur(long ms) { long m = ms / 60000; return m >= 60 ? (m / 60) + " год " + (m % 60) + " хв" : m + " хв"; }
    private View appRow(AppUse a) {
        LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(0, px(10), 0, 0);
        ImageView iv = new ImageView(this); iv.setImageDrawable(a.icon); r.addView(iv, new LinearLayout.LayoutParams(px(36), px(36)));
        LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL); t.setPadding(px(12), 0, 0, 0);
        t.addView(tv(a.label, 14.5f, TEXT, true));
        String s = "на екрані " + dur(a.fg) + (a.bg >= 60000 ? " · у фоні " + dur(a.bg) : "");
        t.addView(tv(s, 12.5f, a.bg > 3 * 3600000L ? YEL : MUTED, false));
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        TextView b = btn("Обмежити", false, v -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.pkg))));
        b.setPadding(px(12), px(7), px(12), px(7)); b.setTextSize(12.5f); r.addView(b);
        return r;
    }

    // ================= велике кільце заряду =================
    static final class Gauge extends View {
        private int level = -1; private boolean charging; private String left = "", sub = ""; private float shown = 0; private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); private final long t0 = System.currentTimeMillis();
        Gauge(Context c) { super(c); }
        void set(int l, boolean ch, String left, String sub) { level = l; charging = ch; this.left = left; this.sub = sub; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density, W = getWidth(), cx = W / 2, cy = 112 * d, R = 92 * d, sw = 14 * d;
            if (level >= 0) { shown += (level - shown) * .1f; }
            int col = level < 0 ? MUTED : level <= 15 ? RED : level <= 35 ? YEL : GREEN;
            RectF o = new RectF(cx - R, cy - R, cx + R, cy + R);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(sw); p.setStrokeCap(Paint.Cap.ROUND); p.setShader(null); p.setColor(0xFF1B1E23);
            c.drawArc(o, 135, 270, false, p);
            float sweep = 270 * Math.max(0, shown) / 100f;
            if (sweep > 0) {
                SweepGradient g = new SweepGradient(cx, cy, new int[]{ (col & 0x00FFFFFF) | 0x88000000, col, col }, new float[]{ 0, .5f, 1 });
                android.graphics.Matrix m = new android.graphics.Matrix(); m.setRotate(130, cx, cy); g.setLocalMatrix(m);
                p.setShader(g); c.drawArc(o, 135, sweep, false, p); p.setShader(null);
                if (charging) {   // бігучий відблиск під час зарядки
                    float t = ((System.currentTimeMillis() - t0) % 2000) / 2000f, a = 135 + sweep * t;
                    p.setColor(0x88FFFFFF); p.setStrokeWidth(sw * .5f); c.drawArc(o, a - 6, 12, false, p); p.setStrokeWidth(sw);
                }
            }
            p.setStyle(Paint.Style.FILL); p.setTextAlign(Paint.Align.CENTER); p.setColor(TEXT); p.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL)); p.setTextSize(58 * d);
            c.drawText(level < 0 ? "—" : Math.round(shown) + "", cx - (charging ? 8 * d : 0), cy + 16 * d, p);
            p.setTextSize(20 * d); p.setColor(MUTED); c.drawText("%", cx + 52 * d - (charging ? 8 * d : 0), cy + 16 * d, p);
            if (charging) { Path z = new Path(); float x = cx + 50 * d, y = cy - 28 * d; z.moveTo(x, y); z.lineTo(x - 9 * d, y + 16 * d); z.lineTo(x - 2 * d, y + 16 * d); z.lineTo(x - 6 * d, y + 30 * d); z.lineTo(x + 7 * d, y + 11 * d); z.lineTo(x, y + 11 * d); z.close(); p.setColor(GREEN); c.drawPath(z, p); }
            p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); p.setTextSize(17 * d); p.setColor(TEXT);
            if (!left.isEmpty()) c.drawText(left, cx, cy + 48 * d, p);
            p.setTypeface(Typeface.DEFAULT); p.setTextSize(12 * d); p.setColor(MUTED); c.drawText(left.isEmpty() && !charging ? "рахую, скільки залишилось…" : sub, cx, cy + (left.isEmpty() ? 48 : 68) * d, p);
            if (Math.abs(level - shown) > .3f || charging) postInvalidateDelayed(30);
        }
    }
}

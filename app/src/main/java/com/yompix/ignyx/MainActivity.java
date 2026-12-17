package com.yompix.ignyx;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Ignyx 1.7 — одна кнопка: BioShock в GameNative с графикой WineD3D и настоящим Steam.
 * Журнал показал: игра падает сразу после запуска графики Vulkan (DXVK) на Mali. WineD3D рисует другим путём.
 * Настройки отдаются через официальный запуск GameNative (app.gamenative.LAUNCH_GAME) только на один запуск:
 * сами настройки игры в GameNative не меняются, пока в GameNative не нажать «Сохранить».
 * Без разрешений и без интернета.
 */
public class MainActivity extends Activity {
    static final String GN = "app.gamenative";
    static final String ACTION = "app.gamenative.LAUNCH_GAME";
    static final int BG = 0xFF000000, SURF = 0xFF131418, RAISE = 0xFF1C1E24, LINE = 0xFF2A2D35, TEXT = 0xFFF3F3F5,
        MUTED = 0xFF8D9099, ACC = 0xFFFF7A2F, GREEN = 0xFF4FD1A5, YEL = 0xFFF2C14E, RED = 0xFFFF5C5C;

    static final Presets.Game GAME = Presets.known(7670);   // BioShock, -dx9 -nointro
    /** Только на этот запуск: настоящий Steam (без него «Steam Error 0x02») и графика WineD3D вместо DXVK. */
    static final String WD_CONFIG = "{\"launchRealSteam\":true,\"dxwrapper\":\"wined3d\"}";
    static final long MIN_JUDGE_MS = 3_000;       // мгновенный возврат не считаем
    static final long PLAYED_MS = 4 * 60_000;     // дольше 4 минут вне Ignyx — значит, игра шла

    private float dp; private LinearLayout root; private SharedPreferences prefs;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("ig", MODE_PRIVATE);
        cleanupOld();
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(BG); sv.setFillViewport(true);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(px(16), px(20), px(16), px(28));
        sv.addView(root);
        setContentView(sv);
    }

    @Override protected void onResume() { super.onResume(); render(); }

    /**
     * Один раз после обновления: убираем всё от старых версий (перебор способов, этапы, файлы настроек).
     * Удаляем только свои файлы, адреса которых Ignyx сам запомнил при создании. Чужие файлы не трогаем.
     */
    private void cleanupOld() {
        if (prefs.getBoolean("clean17", false)) return;
        ContentResolver cr = getContentResolver();
        SharedPreferences.Editor e = prefs.edit();
        for (Map.Entry<String, ?> en : prefs.getAll().entrySet()) {
            String k = en.getKey();
            if (k.startsWith("file_") && en.getValue() instanceof String) {
                String u = (String) en.getValue();
                if (u.startsWith("content://media/")) {
                    try { cr.delete(Uri.parse(u), null, null); } catch (Exception ignored) { } // не наш больше — оставляем
                }
            }
            if (!k.startsWith("wd")) e.remove(k);
        }
        e.putBoolean("clean17", true).apply();
    }

    private boolean gnInstalled() {
        try { getPackageManager().getPackageInfo(GN, 0); return true; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }

    /** Вернулись из GameNative: по времени решаем, вылетела игра или шла. */
    private void judge() {
        if (!prefs.getBoolean("wdl", false)) return;
        long away = System.currentTimeMillis() - prefs.getLong("wdat", 0);
        if (away < MIN_JUDGE_MS && away >= 0) return;
        prefs.edit().putBoolean("wdl", false).putString("wdres", away >= PLAYED_MS ? "ok" : "crash").apply();
    }

    // ---------------- экран ----------------
    private void render() {
        root.removeAllViews();
        root.addView(tv("Ignyx", 26, TEXT, true));
        root.addView(tv("BioShock в GameNative одной кнопкой", 13, MUTED, false));
        space(18);

        if (!gnInstalled()) {
            LinearLayout c = card();
            c.addView(tv("Нужен GameNative", 17, TEXT, true));
            c.addView(tv("Установите его из Play Маркета, войдите в Steam и скачайте BioShock.", 14, MUTED, false));
            space(c, 12);
            c.addView(bigBtn("Открыть Play Маркет", v -> store()));
            root.addView(c);
            footer();
            return;
        }

        judge();
        String res = prefs.getString("wdres", "");
        boolean running = prefs.getBoolean("wdl", false);

        TextView head = tv("Графика WineD3D + Steam", 14, ACC, true);
        head.setGravity(Gravity.CENTER); head.setPadding(0, 0, 0, px(10));
        root.addView(head);
        root.addView(hugeBtn("ИГРАТЬ", v -> launch()));
        space(14);

        String saveTip = "После игры GameNative спросит «Сохранить конфигурацию контейнера?». "
            + "Игра шла — жми «Сохранить». Вылетела — жми «Отменить».";
        String status; int color = TEXT; String fix = null; Runnable fixAct = null;
        if (running) {
            status = "Запускаю…\n" + saveTip;
        } else if ("ok".equals(res)) {
            status = "Работает ✓\nЗапускай этой кнопкой.";
            color = GREEN;
            fix = "Нет, игра вылетела"; fixAct = () -> prefs.edit().putString("wdres", "crash").apply();
        } else if ("crash".equals(res)) {
            status = "Игра вылетела.\nНапиши мне в чат. Если ты нажал «Сохранить», верни прежнюю графику ссылкой ниже.";
            fix = "Нет, игра работала"; fixAct = () -> prefs.edit().putString("wdres", "ok").apply();
        } else {
            status = "Нажми, и я запущу BioShock с графикой WineD3D и Steam.\n" + saveTip;
        }
        TextView st = tv(status, 15, color, false);
        st.setGravity(Gravity.CENTER);
        root.addView(st);
        if (fix != null) {
            final Runnable act = fixAct;
            TextView f = tv(fix, 14, ACC, false);
            f.setGravity(Gravity.CENTER); f.setPadding(px(8), px(12), px(8), px(4));
            f.setOnClickListener(x -> { act.run(); render(); });
            root.addView(f);
        }

        space(24);
        TextView back = tv("Вернуть прежнюю графику (DXVK)", 13, MUTED, false);
        back.setGravity(Gravity.CENTER); back.setPadding(px(8), px(8), px(8), px(8));
        back.setOnClickListener(x -> new AlertDialog.Builder(this)
            .setTitle("Вернуть прежнюю графику?")
            .setMessage("Нужно, только если после WineD3D ты нажал в GameNative «Сохранить». "
                + "Сохраню файл с прежней настройкой и покажу, куда его вставить. Сохранения игры и вход в Steam не трогаю.")
            .setPositiveButton("Вернуть", (dd, w) -> backToDxvk())
            .setNegativeButton("Отмена", null).show());
        root.addView(back);
        space(10);
        TextView help = tv("Сохранения игры и вход в Steam я не трогаю. Сбросить всё: GameNative → BioShock → ⚙ → «Сбросить контейнер».", 12, MUTED, false);
        help.setGravity(Gravity.CENTER);
        root.addView(help);
        footer();
    }

    private void launch() {
        Intent i = new Intent(ACTION);
        i.setPackage(GN);
        i.putExtra("app_id", GAME.appId);
        i.putExtra("game_source", "STEAM");
        i.putExtra("container_config", WD_CONFIG);
        i.putExtra("exec_args", GAME.args);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
            prefs.edit().putBoolean("wdl", true).putLong("wdat", System.currentTimeMillis()).remove("wdres").apply();
        } catch (ActivityNotFoundException | SecurityException e) {
            toast("GameNative не принял запуск. Обновите GameNative из Play Маркета.");
        }
    }

    /** Файл для «Import config» с прежней графикой DXVK (та же общая настройка под Mali, что была до WineD3D). */
    private void backToDxvk() {
        Presets.Variant v = Presets.deep(GAME, Math.max(1, Runtime.getRuntime().availableProcessors())).get(0);
        String name = saveFile("ignyx-bioshock-dxvk.json", Presets.fileJson(v), "wdfile_back");
        if (name == null) return;
        new AlertDialog.Builder(this)
            .setTitle("Вернуть прежнюю графику")
            .setMessage("Файл сохранён: Загрузки → Ignyx → " + name + "\n\n"
                + "1. Открой GameNative и нажми на BioShock.\n"
                + "2. Шестерёнка ⚙ → «Import config».\n"
                + "3. Выбери этот файл. Если GameNative предупредит о недоступных компонентах, жми «Применить всё равно».")
            .setPositiveButton("Открыть GameNative", (dd, w) -> openGn())
            .setNegativeButton("Позже", null)
            .show();
    }

    /** Пишет текстовый файл в «Загрузки/Ignyx» без разрешений (Android 10+). Старый свой файл с тем же назначением заменяет. */
    private String saveFile(String name, String text, String key) {
        if (Build.VERSION.SDK_INT < 29) { toast("Нужен Android 10 или новее."); return null; }
        return saveFile29(name, text, key);
    }

    @android.annotation.TargetApi(29)
    private String saveFile29(String name, String text, String key) {
        ContentResolver cr = getContentResolver();
        String old = prefs.getString(key, null);
        if (old != null) { try { cr.delete(Uri.parse(old), null, null); } catch (Exception ignored) { } }
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
        cv.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Ignyx");
        cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri u = null;
        try {
            u = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (u == null) throw new IllegalStateException();
            try (OutputStream os = cr.openOutputStream(u)) {
                if (os == null) throw new IllegalStateException();
                os.write(text.getBytes(StandardCharsets.UTF_8));
            }
            ContentValues done = new ContentValues(); done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(u, done, null, null);
            prefs.edit().putString(key, u.toString()).apply();
            String real = name;
            try (android.database.Cursor c = cr.query(u, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) real = c.getString(0);
            } catch (Exception ignored) { }
            return real;
        } catch (Exception e) {
            if (u != null) { try { cr.delete(u, null, null); } catch (Exception ignored) { } }
            toast("Не смог сохранить файл в Загрузки.");
            return null;
        }
    }

    private void openGn() {
        Intent i = getPackageManager().getLaunchIntentForPackage(GN);
        if (i == null) { store(); return; }
        try { startActivity(i); } catch (ActivityNotFoundException e) { store(); }
    }

    private void store() {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + GN))); }
        catch (ActivityNotFoundException e) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + GN))); }
            catch (ActivityNotFoundException e2) { toast("Нет Play Маркета"); }
        }
    }

    private void footer() {
        space(22);
        TextView f = tv("Ignyx · сделано yompix · t.me/yompixgames", 12, MUTED, false);
        f.setGravity(Gravity.CENTER);
        f.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/yompixgames"))); }
            catch (ActivityNotFoundException e) { toast("t.me/yompixgames"); }
        });
        root.addView(f);
    }

    // ---------------- мелочи интерфейса ----------------
    private int px(float v) { return Math.round(v * dp); }
    private void space(int h) { space(root, h); }
    private void space(LinearLayout p, int h) { View s = new View(this); p.addView(s, new LinearLayout.LayoutParams(1, px(h))); }
    private TextView tv(String t, float sp, int c, boolean bold) {
        TextView v = new TextView(this); v.setText(t); v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); v.setTextColor(c);
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        v.setLineSpacing(0, 1.15f); return v;
    }
    private GradientDrawable round(int c, float r) { GradientDrawable g = new GradientDrawable(); g.setColor(c); g.setCornerRadius(px(r)); return g; }
    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(16), px(14), px(16), px(16)); GradientDrawable g = round(SURF, 18); g.setStroke(px(1), LINE); c.setBackground(g);
        return c;
    }
    private TextView btn(String t, boolean primary, View.OnClickListener l) {
        TextView b = tv(t, 14, primary ? 0xFF000000 : TEXT, true); b.setGravity(Gravity.CENTER); b.setPadding(px(14), px(11), px(14), px(11));
        GradientDrawable g = round(primary ? TEXT : RAISE, 22); if (!primary) g.setStroke(px(1), LINE); b.setBackground(g); b.setOnClickListener(l); return b;
    }
    private TextView bigBtn(String t, View.OnClickListener l) {
        TextView b = tv(t, 18, 0xFF000000, true); b.setGravity(Gravity.CENTER); b.setPadding(px(16), px(16), px(16), px(16));
        b.setBackground(round(ACC, 26)); b.setOnClickListener(l); return b;
    }
    private TextView hugeBtn(String t, View.OnClickListener l) {
        TextView b = tv(t, 34, 0xFF000000, true); b.setGravity(Gravity.CENTER);
        b.setLetterSpacing(0.08f);
        GradientDrawable g = round(ACC, 36); b.setBackground(g); b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(-1, px(150)));
        return b;
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}

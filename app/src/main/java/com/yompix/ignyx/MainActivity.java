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
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Ignyx — одна кнопка, чтобы запустить ПК-игру в GameNative с очередным набором настроек.
 * Ничего не пишет в GameNative сам: отдаёт настройки через официальный вход GameNative
 * (app.gamenative.LAUNCH_GAME), они действуют один запуск. Без разрешений и без интернета.
 */
public class MainActivity extends Activity {
    static final String GN = "app.gamenative";
    static final String ACTION = "app.gamenative.LAUNCH_GAME";
    static final int BG = 0xFF000000, SURF = 0xFF131418, RAISE = 0xFF1C1E24, LINE = 0xFF2A2D35, TEXT = 0xFFF3F3F5,
        MUTED = 0xFF8D9099, ACC = 0xFFFF7A2F, GREEN = 0xFF4FD1A5, YEL = 0xFFF2C14E, RED = 0xFFFF5C5C;

    private float dp; private LinearLayout root; private SharedPreferences prefs;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("ig", MODE_PRIVATE);
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(BG); sv.setFillViewport(true);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(px(16), px(20), px(16), px(28));
        sv.addView(root);
        setContentView(sv);
    }

    @Override protected void onResume() { super.onResume(); render(); }

    // ---------------- состояние ----------------
    static final long MIN_JUDGE_MS = 3_000;       // защита от мгновенного возврата; быстрый вылет тоже вылет
    static final long PLAYED_MS = 4 * 60_000;     // дольше 4 минут вне Ignyx — значит, игра шла

    private int gameId() { return prefs.getInt("game", Presets.KNOWN[0].appId); }
    private Presets.Game game() {
        int id = gameId();
        Presets.Game g = Presets.known(id);
        return g != null ? g : new Presets.Game(id, "Игра Steam №" + id, "", null);
    }
    private int gi(String k, int id, int def) { return prefs.getInt(k + "_" + id, def); }

    private boolean gnInstalled() {
        try { getPackageManager().getPackageInfo(GN, 0); return true; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }

    /** Вернулись из GameNative: сами решаем, вылетела игра или шла. */
    private void judge(int id, int total) {
        int launched = gi("launched", id, -1);
        if (launched < 0) return;
        long away = System.currentTimeMillis() - prefs.getLong("at_" + id, 0);
        if (away < MIN_JUDGE_MS && away >= 0) return;
        SharedPreferences.Editor e = prefs.edit().putInt("launched_" + id, -1).putInt("lastIdx_" + id, launched);
        if (away >= PLAYED_MS) {
            e.putInt("ok_" + id, launched).putString("result_" + id, "ok");
        } else {
            e.putInt("ok_" + id, -1).putInt("idx_" + id, Math.min(launched + 1, total)).putString("result_" + id, "crash");
        }
        e.apply();
    }

    // ---------------- экран ----------------
    private void render() {
        root.removeAllViews();
        root.addView(tv("Ignyx", 26, TEXT, true));
        root.addView(tv("ПК-игры в GameNative одной кнопкой", 13, MUTED, false));
        space(18);

        if (!gnInstalled()) {
            LinearLayout c = card();
            c.addView(tv("Нужен GameNative", 17, TEXT, true));
            c.addView(tv("Установите его из Play Маркета, войдите в Steam и скачайте игру.", 14, MUTED, false));
            space(c, 12);
            c.addView(bigBtn("Открыть Play Маркет", v -> store()));
            root.addView(c);
            footer();
            return;
        }

        Presets.Game g = game();
        List<Presets.Variant> vars = Presets.ladder(g);
        int id = g.appId, total = vars.size();
        judge(id, total);
        int ok = gi("ok", id, -1), idx = Math.min(gi("idx", id, 0), total), launched = gi("launched", id, -1);
        String result = prefs.getString("result_" + id, "");

        TextView gameLine = tv("Игра: " + g.name + "   ·   сменить", 15, TEXT, false);
        gameLine.setPadding(px(2), px(4), px(2), px(14));
        gameLine.setOnClickListener(v -> pickGame());
        root.addView(gameLine);

        boolean exhausted = ok < 0 && idx >= total && launched < 0;
        if (exhausted) { renderDeep(g); return; }
        root.addView(hugeBtn(exhausted ? "ЗАНОВО" : "ИГРАТЬ", v -> {
            if (exhausted) restart(g);
            else launch(g, ok >= 0 ? ok : idx);
        }));
        space(16);

        String status; String fix = null; Runnable fixAct = null;
        if (launched >= 0) {
            status = "Запускаю… Если игра вылетит, просто вернитесь сюда и нажмите ещё раз.";
        } else if (ok >= 0) {
            status = "Рабочий способ найден ✓\nДальше всегда запускаю так.";
            if ("ok".equals(result)) { fix = "Нет, игра вылетела"; fixAct = () -> markCrash(id, total); }
        } else if (exhausted) {
            status = "Перепробовал все " + total + " способов, игра всё равно вылетает. Нужен журнал вылета:\n\n"
                + "1. GameNative → Настройки → раздел «Отладка» → включите «Включить логи отладки Wine».\n"
                + "2. Запустите " + g.name + " в GameNative и дождитесь вылета.\n"
                + "3. GameNative → Настройки → «Отладка» → «Просмотреть журнал отладки игры» → «Сохранить».\n"
                + "4. Пришлите этот файл мне в чат.";
        } else if ("crash".equals(result)) {
            status = "Вылетела — это нормально, жмите ещё раз.\nСледующий способ: " + (idx + 1) + " из " + total + ". Пробуйте, пока не перепробуете все.";
            fix = "Нет, игра работала"; fixAct = () -> markOk(id);
        } else {
            status = "Нажмите. Если игра вылетит, вернитесь сюда и нажмите ещё раз: каждый раз пробую другой способ, всего " + total + ".";
        }
        TextView st = tv(status, 15, ok >= 0 && launched < 0 ? GREEN : TEXT, false);
        st.setGravity(Gravity.CENTER);
        root.addView(st);
        if (fix != null) {
            final Runnable act = fixAct;
            TextView f = tv(fix, 14, ACC, false);
            f.setGravity(Gravity.CENTER); f.setPadding(px(8), px(12), px(8), px(8));
            f.setOnClickListener(v -> { act.run(); render(); });
            root.addView(f);
        }

        if (ok < 0 && launched < 0) {
            TextView jump = tv("Сразу к глубокой настройке (этап 2)", 14, ACC, false);
            jump.setGravity(Gravity.CENTER); jump.setPadding(px(8), px(14), px(8), px(4));
            jump.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setMessage("Быстрые способы не меняют версию Wine и настройки видеодрайвера. "
                    + "Этап 2 меняет их через «Import config» в GameNative. Перейти?")
                .setPositiveButton("Перейти", (d, w) -> {
                    prefs.edit().putInt("idx_" + id, total).putInt("ok_" + id, -1).putInt("launched_" + id, -1).apply();
                    render();
                })
                .setNegativeButton("Отмена", null).show());
            root.addView(jump);
        }

        space(28);
        TextView help = tv("Если настройки игры в GameNative стали странными: GameNative → игра → меню → «Сбросить контейнер». "
            + "Это меняет только настройки, сохранения и Steam не трогает.", 12, MUTED, false);
        help.setGravity(Gravity.CENTER);
        root.addView(help);
        footer();
    }

    private void markCrash(int id, int total) {
        int last = gi("lastIdx", id, 0);
        prefs.edit().putInt("ok_" + id, -1).putInt("idx_" + id, Math.min(last + 1, total)).putString("result_" + id, "crash").apply();
    }

    private void markOk(int id) {
        prefs.edit().putInt("ok_" + id, gi("lastIdx", id, 0)).putString("result_" + id, "ok").apply();
    }


    // ---------------- этап 2: глубокая настройка ----------------
    private static final int DEEP_VERSION = 3;

    private int ncpu() { return Math.max(1, Runtime.getRuntime().availableProcessors()); }

    private void judgeDeep(int id, int total) {
        int launched = gi("dlaunched", id, -1);
        if (launched < 0) return;
        long away = System.currentTimeMillis() - prefs.getLong("dat_" + id, 0);
        if (away < MIN_JUDGE_MS && away >= 0) return;
        SharedPreferences.Editor e = prefs.edit().putInt("dlaunched_" + id, -1).putInt("dlast_" + id, launched);
        if (away >= PLAYED_MS) {
            e.putInt("dok_" + id, launched).putString("dresult_" + id, "ok");
        } else {
            e.putInt("dok_" + id, -1).putInt("didx_" + id, Math.min(launched + 1, total))
                .putBoolean("dready_" + id, false).putString("dresult_" + id, "crash");
        }
        e.apply();
    }

    private void renderDeep(Presets.Game g) {
        List<Presets.Variant> d = Presets.deep(g, ncpu());
        int id = g.appId, n = d.size();
        // В 1.4 файлы этапа 2 исправлены (Vulkan 1.2, без переменных Adreno). Старый проход начинаем заново,
        // если рабочая настройка ещё не найдена.
        int dver = prefs.getInt("dver_" + id, 1);
        if (dver < DEEP_VERSION) {
            SharedPreferences.Editor e = prefs.edit().putInt("dver_" + id, DEEP_VERSION);
            boolean found = gi("dok", id, -1) >= 0;
            if (!found && dver < 2) {
                e.putInt("didx_" + id, 0).putBoolean("dready_" + id, false)
                    .putString("dresult_" + id, "").putInt("dlaunched_" + id, -1);
            } else if (!found && "crash".equals(prefs.getString("dresult_" + id, "")) && gi("didx", id, 0) > 0) {
                // В 1.4 игра дошла до окна «Steam Error» и это засчиталось как вылет.
                // Возвращаемся к той же настройке: она уже вставлена, теперь запуск идёт со Steam.
                e.putInt("didx_" + id, gi("didx", id, 0) - 1).putBoolean("dready_" + id, true)
                    .putString("dresult_" + id, "").putInt("dlaunched_" + id, -1);
            }
            e.apply();
        }
        judgeDeep(id, n);
        int dok = gi("dok", id, -1), di = Math.min(gi("didx", id, 0), n), dl = gi("dlaunched", id, -1);
        boolean ready = prefs.getBoolean("dready_" + id, false);
        String res = prefs.getString("dresult_" + id, "");

        TextView stage = tv("Этап 2: глубокая настройка под ваш телефон", 14, ACC, true);
        stage.setGravity(Gravity.CENTER); stage.setPadding(0, 0, 0, px(10));
        root.addView(stage);

        String status; String fix = null; Runnable fixAct = null;
        if (dok >= 0) {
            root.addView(hugeBtn("ИГРАТЬ", v -> launchPlain(g, dok)));
            status = "Рабочая настройка найдена ✓\nЗапускайте игру этой кнопкой.";
            if ("ok".equals(res)) { fix = "Нет, игра вылетела"; fixAct = () -> {
                int last = gi("dlast", id, 0);
                prefs.edit().putInt("dok_" + id, -1).putInt("didx_" + id, Math.min(last + 1, n))
                    .putBoolean("dready_" + id, false).putString("dresult_" + id, "crash").apply();
            }; }
        } else if (di >= n) {
            root.addView(hugeBtn("ВЕРНУТЬ", v -> guide(g, Presets.restore(g, ncpu()), true)));
            status = "Все " + n + " глубоких настроек тоже не помогли. Кнопка выше вернёт GameNative настройки как были.\n\n"
                + "Чтобы понять причину, нужен журнал вылета:\n"
                + "1. GameNative → Настройки → раздел «Отладка» → включите «Включить логи отладки Wine».\n"
                + "2. Запустите " + g.name + " в GameNative и дождитесь вылета.\n"
                + "3. GameNative → Настройки → «Отладка» → «Просмотреть журнал отладки игры» → «Сохранить».\n"
                + "4. Пришлите этот файл мне в чат.";
        } else if (!ready) {
            Presets.Variant v = d.get(di);
            root.addView(hugeBtn("НАСТРОИТЬ", x -> guide(g, v, false)));
            status = ("crash".equals(res) ? "Вылетела. Пробуем следующую.\n" : "")
                + "Настройка " + (di + 1) + " из " + n + ": " + v.title + ".\n"
                + "Нажмите: сохраню файл и покажу, куда его вставить в GameNative.";
            fix = "Пропустить эту настройку"; fixAct = () -> prefs.edit().putInt("didx_" + id, Math.min(di + 1, n)).apply();
        } else {
            Presets.Variant v = d.get(di);
            root.addView(hugeBtn("ИГРАТЬ", x -> launchPlain(g, di)));
            status = dl >= 0 ? "Запускаю… Если игра вылетит, вернитесь сюда."
                : "Настройка " + (di + 1) + " из " + n + " вставлена? Тогда жмите ИГРАТЬ.\nЕсли вылетит — вернитесь сюда.";
            fix = "Показать шаги ещё раз"; fixAct = () -> guide(g, v, false);
        }
        space(16);
        TextView st = tv(status, 15, dok >= 0 ? GREEN : TEXT, false);
        st.setGravity(Gravity.CENTER);
        root.addView(st);
        if (fix != null) {
            final Runnable act = fixAct;
            TextView f = tv(fix, 14, ACC, false);
            f.setGravity(Gravity.CENTER); f.setPadding(px(8), px(12), px(8), px(4));
            f.setOnClickListener(x -> { act.run(); render(); });
            root.addView(f);
        }

        space(26);
        TextView back = tv("Вернуть настройки GameNative как были", 13, MUTED, false);
        back.setGravity(Gravity.CENTER); back.setPadding(px(8), px(8), px(8), px(8));
        back.setOnClickListener(x -> guide(g, Presets.restore(g, ncpu()), true));
        root.addView(back);
        TextView again = tv("Начать всё сначала", 13, MUTED, false);
        again.setGravity(Gravity.CENTER); again.setPadding(px(8), px(8), px(8), px(8));
        again.setOnClickListener(x -> restartAll(g));
        root.addView(again);
        space(14);
        TextView help = tv("Настройки меняются только у этой игры в GameNative. Сохранения игры и вход в Steam я не трогаю.", 12, MUTED, false);
        help.setGravity(Gravity.CENTER);
        root.addView(help);
        footer();
    }

    /** Сохраняет файл настройки в «Загрузки/Ignyx» и показывает 4 шага для «Import config». */
    private void guide(Presets.Game g, Presets.Variant v, boolean isRestore) {
        String name = saveFile("ignyx-" + g.appId + "-" + v.id + ".json", Presets.fileJson(v), "file_" + v.id);
        if (name == null) return;
        if (!isRestore) prefs.edit().putBoolean("dready_" + g.appId, true).apply();
        String msg = "Файл сохранён: Загрузки → Ignyx → " + name + "\n\n"
            + "1. Откройте GameNative и нажмите на " + g.name + ".\n"
            + "2. Нажмите шестерёнку ⚙ → «Import config».\n"
            + "3. Выберите этот файл. Если GameNative предложит что-то докачать, согласитесь.\n"
            + "4. Вернитесь сюда" + (isRestore ? "." : " и нажмите «ИГРАТЬ».");
        new AlertDialog.Builder(this)
            .setTitle(isRestore ? "Вернуть как было" : "Вставьте настройку в GameNative")
            .setMessage(msg)
            .setPositiveButton("Открыть GameNative", (dd, w) -> openGn())
            .setNegativeButton("Позже", null)
            .show();
        render();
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

    /** Запуск без временных настроек: игра идёт с тем, что вставлено в GameNative. */
    private void launchPlain(Presets.Game g, int deepIdx) {
        Intent i = new Intent(ACTION);
        i.setPackage(GN);
        i.putExtra("app_id", g.appId);
        i.putExtra("game_source", "STEAM");
        // BioShock проверяет, запущен ли Steam («Steam Error: Application load error 0x02»).
        // Штатная опция GameNative «Запустить Steam Client»: на этот запуск поднимаем настоящий Steam.
        i.putExtra("container_config", "{\"launchRealSteam\":true}");
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
            prefs.edit().putInt("dlaunched_" + g.appId, deepIdx).putLong("dat_" + g.appId, System.currentTimeMillis()).apply();
        } catch (ActivityNotFoundException | SecurityException e) {
            toast("GameNative не принял запуск. Обновите GameNative из Play Маркета.");
        }
    }

    private void restartAll(Presets.Game g) {
        new AlertDialog.Builder(this)
            .setTitle("Начать всё сначала?")
            .setMessage("Сначала верните настройки GameNative как были (ссылка ниже на экране) или в GameNative: игра → ⚙ → «Сбросить контейнер». "
                + "Это меняет только настройки, сохранения и Steam не трогает.")
            .setPositiveButton("Уже вернул, начать", (dd, w) -> {
                int id = g.appId;
                SharedPreferences.Editor e = prefs.edit();
                for (String k : new String[]{"idx", "ok", "launched", "result", "sticky", "lastIdx", "didx", "dok", "dlaunched", "dresult", "dready", "dlast"})
                    e.remove(k + "_" + id);
                e.apply();
                render();
            })
            .setNegativeButton("Отмена", null)
            .show();
    }

    // ---------------- действия ----------------
    private void restart(Presets.Game g) {
        Runnable go = () -> {
            prefs.edit().remove("idx_" + g.appId).remove("ok_" + g.appId).remove("launched_" + g.appId)
                .remove("result_" + g.appId).remove("sticky_" + g.appId).apply();
            render();
        };
        if (!prefs.getBoolean("sticky_" + g.appId, false)) { go.run(); return; }
        new AlertDialog.Builder(this)
            .setTitle("Сначала один шаг")
            .setMessage("GameNative мог запомнить последние настройки. Откройте в GameNative эту игру → меню → «Сбросить контейнер». "
                + "Это меняет только настройки, сохранения и Steam не трогает.")
            .setPositiveButton("Сделал", (d, w) -> go.run())
            .setNeutralButton("Открыть GameNative", (d, w) -> openGn())
            .setNegativeButton("Отмена", null)
            .show();
    }

    private void launch(Presets.Game g, int idx) {
        List<Presets.Variant> vars = Presets.ladder(g);
        if (idx < 0 || idx >= vars.size()) return;
        Presets.Variant v = vars.get(idx);
        Intent i = new Intent(ACTION);
        i.setPackage(GN);
        i.putExtra("app_id", g.appId);
        i.putExtra("game_source", "STEAM");
        i.putExtra("container_config", v.json());
        if (!g.args.isEmpty()) i.putExtra("exec_args", g.args);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
            SharedPreferences.Editor e = prefs.edit().putInt("launched_" + g.appId, idx)
                .putLong("at_" + g.appId, System.currentTimeMillis());
            if (v.sticky) e.putBoolean("sticky_" + g.appId, true);
            e.apply();
        } catch (ActivityNotFoundException | SecurityException e) {
            toast("GameNative не принял запуск. Обновите GameNative из Play Маркета.");
        }
    }

    private void pickGame() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(px(20), px(8), px(20), 0);
        final AlertDialog[] dlg = new AlertDialog[1];
        for (Presets.Game k : Presets.KNOWN) {
            TextView t = tv(k.name, 16, TEXT, false); t.setPadding(px(4), px(12), px(4), px(12));
            t.setOnClickListener(v -> { choose(k.appId); if (dlg[0] != null) dlg[0].dismiss(); });
            box.addView(t);
        }
        TextView hint = tv("Другая игра: вставьте ссылку на её страницу в Steam или номер (например 7670)", 13, MUTED, false);
        hint.setPadding(px(4), px(12), px(4), px(4)); box.addView(hint);
        EditText in = new EditText(this); in.setSingleLine(true); in.setTextColor(TEXT); in.setHintTextColor(MUTED);
        in.setHint("store.steampowered.com/app/…"); in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        in.setImeOptions(EditorInfo.IME_ACTION_DONE);
        box.addView(in);
        dlg[0] = new AlertDialog.Builder(this).setTitle("Какая игра?").setView(box)
            .setPositiveButton("Выбрать", null).setNegativeButton("Отмена", null).create();
        dlg[0].setOnShowListener(d -> dlg[0].getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int id = Presets.parseAppId(in.getText().toString());
            if (id == 0) { toast("Не понял номер. Нужна ссылка вида store.steampowered.com/app/7670 или просто число."); return; }
            choose(id); dlg[0].dismiss();
        }));
        dlg[0].show();
    }

    private void choose(int id) { prefs.edit().putInt("game", id).apply(); render(); }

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

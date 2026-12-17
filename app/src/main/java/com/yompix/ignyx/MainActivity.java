package com.yompix.ignyx;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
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
                + "1. GameNative → Настройки → включите «Логи отладки Wine».\n"
                + "2. Здесь нажмите «ЗАНОВО», потом «ИГРАТЬ» и дождитесь вылета.\n"
                + "3. GameNative → Настройки → «Просмотреть журнал отладки игры» → «Сохранить».\n"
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

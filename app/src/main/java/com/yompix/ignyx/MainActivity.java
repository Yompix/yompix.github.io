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
    private int gameId() { return prefs.getInt("game", Presets.KNOWN[0].appId); }
    private Presets.Game game() {
        int id = gameId();
        Presets.Game g = Presets.known(id);
        return g != null ? g : new Presets.Game(id, "Игра Steam №" + id, "", null);
    }
    private int cur(int id) { return prefs.getInt("cur_" + id, 0); }
    private int last(int id) { return prefs.getInt("last_" + id, -1); }
    private int ok(int id) { return prefs.getInt("ok_" + id, -1); }
    private boolean backupDone(int id) { return prefs.getBoolean("bk_" + id, false); }

    private boolean gnInstalled() {
        try { getPackageManager().getPackageInfo(GN, 0); return true; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }

    // ---------------- экран ----------------
    private void render() {
        root.removeAllViews();
        TextView title = tv("Ignyx", 30, TEXT, true); root.addView(title);
        root.addView(tv("Запуск ПК-игр в GameNative одной кнопкой", 14, MUTED, false));
        space(14);

        if (!gnInstalled()) {
            LinearLayout c = card();
            c.addView(tv("GameNative не найден", 17, RED, true));
            c.addView(tv("Ignyx работает вместе с GameNative. Установите его из Play Маркета и войдите в Steam.", 14, TEXT, false));
            space(c, 10);
            c.addView(btn("Открыть GameNative в Play Маркете", true, v -> store()));
            root.addView(c);
            footer();
            return;
        }

        Presets.Game g = game();
        List<Presets.Variant> vars = Presets.ladder(g);
        int id = g.appId, total = vars.size();
        int okIdx = ok(id), lastIdx = last(id), curIdx = Math.min(cur(id), total);

        // --- выбранная игра ---
        LinearLayout gc = card();
        gc.addView(tv("Игра", 12, MUTED, false));
        gc.addView(tv(g.name, 20, TEXT, true));
        gc.addView(tv("Steam №" + id, 12, MUTED, false));
        space(gc, 8);
        gc.addView(btn("Выбрать другую игру", false, v -> pickGame()));
        root.addView(gc); space(12);

        // --- главная кнопка ---
        LinearLayout mc = card();
        if (okIdx >= 0 && okIdx < total) {
            Presets.Variant v = vars.get(okIdx);
            mc.addView(tv("Рабочий вариант найден ✓", 17, GREEN, true));
            mc.addView(tv(v.title, 14, TEXT, false));
            space(mc, 10);
            mc.addView(bigBtn("▶  Играть", v1 -> launch(g, okIdx)));
            space(mc, 8);
            mc.addView(tv("Если в GameNative после выхода нажать «Сохранить», игра будет так запускаться и без Ignyx.", 13, MUTED, false));
            space(mc, 8);
            mc.addView(btn("Искать вариант заново", false, v1 -> { reset(id); render(); }));
        } else if (lastIdx >= 0 && lastIdx < total) {
            mc.addView(tv("Как прошёл вариант " + (lastIdx + 1) + "?", 17, YEL, true));
            mc.addView(tv(vars.get(lastIdx).title, 14, MUTED, false));
            space(mc, 10);
            mc.addView(bigBtn("Вылетела → вариант " + (lastIdx + 2 <= total ? (lastIdx + 2) + " из " + total : "—"), v1 -> next(g, lastIdx, total)));
            space(mc, 8);
            mc.addView(btn("Заработало ✓", true, v1 -> {
                prefs.edit().putInt("ok_" + id, lastIdx).apply();
                savedHint();
                render();
            }));
            space(mc, 8);
            mc.addView(btn("Ещё раз этот же вариант", false, v1 -> launch(g, lastIdx)));
            space(mc, 10);
            mc.addView(tv("Если вылетела: в GameNative на вопрос «Сохранить конфигурацию контейнера?» нажмите «Отменить» — тогда всё вернётся как было.", 13, MUTED, false));
        } else if (curIdx >= total) {
            mc.addView(tv("Все " + total + " вариантов перепробованы", 17, RED, true));
            mc.addView(tv("Значит, дело не в настройках, которые можно поменять снаружи. Что ещё можно сделать бесплатно:\n"
                + "• в GameNative: игра → «Проверить файлы» (если есть) или переустановить игру;\n"
                + "• бесплатная помощь людей в Discord GameNative;\n"
                + "• посмотреть, у кого игра уже работает: gamenative.app/compatibility.", 14, TEXT, false));
            space(mc, 10);
            mc.addView(btn("Начать сначала", true, v1 -> { reset(id); render(); }));
        } else {
            Presets.Variant v = vars.get(curIdx);
            mc.addView(tv("Вариант " + (curIdx + 1) + " из " + total, 13, ACC, true));
            mc.addView(tv(v.title, 18, TEXT, true));
            mc.addView(tv(v.why, 14, MUTED, false));
            space(mc, 12);
            mc.addView(bigBtn("▶  Запустить", v1 -> launch(g, curIdx)));
        }
        root.addView(mc); space(12);

        // --- резерв ---
        LinearLayout bc = card();
        bc.addView(tv(backupDone(id) ? "Резерв настроек ✓" : "Сначала резерв (1 раз на игру)", 16, backupDone(id) ? GREEN : YEL, true));
        bc.addView(tv("Ignyx меняет настройки только на один запуск. Но на всякий случай сохраните, как было сейчас:\n"
            + "1. Откройте GameNative → эту игру.\n"
            + "2. Меню игры (⋮ или ⚙) → «Экспортировать конфигурацию» (Export config).\n"
            + "3. Сохраните файл, например в «Загрузки».\n"
            + "Вернуть: там же «Import config» → этот файл.", 13, TEXT, false));
        space(bc, 8);
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        TextView open = btn("Открыть GameNative", false, v -> openGn());
        TextView done = btn(backupDone(id) ? "Сделано ✓" : "Я сделал", !backupDone(id), v -> { prefs.edit().putBoolean("bk_" + id, true).apply(); render(); });
        row.addView(open, new LinearLayout.LayoutParams(0, -2, 1)); View gap = new View(this); row.addView(gap, new LinearLayout.LayoutParams(px(8), 1));
        row.addView(done, new LinearLayout.LayoutParams(0, -2, 1));
        bc.addView(row);
        root.addView(bc); space(12);

        // --- все варианты ---
        LinearLayout ac = card();
        ac.addView(tv("Все варианты (можно выбрать любой)", 15, TEXT, true));
        for (int i = 0; i < total; i++) {
            final int idx = i; Presets.Variant v = vars.get(i);
            String mark = i == okIdx ? "  ✓" : (i < curIdx || (i <= lastIdx && i != okIdx) ? "  ·  пробовали" : "");
            TextView t = tv((i + 1) + ". " + v.title + mark, 14, i == okIdx ? GREEN : TEXT, false);
            t.setPadding(px(4), px(10), px(4), px(10));
            t.setOnClickListener(x -> launch(g, idx));
            ac.addView(t);
        }
        root.addView(ac); space(12);

        // --- как это работает ---
        LinearLayout hc = card();
        hc.addView(tv("Как это работает", 15, TEXT, true));
        hc.addView(tv("Ignyx передаёт GameNative временные настройки через его официальный вход для запуска игр. "
            + "Сохранения игры и вход в Steam не трогает. Разрешений и интернета Ignyx не просит.\n"
            + "Если игра заработала — выйдите из неё, и на вопрос GameNative нажмите «Сохранить». Если вылетела — «Отменить».\n"
            + "Гарантии нет: некоторые игры пока не идут на видеокартах Mali вообще.", 13, MUTED, false));
        root.addView(hc);
        footer();
    }


    // ---------------- действия ----------------
    private void next(Presets.Game g, int lastIdx, int total) {
        int n = lastIdx + 1;
        prefs.edit().putInt("cur_" + g.appId, n).putInt("last_" + g.appId, -1).apply();
        if (n >= total) { render(); return; }
        launch(g, n);
    }

    private void reset(int id) {
        prefs.edit().remove("cur_" + id).remove("last_" + id).remove("ok_" + id).apply();
    }

    private void launch(Presets.Game g, int idx) {
        if (!backupDone(g.appId)) {
            new AlertDialog.Builder(this)
                .setTitle("Сначала резерв?")
                .setMessage("Один раз сохраните настройки этой игры в GameNative: игра → меню → «Экспортировать конфигурацию». "
                    + "Тогда при любой проблеме всё можно вернуть.\n\nIgnyx меняет настройки только на один запуск, резерв — на всякий случай.")
                .setPositiveButton("Открыть GameNative", (d, w) -> openGn())
                .setNeutralButton("Уже сделал", (d, w) -> { prefs.edit().putBoolean("bk_" + g.appId, true).apply(); doLaunch(g, idx); })
                .setNegativeButton("Без резерва", (d, w) -> doLaunch(g, idx))
                .show();
            return;
        }
        doLaunch(g, idx);
    }

    private void doLaunch(Presets.Game g, int idx) {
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
            SharedPreferences.Editor e = prefs.edit().putInt("last_" + g.appId, idx);
            if (idx >= cur(g.appId)) e.putInt("cur_" + g.appId, idx);
            e.apply();
            toast("Запускаю вариант " + (idx + 1) + ": " + v.title);
        } catch (ActivityNotFoundException | SecurityException e) {
            toast("GameNative не принял запуск. Обновите GameNative из Play Маркета.");
        }
    }

    private void savedHint() {
        new AlertDialog.Builder(this)
            .setTitle("Отлично!")
            .setMessage("Чтобы игра так запускалась и без Ignyx: выйдите из игры, и когда GameNative спросит «Сохранить конфигурацию контейнера?», нажмите «Сохранить».\n\n"
                + "Если уже нажали «Отменить» — ничего страшного, просто запускайте через Ignyx кнопкой «Играть».")
            .setPositiveButton("Понятно", null).show();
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
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}

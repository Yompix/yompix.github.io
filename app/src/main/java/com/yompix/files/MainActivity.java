package com.yompix.files;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.MediaController;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    // ---------- кольори ----------
    static final int BG = 0xFF000000, SURF = 0xFF121418, RAISE = 0xFF1B1E23, LINE = 0xFF24282E, TEXT = 0xFFF2F4F5, MUTED = 0xFF8A9099, ACC = 0xFF5B9BFF, RED = 0xFFFF5C5C, GREEN = 0xFF4FD1A5, SEL = 0xFF16263F;
    private float dp; private SharedPreferences prefs; private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> thumbs = new LruCache<String, Bitmap>(16 * 1024 * 1024) { @Override protected int sizeOf(String k, Bitmap b) { return b.getRowBytes() * b.getHeight(); } };
    private final SimpleDateFormat df = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault());

    // ---------- екрани ----------
    static final int HOME = 0, DIR = 1, LIST = 2, APPS = 3, BIN = 4, WEB = 5, PERM = 6;
    static final class Screen { int type; File dir; String title; List<File> files; int scroll; Screen(int t) { type = t; } }
    private final ArrayDeque<Screen> stack = new ArrayDeque<>();
    private Screen cur;
    private LinearLayout root, topBar, bottomBar; private FrameLayout content; private TextView titleV, subV; private LinearLayout actions;
    private View overlay;   // відкритий переглядач (фото, текст, відео)

    // ---------- вибір і буфер ----------
    private final List<File> items = new ArrayList<>();
    private final Set<File> sel = new LinkedHashSet<>();
    private final List<File> clip = new ArrayList<>(); private boolean clipCut;
    private BaseAdapter adapter; private AbsListView listView;
    private Web web;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("files", MODE_PRIVATE);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(BG);
        topBar = new LinearLayout(this); topBar.setGravity(Gravity.CENTER_VERTICAL); topBar.setPadding(px(4), px(8), px(4), px(8));
        root.addView(topBar, new LinearLayout.LayoutParams(-1, -2));
        content = new FrameLayout(this); root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        bottomBar = new LinearLayout(this); bottomBar.setBackgroundColor(SURF); bottomBar.setVisibility(View.GONE);
        root.addView(bottomBar, new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);
        if (needPermission()) show(new Screen(PERM)); else show(new Screen(HOME));
    }
    @Override protected void onResume() {
        super.onResume();
        if (cur != null && cur.type == PERM && !needPermission()) { stack.clear(); cur = null; show(new Screen(HOME)); }
        else if (cur != null && cur.type == DIR) refresh();
    }
    @Override protected void onDestroy() { super.onDestroy(); if (web != null) web.stop(); bg.shutdownNow(); }

    private int px(float v) { return Math.round(v * dp); }
    private TextView tv(String t, float sp, int color, boolean bold) {
        TextView v = new TextView(this); v.setText(t); v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); return v;
    }
    private GradientDrawable round(int color, float r) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(px(r)); return g; }
    private View iconBtn(String icon, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(this); f.setPadding(px(10), px(10), px(10), px(10));
        f.addView(new Icon(this, icon, TEXT), new FrameLayout.LayoutParams(px(24), px(24)));
        f.setOnClickListener(l); f.setClickable(true); f.setBackgroundDrawable(round(0x00000000, 22)); return f;
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ================= дозволи =================
    private boolean needPermission() {
        if (Build.VERSION.SDK_INT >= 30) return !Api30.allFiles();
        if (Build.VERSION.SDK_INT >= 23) return !Api23.has(this);
        return false;
    }
    @android.annotation.TargetApi(30) private static final class Api30 {
        static boolean allFiles() { return Environment.isExternalStorageManager(); }
        static void ask(Activity a) {
            try { a.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + a.getPackageName()))); }
            catch (Exception e) { a.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
        }
    }
    @android.annotation.TargetApi(23) private static final class Api23 {
        static boolean has(Activity a) { return a.checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE") == PackageManager.PERMISSION_GRANTED; }
        static void ask(Activity a) { a.requestPermissions(new String[]{ "android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE" }, 1); }
    }
    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] r) { if (!needPermission()) { stack.clear(); cur = null; show(new Screen(HOME)); } }

    // ================= навігація =================
    private void show(Screen s) {
        if (cur != null) { if (listView != null) cur.scroll = listView.getFirstVisiblePosition(); stack.push(cur); }
        cur = s; sel.clear(); render();
    }
    private void back() {
        if (overlay != null) { closeOverlay(); return; }
        if (!sel.isEmpty()) { sel.clear(); adapter.notifyDataSetChanged(); updateBars(); return; }
        if (cur != null && cur.type == DIR && cur.dir != null && cur.dir.getParentFile() != null && !isVolumeRoot(cur.dir) && stack.peek() != null && stack.peek().type == DIR) { cur = stack.pop(); render(); return; }
        if (stack.isEmpty()) { finish(); return; }
        cur = stack.pop(); render();
    }
    @Override public void onBackPressed() { back(); }

    private void setTop(String title, String sub, boolean showBack) {
        topBar.removeAllViews();
        if (showBack) topBar.addView(iconBtn("back", v -> back()));
        else { View sp = new View(this); topBar.addView(sp, new LinearLayout.LayoutParams(px(12), 1)); }
        LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL);
        titleV = tv(title, 20, TEXT, true); titleV.setSingleLine(); titleV.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        subV = tv(sub == null ? "" : sub, 12, MUTED, false); subV.setSingleLine(); subV.setEllipsize(TextUtils.TruncateAt.START);
        t.addView(titleV); if (sub != null) t.addView(subV);
        topBar.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        actions = new LinearLayout(this); topBar.addView(actions);
    }
    private void render() {
        content.removeAllViews(); listView = null; adapter = null;
        switch (cur.type) {
            case HOME: renderHome(); break;
            case DIR: renderDir(); break;
            case LIST: renderList(); break;
            case APPS: renderApps(); break;
            case BIN: renderBin(); break;
            case WEB: renderWeb(); break;
            case PERM: renderPerm(); break;
        }
        updateBars();
    }

    // ================= дозвіл (екран) =================
    private void renderPerm() {
        setTop("Файли", null, false);
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(px(24), px(40), px(24), px(24)); l.setGravity(Gravity.CENTER_HORIZONTAL);
        Icon ic = new Icon(this, "folder", ACC); l.addView(ic, new LinearLayout.LayoutParams(px(72), px(72)));
        TextView h = tv("Потрібен доступ до файлів", 22, TEXT, true); h.setGravity(Gravity.CENTER); h.setPadding(0, px(18), 0, px(8)); l.addView(h);
        TextView d = tv("Щоб показувати, копіювати й видаляти ваші файли, застосунку потрібен дозвіл. Файли нікуди не надсилаються.", 15, MUTED, false); d.setGravity(Gravity.CENTER); l.addView(d);
        TextView btn = pillBtn("Надати доступ", true, v -> { if (Build.VERSION.SDK_INT >= 30) Api30.ask(this); else if (Build.VERSION.SDK_INT >= 23) Api23.ask(this); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.topMargin = px(26); l.addView(btn, lp);
        content.addView(l);
    }
    private TextView pillBtn(String t, boolean primary, View.OnClickListener l) {
        TextView b = tv(t, 15, primary ? 0xFF000000 : TEXT, true); b.setGravity(Gravity.CENTER); b.setPadding(px(22), px(12), px(22), px(12));
        GradientDrawable g = round(primary ? TEXT : 0x00000000, 24); if (!primary) g.setStroke(px(1), LINE); b.setBackgroundDrawable(g);
        b.setOnClickListener(l); return b;
    }

    // ================= головна =================
    static final class Vol { File root; String name; boolean primary; }
    private List<Vol> volumes() {
        List<Vol> r = new ArrayList<>();
        Vol p = new Vol(); p.root = Environment.getExternalStorageDirectory(); p.name = "Пам'ять телефона"; p.primary = true; r.add(p);
        if (Build.VERSION.SDK_INT >= 19) {
            File[] ds = Api19.dirs(this);
            for (File d : ds) {
                if (d == null) continue; String s = d.getAbsolutePath(); int i = s.indexOf("/Android/data"); if (i <= 0) continue;
                File rt = new File(s.substring(0, i)); if (rt.getAbsolutePath().equals(p.root.getAbsolutePath())) continue;
                Vol v = new Vol(); v.root = rt; v.name = "SD-карта / USB"; r.add(v);
            }
        }
        return r;
    }
    @android.annotation.TargetApi(19) private static final class Api19 { static File[] dirs(Context c) { return c.getExternalFilesDirs(null); } }
    private boolean isVolumeRoot(File f) { for (Vol v : volumes()) if (v.root.getAbsolutePath().equals(f.getAbsolutePath())) return true; return false; }
    private long[] space(File f) {   // {усього, вільно}
        try {
            StatFs s = new StatFs(f.getAbsolutePath());
            if (Build.VERSION.SDK_INT >= 18) return Api18.space(s);
            @SuppressWarnings("deprecation") long bs = s.getBlockSize(); @SuppressWarnings("deprecation") long t = s.getBlockCount(), a = s.getAvailableBlocks();
            return new long[]{ t * bs, a * bs };
        } catch (Exception e) { return new long[]{ 0, 0 }; }
    }
    @android.annotation.TargetApi(18) private static final class Api18 { static long[] space(StatFs s) { return new long[]{ s.getTotalBytes(), s.getAvailableBytes() }; } }

    private void renderHome() {
        setTop("Файли", null, false);
        actions.addView(iconBtn("search", v -> askSearch(Environment.getExternalStorageDirectory())));
        actions.addView(iconBtn("more", v -> homeMenu()));
        ScrollView sv = new ScrollView(this); LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(px(14), px(4), px(14), px(24)); sv.addView(l);
        // сховища
        for (Vol v : volumes()) {
            long[] sp = space(v.root);
            LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL); card.setPadding(px(16), px(14), px(16), px(16)); card.setBackgroundDrawable(round(SURF, 18));
            LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(new Icon(this, v.primary ? "phone" : "sd", ACC), new LinearLayout.LayoutParams(px(26), px(26)));
            TextView n = tv(v.name, 16, TEXT, true); n.setPadding(px(12), 0, 0, 0); row.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
            TextView fr = tv(sp[0] > 0 ? "вільно " + Ops.size(sp[1]) : "", 13, MUTED, false); row.addView(fr);
            card.addView(row);
            FrameLayout bar = new FrameLayout(this); bar.setBackgroundDrawable(round(RAISE, 4));
            View fill = new View(this); fill.setBackgroundDrawable(round(sp[0] > 0 && sp[1] < sp[0] * 0.1 ? RED : ACC, 4));
            bar.addView(fill, new FrameLayout.LayoutParams(0, px(8)));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, px(8)); bl.topMargin = px(12); card.addView(bar, bl);
            final long[] spf = sp;
            bar.post(() -> { ViewGroup.LayoutParams lp = fill.getLayoutParams(); lp.width = spf[0] > 0 ? (int) (bar.getWidth() * (spf[0] - spf[1]) / (double) spf[0]) : 0; fill.setLayoutParams(lp); });
            TextView used = tv(sp[0] > 0 ? "зайнято " + Ops.size(sp[0] - sp[1]) + " з " + Ops.size(sp[0]) : "", 12, MUTED, false); used.setPadding(0, px(8), 0, 0); card.addView(used);
            final File rt = v.root; card.setOnClickListener(x -> openDir(rt, true));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2); cl.bottomMargin = px(10); l.addView(card, cl);
        }
        // категорії
        l.addView(header("Категорії"));
        String[][] cats = { {"download", "Завантаження"}, {"image", "Зображення"}, {"video", "Відео"}, {"audio", "Аудіо"}, {"doc", "Документи"}, {"zip", "Архіви"},
            {"apk", "APK"}, {"new", "Нові файли"}, {"apps", "Програми"}, {"big", "Великі файли"}, {"bin", "Кошик"}, {"pc", "Доступ з ПК"} };
        int[] colors = { 0xFF5B9BFF, 0xFFFF8A65, 0xFFE57373, 0xFFBA68C8, 0xFF4DB6AC, 0xFFFFB74D, 0xFF81C784, 0xFF64B5F6, 0xFF9575CD, 0xFFF06292, 0xFF90A4AE, 0xFF4FC3F7 };
        LinearLayout grid = new LinearLayout(this); grid.setOrientation(LinearLayout.VERTICAL); grid.setBackgroundDrawable(round(SURF, 18)); grid.setPadding(px(6), px(10), px(6), px(10));
        LinearLayout rowL = null;
        for (int i = 0; i < cats.length; i++) {
            if (i % 4 == 0) { rowL = new LinearLayout(this); grid.addView(rowL); }
            LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setGravity(Gravity.CENTER_HORIZONTAL); c.setPadding(px(2), px(8), px(2), px(8));
            FrameLayout circ = new FrameLayout(this); circ.setBackgroundDrawable(round((colors[i] & 0x00FFFFFF) | 0x26000000, 16)); circ.setPadding(px(11), px(11), px(11), px(11));
            circ.addView(new Icon(this, cats[i][0], colors[i]), new FrameLayout.LayoutParams(px(24), px(24)));
            c.addView(circ);
            TextView t = tv(cats[i][1], 12, TEXT, false); t.setGravity(Gravity.CENTER); t.setPadding(0, px(6), 0, 0); t.setMaxLines(2); c.addView(t);
            final String key = cats[i][0], title = cats[i][1]; c.setOnClickListener(x -> openCategory(key, title));
            rowL.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
        }
        l.addView(grid);
        // обране
        List<File> favs = favorites();
        if (!favs.isEmpty()) {
            l.addView(header("Обране"));
            LinearLayout fl = new LinearLayout(this); fl.setOrientation(LinearLayout.VERTICAL); fl.setBackgroundDrawable(round(SURF, 18));
            for (File f : favs) {
                View r = simpleRow(f.isDirectory() ? "folder" : "star", f.getName().isEmpty() ? f.getAbsolutePath() : f.getName(), f.getAbsolutePath());
                r.setOnClickListener(x -> { if (f.isDirectory()) openDir(f, true); else openFile(f, null); });
                r.setOnLongClickListener(x -> { new AlertDialog.Builder(this).setTitle(f.getName()).setItems(new String[]{ "Прибрати з обраного" }, (d, w) -> { toggleFav(f); render(); }).show(); return true; });
                fl.addView(r);
            }
            l.addView(fl);
        }
        // нещодавні
        List<File> rec = recent();
        if (!rec.isEmpty()) {
            l.addView(header("Нещодавно відкриті"));
            LinearLayout rl = new LinearLayout(this); rl.setOrientation(LinearLayout.VERTICAL); rl.setBackgroundDrawable(round(SURF, 18));
            for (File f : rec) { View r = simpleRow(kindIcon(f), f.getName(), f.getParent()); r.setOnClickListener(x -> openFile(f, null)); rl.addView(r); }
            l.addView(rl);
        }
        content.addView(sv);
    }
    private TextView header(String t) { TextView h = tv(t, 15, TEXT, true); h.setPadding(px(4), px(18), 0, px(10)); return h; }
    private View simpleRow(String icon, String title, String sub) {
        LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(px(14), px(11), px(14), px(11));
        r.addView(new Icon(this, icon, ACC), new LinearLayout.LayoutParams(px(22), px(22)));
        LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL); t.setPadding(px(14), 0, 0, 0);
        TextView a = tv(title, 15, TEXT, false); a.setSingleLine(); a.setEllipsize(TextUtils.TruncateAt.MIDDLE); t.addView(a);
        if (sub != null) { TextView b = tv(sub, 12, MUTED, false); b.setSingleLine(); b.setEllipsize(TextUtils.TruncateAt.START); t.addView(b); }
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1)); r.setClickable(true); return r;
    }
    private void homeMenu() {
        new AlertDialog.Builder(this).setItems(new String[]{ "Показувати приховані файли: " + (prefs.getBoolean("hidden", false) ? "так" : "ні"), "Про застосунок" }, (d, w) -> {
            if (w == 0) { prefs.edit().putBoolean("hidden", !prefs.getBoolean("hidden", false)).apply(); toast(prefs.getBoolean("hidden", false) ? "Приховані файли показуються" : "Приховані файли сховано"); }
            else new AlertDialog.Builder(this).setTitle("Файли " + BuildConfig.VERSION_NAME).setMessage("Файловий менеджер без реклами. Працює з Android 4.1.\n\nЗробив Yompix.").setPositiveButton("OK", null).show();
        }).show();
    }

    // ================= папка =================
    private void openDir(File d, boolean push) {
        Screen s = new Screen(DIR); s.dir = d;
        if (push) show(s); else { cur = s; sel.clear(); render(); }
    }
    private void renderDir() {
        File d = cur.dir;
        setTop(isVolumeRoot(d) ? volName(d) : d.getName(), d.getAbsolutePath(), true);
        actions.addView(iconBtn("search", v -> askSearch(cur.dir)));
        actions.addView(iconBtn(prefs.getBoolean("grid", false) ? "list" : "grid", v -> { prefs.edit().putBoolean("grid", !prefs.getBoolean("grid", false)).apply(); render(); }));
        actions.addView(iconBtn("sort", v -> sortDialog()));
        actions.addView(iconBtn("more", v -> dirMenu()));
        loadDir();
        buildFileList(true);
        if (cur.scroll > 0) listView.setSelection(cur.scroll);
    }
    private String volName(File d) { for (Vol v : volumes()) if (v.root.getAbsolutePath().equals(d.getAbsolutePath())) return v.name; return d.getName(); }
    private void loadDir() {
        items.clear(); File[] k = cur.dir.listFiles();
        boolean hidden = prefs.getBoolean("hidden", false);
        if (k != null) for (File f : k) if (hidden || !f.getName().startsWith(".")) items.add(f);
        sortItems(items);
        subV.setText(items.size() + " · " + cur.dir.getAbsolutePath());
    }
    private void refresh() { if (cur == null) return; if (cur.type == DIR) { loadDir(); sel.retainAll(items); if (adapter != null) adapter.notifyDataSetChanged(); updateBars(); } else render(); }
    private void sortItems(List<File> l) {
        final int by = prefs.getInt("sort", 0); final boolean asc = prefs.getBoolean("asc", true);
        Comparator<File> c = (a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            int r;
            switch (by) {
                case 1: r = Long.compare(a.lastModified(), b.lastModified()); break;
                case 2: r = Long.compare(a.isDirectory() ? 0 : a.length(), b.isDirectory() ? 0 : b.length()); break;
                case 3: r = Ops.ext(a).compareTo(Ops.ext(b)); if (r == 0) r = a.getName().compareToIgnoreCase(b.getName()); break;
                default: r = a.getName().compareToIgnoreCase(b.getName());
            }
            return asc ? r : -r;
        };
        try { Collections.sort(l, c); } catch (Exception ignored) { }
    }
    private void sortDialog() {
        String[] o = { "За назвою", "За датою", "За розміром", "За типом" };
        new AlertDialog.Builder(this).setTitle("Сортування").setSingleChoiceItems(o, prefs.getInt("sort", 0), (d, w) -> { prefs.edit().putInt("sort", w).apply(); d.dismiss(); refresh(); })
            .setPositiveButton(prefs.getBoolean("asc", true) ? "↑ За зростанням" : "↓ За спаданням", (d, w) -> { prefs.edit().putBoolean("asc", !prefs.getBoolean("asc", true)).apply(); refresh(); })
            .setNegativeButton("Закрити", null).show();
    }
    private void dirMenu() {
        boolean fav = favorites().contains(cur.dir);
        String[] o = { "Нова папка", "Новий файл", "Виділити все", fav ? "Прибрати з обраного" : "Додати до обраного", "Властивості папки", "Показувати приховані: " + (prefs.getBoolean("hidden", false) ? "так" : "ні"), "Оновити" };
        new AlertDialog.Builder(this).setItems(o, (d, w) -> {
            switch (w) {
                case 0: askName("Нова папка", "", n -> { File f = new File(cur.dir, n); if (f.exists()) toast("Така вже є"); else if (!f.mkdirs()) toast("Не вдалося створити папку"); refresh(); }); break;
                case 1: askName("Новий файл", "нотатка.txt", n -> { File f = new File(cur.dir, n); try { if (!f.createNewFile()) toast("Такий вже є"); } catch (IOException e) { toast("Не вдалося: " + e.getMessage()); } refresh(); }); break;
                case 2: sel.addAll(items); adapter.notifyDataSetChanged(); updateBars(); break;
                case 3: toggleFav(cur.dir); toast(fav ? "Прибрано з обраного" : "Додано до обраного"); break;
                case 4: properties(Collections.singletonList(cur.dir)); break;
                case 5: prefs.edit().putBoolean("hidden", !prefs.getBoolean("hidden", false)).apply(); refresh(); break;
                case 6: refresh(); break;
            }
        }).show();
    }

    // ================= список файлів (папка, категорія, пошук) =================
    private void buildFileList(boolean inDir) {
        boolean grid = inDir && prefs.getBoolean("grid", false);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public Object getItem(int i) { return items.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup parent) { return grid ? tile(items.get(i), v) : row(items.get(i), v, !inDir); }
        };
        AbsListView lv;
        if (grid) { GridView g = new GridView(this); g.setNumColumns(GridView.AUTO_FIT); g.setColumnWidth(px(104)); g.setStretchMode(GridView.STRETCH_COLUMN_WIDTH); g.setVerticalSpacing(px(6)); g.setPadding(px(8), px(4), px(8), px(8)); lv = g; }
        else { ListView l = new ListView(this); l.setDivider(null); lv = l; }
        lv.setAdapter(null);
        if (lv instanceof ListView) ((ListView) lv).setAdapter(adapter); else ((GridView) lv).setAdapter(adapter);
        lv.setSelector(new android.graphics.drawable.ColorDrawable(0x00000000));
        lv.setOnItemClickListener((p, v, i, id) -> {
            File f = items.get(i);
            if (!sel.isEmpty()) { toggleSel(f); return; }
            if (f.isDirectory()) openDir(f, true); else openFile(f, items);
        });
        lv.setOnItemLongClickListener((p, v, i, id) -> { toggleSel(items.get(i)); return true; });
        listView = lv;
        if (items.isEmpty()) {
            FrameLayout f = new FrameLayout(this); f.addView(lv);
            TextView e = tv(inDir ? "Папка порожня" : "Нічого не знайдено", 15, MUTED, false); e.setGravity(Gravity.CENTER);
            f.addView(e, new FrameLayout.LayoutParams(-1, -1)); content.addView(f);
        } else content.addView(lv);
    }
    private void toggleSel(File f) { if (!sel.remove(f)) sel.add(f); adapter.notifyDataSetChanged(); updateBars(); }

    private View row(File f, View recycled, boolean showPath) {
        LinearLayout r; ImageView th; Icon ic; TextView name, sub; FrameLayout box;
        if (recycled instanceof LinearLayout && recycled.getTag() instanceof Object[]) {
            r = (LinearLayout) recycled; Object[] t = (Object[]) r.getTag(); box = (FrameLayout) t[0]; th = (ImageView) t[1]; ic = (Icon) t[2]; name = (TextView) t[3]; sub = (TextView) t[4];
        } else {
            r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(px(14), px(9), px(14), px(9));
            box = new FrameLayout(this); box.setPadding(px(9), px(9), px(9), px(9));
            ic = new Icon(this, "doc", ACC); box.addView(ic, new FrameLayout.LayoutParams(px(24), px(24)));
            th = new ImageView(this); th.setScaleType(ImageView.ScaleType.CENTER_CROP); box.addView(th, new FrameLayout.LayoutParams(-1, -1));
            r.addView(box, new LinearLayout.LayoutParams(px(42), px(42)));
            LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL); t.setPadding(px(14), 0, 0, 0);
            name = tv("", 15, TEXT, false); name.setSingleLine(); name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            sub = tv("", 12, MUTED, false); sub.setSingleLine(); sub.setEllipsize(TextUtils.TruncateAt.START);
            t.addView(name); t.addView(sub); r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            r.setTag(new Object[]{ box, th, ic, name, sub });
        }
        boolean s = sel.contains(f);
        r.setBackgroundColor(s ? SEL : 0);
        name.setText(f.getName());
        String info = f.isDirectory() ? dirInfo(f) : Ops.size(f.length());
        sub.setText((showPath ? f.getParent() + "  ·  " : "") + info + "  ·  " + df.format(new Date(f.lastModified())));
        bindIcon(f, box, th, ic, s);
        return r;
    }
    private View tile(File f, View recycled) {
        LinearLayout t; FrameLayout box; ImageView th; Icon ic; TextView name;
        if (recycled instanceof LinearLayout && recycled.getTag() instanceof Object[]) { t = (LinearLayout) recycled; Object[] o = (Object[]) t.getTag(); box = (FrameLayout) o[0]; th = (ImageView) o[1]; ic = (Icon) o[2]; name = (TextView) o[3]; }
        else {
            t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL); t.setGravity(Gravity.CENTER_HORIZONTAL); t.setPadding(px(4), px(8), px(4), px(8));
            box = new FrameLayout(this); box.setPadding(px(20), px(20), px(20), px(20));
            ic = new Icon(this, "doc", ACC); box.addView(ic, new FrameLayout.LayoutParams(-1, -1));
            th = new ImageView(this); th.setScaleType(ImageView.ScaleType.CENTER_CROP); box.addView(th, new FrameLayout.LayoutParams(-1, -1));
            t.addView(box, new LinearLayout.LayoutParams(px(84), px(84)));
            name = tv("", 12, TEXT, false); name.setGravity(Gravity.CENTER); name.setMaxLines(2); name.setEllipsize(TextUtils.TruncateAt.MIDDLE); name.setPadding(0, px(6), 0, 0);
            t.addView(name, new LinearLayout.LayoutParams(-1, -2));
            t.setTag(new Object[]{ box, th, ic, name });
        }
        boolean s = sel.contains(f); t.setBackgroundDrawable(round(s ? SEL : 0, 12));
        name.setText(f.getName()); bindIcon(f, box, th, ic, s);
        return t;
    }
    private String dirInfo(File f) { String[] k = f.list(); return k == null ? "папка" : k.length + " " + plural(k.length, "об'єкт", "об'єкти", "об'єктів"); }
    private static String plural(int n, String one, String few, String many) { int m = n % 100, d = n % 10; return m >= 11 && m <= 14 ? many : d == 1 ? one : d >= 2 && d <= 4 ? few : many; }

    static String kind(File f) {
        if (f.isDirectory()) return "folder";
        switch (Ops.ext(f)) {
            case "jpg": case "jpeg": case "png": case "gif": case "webp": case "bmp": case "heic": return "image";
            case "mp4": case "mkv": case "avi": case "mov": case "3gp": case "webm": case "m4v": return "video";
            case "mp3": case "m4a": case "aac": case "ogg": case "wav": case "flac": case "opus": case "amr": return "audio";
            case "zip": case "rar": case "7z": case "tar": case "gz": return "zip";
            case "apk": return "apk";
            case "txt": case "log": case "json": case "xml": case "md": case "csv": case "ini": case "conf": case "cfg": case "html": case "htm": case "js": case "css": case "java": case "kt": case "py": case "sh": case "srt": case "yml": case "yaml": case "properties": return "text";
            case "pdf": case "doc": case "docx": case "xls": case "xlsx": case "ppt": case "pptx": case "odt": case "ods": case "rtf": case "epub": case "fb2": case "djvu": return "doc";
            default: return "other";
        }
    }
    private String kindIcon(File f) { String k = kind(f); return k.equals("text") || k.equals("other") ? "doc" : k; }
    private int kindColor(String k) {
        switch (k) { case "folder": return ACC; case "image": return 0xFFFF8A65; case "video": return 0xFFE57373; case "audio": return 0xFFBA68C8; case "zip": return 0xFFFFB74D; case "apk": return 0xFF81C784; case "doc": return 0xFF4DB6AC; default: return 0xFF90A4AE; }
    }
    private void bindIcon(File f, FrameLayout box, ImageView th, Icon ic, boolean selected) {
        String k = kind(f);
        if (selected) { ic.set("check", 0xFF000000); box.setBackgroundDrawable(round(ACC, 12)); th.setImageDrawable(null); th.setTag(null); return; }
        ic.set(kindIcon(f), kindColor(k)); box.setBackgroundDrawable(round((kindColor(k) & 0x00FFFFFF) | 0x22000000, 12));
        th.setImageDrawable(null);
        if (k.equals("image") || k.equals("video") || k.equals("apk")) {
            final String key = f.getAbsolutePath() + ":" + f.lastModified(); th.setTag(key);
            Bitmap b = thumbs.get(key); if (b != null) { th.setImageBitmap(b); return; }
            bg.execute(() -> {
                Bitmap bm = null;
                try {
                    if (k.equals("image")) bm = decode(f, px(84));
                    else if (k.equals("video")) bm = ThumbnailUtils.createVideoThumbnail(f.getAbsolutePath(), MediaStore.Images.Thumbnails.MINI_KIND);
                    else { Drawable d = apkIcon(f); if (d != null) bm = drawableToBitmap(d, px(48)); }
                } catch (Throwable ignored) { }
                if (bm != null) { thumbs.put(key, bm); final Bitmap fb = bm; ui.post(() -> { if (key.equals(th.getTag())) th.setImageBitmap(fb); }); }
            });
        } else th.setTag(null);
    }
    private static Bitmap decode(File f, int target) {
        BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true; BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        int s = 1; while (o.outWidth / (s * 2) >= target && o.outHeight / (s * 2) >= target) s *= 2;
        o = new BitmapFactory.Options(); o.inSampleSize = s; return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
    }
    private Drawable apkIcon(File f) {
        PackageManager pm = getPackageManager(); PackageInfo pi = pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
        if (pi == null || pi.applicationInfo == null) return null;
        pi.applicationInfo.sourceDir = f.getAbsolutePath(); pi.applicationInfo.publicSourceDir = f.getAbsolutePath();
        return pi.applicationInfo.loadIcon(pm);
    }
    private static Bitmap drawableToBitmap(Drawable d, int size) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); android.graphics.Canvas c = new android.graphics.Canvas(b);
        d.setBounds(0, 0, size, size); d.draw(c); return b;
    }

    // ================= нижні панелі: вибір і вставка =================
    private void updateBars() {
        bottomBar.removeAllViews();
        boolean files = cur != null && (cur.type == DIR || cur.type == LIST);
        if (files && !sel.isEmpty()) {
            titleV.setText("Вибрано: " + sel.size());
            barBtn("copy", "Копіювати", v -> { clip.clear(); clip.addAll(sel); clipCut = false; sel.clear(); adapter.notifyDataSetChanged(); updateBars(); toast("Скопійовано " + clip.size() + ". Відкрийте папку і натисніть «Вставити»."); });
            barBtn("cut", "Вирізати", v -> { clip.clear(); clip.addAll(sel); clipCut = true; sel.clear(); adapter.notifyDataSetChanged(); updateBars(); toast("Вирізано " + clip.size() + ". Відкрийте папку і натисніть «Вставити»."); });
            barBtn("delete", "Видалити", v -> askDelete(new ArrayList<>(sel)));
            if (sel.size() == 1) barBtn("rename", "Назва", v -> rename(sel.iterator().next()));
            barBtn("share", "Надіслати", v -> share(new ArrayList<>(sel)));
            barBtn("more", "Ще", v -> selMenu());
            bottomBar.setVisibility(View.VISIBLE);
        } else if (cur != null && cur.type == DIR && !clip.isEmpty()) {
            if (titleV != null) titleV.setText(isVolumeRoot(cur.dir) ? volName(cur.dir) : cur.dir.getName());
            barBtn("paste", (clipCut ? "Перемістити сюди" : "Вставити сюди") + " (" + clip.size() + ")", v -> paste());
            barBtn("close", "Скасувати", v -> { clip.clear(); updateBars(); });
            bottomBar.setVisibility(View.VISIBLE);
        } else {
            if (titleV != null && cur != null && cur.type == DIR) titleV.setText(isVolumeRoot(cur.dir) ? volName(cur.dir) : cur.dir.getName());
            else if (titleV != null && cur != null && cur.type == LIST) titleV.setText(cur.title);
            bottomBar.setVisibility(View.GONE);
        }
    }
    private void barBtn(String icon, String label, View.OnClickListener l) {
        LinearLayout b = new LinearLayout(this); b.setOrientation(LinearLayout.VERTICAL); b.setGravity(Gravity.CENTER); b.setPadding(px(2), px(9), px(2), px(9));
        b.addView(new Icon(this, icon, TEXT), new LinearLayout.LayoutParams(px(22), px(22)));
        TextView t = tv(label, 11, TEXT, false); t.setPadding(0, px(4), 0, 0); t.setSingleLine(); t.setEllipsize(TextUtils.TruncateAt.END); b.addView(t);
        b.setOnClickListener(l); bottomBar.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
    }
    private void selMenu() {
        final List<File> s = new ArrayList<>(sel);
        boolean oneZip = s.size() == 1 && Ops.ext(s.get(0)).equals("zip");
        List<String> o = new ArrayList<>(Arrays.asList("Стиснути в ZIP", "Властивості", "Виділити все", "Додати до обраного"));
        if (oneZip) o.add(0, "Розпакувати");
        if (s.size() == 1 && s.get(0).isFile()) o.add("Відкрити за допомогою…");
        if (cur.type == LIST && s.size() == 1) o.add("Показати в папці");
        new AlertDialog.Builder(this).setItems(o.toArray(new String[0]), (d, w) -> {
            String c = o.get(w);
            if (c.equals("Розпакувати")) unzipAsk(s.get(0));
            else if (c.equals("Стиснути в ZIP")) zipAsk(s);
            else if (c.equals("Властивості")) properties(s);
            else if (c.equals("Виділити все")) { sel.addAll(items); adapter.notifyDataSetChanged(); updateBars(); }
            else if (c.equals("Додати до обраного")) { for (File f : s) if (!favorites().contains(f)) toggleFav(f); toast("Додано до обраного"); }
            else if (c.equals("Відкрити за допомогою…")) openWith(s.get(0), true);
            else if (c.equals("Показати в папці")) { File p = s.get(0).getParentFile(); if (p != null) openDir(p, true); }
        }).show();
    }

    // ================= дії з файлами =================
    interface NameCb { void ok(String n); }
    private void askName(String title, String init, NameCb cb) {
        EditText e = new EditText(this); e.setText(init); e.setSingleLine(); e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS); e.selectAll();
        int dot = init.lastIndexOf('.'); if (dot > 0) e.setSelection(0, dot);
        FrameLayout f = new FrameLayout(this); f.setPadding(px(20), px(8), px(20), 0); f.addView(e);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(title).setView(f).setPositiveButton("OK", (x, w) -> {
            String n = e.getText().toString().trim();
            if (n.isEmpty() || n.contains("/") || n.equals(".") || n.equals("..")) { toast("Неправильна назва"); return; }
            cb.ok(n);
        }).setNegativeButton("Скасувати", null).create();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE); d.show();
    }
    private void rename(File f) {
        askName("Перейменувати", f.getName(), n -> {
            File t = new File(f.getParentFile(), n);
            if (t.exists()) { toast("Така назва вже є"); return; }
            if (!f.renameTo(t)) toast("Не вдалося перейменувати"); else { renamedRecent(f, t); }
            sel.clear(); refresh();
        });
    }
    private void askDelete(List<File> list) {
        long n = list.size();
        boolean inBin = cur.type == BIN;
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(inBin ? "Видалити назавжди?" : "Видалити " + n + " " + plural((int) n, "об'єкт", "об'єкти", "об'єктів") + "?")
            .setMessage(inBin ? "Відновити буде неможливо." : "Файли перемістяться в «Кошик» — їх можна буде відновити.")
            .setPositiveButton("Видалити", (d, w) -> runTask("Видалення", p -> {
                int i = 0;
                for (File f : list) { if (!p.step(f.getName(), i++, list.size())) break; if (inBin) { Ops.delete(f); binRemoveIndex(f); } else toBin(f); }
                return null;
            }, () -> { sel.clear(); refresh(); }))
            .setNegativeButton("Скасувати", null);
        if (!inBin) b.setNeutralButton("Назавжди", (d, w) -> runTask("Видалення", p -> { int i = 0; for (File f : list) { if (!p.step(f.getName(), i++, list.size())) break; Ops.delete(f); } return null; }, () -> { sel.clear(); refresh(); }));
        b.show();
    }
    private void paste() {
        final File dest = cur.dir; final List<File> src = new ArrayList<>(clip); final boolean cut = clipCut;
        for (File f : src) if (f.isDirectory() && (dest.getAbsolutePath() + "/").startsWith(f.getAbsolutePath() + "/")) { toast("Не можна вставити папку саму в себе"); return; }
        runTask(cut ? "Переміщення" : "Копіювання", p -> {
            long total = 0; for (File f : src) total += Ops.totalSize(f);
            long[] done = { 0 };
            for (File f : src) {
                File t = (f.getParentFile() != null && f.getParentFile().getAbsolutePath().equals(dest.getAbsolutePath()) && cut) ? null : Ops.free(dest, f.getName());
                if (t == null) continue;
                if (cut) Ops.move(f, t, done, total, p); else Ops.copy(f, t, done, total, p);
            }
            return null;
        }, () -> { if (cut) clip.clear(); refresh(); });
    }
    interface Task { String run(Ops.Progress p) throws Exception; }
    @SuppressWarnings("deprecation")
    private void runTask(String title, Task t, Runnable done) {
        final ProgressDialog pd = new ProgressDialog(this); pd.setTitle(title); pd.setMessage("…"); pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL); pd.setMax(1000); pd.setCancelable(false);
        final boolean[] cancel = { false };
        pd.setButton(ProgressDialog.BUTTON_NEGATIVE, "Скасувати", (d, w) -> cancel[0] = true);
        pd.show();
        bg.execute(() -> {
            String err = null, msg = null;
            final long[] last = { 0 };
            try {
                msg = t.run((name, d, tot) -> {
                    long now = System.currentTimeMillis();
                    if (now - last[0] > 120) { last[0] = now; final int v = tot > 0 ? (int) (d * 1000 / tot) : 0; final String info = name + (tot > 0 && tot > 1000 ? "\n" + Ops.size(d) + " з " + Ops.size(tot) : ""); ui.post(() -> { pd.setProgress(v); pd.setMessage(info); }); }
                    return !cancel[0];
                });
            } catch (Exception e) { err = e.getMessage(); }
            final String fe = err, fm = msg;
            ui.post(() -> { try { pd.dismiss(); } catch (Exception ignored) { } if (fe != null) toast("Помилка: " + fe); else if (fm != null) toast(fm); if (done != null) done.run(); });
        });
    }
    private void zipAsk(List<File> s) {
        String def = (s.size() == 1 ? s.get(0).getName().replaceAll("\\.[^.]+$", "") : "архів") + ".zip";
        File base = s.get(0).getParentFile();
        askName("Стиснути в ZIP", def, n -> { if (!n.toLowerCase(Locale.US).endsWith(".zip")) n += ".zip"; final File out = Ops.free(base, n);
            runTask("Стискання", p -> { Ops.zip(s, out, p); return "Готово: " + out.getName(); }, () -> { sel.clear(); refresh(); }); });
    }
    private void unzipAsk(File z) {
        String folder = z.getName().replaceAll("\\.zip$", "");
        new AlertDialog.Builder(this).setTitle(z.getName()).setItems(new String[]{ "Розпакувати в папку «" + folder + "»", "Розпакувати сюди", "Переглянути вміст" }, (d, w) -> {
            if (w == 2) { List<String> l = Ops.zipList(z); new AlertDialog.Builder(this).setTitle(z.getName()).setItems(l.toArray(new String[0]), null).setPositiveButton("Закрити", null).show(); return; }
            final File out = w == 0 ? Ops.free(z.getParentFile(), folder) : z.getParentFile();
            runTask("Розпакування", p -> { out.mkdirs(); Ops.unzip(z, out, p); return "Розпаковано"; }, () -> { sel.clear(); if (cur.type == DIR) refresh(); else openDir(out, true); });
        }).show();
    }
    private void properties(List<File> s) {
        final TextView t = tv("Рахую…", 15, TEXT, false); t.setPadding(px(22), px(14), px(22), px(8)); t.setTextIsSelectable(true);
        new AlertDialog.Builder(this).setTitle(s.size() == 1 ? s.get(0).getName() : "Вибрано: " + s.size()).setView(t).setPositiveButton("Закрити", null).show();
        bg.execute(() -> {
            StringBuilder sb = new StringBuilder(); long size = 0; int files = 0, dirs = 0;
            for (File f : s) { size += Ops.totalSize(f); if (f.isDirectory()) { dirs++; int[] c = Ops.count(f); files += c[0]; dirs += c[1]; } else files++; }
            if (s.size() == 1) {
                File f = s.get(0);
                sb.append("Шлях: ").append(f.getAbsolutePath()).append("\n\n");
                sb.append("Тип: ").append(f.isDirectory() ? "папка" : FP.mime(f)).append("\n");
                sb.append("Змінено: ").append(df.format(new Date(f.lastModified()))).append("\n");
                sb.append("Можна читати: ").append(f.canRead() ? "так" : "ні").append(", змінювати: ").append(f.canWrite() ? "так" : "ні").append("\n");
                if (f.getName().startsWith(".")) sb.append("Прихований файл\n");
            }
            sb.append("Розмір: ").append(Ops.size(size)).append(" (").append(String.format(Locale.US, "%,d", size)).append(" байт)\n");
            if (dirs > 0 || s.size() > 1) sb.append("Містить: ").append(files).append(" файлів, ").append(dirs).append(" папок\n");
            if (s.size() == 1 && s.get(0).isFile() && s.get(0).length() < 500L * 1024 * 1024) sb.append("MD5: ").append(Ops.md5(s.get(0))).append("\n");
            final String r = sb.toString(); ui.post(() -> t.setText(r));
        });
    }

    // ================= відкриття файлів =================
    private Uri uriFor(File f) { return Build.VERSION.SDK_INT >= 24 ? FP.uri(f) : Uri.fromFile(f); }
    private void openFile(File f, List<File> siblings) {
        addRecent(f);
        String k = kind(f);
        if (k.equals("image")) { List<File> imgs = new ArrayList<>(); if (siblings != null) for (File x : siblings) if (kind(x).equals("image")) imgs.add(x); if (imgs.isEmpty()) imgs.add(f); viewImages(imgs, Math.max(0, imgs.indexOf(f))); return; }
        if (k.equals("text") && f.length() < 3 * 1024 * 1024) { editText(f); return; }
        if (k.equals("audio")) { playAudio(f); return; }
        if (k.equals("video")) { playVideo(f); return; }
        if (Ops.ext(f).equals("zip")) { unzipAsk(f); return; }
        if (k.equals("apk")) { installApk(f); return; }
        openWith(f, false);
    }
    private void openWith(File f, boolean chooser) {
        Intent i = new Intent(Intent.ACTION_VIEW); i.setDataAndType(uriFor(f), FP.mime(f)); i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(chooser ? Intent.createChooser(i, "Відкрити за допомогою") : i); }
        catch (Exception e) {
            Intent any = new Intent(Intent.ACTION_VIEW); any.setDataAndType(uriFor(f), "*/*"); any.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try { startActivity(Intent.createChooser(any, "Немає програми для цього типу. Спробувати:")); } catch (Exception e2) { toast("Немає програми, щоб відкрити цей файл"); }
        }
    }
    private void installApk(File f) {
        PackageManager pm = getPackageManager(); PackageInfo pi = pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
        String info = pi != null ? "Версія " + pi.versionName + "\nПакет: " + pi.packageName : "Не вдалося прочитати APK";
        String label = f.getName();
        if (pi != null && pi.applicationInfo != null) { pi.applicationInfo.sourceDir = f.getAbsolutePath(); pi.applicationInfo.publicSourceDir = f.getAbsolutePath(); label = String.valueOf(pi.applicationInfo.loadLabel(pm)); }
        new AlertDialog.Builder(this).setTitle(label).setMessage(info + "\nРозмір: " + Ops.size(f.length())).setPositiveButton("Встановити", (d, w) -> {
            Intent i = new Intent(Intent.ACTION_VIEW); i.setDataAndType(uriFor(f), "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            try { startActivity(i); } catch (Exception e) { toast("Не вдалося відкрити встановлення: " + e.getMessage()); }
        }).setNeutralButton("Надіслати", (d, w) -> share(Collections.singletonList(f))).setNegativeButton("Закрити", null).show();
    }
    private void share(List<File> s) {
        List<File> fl = new ArrayList<>(); for (File f : s) if (f.isFile()) fl.add(f);
        if (fl.isEmpty()) { toast("Надсилати можна лише файли (папки — стисніть у ZIP)"); return; }
        Intent i;
        if (fl.size() == 1) { i = new Intent(Intent.ACTION_SEND); i.setType(FP.mime(fl.get(0))); i.putExtra(Intent.EXTRA_STREAM, uriFor(fl.get(0))); i.setClipData(ClipData.newRawUri("", uriFor(fl.get(0)))); }
        else {
            i = new Intent(Intent.ACTION_SEND_MULTIPLE); i.setType("*/*"); ArrayList<Uri> us = new ArrayList<>(); ClipData cd = null;
            for (File f : fl) { Uri u = uriFor(f); us.add(u); if (cd == null) cd = ClipData.newRawUri("", u); else cd.addItem(new ClipData.Item(u)); }
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, us); i.setClipData(cd);
        }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(i, "Надіслати")); } catch (Exception e) { toast("Немає програм для надсилання"); }
    }

    // ---------- переглядачі ----------
    private void setOverlay(View v) { closeOverlay(); overlay = v; ((ViewGroup) root.getParent()).addView(v, new FrameLayout.LayoutParams(-1, -1)); }
    private void closeOverlay() {
        if (overlay == null) return;
        Object stop = overlay.getTag(); if (stop instanceof Runnable) ((Runnable) stop).run();
        ((ViewGroup) overlay.getParent()).removeView(overlay); overlay = null;
    }
    private LinearLayout overlayTop(String title, View... right) {
        LinearLayout t = new LinearLayout(this); t.setGravity(Gravity.CENTER_VERTICAL); t.setBackgroundColor(0xCC000000); t.setPadding(px(4), px(8), px(4), px(8));
        t.addView(iconBtn("close", v -> back()));
        TextView n = tv(title, 16, TEXT, true); n.setSingleLine(); n.setEllipsize(TextUtils.TruncateAt.MIDDLE); t.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
        for (View r : right) t.addView(r);
        return t;
    }
    private void viewImages(final List<File> imgs, int start) {
        final int[] idx = { start };
        FrameLayout f = new FrameLayout(this); f.setBackgroundColor(Color.BLACK);
        final ZoomView zv = new ZoomView(this); f.addView(zv, new FrameLayout.LayoutParams(-1, -1));
        final TextView title = tv("", 16, TEXT, true);
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL); top.setBackgroundColor(0x99000000); top.setPadding(px(4), px(8), px(4), px(8));
        top.addView(iconBtn("close", v -> back())); title.setSingleLine(); title.setEllipsize(TextUtils.TruncateAt.MIDDLE); top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(iconBtn("share", v -> share(Collections.singletonList(imgs.get(idx[0])))));
        top.addView(iconBtn("info", v -> properties(Collections.singletonList(imgs.get(idx[0])))));
        top.addView(iconBtn("delete", v -> { File cf = imgs.get(idx[0]); new AlertDialog.Builder(this).setTitle("Видалити фото?").setMessage("Воно переміститься в «Кошик».").setPositiveButton("Видалити", (d, w) -> {
            toBin(cf); imgs.remove(idx[0]); if (imgs.isEmpty()) { back(); refresh(); return; } idx[0] = Math.min(idx[0], imgs.size() - 1); showImg(zv, title, imgs, idx[0]); }).setNegativeButton("Скасувати", null).show(); }));
        f.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        zv.swipe = dir -> { int n = idx[0] + dir; if (n >= 0 && n < imgs.size()) { idx[0] = n; showImg(zv, title, imgs, n); } };
        f.setTag((Runnable) () -> refresh());
        setOverlay(f); showImg(zv, title, imgs, start);
    }
    private void showImg(ZoomView zv, TextView title, List<File> imgs, int i) {
        File f = imgs.get(i); title.setText((i + 1) + "/" + imgs.size() + "  " + f.getName());
        int max = Math.max(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels);
        bg.execute(() -> { Bitmap b = null; try { b = decode(f, max / 2); } catch (Throwable ignored) { } final Bitmap fb = b; ui.post(() -> { if (fb != null) zv.set(fb); else toast("Не вдалося відкрити фото"); }); });
    }
    private void editText(File f) {
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setBackgroundColor(BG);
        final EditText e = new EditText(this); e.setTypeface(Typeface.MONOSPACE); e.setTextSize(14); e.setTextColor(TEXT); e.setGravity(Gravity.TOP); e.setBackgroundColor(BG);
        e.setPadding(px(14), px(10), px(14), px(10)); e.setHorizontallyScrolling(false);
        final String[] orig = { "" };
        l.addView(overlayTop(f.getName(), iconBtn("save", v -> {
            try (Writer w = new OutputStreamWriter(new FileOutputStream(f), "UTF-8")) { w.write(e.getText().toString()); orig[0] = e.getText().toString(); toast("Збережено"); }
            catch (IOException ex) { toast("Не вдалося зберегти: " + ex.getMessage()); }
        })));
        ScrollView sv = new ScrollView(this); sv.setFillViewport(true); sv.addView(e); l.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setOverlay(l);
        bg.execute(() -> {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) { char[] buf = new char[8192]; int n; while ((n = r.read(buf)) > 0) sb.append(buf, 0, n); }
            catch (IOException ex) { sb.append("Не вдалося прочитати: ").append(ex.getMessage()); }
            final String s = sb.toString(); ui.post(() -> { e.setText(s); orig[0] = s; });
        });
    }
    private void playAudio(File f) {
        final MediaPlayer mp = new MediaPlayer();
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(px(22), px(18), px(22), px(10));
        final TextView time = tv("0:00 / 0:00", 13, MUTED, false); final SeekBar sb = new SeekBar(this);
        final Icon play = new Icon(this, "pause", TEXT);
        FrameLayout pb = new FrameLayout(this); pb.setBackgroundDrawable(round(RAISE, 30)); pb.setPadding(px(16), px(16), px(16), px(16)); pb.addView(play, new FrameLayout.LayoutParams(px(28), px(28)));
        LinearLayout c = new LinearLayout(this); c.setGravity(Gravity.CENTER); c.addView(pb); c.setPadding(0, px(14), 0, px(8));
        l.addView(sb); l.addView(time); l.addView(c);
        final Runnable[] tick = new Runnable[1];
        AlertDialog d = new AlertDialog.Builder(this).setTitle(f.getName()).setView(l).setNegativeButton("Закрити", null).create();
        d.setOnDismissListener(x -> { ui.removeCallbacks(tick[0]); try { mp.release(); } catch (Exception ignored) { } });
        tick[0] = () -> { try { if (mp.isPlaying()) { sb.setProgress(mp.getCurrentPosition()); time.setText(mmss(mp.getCurrentPosition()) + " / " + mmss(mp.getDuration())); } } catch (Exception ignored) { } ui.postDelayed(tick[0], 300); };
        pb.setOnClickListener(v -> { try { if (mp.isPlaying()) { mp.pause(); play.set("play", TEXT); } else { mp.start(); play.set("pause", TEXT); } } catch (Exception ignored) { } });
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) try { mp.seekTo(p); } catch (Exception ignored) { } }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        try { mp.setDataSource(f.getAbsolutePath()); mp.prepare(); sb.setMax(mp.getDuration()); mp.start(); mp.setOnCompletionListener(x -> play.set("play", TEXT)); d.show(); ui.post(tick[0]); }
        catch (Exception e) { mp.release(); openWith(f, false); }
    }
    private static String mmss(int ms) { int s = ms / 1000; return (s / 60) + ":" + String.format(Locale.US, "%02d", s % 60); }
    private void playVideo(File f) {
        FrameLayout l = new FrameLayout(this); l.setBackgroundColor(Color.BLACK);
        final VideoView vv = new VideoView(this); l.addView(vv, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        l.addView(overlayTop(f.getName()), new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        MediaController mc = new MediaController(this); mc.setAnchorView(vv); vv.setMediaController(mc);
        vv.setVideoPath(f.getAbsolutePath());
        vv.setOnErrorListener((mp, w, x) -> { back(); openWith(f, false); return true; });
        vv.setOnPreparedListener(mp -> vv.start());
        l.setTag((Runnable) vv::stopPlayback);
        setOverlay(l);
    }

    // ================= категорії, пошук, великі файли =================
    private void openCategory(String key, String title) {
        switch (key) {
            case "download": openDir(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), true); return;
            case "apps": show(new Screen(APPS)); return;
            case "bin": show(new Screen(BIN)); return;
            case "pc": show(new Screen(WEB)); return;
        }
        final Screen s = new Screen(LIST); s.title = title; s.files = null; show(s);
        bg.execute(() -> {
            List<File> r = new ArrayList<>();
            File rootDir = Environment.getExternalStorageDirectory();
            final long weekAgo = System.currentTimeMillis() - 7L * 24 * 3600 * 1000;
            if (key.equals("big")) {
                Ops.walk(rootDir, f -> f.length() > 50L * 1024 * 1024, r, 5000, 0);
                for (Vol v : volumes()) if (!v.primary) Ops.walk(v.root, f -> f.length() > 50L * 1024 * 1024, r, 5000, 0);
                Collections.sort(r, (a, b) -> Long.compare(b.length(), a.length()));
                if (r.size() > 300) r = new ArrayList<>(r.subList(0, 300));
            } else {
                boolean ok = queryMedia(key, weekAgo, r);
                if (!ok) {   // запасний варіант — обхід папок
                    final String k2 = key;
                    Ops.walk(rootDir, f -> k2.equals("new") ? f.lastModified() > weekAgo : matches(k2, f), r, 5000, 0);
                }
                Collections.sort(r, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            }
            final List<File> fr = r;
            ui.post(() -> { s.files = fr; if (cur == s) render(); });
        });
    }
    private boolean matches(String key, File f) {
        String k = kind(f);
        switch (key) {
            case "image": return k.equals("image"); case "video": return k.equals("video"); case "audio": return k.equals("audio");
            case "doc": return k.equals("doc") || Ops.ext(f).equals("txt"); case "zip": return k.equals("zip"); case "apk": return k.equals("apk");
            default: return false;
        }
    }
    private boolean queryMedia(String key, long weekAgo, List<File> out) {
        Uri u = MediaStore.Files.getContentUri("external");
        String sel; String[] args = null;
        switch (key) {
            case "image": sel = MediaStore.Files.FileColumns.MEDIA_TYPE + "=" + MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE; break;
            case "video": sel = MediaStore.Files.FileColumns.MEDIA_TYPE + "=" + MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO; break;
            case "audio": sel = MediaStore.Files.FileColumns.MEDIA_TYPE + "=" + MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO; break;
            case "new": sel = MediaStore.Files.FileColumns.DATE_MODIFIED + ">" + (weekAgo / 1000); break;
            default: sel = null;
        }
        if (sel == null) {   // документи, архіви, APK — за розширенням
            String[] exts = key.equals("doc") ? new String[]{ "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "rtf", "txt", "epub", "fb2", "djvu" }
                : key.equals("zip") ? new String[]{ "zip", "rar", "7z", "tar", "gz" } : new String[]{ "apk" };
            StringBuilder sb = new StringBuilder(); args = new String[exts.length];
            for (int i = 0; i < exts.length; i++) { if (i > 0) sb.append(" OR "); sb.append(MediaStore.Files.FileColumns.DATA).append(" LIKE ?"); args[i] = "%." + exts[i]; }
            sel = sb.toString();
        }
        try (Cursor c = getContentResolver().query(u, new String[]{ MediaStore.Files.FileColumns.DATA }, sel, args, MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC")) {
            if (c == null) return false;
            while (c.moveToNext() && out.size() < 5000) { String p = c.getString(0); if (p == null) continue; File f = new File(p); if (f.isFile()) out.add(f); }
            return true;
        } catch (Exception e) { return false; }
    }
    private void askSearch(File where) {
        askName("Пошук у «" + (isVolumeRoot(where) ? volName(where) : where.getName()) + "»", "", q -> {
            final Screen s = new Screen(LIST); s.title = "Пошук: " + q; show(s);
            bg.execute(() -> { List<File> r = new ArrayList<>(); Ops.search(where, q.toLowerCase(Locale.getDefault()), r, 2000, prefs.getBoolean("hidden", false), 0); ui.post(() -> { s.files = r; if (cur == s) render(); }); });
        });
    }
    private void renderList() {
        setTop(cur.title, null, true);
        if (cur.files == null) {
            LinearLayout l = new LinearLayout(this); l.setGravity(Gravity.CENTER); l.setOrientation(LinearLayout.VERTICAL);
            android.widget.ProgressBar pb = new android.widget.ProgressBar(this); l.addView(pb);
            TextView t = tv("Шукаю файли…", 14, MUTED, false); t.setPadding(0, px(12), 0, 0); l.addView(t);
            content.addView(l); return;
        }
        items.clear(); items.addAll(cur.files);
        long total = 0; for (File f : items) total += f.length();
        subV.setText(items.size() + " " + plural(items.size(), "файл", "файли", "файлів") + " · " + Ops.size(total));
        if (subV.getParent() == null) ((LinearLayout) titleV.getParent()).addView(subV);
        buildFileList(false);
    }

    // ================= програми =================
    static final class AppItem { String label, pkg, ver, apk; long size; boolean system; ApplicationInfo ai; }
    private void renderApps() {
        setTop("Програми", "завантажую…", true);
        final boolean sys = prefs.getBoolean("sysApps", false);
        actions.addView(iconBtn("more", v -> { prefs.edit().putBoolean("sysApps", !prefs.getBoolean("sysApps", false)).apply(); render(); toast(prefs.getBoolean("sysApps", false) ? "Показано й системні" : "Лише встановлені вами"); }));
        final ListView lv = new ListView(this); lv.setDivider(null); content.addView(lv);
        bg.execute(() -> {
            PackageManager pm = getPackageManager(); List<AppItem> list = new ArrayList<>();
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                boolean isSys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0 && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                if (isSys && !sys) continue;
                AppItem a = new AppItem(); a.ai = ai; a.pkg = ai.packageName; a.label = String.valueOf(ai.loadLabel(pm)); a.apk = ai.sourceDir; a.system = isSys;
                a.size = ai.sourceDir != null ? new File(ai.sourceDir).length() : 0;
                try { a.ver = pm.getPackageInfo(ai.packageName, 0).versionName; } catch (Exception e) { a.ver = ""; }
                list.add(a);
            }
            Collections.sort(list, (x, y) -> x.label.compareToIgnoreCase(y.label));
            ui.post(() -> {
                if (cur.type != APPS) return;
                subV.setText(list.size() + " " + plural(list.size(), "програма", "програми", "програм") + (sys ? " (з системними)" : ""));
                lv.setAdapter(new BaseAdapter() {
                    @Override public int getCount() { return list.size(); }
                    @Override public Object getItem(int i) { return list.get(i); }
                    @Override public long getItemId(int i) { return i; }
                    @Override public View getView(int i, View v, ViewGroup p) {
                        AppItem a = list.get(i);
                        LinearLayout r = new LinearLayout(MainActivity.this); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(px(14), px(9), px(14), px(9));
                        ImageView iv = new ImageView(MainActivity.this); r.addView(iv, new LinearLayout.LayoutParams(px(42), px(42)));
                        Bitmap cached = thumbs.get("app:" + a.pkg); if (cached != null) iv.setImageBitmap(cached);
                        else { iv.setTag(a.pkg); bg.execute(() -> { try { Bitmap b = drawableToBitmap(a.ai.loadIcon(getPackageManager()), px(42)); thumbs.put("app:" + a.pkg, b); ui.post(() -> { if (a.pkg.equals(iv.getTag())) iv.setImageBitmap(b); }); } catch (Throwable ignored) { } }); }
                        LinearLayout t = new LinearLayout(MainActivity.this); t.setOrientation(LinearLayout.VERTICAL); t.setPadding(px(14), 0, 0, 0);
                        TextView n = tv(a.label, 15, TEXT, false); n.setSingleLine(); t.addView(n);
                        TextView s = tv((a.ver == null ? "" : a.ver + "  ·  ") + Ops.size(a.size) + (a.system ? "  ·  системна" : ""), 12, MUTED, false); s.setSingleLine(); t.addView(s);
                        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
                        return r;
                    }
                });
                lv.setOnItemClickListener((pp, v, i, id) -> appMenu(list.get(i)));
            });
        });
    }
    private void appMenu(AppItem a) {
        new AlertDialog.Builder(this).setTitle(a.label).setItems(new String[]{ "Відкрити", "Зберегти APK у «Завантаження»", "Надіслати APK", "Інформація про програму", "Видалити програму" }, (d, w) -> {
            switch (w) {
                case 0: Intent li = getPackageManager().getLaunchIntentForPackage(a.pkg); if (li != null) startActivity(li); else toast("Цю програму не можна відкрити"); break;
                case 1: case 2: {
                    final File out = Ops.free(new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "APK"), (a.label + " " + (a.ver == null ? "" : a.ver)).replaceAll("[\\\\/:*?\"<>|]", "_").trim() + ".apk");
                    final boolean send = w == 2;
                    runTask("Збереження APK", p -> { out.getParentFile().mkdirs(); long[] dn = { 0 }; Ops.copy(new File(a.apk), out, dn, new File(a.apk).length(), p); return send ? null : "Збережено: Download/APK/" + out.getName(); }, () -> { if (send && out.exists()) share(Collections.singletonList(out)); });
                    break;
                }
                case 3: try { startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.pkg))); } catch (Exception ignored) { } break;
                case 4: try { startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + a.pkg))); } catch (Exception e) { toast("Не вдалося"); } break;
            }
        }).show();
    }

    // ================= кошик =================
    private File binDir() { File b = new File(Environment.getExternalStorageDirectory(), ".Файли-кошик"); b.mkdirs(); return b; }
    private File binIndex() { return new File(binDir(), ".index"); }
    private List<String[]> binEntries() {   // {ім'я в кошику, звідки, коли}
        List<String[]> r = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(binIndex()), "UTF-8"))) { String l; while ((l = br.readLine()) != null) { String[] p = l.split("\t"); if (p.length >= 3) r.add(p); } }
        catch (IOException ignored) { }
        return r;
    }
    private void saveBin(List<String[]> es) {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(binIndex()), "UTF-8")) { for (String[] e : es) w.write(e[0] + "\t" + e[1] + "\t" + e[2] + "\n"); } catch (IOException ignored) { }
    }
    private synchronized void toBin(File f) {
        File b = binDir();
        if (!f.getAbsolutePath().startsWith(Environment.getExternalStorageDirectory().getAbsolutePath())) { Ops.delete(f); return; }   // SD-карта: кошик лише в пам'яті телефона
        String name = System.currentTimeMillis() + "_" + f.getName(); File t = new File(b, name);
        if (f.renameTo(t)) { List<String[]> es = binEntries(); es.add(new String[]{ name, f.getAbsolutePath(), String.valueOf(System.currentTimeMillis()) }); saveBin(es); }
        else Ops.delete(f);
    }
    private synchronized void binRemoveIndex(File f) { List<String[]> es = binEntries(); for (int i = es.size() - 1; i >= 0; i--) if (es.get(i)[0].equals(f.getName())) es.remove(i); saveBin(es); }
    private void renderBin() {
        setTop("Кошик", null, true);
        List<String[]> es = binEntries();
        items.clear(); for (String[] e : es) { File f = new File(binDir(), e[0]); if (f.exists()) items.add(f); }
        Collections.reverse(items);
        actions.addView(iconBtn("delete", v -> { if (items.isEmpty()) return; new AlertDialog.Builder(this).setTitle("Очистити кошик?").setMessage("Усі файли в кошику буде видалено назавжди.").setPositiveButton("Очистити", (d, w) ->
            runTask("Очищення", p -> { File[] all = binDir().listFiles(); if (all != null) for (File f : all) if (!f.getName().equals(".index")) Ops.delete(f); saveBin(new ArrayList<>()); return "Кошик очищено"; }, this::render)).setNegativeButton("Скасувати", null).show(); }));
        long total = 0; for (File f : items) total += Ops.totalSize(f);
        subV.setText(items.size() + " · " + Ops.size(total)); ((LinearLayout) titleV.getParent()).addView(subV);
        ListView lv = new ListView(this); lv.setDivider(null); listView = lv;
        adapter = new BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public Object getItem(int i) { return items.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup p) {
                File f = items.get(i); String from = "";
                for (String[] e : es) if (e[0].equals(f.getName())) from = e[1];
                View r = row(f, v, false);
                TextView name = (TextView) ((Object[]) r.getTag())[3], sub = (TextView) ((Object[]) r.getTag())[4];
                name.setText(f.getName().replaceFirst("^\\d+_", "")); sub.setText("звідки: " + from);
                return r;
            }
        };
        lv.setAdapter(adapter);
        lv.setOnItemClickListener((pp, v, i, id) -> {
            File f = items.get(i); String from = null; for (String[] e : es) if (e[0].equals(f.getName())) from = e[1];
            final String orig = from;
            new AlertDialog.Builder(this).setTitle(f.getName().replaceFirst("^\\d+_", "")).setMessage(orig == null ? "" : "Було: " + orig).setPositiveButton("Відновити", (d, w) -> {
                if (orig == null) return; File target = new File(orig); if (target.exists()) target = Ops.free(target.getParentFile(), target.getName());
                if (target.getParentFile() != null) target.getParentFile().mkdirs();
                if (f.renameTo(target)) { binRemoveIndex(f); toast("Відновлено: " + target.getAbsolutePath()); } else toast("Не вдалося відновити");
                render();
            }).setNeutralButton("Видалити назавжди", (d, w) -> { Ops.delete(f); binRemoveIndex(f); render(); }).setNegativeButton("Закрити", null).show();
        });
        if (items.isEmpty()) { TextView e = tv("Кошик порожній.\nВидалені файли зберігаються тут, доки ви не очистите кошик.", 15, MUTED, false); e.setGravity(Gravity.CENTER); e.setPadding(px(30), 0, px(30), 0); content.addView(e, new FrameLayout.LayoutParams(-1, -1)); }
        else content.addView(lv);
    }

    // ================= доступ з ПК =================
    private String wifiIp() {
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            int a = wm.getConnectionInfo().getIpAddress();
            if (a != 0) return (a & 255) + "." + (a >> 8 & 255) + "." + (a >> 16 & 255) + "." + (a >>> 24);
        } catch (Exception ignored) { }
        try {   // точка доступу або інший інтерфейс
            for (java.net.NetworkInterface ni : Collections.list(java.net.NetworkInterface.getNetworkInterfaces()))
                for (java.net.InetAddress ad : Collections.list(ni.getInetAddresses()))
                    if (!ad.isLoopbackAddress() && ad instanceof java.net.Inet4Address && ad.isSiteLocalAddress()) return ad.getHostAddress();
        } catch (Exception ignored) { }
        return null;
    }
    private void renderWeb() {
        setTop("Доступ з ПК", null, true);
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(px(22), px(24), px(22), px(22)); l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.addView(new Icon(this, "pc", web != null && web.running() ? GREEN : ACC), new LinearLayout.LayoutParams(px(64), px(64)));
        boolean on = web != null && web.running(); String ip = wifiIp();
        TextView h = tv(on ? "Відкрийте на комп'ютері:" : "Файли телефона — у браузері комп'ютера", 18, TEXT, true); h.setGravity(Gravity.CENTER); h.setPadding(0, px(16), 0, px(10)); l.addView(h);
        if (on) {
            TextView addr = tv(ip == null ? "немає Wi-Fi" : "http://" + ip + ":" + Web.PORT + "/?k=" + web.key, 20, GREEN, true); addr.setGravity(Gravity.CENTER); addr.setTextIsSelectable(true);
            addr.setBackgroundDrawable(round(SURF, 14)); addr.setPadding(px(16), px(14), px(16), px(14)); l.addView(addr);
            TextView d = tv("Комп'ютер має бути в тій самій Wi-Fi мережі. Можна завантажувати файли з телефона і надсилати на телефон. Поки відкрито цей екран, телефон не засинає.", 14, MUTED, false); d.setGravity(Gravity.CENTER); d.setPadding(0, px(14), 0, 0); l.addView(d);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            TextView d = tv("Телефон і комп'ютер мають бути в одній Wi-Fi мережі. Нічого встановлювати на комп'ютер не треба — лише браузер.", 14, MUTED, false); d.setGravity(Gravity.CENTER); l.addView(d);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.topMargin = px(24);
        l.addView(pillBtn(on ? "Вимкнути" : "Увімкнути", !on, v -> {
            if (web != null && web.running()) { web.stop(); web = null; }
            else { if (wifiIp() == null) { toast("Підключіться до Wi-Fi"); return; } web = new Web(Environment.getExternalStorageDirectory()); if (!web.start()) { toast("Порт " + Web.PORT + " зайнятий"); web = null; } }
            render();
        }), lp);
        ScrollView sv = new ScrollView(this); sv.addView(l); content.addView(sv);
    }

    // ================= обране і нещодавні =================
    private List<File> favorites() { List<File> r = new ArrayList<>(); for (String s : prefs.getString("favs", "").split("\n")) if (!s.isEmpty() && new File(s).exists()) r.add(new File(s)); return r; }
    private void toggleFav(File f) {
        List<String> l = new ArrayList<>(Arrays.asList(prefs.getString("favs", "").split("\n"))); l.remove("");
        if (!l.remove(f.getAbsolutePath())) l.add(f.getAbsolutePath());
        prefs.edit().putString("favs", TextUtils.join("\n", l)).apply();
    }
    private List<File> recent() { List<File> r = new ArrayList<>(); for (String s : prefs.getString("recent", "").split("\n")) if (!s.isEmpty() && new File(s).exists()) r.add(new File(s)); return r; }
    private void addRecent(File f) {
        List<String> l = new ArrayList<>(Arrays.asList(prefs.getString("recent", "").split("\n"))); l.remove(""); l.remove(f.getAbsolutePath()); l.add(0, f.getAbsolutePath());
        while (l.size() > 10) l.remove(l.size() - 1);
        prefs.edit().putString("recent", TextUtils.join("\n", l)).apply();
    }
    private void renamedRecent(File a, File b) {
        String s = prefs.getString("recent", "").replace(a.getAbsolutePath(), b.getAbsolutePath()), fv = prefs.getString("favs", "").replace(a.getAbsolutePath(), b.getAbsolutePath());
        prefs.edit().putString("recent", s).putString("favs", fv).apply();
    }
}

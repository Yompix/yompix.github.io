package com.yompix.ignyx;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Наборы временных настроек для GameNative.
 * Чистая Java без Android, чтобы можно было проверить на компьютере.
 *
 * GameNative принимает их через свой официальный вход app.gamenative.LAUNCH_GAME
 * (поле container_config). Они живут только на один запуск: после выхода из игры
 * GameNative сам спрашивает «Сохранить или Отменить».
 */
public final class Presets {
    private Presets() { }

    /** Игра: Steam-номер, название, параметры запуска, путь к exe в обход лаунчера (если есть). */
    public static final class Game {
        public final int appId; public final String name, args, directExe;
        public Game(int appId, String name, String args, String directExe) {
            this.appId = appId; this.name = name; this.args = args == null ? "" : args; this.directExe = directExe;
        }
    }

    /** Игры, для которых есть свои исправления. Остальные — через ссылку или номер Steam. */
    public static final Game[] KNOWN = {
        // Оригинал: DX9 надёжнее, чем DX10, особенно не на компьютере (PCGamingWiki: -dx9)
        new Game(7670, "BioShock", "-dx9 -nointro", null),
        // Remastered запускает 2K-лаунчер, который в Wine часто падает. Сама игра — Build/Final/BioshockHD.exe (PCGamingWiki)
        new Game(409710, "BioShock Remastered", "-nointro", "Build/Final/BioshockHD.exe"),
        new Game(8850, "BioShock 2", "", null),
        new Game(409720, "BioShock 2 Remastered", "", null),
        new Game(8870, "BioShock Infinite", "", null),
    };

    public static Game known(int appId) {
        for (Game g : KNOWN) if (g.appId == appId) return g;
        return null;
    }

    /** Достаёт номер игры из ссылки Steam (…/app/7670/…) или из просто числа. 0 — не понял. */
    public static int parseAppId(String s) {
        if (s == null) return 0;
        s = s.trim();
        if (s.isEmpty() || s.length() > 300) return 0;
        Matcher m = Pattern.compile("/app/(\\d{1,9})(?:\\D|$)").matcher(s);
        String num = null;
        if (m.find()) num = m.group(1);
        else if (s.matches("\\d{1,9}")) num = s;
        if (num == null) return 0;
        try { int v = Integer.parseInt(num); return v > 0 ? v : 0; } catch (NumberFormatException e) { return 0; }
    }

    // ---------- настройки видеообёртки ----------
    // Полная строка, как у самого GameNative (без "version=", его GameNative добавляет сам).
    static String dx(String version, boolean async) {
        return version + ",framerate=0,maxDeviceMemory=0,async=" + (async ? 1 : 0) + ",asyncCache=0"
            + ",vkd3dVersion=2.14.1,vkd3dLevel=12_1,ddrawrapper=none,csmt=3"
            + ",gpuName=NVIDIA GeForce GTX 480,videoMemorySize=2048,strict_shader_math=1"
            + ",OffscreenRenderingMode=fbo,renderer=gl";
    }

    /** Один вариант настроек. sticky = GameNative может оставить это у себя, и обратно через запуск не вернуть. */
    public static final class Variant {
        public final String id, title;
        public final boolean sticky;
        final Map<String, Object> cfg = new LinkedHashMap<>();
        Variant(String id, String title, boolean sticky) { this.id = id; this.title = title; this.sticky = sticky; }
        Variant put(String k, Object v) { cfg.put(k, v); return this; }
        public Map<String, Object> config() { return cfg; }
        public String json() { return toJson(cfg); }
    }

    /**
     * Лестница способов. Порядок важен: GameNative часто сам записывает временные настройки к себе,
     * а некоторые из них (WineD3D, настоящий Steam) запуском уже не отменить. Поэтому сначала всё,
     * что меняется туда-обратно (варианты DXVK, размер экрана), и только потом «липкие».
     * Видеодрайвер, ядра и службы не трогаем вовсе.
     */
    public static List<Variant> ladder(Game g) {
        List<Variant> list = new ArrayList<>();
        String hd = "1280x720";
        String exe = g != null ? g.directExe : null;

        list.add(base(new Variant("dxvk", "обычный DXVK", false), hd, exe)
            .put("dxwrapper", "dxvk").put("dxwrapperConfig", dx("async-1.10.3", true)));
        list.add(base(new Variant("dxvk_sync", "DXVK без спешки", false), hd, exe)
            .put("dxwrapper", "dxvk").put("dxwrapperConfig", dx("async-1.10.3", false)));
        list.add(base(new Variant("dxvk_sarek", "DXVK для слабых видеокарт", false), hd, exe)
            .put("dxwrapper", "dxvk").put("dxwrapperConfig", dx("1.11.1-sarek", false)));
        list.add(base(new Variant("dxvk24", "новый DXVK", false), hd, exe)
            .put("dxwrapper", "dxvk").put("dxwrapperConfig", dx("2.4.1-gplasync", true)));
        list.add(base(new Variant("wined3d", "WineD3D", true), hd, exe)
            .put("dxwrapper", "wined3d").put("dxwrapperConfig", dx("async-1.10.3", true)));
        list.add(base(new Variant("wined3d_low", "WineD3D, малый экран", true), "1024x768", exe)
            .put("dxwrapper", "wined3d").put("dxwrapperConfig", dx("async-1.10.3", true))
            .put("videoMemorySize", "1024"));
        list.add(base(new Variant("dxvk_alsa", "DXVK, другой звук", true), hd, exe)
            .put("dxwrapper", "dxvk").put("dxwrapperConfig", dx("async-1.10.3", false))
            .put("audioDriver", "alsa"));
        list.add(base(new Variant("dxvk_4core", "DXVK, 4 ядра", true), hd, exe)
            .put("dxwrapper", "dxvk").put("dxwrapperConfig", dx("async-1.10.3", false))
            .put("audioDriver", "alsa").put("cpuList", "4,5,6,7").put("cpuListWoW64", "4,5,6,7"));
        list.add(base(new Variant("realsteam", "через настоящий Steam", true), hd, exe)
            .put("dxwrapper", "wined3d").put("dxwrapperConfig", dx("async-1.10.3", true))
            .put("launchRealSteam", true));
        return list;
    }

    private static Variant base(Variant v, String screen, String exe) {
        v.put("screenSize", screen);
        if (exe != null) v.put("executablePath", exe);
        return v;
    }

    // ---------- простой JSON без библиотек ----------
    static String toJson(Map<String, Object> m) {
        StringBuilder b = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : m.entrySet()) {
            if (!first) b.append(',');
            first = false;
            b.append(q(e.getKey())).append(':');
            Object v = e.getValue();
            if (v instanceof Boolean || v instanceof Integer) b.append(v);
            else b.append(q(String.valueOf(v)));
        }
        return b.append('}').toString();
    }

    static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c);
            }
        }
        return b.append('"').toString();
    }
}

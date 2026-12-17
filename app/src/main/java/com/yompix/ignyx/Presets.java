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

    /** Один вариант настроек. */
    public static final class Variant {
        public final String id, title, why;
        final Map<String, Object> cfg = new LinkedHashMap<>();
        Variant(String id, String title, String why) { this.id = id; this.title = title; this.why = why; }
        Variant put(String k, Object v) { cfg.put(k, v); return this; }
        public Map<String, Object> config() { return cfg; }
        public String json() { return toJson(cfg); }
    }

    /** Лестница вариантов для игры: от самого мягкого к самому «упрощённому». */
    public static List<Variant> ladder(Game g) {
        List<Variant> list = new ArrayList<>();
        String hd = "1280x720";

        list.add(new Variant("soft", "Как в GameNative + исправления для игры",
            "Настройки GameNative не трогаю, только размер экрана и свои параметры запуска игры.")
            .put("screenSize", hd).put("startupSelection", 2));

        if (g != null && g.directExe != null) {
            list.add(new Variant("nolauncher", "Без лаунчера 2K",
                "Запускаю саму игру, а не лаунчер 2K, который часто падает.")
                .put("screenSize", hd).put("startupSelection", 2).put("executablePath", g.directExe));
        }

        list.add(new Variant("wined3d", "WineD3D (через OpenGL)",
            "Другой способ рисовать графику. Старые игры на DirectX 9 на Mali часто идут так лучше.")
            .put("screenSize", hd).put("startupSelection", 2)
            .put("dxwrapper", "wined3d").put("dxwrapperConfig", dx("async-1.10.3", true)));

        list.add(new Variant("dxvk110", "DXVK 1.10.3 без спешки",
            "Старый проверенный DXVK, без асинхронной сборки шейдеров. Медленнее, но стабильнее.")
            .put("screenSize", hd).put("startupSelection", 2)
            .put("dxwrapper", "dxvk").put("dxwrapperConfig", dx("async-1.10.3", false)));

        list.add(new Variant("realsteam", "С настоящим Steam",
            "Игра запускается через настоящий клиент Steam. Помогает, когда вылет из-за защиты Steam. Грузится дольше.")
            .put("screenSize", hd).put("startupSelection", 2).put("launchRealSteam", true));

        list.add(new Variant("dxvk24", "Новый DXVK 2.4.1",
            "Новее, лучше для игр на DirectX 10 и 11 (Remastered, Infinite).")
            .put("screenSize", hd).put("startupSelection", 2)
            .put("dxwrapper", "dxvk").put("dxwrapperConfig", dx("2.4.1-gplasync", true)));

        list.add(new Variant("minimum", "Минимум нагрузки",
            "Меньше экран, 4 ядра, меньше видеопамяти и WineD3D. Последний шанс для капризных старых игр.")
            .put("screenSize", "1024x768").put("startupSelection", 2)
            .put("cpuList", "0,1,2,3").put("cpuListWoW64", "0,1,2,3").put("videoMemorySize", "1024")
            .put("dxwrapper", "wined3d").put("dxwrapperConfig", dx("async-1.10.3", true)));

        list.add(new Variant("wrapper", "Другой видеодрайвер-обёртка",
            "Другая прослойка к видеодрайверу Mali. Пробую последним: GameNative может запомнить её сам, поэтому важен резерв.")
            .put("screenSize", hd).put("startupSelection", 2).put("graphicsDriver", "Wrapper-leegao"));

        return list;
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

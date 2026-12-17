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
        list.add(base(new Variant("dxvk_alsa", "DXVK, другой звук", true), hd, exe)
            .put("dxwrapper", "dxvk").put("dxwrapperConfig", dx("async-1.10.3", false))
            .put("audioDriver", "alsa"));
        list.add(base(new Variant("dxvk_4core", "DXVK, 4 ядра", true), hd, exe)
            .put("dxwrapper", "dxvk").put("dxwrapperConfig", dx("async-1.10.3", false))
            .put("audioDriver", "alsa").put("cpuList", "4,5,6,7").put("cpuListWoW64", "4,5,6,7"));
        list.add(base(new Variant("wined3d", "WineD3D", true), hd, exe)
            .put("dxwrapper", "wined3d").put("dxwrapperConfig", dx("async-1.10.3", true)));
        list.add(base(new Variant("wined3d_low", "WineD3D, малый экран", true), "1024x768", exe)
            .put("dxwrapper", "wined3d").put("dxwrapperConfig", dx("async-1.10.3", true))
            .put("videoMemorySize", "1024"));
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

    // ---------- этап 2: глубокие настройки через «Import config» GameNative ----------
    // Это постоянные настройки игры в GameNative (как если менять их руками в «Редактировать контейнер»).
    // GameNative сам проверяет файл и сам докачивает недостающее (Proton, DXVK).
    // Каждый файл полный, поэтому не зависит от того, что осталось от прошлых попыток.

    static final String WINE92 = "wine-9.2-x86_64"; // уже стоит у GameNative (его выбрала «известная конфигурация»)
    // GameNative сам кладёт OpenAL Soft в Windows, если видит эту строку (wincomponents/openal).
    static final String OPENAL = "WINEDLLOVERRIDES=openal32=native,builtin";
    static final String PROTON11 = "proton-11.0-3-arm64ec-2", PROTON9 = "proton-9.0-arm64ec", PROTON9X64 = "proton-9.0-x86_64";
    static final String WINCOMP = "direct3d=1,directsound=1,directinput8=0,directinput=0,directmusic=0,directshow=0,directplay=0,vcrun2010=1,wmdecoder=1,opengl=0,vcrun2005=1"; // vcrun2005: нужен старым играм (BioShock), GameNative сам его ставит в известной конфигурации
    // Видеокарта, которую видит игра. Старые игры не знают телефонных Mali и могут падать на проверке.
    static final String NV = "06c0:10de:NVIDIA GeForce GTX 480";
    // Переменные GameNative по умолчанию (как в Container.DEFAULT_ENV_VARS). Нужны, чтобы «вернуть как было».
    static final String ENV_DEFAULT = "WRAPPER_MAX_IMAGE_COUNT=0 ZINK_DESCRIPTORS=lazy ZINK_DEBUG=compact MESA_SHADER_CACHE_DISABLE=false MESA_SHADER_CACHE_MAX_SIZE=512MB mesa_glthread=true WINEESYNC=1 MESA_VK_WSI_PRESENT_MODE=mailbox TU_DEBUG=noconform VKD3D_SHADER_MODEL=6_0 PULSE_LATENCY_MSEC=144";
    // Для Mali: без переменных Adreno/Turnip и Zink и без принудительного mailbox (он перебивал fifo).
    static final String ENV_MALI = "WINEESYNC=1 MESA_SHADER_CACHE_DISABLE=false MESA_SHADER_CACHE_MAX_SIZE=512MB PULSE_LATENCY_MSEC=144";
    // По журналу с POCO X7 Pro: драйвер Mali отдаёт Vulkan 1.2, а GameNative выставлял 1.3.
    static final String VK_MALI = "1.2";

    static String dxFull(String version, boolean async, int memMb, boolean spoof) {
        return "version=" + version + ",framerate=0,maxDeviceMemory=" + memMb + ",async=" + (async ? 1 : 0) + ",asyncCache=0"
            + ",vkd3dVersion=2.14.1,vkd3dLevel=12_1,ddrawrapper=none,csmt=3"
            + ",gpuName=NVIDIA GeForce GTX 480,videoMemorySize=2048,strict_shader_math=1"
            + ",OffscreenRenderingMode=fbo,renderer=gl" + (spoof ? ",customDevice=" + NV : "");
    }

    static String gdc(String present, int memMb, String bcn) { return gdc(VK_MALI, present, memMb, bcn); }

    static String gdc(String vk, String present, int memMb, String bcn) {
        return "vulkanVersion=" + vk + ",version=System,blacklistedExtensions=,maxDeviceMemory=" + memMb + ",presentMode=" + present
            + ",syncFrame=0,disablePresentWait=0,resourceType=auto,bcnEmulation=" + bcn
            + ",bcnEmulationType=compute,bcnEmulationCache=1,gpuName=Device";
    }

    static String cpus(int n, boolean wow) {
        StringBuilder b = new StringBuilder();
        for (int i = wow ? n / 2 : 0; i < n; i++) { if (b.length() > 0) b.append(','); b.append(i); }
        return b.toString();
    }

    private static Variant full(String id, String title, Game g, int ncpu, String wine, String emu, String driver, String dxcfg, String gcfg) {
        Variant v = new Variant(id, title, true)
            .put("containerVariant", "bionic").put("wineVersion", wine).put("emulator", emu)
            .put("dxwrapper", "dxvk").put("dxwrapperConfig", dxcfg)
            .put("graphicsDriver", driver).put("graphicsDriverConfig", gcfg)
            .put("envVars", ENV_MALI).put("audioDriver", "pulseaudio").put("launchRealSteam", true).put("startupSelection", 1)
            .put("videoMemorySize", "2048").put("wincomponents", WINCOMP)
            .put("cpuList", cpus(ncpu, false)).put("cpuListWoW64", cpus(ncpu, true));
        if (g != null && !g.args.isEmpty()) v.put("execArgs", g.args);
        if (g != null && g.directExe != null) v.put("executablePath", g.directExe);
        return v;
    }

    /** Глубокие способы для телефонов с Mali. От самого вероятного к самому тяжёлому. */
    public static List<Variant> deep(Game g, int ncpu) {
        List<Variant> list = new ArrayList<>();
        // 1.6: всё вместе по журналу запуска с POCO X7 Pro (игра уже рисовала кадры и закрывалась).
        // Wine, который у GameNative уже стоит и дошёл до кадров; точная математика x87 (старый Unreal);
        // Vulkan 1.2 как у драйвера Mali; 1 ГБ видеопамяти (32-битной игре меньше риск нехватки адресов);
        // свой OpenAL (звук BioShock на OpenAL, встроенный в Wine на телефоне ему не на что опереться); настоящий Steam.
        String dx1g = dxFull("async-1.10.3", true, 1024, true).replace("videoMemorySize=2048", "videoMemorySize=1024");
        list.add(full("d_combo", "всё вместе: точный процессор, Vulkan 1.2, свой звук, 1 ГБ", g, ncpu, WINE92, "FEXCore", "Wrapper-gamenative", dx1g, gdc("fifo", 1024, "auto"))
            .put("fexcorePreset", "COMPATIBILITY").put("wow64Mode", true).put("videoMemorySize", "1024")
            .put("envVars", ENV_MALI + " " + OPENAL));
        // Встроенный Wine GameNative называет wine-9.2-x86_64, но «Import config» не находит его в списке
        // и показывает «компоненты недоступны». Без этой строки GameNative просто оставляет текущий Wine.
        list.get(0).cfg.remove("wineVersion");
        String spoof = dxFull("async-1.10.3", true, 2048, true);
        String mali = gdc("fifo", 2048, "auto");
        list.add(full("d_nv", "игра видит видеокарту NVIDIA, память 2 ГБ", g, ncpu, PROTON11, "FEXCore", "Wrapper-gamenative", spoof, mali)
            .put("fexcorePreset", "INTERMEDIATE"));
        list.add(full("d_fexsafe", "то же + точный режим процессора", g, ncpu, PROTON11, "FEXCore", "Wrapper-gamenative", spoof, mali)
            .put("fexcorePreset", "STABILITY"));
        list.add(full("d_box64", "другой переводчик процессора (Box64)", g, ncpu, PROTON11, "Box64", "Wrapper-gamenative", spoof, mali)
            .put("box64Version", "0.4.2").put("box64Preset", "STABILITY"));
        list.add(full("d_p9", "старый Proton 9", g, ncpu, PROTON9, "FEXCore", "Wrapper-gamenative", spoof, mali)
            .put("fexcorePreset", "STABILITY"));
        list.add(full("d_x64", "Proton 9 x86-64, всё через Box64", g, ncpu, PROTON9X64, "Box64", "Wrapper-gamenative", spoof, mali)
            .put("box64Version", "0.4.2").put("box64Preset", "STABILITY"));
        list.add(full("d_x64w", "то же + другой видеодрайвер", g, ncpu, PROTON9X64, "Box64", "Wrapper", spoof, gdc("fifo", 2048, "full"))
            .put("box64Version", "0.4.2").put("box64Preset", "STABILITY"));
        return list;
    }

    /** Как было у GameNative на Mali по умолчанию. */
    public static Variant restore(Game g, int ncpu) {
        return full("restore", "как было", g, ncpu, PROTON11, "FEXCore", "Wrapper-gamenative",
                dxFull("async-1.10.3", true, 0, false), gdc("1.3", "mailbox", 0, "auto"))
            .put("envVars", ENV_DEFAULT).put("launchRealSteam", false).put("fexcorePreset", "INTERMEDIATE").put("box64Version", "0.4.2").put("box64Preset", "PERFORMANCE");
    }

    /** Файл для «Import config»: тот же JSON, но по строкам, чтобы его можно было прочитать глазами. */
    public static String fileJson(Variant v) {
        StringBuilder b = new StringBuilder("{\n");
        int i = 0;
        for (Map.Entry<String, Object> e : v.cfg.entrySet()) {
            b.append("  ").append(q(e.getKey())).append(": ");
            Object x = e.getValue();
            if (x instanceof Boolean || x instanceof Integer) b.append(x); else b.append(q(String.valueOf(x)));
            b.append(++i < v.cfg.size() ? ",\n" : "\n");
        }
        return b.append("}\n").toString();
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

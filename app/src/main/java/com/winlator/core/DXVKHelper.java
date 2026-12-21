package com.winlator.core;

import android.content.Context;

import com.winlator.core.envvars.EnvVars;
import com.winlator.xenvironment.ImageFs;

import java.io.File;

public class DXVKHelper {
    public static final String DEFAULT_CONFIG = "version="+DefaultVersion.DXVK+",framerate=0,maxDeviceMemory=0";

    public static KeyValueSet parseConfig(Object config) {
        String data = config != null && !config.toString().isEmpty() ? config.toString() : DEFAULT_CONFIG;
        return new KeyValueSet(data);
    }

    public static void setEnvVars(Context context, KeyValueSet config, EnvVars envVars) {
        ImageFs imageFs = ImageFs.find(context);
        envVars.put("DXVK_STATE_CACHE_PATH", "/data/data/com.yompix.ignyxplay/files/imagefs"+ImageFs.CACHE_PATH);
        envVars.put("DXVK_LOG_LEVEL", "none");

        File rootDir = ImageFs.find(context).getRootDir();
        File dxvkConfigFile = new File(imageFs.config_path+"/dxvk.conf");

        // DXVK reads DXVK_CONFIG as "key = value" entries separated by ';' (README: "; is used as a
        // separator"; a key must start with a letter). The old value was wrapped in quotes and separated by
        // newlines, so DXVK dropped it as one broken line and none of these options ever took effect.
        // Nothing is set when no option is set, so a default config behaves exactly as before. The
        // dxvk-async 1.10.3 build reads no DXVK_CONFIG at all (only DXVK_CONFIG_FILE).
        java.util.List<String> entries = new java.util.ArrayList<>();
        String maxDeviceMemory = config.get("maxDeviceMemory");
        if (!maxDeviceMemory.isEmpty() && !maxDeviceMemory.equals("0")) {
            entries.add("dxgi.maxDeviceMemory = "+maxDeviceMemory);
            entries.add("dxgi.maxSharedMemory = "+maxDeviceMemory);
        }

        String maxFeatureLevel = config.get("maxFeatureLevel");
        if (!maxFeatureLevel.isEmpty() && !maxFeatureLevel.equals("0")) {
            entries.add("d3d11.maxFeatureLevel = "+maxFeatureLevel);
            envVars.put("DXVK_FEATURE_LEVEL", maxFeatureLevel);
        }


        String framerate = config.get("framerate");
        if (!framerate.isEmpty() && !framerate.equals("0")) {
            envVars.put("DXVK_FRAME_RATE", framerate);
        }
        String customDevice = config.get("customDevice");
        if (customDevice.contains(":")) {
            String[] parts = customDevice.split(":");
            if (parts.length >= 3) {
                // ';' separates entries, so it cannot be part of a value; '"' would end the quoted name early.
                String desc = parts[2].replace(";", " ").replace("\"", "");
                entries.add("dxgi.customDeviceId = " + parts[0]);
                entries.add("dxgi.customVendorId = " + parts[1]);
                entries.add("d3d9.customDeviceId = " + parts[0]);
                entries.add("d3d9.customVendorId = " + parts[1]);
                entries.add("dxgi.customDeviceDesc = \"" + desc + "\"");
                entries.add("d3d9.customDeviceDesc = \"" + desc + "\"");
            }
        }
        if (config.getBoolean("constantBufferRangeCheck")) {
            entries.add("d3d11.constantBufferRangeCheck = True");
        }

        String numCompilerThreads = config.get("numCompilerThreads");
        if (!numCompilerThreads.isEmpty() && !numCompilerThreads.equals("0")) {
            entries.add("dxvk.numCompilerThreads = "+numCompilerThreads);
        }

        String async = config.get("async");
        if (!async.isEmpty() && !async.equals("0"))
            envVars.put("DXVK_ASYNC", "1");

        String asyncCache = config.get("asyncCache");
        if (!asyncCache.isEmpty() && !asyncCache.equals("0"))
            envVars.put("DXVK_GPLASYNCCACHE", "1");


        File configFile = new File(rootDir + ImageFs.CONFIG_PATH+"/dxvk.conf");
        envVars.put("DXVK_CONFIG_FILE", configFile.getPath());
        if (entries.isEmpty()) envVars.remove("DXVK_CONFIG");
        else envVars.put("DXVK_CONFIG", String.join("; ", entries));
        // Ignyx Play: DXVK builds that ignore DXVK_CONFIG (the default dxvk-async 1.10.3) still read the
        // file named by DXVK_CONFIG_FILE, so the same options also go there, in a block of the app's own.
        syncAppBlock(configFile, entries);
    }

    static final String APP_BLOCK_BEGIN = "# Ignyx Play: options from the app's DXVK settings (begin)";
    static final String APP_BLOCK_END = "# Ignyx Play: options from the app's DXVK settings (end)";

    /**
     * Keeps the app's block at the end of dxvk.conf in step with [entries]: added or rewritten when an
     * option is set, removed when none is. Lines outside the block (a game fix, the player's own) are
     * kept as they are; a later line wins in DXVK, so the app's options apply over older ones. With no
     * option set and no block in the file, nothing is written at all, so default games see no change.
     */
    static void syncAppBlock(File file, java.util.List<String> entries) {
        try {
            if (java.nio.file.Files.isSymbolicLink(file.toPath())) return;
            String old = file.isFile()
                ? new String(java.nio.file.Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8)
                : "";
            if (old.length() > 256 * 1024) return;
            String next = withAppBlock(old, entries);
            if (next.equals(old)) return;
            File dir = file.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return;
            File tmp = new File(file.getPath() + ".ignyx-tmp");
            java.nio.file.Files.write(tmp.toPath(), next.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (!tmp.renameTo(file)) tmp.delete();
        } catch (Exception e) {
            timber.log.Timber.w(e, "dxvk.conf: app options not written");
        }
    }

    /** [text] with the app's block removed and, when [entries] has options, written again at the end. */
    static String withAppBlock(String text, java.util.List<String> entries) {
        StringBuilder rest = new StringBuilder();
        boolean inBlock = false;
        for (String line : text.split("\n", -1)) {
            String t = line.trim();
            if (t.equals(APP_BLOCK_BEGIN)) { inBlock = true; continue; }
            if (t.equals(APP_BLOCK_END)) { inBlock = false; continue; }
            if (!inBlock) rest.append(line).append('\n');
        }
        String kept = rest.toString();
        // split(-1) gave one extra empty piece for the text's own end: drop the newline added for it.
        if (kept.endsWith("\n")) kept = kept.substring(0, kept.length() - 1);
        if (entries.isEmpty()) return kept;
        StringBuilder out = new StringBuilder(kept);
        if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
        out.append(APP_BLOCK_BEGIN).append('\n');
        for (String e : entries) out.append(e).append('\n');
        out.append(APP_BLOCK_END).append('\n');
        return out.toString();
    }

    public static void setVKD3DEnvVars(Context context, KeyValueSet config, EnvVars envVars) {
        String featureLevel = config.get("vkd3dFeatureLevel", "12_1");
        envVars.put("VKD3D_FEATURE_LEVEL", featureLevel);
    }
}

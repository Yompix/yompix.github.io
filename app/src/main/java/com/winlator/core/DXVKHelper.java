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


        envVars.put("DXVK_CONFIG_FILE", rootDir + ImageFs.CONFIG_PATH+"/dxvk.conf");
        if (entries.isEmpty()) envVars.remove("DXVK_CONFIG");
        else envVars.put("DXVK_CONFIG", String.join("; ", entries));
    }

    public static void setVKD3DEnvVars(Context context, KeyValueSet config, EnvVars envVars) {
        String featureLevel = config.get("vkd3dFeatureLevel", "12_1");
        envVars.put("VKD3D_FEATURE_LEVEL", featureLevel);
    }
}

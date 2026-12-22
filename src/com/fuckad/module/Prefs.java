package com.fuckad.module;

import android.content.Context;
import android.content.SharedPreferences;

import com.fuckad.xposed.XposedBridge;

import io.github.libxposed.api.XposedModule;

public final class Prefs {

    public static final String MODULE_PKG = "com.fuckad.module";
    public static final String PREFS_NAME = "fuckad_prefs";

    public static final String PKG_CTRIP = "ctrip.android.view";
    public static final String PKG_MARKET = "com.xiaomi.market";
    public static final String PKG_CLOUDSEE = "com.jovetech.CloudSee.temp";
    public static final String PKG_AMAP = "com.autonavi.minimap";
    public static final String PKG_TELECOM = "com.ct.client";

    public static final String KEY_CTRIP = "enable_ctrip";
    public static final String KEY_MARKET = "enable_market";
    public static final String KEY_CLOUDSEE = "enable_cloudsee";
    public static final String KEY_AMAP = "enable_amap";
    public static final String KEY_TELECOM = "enable_telecom";

    private Prefs() {
    }

    public static String keyForPackage(String pkg) {
        if (PKG_CTRIP.equals(pkg)) return KEY_CTRIP;
        if (PKG_MARKET.equals(pkg)) return KEY_MARKET;
        if (PKG_CLOUDSEE.equals(pkg)) return KEY_CLOUDSEE;
        if (PKG_AMAP.equals(pkg)) return KEY_AMAP;
        if (PKG_TELECOM.equals(pkg)) return KEY_TELECOM;
        return null;
    }

    /**
     * Called inside target app process (libxposed API 102 hook).
     * Reads remote SharedPreferences provided by the framework; defaults to true.
     */
    public static boolean isEnabledInHook(String pkg) {
        String key = keyForPackage(pkg);
        if (key == null) return false;
        try {
            XposedModule mod = XposedBridge.getModule();
            if (mod == null) return true;
            SharedPreferences sp = mod.getRemotePreferences(PREFS_NAME);
            boolean contains = sp.contains(key);
            boolean val = sp.getBoolean(key, true);
            XposedBridge.log("[FuckAd] RemotePrefs read pkg=" + pkg
                    + " key=" + key + " contains=" + contains + " value=" + val);
            return val;
        } catch (Throwable t) {
            XposedBridge.log("[FuckAd] RemotePrefs read error: " + t);
            return true;
        }
    }

    public static SharedPreferences getFallbackPrefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}

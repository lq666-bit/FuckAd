package com.fuckad.module;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

import de.robv.android.xposed.XSharedPreferences;

public final class Prefs {

    public static final String MODULE_PKG = "com.fuckad.module";
    public static final String PREFS_NAME = "fuckad_prefs";

    public static final String PKG_CTRIP = "ctrip.android.view";
    public static final String PKG_MARKET = "com.xiaomi.market";
    public static final String PKG_CLOUDSEE = "com.jovetech.CloudSee.temp";
    public static final String PKG_AMAP = "com.autonavi.minimap";

    public static final String KEY_CTRIP = "enable_ctrip";
    public static final String KEY_MARKET = "enable_market";
    public static final String KEY_CLOUDSEE = "enable_cloudsee";
    public static final String KEY_AMAP = "enable_amap";

    private Prefs() {
    }

    public static String keyForPackage(String pkg) {
        if (PKG_CTRIP.equals(pkg)) return KEY_CTRIP;
        if (PKG_MARKET.equals(pkg)) return KEY_MARKET;
        if (PKG_CLOUDSEE.equals(pkg)) return KEY_CLOUDSEE;
        if (PKG_AMAP.equals(pkg)) return KEY_AMAP;
        return null;
    }

    /**
     * Called inside target app process (Xposed hook).
     * Defaults to true (ad-block enabled) if prefs cannot be read yet.
     */
    public static boolean isEnabledInHook(String pkg) {
        String key = keyForPackage(pkg);
        if (key == null) return false;
        try {
            XSharedPreferences xsp = new XSharedPreferences(MODULE_PKG, PREFS_NAME);
            xsp.reload();
            java.io.File f = xsp.getFile();
            boolean exists = f != null && f.exists();
            boolean readable = f != null && f.canRead();
            boolean contains = xsp.contains(key);
            boolean val = xsp.getBoolean(key, true);
            de.robv.android.xposed.XposedBridge.log(
                    "[FuckAd] Prefs read pkg=" + pkg
                            + " key=" + key
                            + " file=" + (f != null ? f.getAbsolutePath() : "null")
                            + " exists=" + exists
                            + " readable=" + readable
                            + " contains=" + contains
                            + " value=" + val
            );
            return val;
        } catch (Throwable t) {
            de.robv.android.xposed.XposedBridge.log("[FuckAd] Prefs read error: " + t);
            return true;
        }
    }

    /**
     * Called inside FuckAd MainActivity.
     * Uses LSPosed New XSharedPreferences (MODE_WORLD_READABLE) when module is active.
     */
    @SuppressLint("WorldReadableFiles")
    @SuppressWarnings("deprecation")
    public static SharedPreferences getWorldReadablePrefs(Context ctx) {
        try {
            return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE);
        } catch (SecurityException ignored) {
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static SharedPreferences getFallbackPrefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}

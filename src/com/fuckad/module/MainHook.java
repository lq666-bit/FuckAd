package com.fuckad.module;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class MainHook implements IXposedHookLoadPackage {

    private static final String TAG = "[FuckAd] ";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || lpparam.packageName == null) {
            return;
        }

        String pkg = lpparam.packageName;
        if (Prefs.PKG_CTRIP.equals(pkg)) {
            if (!Prefs.isEnabledInHook(pkg)) {
                XposedBridge.log(TAG + "Skipped " + pkg + " (switch OFF)");
                return;
            }
            XposedBridge.log(TAG + "Enabling CtripAdBlock for " + pkg);
            new com.ctrip.adblock.MainHook().handleLoadPackage(lpparam);
        } else if (Prefs.PKG_MARKET.equals(pkg)) {
            if (!Prefs.isEnabledInHook(pkg)) {
                XposedBridge.log(TAG + "Skipped " + pkg + " (switch OFF)");
                return;
            }
            XposedBridge.log(TAG + "Enabling MarketAdBlock for " + pkg);
            new com.market.adblock.MainHook().handleLoadPackage(lpparam);
        } else if (Prefs.PKG_CLOUDSEE.equals(pkg)) {
            if (!Prefs.isEnabledInHook(pkg)) {
                XposedBridge.log(TAG + "Skipped " + pkg + " (switch OFF)");
                return;
            }
            XposedBridge.log(TAG + "Enabling CloudSeeAdBlock for " + pkg);
            new com.cloudsee.adblock.MainHook().handleLoadPackage(lpparam);
        } else if (Prefs.PKG_AMAP.equals(pkg)) {
            if (!Prefs.isEnabledInHook(pkg)) {
                XposedBridge.log(TAG + "Skipped " + pkg + " (switch OFF)");
                return;
            }
            XposedBridge.log(TAG + "Enabling AmapAdBlock for " + pkg);
            new com.amap.adblock.MainHook().handleLoadPackage(lpparam);
        }
    }
}

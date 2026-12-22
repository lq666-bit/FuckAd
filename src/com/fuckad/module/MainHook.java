package com.fuckad.module;

import com.fuckad.xposed.XposedBridge;
import com.fuckad.xposed.callbacks.XC_LoadPackage;

import io.github.libxposed.api.XposedModule;

public class MainHook extends XposedModule {

    private static final String TAG = "[FuckAd] ";
    private String currentProcessName = "";

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        currentProcessName = param.getProcessName() == null ? "" : param.getProcessName();
        XposedBridge.init(this, currentProcessName);
        if (Prefs.PKG_CLOUDSEE.equals(currentProcessName)
                || Prefs.PKG_TELECOM.equals(currentProcessName)) {
            XposedBridge.log(TAG + "onModuleLoaded proc=" + currentProcessName
                    + " api=" + getApiVersion());
        }
    }

    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        if (param == null || param.getPackageName() == null) {
            return;
        }
        String pkg = param.getPackageName();
        if (Prefs.PKG_CLOUDSEE.equals(pkg)) {
            if (!Prefs.isEnabledInHook(pkg)) {
                XposedBridge.log(TAG + "Skipped " + pkg + " in onPackageLoaded (switch OFF)");
                return;
            }
            try {
                ClassLoader cl = param.getDefaultClassLoader();
                XposedBridge.log(TAG + "CloudSee onPackageLoaded cl="
                        + (cl == null ? "null" : cl.getClass().getName()));
                com.cloudsee.adblock.MainHook.installEarly();
                com.cloudsee.adblock.MainHook.tryAttachUnpackedLoader(cl);
            } catch (Throwable t) {
                XposedBridge.log(TAG + "CloudSee onPackageLoaded install failed: " + t);
            }
        } else if (Prefs.PKG_TELECOM.equals(pkg)) {
            if (!Prefs.isEnabledInHook(pkg)) {
                XposedBridge.log(TAG + "Skipped " + pkg + " in onPackageLoaded (switch OFF)");
                return;
            }
            try {
                ClassLoader cl = param.getDefaultClassLoader();
                XposedBridge.log(TAG + "Telecom onPackageLoaded cl="
                        + (cl == null ? "null" : cl.getClass().getName()));
                com.telecom.adblock.MainHook.installEarly();
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Telecom onPackageLoaded install failed: " + t);
            }
        }
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (param == null || param.getPackageName() == null) {
            return;
        }

        String pkg = param.getPackageName();
        XC_LoadPackage.LoadPackageParam lpparam = new XC_LoadPackage.LoadPackageParam(
                pkg,
                currentProcessName,
                param.getClassLoader(),
                param.getApplicationInfo(),
                param.isFirstPackage()
        );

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
        } else if (Prefs.PKG_TELECOM.equals(pkg)) {
            if (!Prefs.isEnabledInHook(pkg)) {
                XposedBridge.log(TAG + "Skipped " + pkg + " (switch OFF)");
                return;
            }
            XposedBridge.log(TAG + "Enabling TelecomAdBlock for " + pkg);
            new com.telecom.adblock.MainHook().handleLoadPackage(lpparam);
        }
    }
}

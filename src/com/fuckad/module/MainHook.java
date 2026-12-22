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

        // CloudSee is heavily packed: install its system/Activity/Handler hooks as early
        // as possible so the splash activity and its timers are covered on cold start.
        if (Prefs.PKG_CLOUDSEE.equals(currentProcessName)
                && Prefs.isEnabledInHook(Prefs.PKG_CLOUDSEE)) {
            try {
                com.cloudsee.adblock.MainHook.installEarly();
            } catch (Throwable t) {
                XposedBridge.log(TAG + "CloudSee early install failed: " + t);
            }
        }
    }

    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        if (param == null || !Prefs.PKG_CLOUDSEE.equals(param.getPackageName())) {
            return;
        }
        if (!Prefs.isEnabledInHook(Prefs.PKG_CLOUDSEE)) {
            return;
        }
        try {
            // Older callback than onPackageReady; gives CloudSee's splash activity hooks
            // the best chance to be in place before the cold-start activity is created.
            com.cloudsee.adblock.MainHook.installEarly();
        } catch (Throwable t) {
            XposedBridge.log(TAG + "CloudSee early package-loaded install failed: " + t);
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
        }
    }
}

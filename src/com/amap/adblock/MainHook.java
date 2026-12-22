package com.amap.adblock;

import java.lang.reflect.Method;

import com.fuckad.xposed.XC_MethodReplacement;
import com.fuckad.xposed.XposedBridge;
import com.fuckad.xposed.XposedHelpers;
import com.fuckad.xposed.callbacks.XC_LoadPackage;

/**
 * Lightweight splash-ad-only hook for Amap / 高德地图 (com.autonavi.minimap).
 * Zero View/AJX/VTO/Label hooks so map rendering and scrolling stay completely native.
 */
public class MainHook {

    private static final String TAG = "[AmapAdBlock] ";
    private static final String TARGET_PKG = "com.autonavi.minimap";

    private static void log(String msg) {
        XposedBridge.log(TAG + msg);
    }

    private static void logErr(String where, Throwable t) {
        XposedBridge.log(TAG + where + " failed: " + t);
    }

    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!TARGET_PKG.equals(lpparam.packageName)) {
            return;
        }
        ClassLoader cl = lpparam.classLoader;
        log("Loaded " + lpparam.packageName + " (splash-only)");
        hookSplash(cl);
    }

    private void hookSplash(final ClassLoader cl) {
        try {
            Class<?> splashSvc = XposedHelpers.findClass(
                    "com.autonavi.minimap.impl.SplashScreenServiceImpl", cl);
            for (Method m : splashSvc.getDeclaredMethods()) {
                String name = m.getName();
                if ("fetchRealTime".equals(name)
                        || ("a".equals(name) && m.getParameterCount() == 0)
                        || "showSplashMaskView".equals(name)) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.DO_NOTHING);
                } else if ("addContinueLaunchMaskView".equals(name)
                        || "isContinueLaunchMaskViewShowing".equals(name)
                        || "isSplashShowing".equals(name)
                        || "interceptSchema".equals(name)) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.returnConstant(false));
                } else if ("tryShowSplashView".equals(name)) {
                    XposedBridge.hookMethod(m, new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            finishSplashImmediately(cl);
                            return null;
                        }
                    });
                }
            }
            log("Hooked SplashScreenServiceImpl");
        } catch (Throwable t) {
            logErr("hookSplashScreenServiceImpl", t);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void finishSplashImmediately(ClassLoader cl) {
        try {
            Class<?> mgrClass = XposedHelpers.findClass("com.autonavi.minimap.SplashViewManager", cl);
            Object mgr = XposedHelpers.callStaticMethod(mgrClass, "d");
            Class<? extends Enum> reasonCls = (Class<? extends Enum>) XposedHelpers.findClass(
                    "com.autonavi.minimap.bundle.splashscreen.api.SplashFinishReason", cl);
            Object noSplash = Enum.valueOf(reasonCls, "NO_SPLASH");
            XposedHelpers.callMethod(mgr, "c", noSplash);
        } catch (Throwable t) {
            logErr("finishSplashImmediately", t);
        }
    }
}

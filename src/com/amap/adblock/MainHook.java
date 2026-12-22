package com.amap.adblock;

import java.lang.reflect.Method;

import com.fuckad.xposed.XC_MethodReplacement;
import com.fuckad.xposed.XposedBridge;
import com.fuckad.xposed.XposedHelpers;
import com.fuckad.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed/Xposed hook for Amap / 高德地图 (com.autonavi.minimap).
 *
 * Only blocks cold/warm-launch splash ads. All other UI simplification
 * hooks have been intentionally removed.
 */
public class MainHook {

    private static final String TAG = "[AmapAdBlock] ";
    private static final String TARGET_PKG = "com.autonavi.minimap";

    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!TARGET_PKG.equals(lpparam.packageName)) {
            return;
        }
        ClassLoader cl = lpparam.classLoader;
        XposedBridge.log(TAG + "Loaded " + lpparam.packageName
                + " (process=" + lpparam.processName + ")");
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
            XposedBridge.log(TAG + "Hooked SplashScreenServiceImpl");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hookSplashScreenServiceImpl failed: " + t);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void finishSplashImmediately(ClassLoader cl) {
        try {
            Class<?> mgrClass = XposedHelpers.findClass(
                    "com.autonavi.minimap.SplashViewManager", cl);
            Object mgr = XposedHelpers.callStaticMethod(mgrClass, "d");
            Class<? extends Enum> reasonCls = (Class<? extends Enum>) XposedHelpers.findClass(
                    "com.autonavi.minimap.bundle.splashscreen.api.SplashFinishReason", cl);
            Object noSplash = Enum.valueOf(reasonCls, "NO_SPLASH");
            XposedHelpers.callMethod(mgr, "c", noSplash);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "finishSplashImmediately failed: " + t);
        }
    }
}

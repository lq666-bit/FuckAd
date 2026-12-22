package com.cloudsee.adblock;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.os.Bundle;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import com.fuckad.xposed.XC_MethodHook;
import com.fuckad.xposed.XposedBridge;
import com.fuckad.xposed.XposedHelpers;
import com.fuckad.xposed.callbacks.XC_LoadPackage;

/**
 * Entry point for the CloudSee (com.jovetech.CloudSee.temp) LSPosed ad-block module.
 * Waits until the packer (s.h.e.l.l.S / com.mx.shell) has actually unpacked CloudSee's real DEX
 * before marking a ClassLoader as hooked and installing SDK/Flutter hooks.
 */
public class MainHook {

    static final String TAG = "[CloudSeeAdBlock] ";
    private static final String TARGET_PACKAGE = "com.jovetech.CloudSee.temp";
    private static final Set<ClassLoader> HOOKED_LOADERS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static volatile boolean earlyInstalled = false;

    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!TARGET_PACKAGE.equals(lpparam.packageName)) {
            return;
        }
        XposedBridge.log(TAG + "Loaded process: " + lpparam.processName);

        installEarly();
        tryAttachUnpackedLoader(lpparam.classLoader);
    }

    /** Install system/Activity/Handler hooks without needing the target class loader. */
    public static synchronized void installEarly() {
        if (earlyInstalled) {
            return;
        }
        earlyInstalled = true;
        ActivityViewHooks.install();
        installUnpackListeners();
    }

    private static void installUnpackListeners() {
        try {
            XposedHelpers.findAndHookMethod(
                    Instrumentation.class,
                    "callApplicationOnCreate",
                    Application.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            Application app = (Application) param.args[0];
                            if (app != null) {
                                tryAttachUnpackedLoader(app.getClass().getClassLoader());
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Application app = (Application) param.args[0];
                            if (app != null) {
                                tryAttachUnpackedLoader(app.getClass().getClassLoader());
                            }
                        }
                    });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook Instrumentation.callApplicationOnCreate failed: " + t);
        }

        try {
            XposedHelpers.findAndHookMethod(
                    Application.class,
                    "onCreate",
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            Object app = param.thisObject;
                            if (app != null) {
                                tryAttachUnpackedLoader(app.getClass().getClassLoader());
                            }
                        }
                    });
        } catch (Throwable ignored) {
        }

        try {
            XposedHelpers.findAndHookMethod(
                    Activity.class,
                    "onCreate",
                    Bundle.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            Object act = param.thisObject;
                            if (act != null) {
                                tryAttachUnpackedLoader(act.getClass().getClassLoader());
                            }
                        }
                    });
        } catch (Throwable ignored) {
        }
    }

    /**
     * Checks whether {@code cl} has CloudSee's unpacked DEX classes loaded.
     * Never marks an un-unpacked ClassLoader as hooked so later hooks are not skipped.
     */
    static void tryAttachUnpackedLoader(ClassLoader cl) {
        if (cl == null || HOOKED_LOADERS.contains(cl)) {
            return;
        }
        if (!isUnpackedClassLoader(cl)) {
            return;
        }
        synchronized (HOOKED_LOADERS) {
            if (HOOKED_LOADERS.contains(cl)) {
                return;
            }
            HOOKED_LOADERS.add(cl);
        }

        XposedBridge.log(TAG + "Attached unpacked ClassLoader: " + cl.getClass().getName());
        AdSdkHooks.install(cl);
        FlutterAdHooks.install(cl);
    }

    private static boolean isUnpackedClassLoader(ClassLoader cl) {
        return XposedHelpers.findClassIfExists("com.jovision.saas.App", cl) != null
                || XposedHelpers.findClassIfExists(
                        "com.jovision.saas.ui.activity.splash.SplashActivity", cl) != null;
    }
}

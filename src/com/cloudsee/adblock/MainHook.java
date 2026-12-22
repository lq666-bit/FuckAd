package com.cloudsee.adblock;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Intent;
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
    private static volatile boolean unpackedAttached = false;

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
        ActivityViewHooks.install();
        String unpackStatus = installUnpackListeners();
        earlyInstalled = true;
        XposedBridge.log(TAG + "installEarly done: unpack=[" + unpackStatus + "]");
    }

    private static String installUnpackListeners() {
        StringBuilder sb = new StringBuilder();
        try {
            java.lang.reflect.Method newAct = Instrumentation.class.getDeclaredMethod(
                    "newActivity", ClassLoader.class, String.class, Intent.class);
            XC_MethodHook.Unhook u = XposedBridge.hookFast(newAct, chain -> {
                if (!unpackedAttached) {
                    Object arg0 = chain.getArg(0);
                    if (arg0 instanceof ClassLoader) {
                        tryAttachUnpackedLoader((ClassLoader) arg0);
                    }
                }
                Object ret = chain.proceed();
                if (!unpackedAttached && ret != null) {
                    tryAttachUnpackedLoader(ret.getClass().getClassLoader());
                }
                return ret;
            });
            sb.append("newAct=").append(u != null);
        } catch (Throwable t) {
            sb.append("newAct=ERR:").append(t.getClass().getSimpleName());
            XposedBridge.log(TAG + "Hook Instrumentation.newActivity failed: " + t);
        }

        try {
            java.lang.reflect.Method callApp = Instrumentation.class.getDeclaredMethod(
                    "callApplicationOnCreate", Application.class);
            XC_MethodHook.Unhook u = XposedBridge.hookFast(callApp, chain -> {
                if (!unpackedAttached) {
                    Object arg0 = chain.getArg(0);
                    if (arg0 instanceof Application) {
                        tryAttachUnpackedLoader(arg0.getClass().getClassLoader());
                    }
                }
                Object ret = chain.proceed();
                if (!unpackedAttached) {
                    Object arg0 = chain.getArg(0);
                    if (arg0 instanceof Application) {
                        tryAttachUnpackedLoader(arg0.getClass().getClassLoader());
                    }
                }
                return ret;
            });
            sb.append(",callApp=").append(u != null);
        } catch (Throwable t) {
            sb.append(",callApp=ERR:").append(t.getClass().getSimpleName());
            XposedBridge.log(TAG + "Hook Instrumentation.callApplicationOnCreate failed: " + t);
        }

        try {
            java.lang.reflect.Method appOnCreate = Application.class.getDeclaredMethod("onCreate");
            XC_MethodHook.Unhook u = XposedBridge.hookFast(appOnCreate, chain -> {
                if (!unpackedAttached) {
                    Object self = chain.getThisObject();
                    if (self != null) {
                        tryAttachUnpackedLoader(self.getClass().getClassLoader());
                    }
                }
                return chain.proceed();
            });
            sb.append(",appOnCreate=").append(u != null);
        } catch (Throwable t) {
            sb.append(",appOnCreate=ERR:").append(t.getClass().getSimpleName());
            XposedBridge.log(TAG + "Hook Application.onCreate failed: " + t);
        }

        try {
            java.lang.reflect.Method actOnCreate = Activity.class.getDeclaredMethod("onCreate", Bundle.class);
            XC_MethodHook.Unhook u = XposedBridge.hookFast(actOnCreate, chain -> {
                if (!unpackedAttached) {
                    Object self = chain.getThisObject();
                    if (self != null) {
                        tryAttachUnpackedLoader(self.getClass().getClassLoader());
                    }
                }
                return chain.proceed();
            });
            sb.append(",actOnCreate=").append(u != null);
        } catch (Throwable t) {
            sb.append(",actOnCreate=ERR:").append(t.getClass().getSimpleName());
            XposedBridge.log(TAG + "Hook Activity.onCreate(unpack) failed: " + t);
        }
        return sb.toString();
    }

    /**
     * Checks whether {@code cl} has CloudSee's unpacked DEX classes loaded.
     * Never marks an un-unpacked ClassLoader as hooked so later hooks are not skipped.
     */
    public static void tryAttachUnpackedLoader(ClassLoader cl) {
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
        unpackedAttached = true;

        XposedBridge.log(TAG + "Attached unpacked ClassLoader: " + cl.getClass().getName());
        int sdkCount = AdSdkHooks.install(cl);
        FlutterAdHooks.install(cl);
        XposedBridge.log(TAG + "AdSdkHooks matched classes: " + sdkCount);
    }

    private static boolean isUnpackedClassLoader(ClassLoader cl) {
        return XposedHelpers.findClassIfExists("com.jovision.saas.App", cl) != null
                || XposedHelpers.findClassIfExists(
                        "com.jovision.saas.ui.activity.splash.SplashActivity", cl) != null;
    }
}

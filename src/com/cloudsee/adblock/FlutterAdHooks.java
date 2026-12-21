package com.cloudsee.adblock;

import android.content.Context;
import android.view.View;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Blocks Flutter-embedded banner ad PlatformViews (e.g. "banner_android_view" discovered in
 * CloudSee's libapp.so) by returning an empty 0x0 GONE View without breaking Pigeon channels.
 */
final class FlutterAdHooks {

    private static final Set<Class<?>> HOOKED_FACTORIES =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private FlutterAdHooks() {
    }

    static void install(ClassLoader cl) {
        Class<?> registryImpl = XposedHelpers.findClassIfExists(
                "io.flutter.plugin.platform.PlatformViewRegistryImpl", cl);
        if (registryImpl == null) {
            return;
        }
        final Class<?> platformViewIface = XposedHelpers.findClassIfExists(
                "io.flutter.plugin.platform.PlatformView", cl);

        try {
            XposedBridge.hookAllMethods(registryImpl, "registerViewFactory", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 2) {
                        return;
                    }
                    String viewTypeId = String.valueOf(param.args[0]);
                    Object factory = param.args[1];
                    if (factory != null && isAdPlatformViewType(viewTypeId)) {
                        XposedBridge.log(MainHook.TAG + "Hooked Flutter ad PlatformView: " + viewTypeId);
                        hookAdViewFactory(factory.getClass(), platformViewIface);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(MainHook.TAG + "Hook PlatformViewRegistryImpl failed: " + t);
        }
    }

    private static boolean isAdPlatformViewType(String viewTypeId) {
        if (viewTypeId == null) {
            return false;
        }
        String lower = viewTypeId.toLowerCase();
        return "banner_android_view".equals(lower)
                || (lower.contains("banner") && lower.contains("ad"))
                || lower.contains("splash_ad");
    }

    private static void hookAdViewFactory(Class<?> factoryClass, Class<?> platformViewIface) {
        if (!HOOKED_FACTORIES.add(factoryClass)) {
            return;
        }
        try {
            XposedBridge.hookAllMethods(factoryClass, "create", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (platformViewIface == null || param.args == null || param.args.length == 0
                            || !(param.args[0] instanceof Context)) {
                        return;
                    }
                    Context ctx = (Context) param.args[0];
                    View emptyView = new View(ctx);
                    ActivityViewHooks.collapseView(emptyView, null);

                    Object dummyPlatformView = Proxy.newProxyInstance(
                            platformViewIface.getClassLoader(),
                            new Class<?>[]{platformViewIface},
                            (proxy, method, args) -> {
                                String name = method.getName();
                                if ("getView".equals(name)) {
                                    return emptyView;
                                }
                                Class<?> rt = method.getReturnType();
                                if (rt == boolean.class) return false;
                                if (rt == int.class) return 0;
                                return null;
                            });
                    param.setResult(dummyPlatformView);
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object result = param.getResult();
                    if (result == null) {
                        return;
                    }
                    try {
                        View v = (View) XposedHelpers.callMethod(result, "getView");
                        if (v != null) {
                            ActivityViewHooks.collapseView(v, null);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(MainHook.TAG + "Hook AdViewFactory.create failed: " + t);
        }
    }
}

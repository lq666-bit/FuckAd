package com.fuckad.xposed;

import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * Native libxposed API 102 bridge for FuckAd.
 */
public final class XposedBridge {
    private static final Object[] EMPTY_ARGS = new Object[0];
    private static final List<XposedInterface.HookHandle> HOOK_HANDLES =
            Collections.synchronizedList(new ArrayList<>());
    private static volatile XposedModule module;
    private static volatile String processName = "";

    private XposedBridge() {}

    public static void init(XposedModule mod, String procName) {
        module = mod;
        processName = procName == null ? "" : procName;
    }

    public static XposedModule getModule() {
        return module;
    }

    public static String getProcessName() {
        return processName;
    }

    public static void log(String text) {
        XposedModule m = module;
        if (m != null) {
            m.log(Log.INFO, "FuckAd", text);
        } else {
            Log.i("FuckAd", text);
        }
    }

    public static void log(Throwable t) {
        XposedModule m = module;
        if (m != null) {
            m.log(Log.ERROR, "FuckAd", "error", t);
        } else {
            Log.e("FuckAd", "error", t);
        }
    }

    public static XC_MethodHook.Unhook hookFast(final Executable hookMethod, final XposedInterface.Hooker hooker) {
        final XposedModule m = module;
        if (m == null || hookMethod == null || hooker == null) {
            return new XC_MethodHook.Unhook(null);
        }
        if (hookMethod instanceof Method) {
            ((Method) hookMethod).setAccessible(true);
        } else if (hookMethod instanceof Constructor) {
            ((Constructor<?>) hookMethod).setAccessible(true);
        }
        XposedInterface.HookHandle handle = m.hook(hookMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker);
        if (handle != null) HOOK_HANDLES.add(handle);
        return new XC_MethodHook.Unhook(handle);
    }

    public static XC_MethodHook.Unhook hookMethod(final Executable hookMethod, final XC_MethodHook callback) {
        final XposedModule m = module;
        if (m == null || hookMethod == null || callback == null) {
            return new XC_MethodHook.Unhook(null);
        }
        if (hookMethod instanceof Method) {
            ((Method) hookMethod).setAccessible(true);
        } else if (hookMethod instanceof Constructor) {
            ((Constructor<?>) hookMethod).setAccessible(true);
        }
        XposedInterface.HookHandle handle = m.hook(hookMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    List<Object> argList = chain.getArgs();
                    Object[] args = argList.isEmpty() ? EMPTY_ARGS : argList.toArray();
                    XC_MethodHook.MethodHookParam param = new XC_MethodHook.MethodHookParam(
                            chain.getExecutable(), chain.getThisObject(), args);
                    callback.beforeHookedMethod(param);
                    if (param.returnEarly) {
                        if (param.throwable != null) {
                            throw param.throwable;
                        }
                        return param.result;
                    }
                    try {
                        Object ret = chain.proceed(param.args);
                        param.result = ret;
                        param.throwable = null;
                    } catch (Throwable t) {
                        param.throwable = t;
                    }
                    callback.afterHookedMethod(param);
                    if (param.throwable != null) {
                        throw param.throwable;
                    }
                    return param.result;
                });
        if (handle != null) HOOK_HANDLES.add(handle);
        return new XC_MethodHook.Unhook(handle);
    }

    public static Set<XC_MethodHook.Unhook> hookAllMethods(Class<?> hookClass, String methodName, XC_MethodHook callback) {
        Set<XC_MethodHook.Unhook> unhooks = new HashSet<>();
        if (hookClass == null || methodName == null) return unhooks;
        for (Method m : hookClass.getDeclaredMethods()) {
            if (methodName.equals(m.getName())) {
                unhooks.add(hookMethod(m, callback));
            }
        }
        return unhooks;
    }

    public static Set<XC_MethodHook.Unhook> hookAllConstructors(Class<?> hookClass, XC_MethodHook callback) {
        Set<XC_MethodHook.Unhook> unhooks = new HashSet<>();
        if (hookClass == null) return unhooks;
        for (Constructor<?> c : hookClass.getDeclaredConstructors()) {
            unhooks.add(hookMethod(c, callback));
        }
        return unhooks;
    }

    public static Object invokeOriginalMethod(Executable method, Object thisObject, Object[] args) throws Throwable {
        XposedModule m = module;
        if (m == null) throw new IllegalStateException("XposedModule not initialized");
        Object[] safeArgs = args == null ? new Object[0] : args;
        XposedInterface.Invoker.Type origin = (XposedInterface.Invoker.Type)
                XposedInterface.Invoker.Type.class.getField("ORIGIN").get(null);
        if (method instanceof Method) {
            return m.getInvoker((Method) method)
                    .setType(origin)
                    .invoke(thisObject, safeArgs);
        }
        if (method instanceof Constructor) {
            return m.getInvoker((Constructor<?>) method)
                    .setType(origin)
                    .invoke(thisObject, safeArgs);
        }
        throw new IllegalArgumentException("Unsupported executable: " + method);
    }
}

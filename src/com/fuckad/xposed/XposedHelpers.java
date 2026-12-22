package com.fuckad.xposed;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class XposedHelpers {
    private XposedHelpers() {}

    public static Class<?> findClass(String className, ClassLoader classLoader) {
        try {
            return Class.forName(className, false, classLoader);
        } catch (ClassNotFoundException e) {
            throw new RuntimeException(e);
        }
    }

    public static Class<?> findClassIfExists(String className, ClassLoader classLoader) {
        try {
            return Class.forName(className, false, classLoader);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Field findField(Class<?> clazz, String fieldName) {
        for (Class<?> c = clazz; c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {}
        }
        throw new RuntimeException(new NoSuchFieldException(clazz.getName() + "#" + fieldName));
    }

    public static Object getObjectField(Object obj, String fieldName) {
        try {
            return findField(obj.getClass(), fieldName).get(obj);
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    public static void setObjectField(Object obj, String fieldName, Object value) {
        try {
            findField(obj.getClass(), fieldName).set(obj, value);
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    public static void setBooleanField(Object obj, String fieldName, boolean value) {
        try {
            findField(obj.getClass(), fieldName).setBoolean(obj, value);
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    public static void setIntField(Object obj, String fieldName, int value) {
        try {
            findField(obj.getClass(), fieldName).setInt(obj, value);
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    public static Object callMethod(Object obj, String methodName, Object... args) {
        try {
            Method m = findBestMethod(obj.getClass(), methodName, args);
            m.setAccessible(true);
            return m.invoke(obj, args);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static Object callStaticMethod(Class<?> clazz, String methodName, Object... args) {
        try {
            Method m = findBestMethod(clazz, methodName, args);
            m.setAccessible(true);
            return m.invoke(null, args);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static XC_MethodHook.Unhook findAndHookMethod(Class<?> clazz, String methodName, Object... parameterTypesAndCallback) {
        XC_MethodHook callback = (XC_MethodHook) parameterTypesAndCallback[parameterTypesAndCallback.length - 1];
        Class<?>[] paramTypes = extractParamTypes(clazz.getClassLoader(), parameterTypesAndCallback);
        Method m = findMethodExact(clazz, methodName, paramTypes);
        return XposedBridge.hookMethod(m, callback);
    }

    public static XC_MethodHook.Unhook findAndHookMethod(String className, ClassLoader classLoader, String methodName, Object... parameterTypesAndCallback) {
        return findAndHookMethod(findClass(className, classLoader), methodName, parameterTypesAndCallback);
    }

    public static XC_MethodHook.Unhook findAndHookConstructor(Class<?> clazz, Object... parameterTypesAndCallback) {
        XC_MethodHook callback = (XC_MethodHook) parameterTypesAndCallback[parameterTypesAndCallback.length - 1];
        Class<?>[] paramTypes = extractParamTypes(clazz.getClassLoader(), parameterTypesAndCallback);
        try {
            Constructor<?> c = clazz.getDeclaredConstructor(paramTypes);
            c.setAccessible(true);
            return XposedBridge.hookMethod(c, callback);
        } catch (NoSuchMethodException e) {
            throw new RuntimeException(e);
        }
    }

    private static Class<?>[] extractParamTypes(ClassLoader cl, Object[] args) {
        int count = args.length - 1;
        Class<?>[] types = new Class<?>[count];
        for (int i = 0; i < count; i++) {
            Object p = args[i];
            if (p instanceof Class) {
                types[i] = (Class<?>) p;
            } else if (p instanceof String) {
                types[i] = findClass((String) p, cl);
            } else {
                throw new IllegalArgumentException("Invalid parameter type: " + p);
            }
        }
        return types;
    }

    private static Method findMethodExact(Class<?> clazz, String methodName, Class<?>[] paramTypes) {
        for (Class<?> c = clazz; c != null; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(methodName, paramTypes);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {}
        }
        throw new RuntimeException(new NoSuchMethodException(clazz.getName() + "#" + methodName));
    }

    private static Method findBestMethod(Class<?> clazz, String methodName, Object[] args) {
        int argc = args == null ? 0 : args.length;
        for (Class<?> c = clazz; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (!methodName.equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length != argc) continue;
                boolean match = true;
                for (int i = 0; i < argc; i++) {
                    Object a = args[i];
                    if (a == null) continue;
                    if (!isAssignable(pt[i], a.getClass())) {
                        match = false;
                        break;
                    }
                }
                if (match) return m;
            }
        }
        throw new RuntimeException(new NoSuchMethodException(clazz.getName() + "#" + methodName + "/" + argc));
    }

    private static boolean isAssignable(Class<?> paramType, Class<?> argClass) {
        if (paramType.isAssignableFrom(argClass)) return true;
        if (paramType == int.class && argClass == Integer.class) return true;
        if (paramType == boolean.class && argClass == Boolean.class) return true;
        if (paramType == long.class && argClass == Long.class) return true;
        if (paramType == float.class && argClass == Float.class) return true;
        if (paramType == double.class && argClass == Double.class) return true;
        if (paramType == byte.class && argClass == Byte.class) return true;
        if (paramType == short.class && argClass == Short.class) return true;
        if (paramType == char.class && argClass == Character.class) return true;
        return false;
    }
}

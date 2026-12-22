package com.fuckad.xposed;

import java.lang.reflect.Executable;

import io.github.libxposed.api.XposedInterface;

public abstract class XC_MethodHook {
    public static final class MethodHookParam {
        public final Executable method;
        public Object thisObject;
        public Object[] args;
        Object result;
        Throwable throwable;
        boolean returnEarly;

        MethodHookParam(Executable method, Object thisObject, Object[] args) {
            this.method = method;
            this.thisObject = thisObject;
            this.args = args;
        }

        public Object getResult() {
            return result;
        }

        public void setResult(Object result) {
            this.result = result;
            this.throwable = null;
            this.returnEarly = true;
        }

        public Throwable getThrowable() {
            return throwable;
        }

        public boolean hasThrowable() {
            return throwable != null;
        }

        public void setThrowable(Throwable throwable) {
            this.throwable = throwable;
            this.result = null;
            this.returnEarly = true;
        }
    }

    public static final class Unhook {
        private final XposedInterface.HookHandle handle;

        Unhook(XposedInterface.HookHandle handle) {
            this.handle = handle;
        }

        public void unhook() {
            if (handle != null) {
                handle.unhook();
            }
        }
    }

    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {}
    protected void afterHookedMethod(MethodHookParam param) throws Throwable {}
}

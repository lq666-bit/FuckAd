package com.fuckad.xposed.callbacks;

import android.content.pm.ApplicationInfo;

public final class XC_LoadPackage {
    private XC_LoadPackage() {}

    public static final class LoadPackageParam {
        public final String packageName;
        public final String processName;
        public final ClassLoader classLoader;
        public final ApplicationInfo appInfo;
        public final boolean isFirstApplication;

        public LoadPackageParam(String packageName, String processName, ClassLoader classLoader,
                                ApplicationInfo appInfo, boolean isFirstApplication) {
            this.packageName = packageName;
            this.processName = processName;
            this.classLoader = classLoader;
            this.appInfo = appInfo;
            this.isFirstApplication = isFirstApplication;
        }
    }
}

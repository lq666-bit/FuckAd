package com.cloudsee.adblock;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.ContextWrapper;
import android.content.Intent;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.TextView;

import java.util.HashSet;
import java.util.Set;

import com.fuckad.xposed.XC_MethodHook;
import com.fuckad.xposed.XposedBridge;
import com.fuckad.xposed.XposedHelpers;

/**
 * Hooks Android Activity, Intent launching, SensorManager, Handler timers, Dialog, and ViewGroup
 * to prevent external app jumps, kill shake-to-jump sensors, accelerate splash timers, and
 * close ad/hot-splash activities cleanly.
 */
final class ActivityViewHooks {

    private static final String TARGET_PKG = "com.jovetech.CloudSee.temp";
    private static final String SPLASH_PREFIX = "com.jovision.saas.ui.activity.splash.";
    private static final String HOT_SPLASH_ACTIVITY = SPLASH_PREFIX + "HotSplashActivity";
    private static final String MAIN_ACTIVITY = "com.jovision.saas.ui.activity.main.MainActivity";

    private static final String[] HIDDEN_MAIN_VIEW_NAMES = {
            "rg_bottom",
            "rl_service_guide",
            "rb_1",
            "rb_message",
            "rb_2",
            "rb_3",
            "rb_4",
            "rb_my",
            "title_bar",
            "banner",
            "rl_weather_msg",
            "tv_device_count"
    };

    static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final long PROCESS_START_MS = SystemClock.uptimeMillis();
    static volatile boolean isSplashActive = false;
    private static final Set<Integer> HIDDEN_MAIN_VIEW_IDS = new HashSet<>();
    private static volatile int homeTabId = 0;
    private static volatile int nsvContentId = 0;
    private static volatile int statusBarPadTop = 0;
    private static volatile boolean mainIdsResolved = false;

    static final String[] AD_PACKAGE_PREFIXES = {
            "com.adbid.",
            "com.adgain.sdk.",
            "com.adprof.sdk.",
            "com.alliance.ssp.",
            "com.anythink.",
            "com.baidu.mobads.",
            "com.beizi.",
            "com.byakv.",
            "com.byazt.",
            "com.byted.live.lite.",
            "com.bytedance.msdk.",
            "com.bytedance.sdk.openadsdk.",
            "com.domob.sdk.",
            "com.fl.saas.adx.",
            "com.gameley.templatesdk.",
            "com.huawei.hms.ads.",
            "com.huawei.openalliance.ad.",
            "com.kwad.sdk.",
            "com.meishu.sdk.",
            "com.octopus.ad.",
            "com.ptg.ptgapi.",
            "com.qq.e.",
            "com.qumeng.advlib.",
            "com.sigmob.",
            "com.smartdigimkt.",
            "com.ubix.",
            "com.ubixnow.",
            "com.umeng.union.",
            "com.wangmai.",
            "com.windmill.sdk.",
            "com.yd.saas.",
            "com.zongliang.sdk."
    };

    private static final String[] ALLOWED_EXTERNAL_PACKAGES = {
            TARGET_PKG,
            "com.tencent.mm",
            "com.tencent.mobileqq",
            "com.eg.android.AlipayGphone"
    };

    private static final String[] ALLOWED_EXTERNAL_SCHEMES = {
            "weixin",
            "alipays",
            "alipay",
            "mqqapi",
            "wtloginmqq",
            "tel",
            "content",
            "file"
    };

    private static boolean installed = false;

    private ActivityViewHooks() {
    }

    static synchronized void install() {
        if (installed) {
            return;
        }
        int ok = 0;
        if (hookActivities()) ok++;
        if (hookActivityStarts()) ok++;
        if (hookShakeSensors()) ok++;
        if (hookSplashTimers()) ok++;
        if (hookDialogs()) ok++;
        if (hookAdViews()) ok++;
        installed = true;
        XposedBridge.log(MainHook.TAG + "ActivityViewHooks installed groups=" + ok + "/6");
    }

    private static boolean hookActivities() {
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onCreate", Bundle.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Activity activity = (Activity) param.thisObject;
                    if (activity == null) {
                        return;
                    }
                    String name = activity.getClass().getName();
                    if (isSplashScreen(name)) {
                        isSplashActive = true;
                        XposedBridge.log(MainHook.TAG + "Splash active: " + name);
                    } else if (isPostSplashScreen(name)) {
                        isSplashActive = false;
                    }
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Activity activity = (Activity) param.thisObject;
                    if (activity == null) {
                        return;
                    }
                    String name = activity.getClass().getName();
                    if (MAIN_ACTIVITY.equals(name)) {
                        simplifyMainHomeUi(activity);
                        MAIN_HANDLER.post(() -> simplifyMainHomeUi(activity));
                        MAIN_HANDLER.postDelayed(() -> simplifyMainHomeUi(activity), 250L);
                    }
                    if (!activity.isFinishing() && shouldFinishActivity(name)) {
                        XposedBridge.log(MainHook.TAG + "Finishing ad/hot-splash activity: " + name);
                        activity.finish();
                        activity.overridePendingTransition(0, 0);
                    }
                }
            });

            XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Activity activity = (Activity) param.thisObject;
                    if (activity == null || activity.isFinishing()) {
                        return;
                    }
                    String name = activity.getClass().getName();
                    if (MAIN_ACTIVITY.equals(name)) {
                        simplifyMainHomeUi(activity);
                        MAIN_HANDLER.post(() -> simplifyMainHomeUi(activity));
                    }
                    if (shouldFinishActivity(name)) {
                        XposedBridge.log(MainHook.TAG + "Finishing resumed ad activity: " + name);
                        activity.finish();
                        activity.overridePendingTransition(0, 0);
                    }
                }
            });

            XposedHelpers.findAndHookMethod(Activity.class, "onDestroy", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Activity activity = (Activity) param.thisObject;
                    if (activity != null && isSplashScreen(activity.getClass().getName())) {
                        isSplashActive = false;
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            XposedBridge.log(MainHook.TAG + "Hook Activity failed: " + t);
            return false;
        }
    }

    private static boolean hookActivityStarts() {
        XC_MethodHook intentBlocker = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!isSplashActive) {
                    // Only inspect direct ad Activity launches outside splash; avoid getStackTrace() on every normal startActivity.
                    Intent intent = findIntentArg(param.args);
                    if (intent == null) return;
                    ComponentName comp = intent.getComponent();
                    if (comp != null && startsWithAny(comp.getClassName(), AD_PACKAGE_PREFIXES)) {
                        XposedBridge.log(MainHook.TAG + "Blocked ad-activity: " + comp.getClassName());
                        param.setResult(null);
                    }
                    return;
                }
                Intent intent = findIntentArg(param.args);
                if (intent == null) {
                    return;
                }
                String reason = checkBlockedIntent(intent);
                if (reason != null) {
                    XposedBridge.log(MainHook.TAG + "Blocked jump (" + reason + "): "
                            + intent + " data=" + intent.getDataString());
                    param.setResult(null);
                }
            }
        };

        boolean ok = false;
        try {
            ok = !XposedBridge.hookAllMethods(Instrumentation.class, "execStartActivity", intentBlocker).isEmpty();
        } catch (Throwable t) {
            XposedBridge.log(MainHook.TAG + "Hook Instrumentation.execStartActivity failed: " + t);
        }
        try {
            XposedBridge.hookAllMethods(Activity.class, "startActivityForResult", intentBlocker);
        } catch (Throwable ignored) {
        }
        try {
            XposedBridge.hookAllMethods(ContextWrapper.class, "startActivity", intentBlocker);
        } catch (Throwable ignored) {
        }
        return ok;
    }

    private static boolean hookShakeSensors() {
        try {
            return !XposedBridge.hookAllMethods(SensorManager.class, "registerListener", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    String adCaller = findAdStackFrame();
                    if (isSplashActive || adCaller != null) {
                        XposedBridge.log(MainHook.TAG + "Blocked ad shake sensor: " + adCaller);
                        param.setResult(false);
                    }
                }
            }).isEmpty();
        } catch (Throwable t) {
            XposedBridge.log(MainHook.TAG + "Hook SensorManager.registerListener failed: " + t);
            return false;
        }
    }

    private static boolean hookSplashTimers() {
        try {
            java.lang.reflect.Method sendAtTime = Handler.class.getDeclaredMethod(
                    "sendMessageAtTime", Message.class, long.class);
            XposedBridge.hookFast(sendAtTime, chain -> {
                long now = SystemClock.uptimeMillis();
                boolean earlyWindow = isSplashActive || (now - PROCESS_START_MS < 10_000L);
                if (!earlyWindow) {
                    return chain.proceed();
                }
                Object arg1 = chain.getArg(1);
                if (!(arg1 instanceof Long)) {
                    return chain.proceed();
                }
                long uptimeMillis = (Long) arg1;
                long delay = uptimeMillis - now;
                long minDelay = isSplashActive ? 600L : 1200L;
                if (delay < minDelay || delay > 15000L) {
                    return chain.proceed();
                }
                String caller = findSplashOrAdStackFrame();
                if (caller != null) {
                    XposedBridge.log(MainHook.TAG + "Accelerated timer "
                            + delay + "ms -> 80ms (" + caller + ")");
                    return chain.proceed(new Object[]{chain.getArg(0), now + 80L});
                }
                return chain.proceed();
            });
            return true;
        } catch (Throwable t) {
            XposedBridge.log(MainHook.TAG + "Hook Handler.sendMessageAtTime failed: " + t);
            return false;
        }
    }

    private static boolean hookDialogs() {
        try {
            XposedHelpers.findAndHookMethod(Dialog.class, "show", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Object dialog = param.thisObject;
                    if (dialog == null) {
                        return;
                    }
                    String name = dialog.getClass().getName();
                    if (startsWithAny(name, AD_PACKAGE_PREFIXES)) {
                        XposedBridge.log(MainHook.TAG + "Blocked ad dialog: " + name);
                        param.setResult(null);
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            XposedBridge.log(MainHook.TAG + "Hook Dialog.show failed: " + t);
            return false;
        }
    }

    private static boolean hookAdViews() {
        boolean addOk = false;
        boolean visOk = false;
        try {
            java.lang.reflect.Method addView = ViewGroup.class.getDeclaredMethod(
                    "addView", View.class, int.class, ViewGroup.LayoutParams.class);
            XposedBridge.hookFast(addView, chain -> {
                Object arg0 = chain.getArg(0);
                if (arg0 instanceof View) {
                    View child = (View) arg0;
                    int childId = child.getId();
                    if (childId != View.NO_ID) {
                        if (HIDDEN_MAIN_VIEW_IDS.contains(childId)) {
                            child.setVisibility(View.GONE);
                            return chain.proceed();
                        }
                        if (childId == nsvContentId) {
                            applyStatusBarPadding(child);
                        }
                    }
                    String name = child.getClass().getName();
                    if (startsWithAny(name, AD_PACKAGE_PREFIXES) && !isSkipOrCloseView(name)) {
                        XposedBridge.log(MainHook.TAG + "Collapsing ad view: " + name);
                        if (isSplashActive) {
                            scheduleAutoSkip(child);
                        }
                        collapseView(child, (ViewGroup.LayoutParams) chain.getArg(2));
                    }
                }
                return chain.proceed();
            });
            addOk = true;
        } catch (Throwable t) {
            XposedBridge.log(MainHook.TAG + "Hook ViewGroup.addView failed: " + t);
        }

        try {
            java.lang.reflect.Method setVis = View.class.getDeclaredMethod("setVisibility", int.class);
            XposedBridge.hookFast(setVis, chain -> {
                Object vis = chain.getArg(0);
                if (vis instanceof Integer && (Integer) vis != View.GONE) {
                    Object self = chain.getThisObject();
                    if (self instanceof View) {
                        View view = (View) self;
                        int viewId = view.getId();
                        if (viewId != View.NO_ID && HIDDEN_MAIN_VIEW_IDS.contains(viewId)) {
                            return chain.proceed(new Object[]{View.GONE});
                        }
                        String name = view.getClass().getName();
                        if (startsWithAny(name, AD_PACKAGE_PREFIXES) && !isSkipOrCloseView(name)) {
                            return chain.proceed(new Object[]{View.GONE});
                        }
                    }
                }
                return chain.proceed();
            });
            visOk = true;
        } catch (Throwable t) {
            XposedBridge.log(MainHook.TAG + "Hook View.setVisibility failed: " + t);
        }
        return addOk && visOk;
    }

    private static void scheduleAutoSkip(View root) {
        MAIN_HANDLER.postDelayed(() -> clickSkipRecursive(root), 50L);
    }

    private static boolean clickSkipRecursive(View view) {
        if (view == null) {
            return false;
        }
        String cls = view.getClass().getName().toLowerCase();
        if (isSkipOrCloseView(cls)) {
            view.performClick();
            return true;
        }
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (text != null) {
                String s = text.toString().toLowerCase();
                if (s.contains("跳过") || s.contains("skip")) {
                    view.performClick();
                    return true;
                }
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                if (clickSkipRecursive(vg.getChildAt(i))) {
                    return true;
                }
            }
        }
        return false;
    }

    static void collapseView(View view, ViewGroup.LayoutParams lp) {
        try {
            view.setAlpha(0f);
            view.setVisibility(View.GONE);
            ViewGroup.LayoutParams targetLp = lp != null ? lp : view.getLayoutParams();
            if (targetLp != null) {
                targetLp.width = 0;
                targetLp.height = 0;
                if (lp == null) {
                    view.setLayoutParams(targetLp);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static Intent findIntentArg(Object[] args) {
        if (args == null) {
            return null;
        }
        for (Object arg : args) {
            if (arg instanceof Intent) {
                return (Intent) arg;
            }
        }
        return null;
    }

    private static String checkBlockedIntent(Intent intent) {
        ComponentName comp = intent.getComponent();
        if (comp != null) {
            String cls = comp.getClassName();
            if (startsWithAny(cls, AD_PACKAGE_PREFIXES)) {
                return "ad-activity:" + cls;
            }
            if (TARGET_PKG.equals(comp.getPackageName())) {
                return null;
            }
            if (startsWithAny(comp.getPackageName(), ALLOWED_EXTERNAL_PACKAGES)) {
                return null;
            }
        }

        String pkg = intent.getPackage();
        if (pkg != null && !startsWithAny(pkg, ALLOWED_EXTERNAL_PACKAGES)) {
            String adCaller = findAdStackFrame();
            if (isSplashActive || adCaller != null) {
                return "external-pkg:" + pkg + " caller=" + adCaller;
            }
        }

        String scheme = intent.getScheme();
        if (scheme != null && !startsWithAny(scheme.toLowerCase(), ALLOWED_EXTERNAL_SCHEMES)) {
            String adCaller = findAdStackFrame();
            if (isSplashActive || adCaller != null) {
                return "external-scheme:" + scheme + " caller=" + adCaller;
            }
        }

        String adCaller = findAdStackFrame();
        if (adCaller != null) {
            return "ad-caller:" + adCaller;
        }
        return null;
    }

    private static String findAdStackFrame() {
        for (StackTraceElement el : Thread.currentThread().getStackTrace()) {
            String cls = el.getClassName();
            if (startsWithAny(cls, AD_PACKAGE_PREFIXES)) {
                return cls + "." + el.getMethodName();
            }
        }
        return null;
    }

    private static String findSplashOrAdStackFrame() {
        for (StackTraceElement el : Thread.currentThread().getStackTrace()) {
            String cls = el.getClassName();
            if (cls.startsWith(SPLASH_PREFIX) || startsWithAny(cls, AD_PACKAGE_PREFIXES)) {
                return cls + "." + el.getMethodName();
            }
        }
        return null;
    }

    private static boolean isSplashScreen(String className) {
        return className != null && className.startsWith(SPLASH_PREFIX)
                && className.contains("Splash");
    }

    private static boolean isPostSplashScreen(String className) {
        return className != null && (className.endsWith("MainActivity")
                || className.endsWith("LoginActivity")
                || className.endsWith("FlutterBoostActivity")
                || className.endsWith("PortraitFlutterBoostActivity"));
    }

    private static boolean shouldFinishActivity(String className) {
        if (HOT_SPLASH_ACTIVITY.equals(className)) {
            return true;
        }
        return startsWithAny(className, AD_PACKAGE_PREFIXES);
    }

    static boolean startsWithAny(String value, String[] prefixes) {
        if (value == null) {
            return false;
        }
        for (String prefix : prefixes) {
            if (value.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static void simplifyMainHomeUi(Activity activity) {
        try {
            if (!mainIdsResolved) {
                synchronized (HIDDEN_MAIN_VIEW_IDS) {
                    if (!mainIdsResolved) {
                        for (String idName : HIDDEN_MAIN_VIEW_NAMES) {
                            int id = activity.getResources().getIdentifier(idName, "id", TARGET_PKG);
                            if (id != 0) {
                                HIDDEN_MAIN_VIEW_IDS.add(id);
                            }
                        }
                        homeTabId = activity.getResources().getIdentifier("rb_home", "id", TARGET_PKG);
                        nsvContentId = activity.getResources().getIdentifier("nsv_content", "id", TARGET_PKG);
                        int sbId = activity.getResources().getIdentifier("status_bar_height", "dimen", "android");
                        int sbHeight = sbId > 0 ? activity.getResources().getDimensionPixelSize(sbId) : 0;
                        int extraTop = (int) (40 * activity.getResources().getDisplayMetrics().density);
                        statusBarPadTop = sbHeight + extraTop;
                        mainIdsResolved = true;
                    }
                }
            }
            for (int id : HIDDEN_MAIN_VIEW_IDS) {
                View v = activity.findViewById(id);
                if (v != null && v.getVisibility() != View.GONE) {
                    v.setVisibility(View.GONE);
                }
            }
            if (nsvContentId != 0) {
                View nsv = activity.findViewById(nsvContentId);
                if (nsv != null) {
                    applyStatusBarPadding(nsv);
                }
            }
            if (homeTabId != 0) {
                View homeTab = activity.findViewById(homeTabId);
                if (homeTab instanceof RadioButton && !((RadioButton) homeTab).isChecked()) {
                    ((RadioButton) homeTab).setChecked(true);
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(MainHook.TAG + "simplifyMainHomeUi failed: " + t);
        }
    }

    private static void applyStatusBarPadding(View view) {
        if (statusBarPadTop > 0 && view.getPaddingTop() < statusBarPadTop) {
            view.setPadding(
                    view.getPaddingLeft(),
                    statusBarPadTop,
                    view.getPaddingRight(),
                    view.getPaddingBottom());
        }
    }

    private static boolean isSkipOrCloseView(String className) {
        String lower = className.toLowerCase();
        return lower.contains("skip") || lower.contains("close") || lower.contains("countdown");
    }
}

package com.telecom.adblock;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.CheckBox;
import android.widget.TextView;

import com.fuckad.xposed.XC_MethodHook;
import com.fuckad.xposed.XposedBridge;
import com.fuckad.xposed.XposedHelpers;
import com.fuckad.xposed.callbacks.XC_LoadPackage;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Splash-ad and popup-dialog ad blocker for China Telecom (com.ct.client).
 *
 * Uses both early framework hooks AND post-unpack direct hooks (via Application.attachBaseContext
 * and Instrumentation.newActivity) because Bangcle (s.h.e.l.l.S / libexec.so) decrypts real DEX
 * classes after onPackageLoaded/onPackageReady. Zero global View hooks.
 */
public class MainHook {

    static final String TAG = "[TelecomAdBlock] ";
    private static final String LOGCAT_TAG = "FuckAdTelecom";
    private static final String TARGET_PKG = "com.ct.client";
    private static final String SPLASH_ACTIVITY = "com.ct.client.activity.SplashActivity";
    private static final String WARM_START_ACTIVITY = "com.ct.client.push.WarmStartActivity";
    private static final String MAIN_ACTIVITY = "com.ct.client.activity.MainActivity";
    private static final String CONFIRM_DIALOG_ACTIVITY = "com.ct.client.common.ConfirmDialogActivity";

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final long MAX_SPLASH_POLL_MS = 8000L;

    private static final Set<ClassLoader> HOOKED_APP_LOADERS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private static volatile boolean earlyInstalled = false;
    private static volatile boolean isSplashActive = false;
    private static volatile boolean splashAdSeen = false;
    private static volatile long splashStartMs = 0L;
    private static volatile long lastSkipClickMs = 0L;
    private static volatile boolean splashInfoLogged = false;
    private static volatile boolean idsResolved = false;
    private static volatile boolean splashHookedDirect = false;
    private static volatile boolean attachLogged = false;

    // Splash resource IDs (resolved dynamically via getIdentifier)
    private static volatile int idBtSkip = 0;
    private static volatile int idIvLogo = 0;
    private static volatile int idTvShare = 0;
    private static volatile int idRlLink = 0;

    // Popup dialog resource IDs (layout/dialog_for_login & layout/dialog_for_lottie)
    private static volatile int idRlActivity = 0;
    private static volatile int idIvBg = 0;
    private static volatile int idTvAdMark = 0;
    private static volatile int idClose = 0;
    private static volatile int idCbNoMore = 0;
    private static volatile int idLottieSolar = 0;
    private static volatile int idIvClose = 0;

    private static void log(String msg) {
        XposedBridge.log(TAG + msg);
        Log.i(LOGCAT_TAG, msg);
    }

    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !TARGET_PKG.equals(lpparam.packageName)) {
            return;
        }
        log("Loaded process: " + lpparam.processName);
        installEarly();
        tryHookUnpackedClasses(lpparam.classLoader, "onPackageReady");
    }

    public static synchronized void installEarly() {
        if (earlyInstalled) {
            return;
        }
        int ok = 0;
        if (hookUnpackTriggers()) ok++;
        if (hookActivities()) ok++;
        if (hookDialogs()) ok++;
        if (hookSplashTimers()) ok++;
        earlyInstalled = true;
        log("installEarly done groups=" + ok + "/4");
    }

    private static boolean hookUnpackTriggers() {
        int hits = 0;
        try {
            Method attach = Application.class.getDeclaredMethod("attachBaseContext", Context.class);
            XposedBridge.hookMethod(attach, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object ctxObj = param.args != null && param.args.length > 0 ? param.args[0] : null;
                    if (ctxObj instanceof Context) {
                        Context ctx = (Context) ctxObj;
                        if (!attachLogged) {
                            attachLogged = true;
                            log("Application.attachBaseContext after: app="
                                    + (param.thisObject == null ? "null" : param.thisObject.getClass().getName())
                                    + " cl=" + ctx.getClassLoader().getClass().getName());
                        }
                        tryHookUnpackedClasses(ctx.getClassLoader(), "attachBaseContext");
                    }
                }
            });
            hits++;
        } catch (Throwable t) {
            log("hook Application.attachBaseContext failed: " + t);
        }

        try {
            Method callApp = Instrumentation.class.getDeclaredMethod(
                    "callApplicationOnCreate", Application.class);
            XposedBridge.hookMethod(callApp, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] instanceof Application) {
                        Application app = (Application) param.args[0];
                        tryHookUnpackedClasses(app.getClass().getClassLoader(), "callAppOnCreate");
                    }
                }
            });
            hits++;
        } catch (Throwable t) {
            log("hook Instrumentation.callApplicationOnCreate failed: " + t);
        }

        try {
            Method newAct = Instrumentation.class.getDeclaredMethod(
                    "newActivity", ClassLoader.class, String.class, Intent.class);
            XposedBridge.hookMethod(newAct, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length >= 2
                            && param.args[0] instanceof ClassLoader) {
                        String cls = String.valueOf(param.args[1]);
                        if (isSplashActivity(cls) || MAIN_ACTIVITY.equals(cls)
                                || CONFIRM_DIALOG_ACTIVITY.equals(cls)) {
                            log("newActivity: " + cls);
                        }
                        tryHookUnpackedClasses((ClassLoader) param.args[0], "newActivity");
                    }
                }
            });
            hits++;
        } catch (Throwable t) {
            log("hook Instrumentation.newActivity failed: " + t);
        }

        try {
            Method callCreate = Instrumentation.class.getDeclaredMethod(
                    "callActivityOnCreate", Activity.class, Bundle.class);
            XposedBridge.hookMethod(callCreate, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] instanceof Activity) {
                        Activity act = (Activity) param.args[0];
                        onActivityCreateBefore(act, "callActivityOnCreate");
                    }
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] instanceof Activity) {
                        Activity act = (Activity) param.args[0];
                        onActivityCreateAfter(act, "callActivityOnCreate");
                    }
                }
            });
            hits++;
        } catch (Throwable t) {
            log("hook Instrumentation.callActivityOnCreate failed: " + t);
        }

        log("hookUnpackTriggers hits=" + hits + "/4");
        return hits > 0;
    }

    public static void tryHookUnpackedClasses(ClassLoader cl, String source) {
        if (cl == null || splashHookedDirect || HOOKED_APP_LOADERS.contains(cl)) {
            return;
        }
        Class<?> splashCls = XposedHelpers.findClassIfExists(SPLASH_ACTIVITY, cl);
        if (splashCls == null) {
            return;
        }
        if (!HOOKED_APP_LOADERS.add(cl)) {
            return;
        }
        splashHookedDirect = true;
        log("Attached unpacked ClassLoader via " + source + ": " + cl.getClass().getName());

        try {
            XposedHelpers.findAndHookMethod(splashCls, "onCreate", Bundle.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    onActivityCreateBefore((Activity) param.thisObject, "SplashActivity.onCreate");
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    onActivityCreateAfter((Activity) param.thisObject, "SplashActivity.onCreate");
                }
            });
            log("Hooked SplashActivity.onCreate directly");
        } catch (Throwable t) {
            log("Hook SplashActivity.onCreate failed: " + t);
        }

        Class<?> confirmCls = XposedHelpers.findClassIfExists(CONFIRM_DIALOG_ACTIVITY, cl);
        if (confirmCls != null) {
            try {
                XposedHelpers.findAndHookMethod(confirmCls, "onCreate", Bundle.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Activity act = (Activity) param.thisObject;
                        if (act != null) {
                            checkPromoActivity(act);
                        }
                    }
                });
                log("Hooked ConfirmDialogActivity.onCreate directly");
            } catch (Throwable t) {
                log("Hook ConfirmDialogActivity.onCreate failed: " + t);
            }
        }
    }

    private static void ensureIds(Context ctx) {
        if (idsResolved || ctx == null) {
            return;
        }
        synchronized (MainHook.class) {
            if (idsResolved) {
                return;
            }
            try {
                idBtSkip = resId(ctx, "btSkip");
                idIvLogo = resId(ctx, "ivLogo");
                idTvShare = resId(ctx, "tvShare");
                idRlLink = resId(ctx, "rlLink");

                idRlActivity = resId(ctx, "rlActivity");
                idIvBg = resId(ctx, "ivBg");
                idTvAdMark = resId(ctx, "tvAdMark");
                idClose = resId(ctx, "close");
                idCbNoMore = resId(ctx, "cbNoMore");
                idLottieSolar = resId(ctx, "lottieSolar");
                idIvClose = resId(ctx, "ivClose");

                idsResolved = (idBtSkip != 0 || idClose != 0 || idCbNoMore != 0);
                log("Resolved IDs: btSkip=" + hex(idBtSkip)
                        + " ivLogo=" + hex(idIvLogo)
                        + " tvShare=" + hex(idTvShare)
                        + " rlLink=" + hex(idRlLink)
                        + " rlActivity=" + hex(idRlActivity)
                        + " ivBg=" + hex(idIvBg)
                        + " close=" + hex(idClose)
                        + " cbNoMore=" + hex(idCbNoMore));
            } catch (Throwable t) {
                log("ensureIds failed: " + t);
            }
        }
    }

    private static int resId(Context ctx, String name) {
        return ctx.getResources().getIdentifier(name, "id", TARGET_PKG);
    }

    private static String hex(int id) {
        return "0x" + Integer.toHexString(id);
    }

    private static boolean hookActivities() {
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onCreate", Bundle.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    onActivityCreateBefore((Activity) param.thisObject, "Activity.onCreate");
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    onActivityCreateAfter((Activity) param.thisObject, "Activity.onCreate");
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
                    if (isSplashActivity(name)) {
                        ensureIds(activity);
                        isSplashActive = true;
                        if (splashStartMs == 0L) {
                            splashStartMs = SystemClock.uptimeMillis();
                        }
                        scheduleSplashPoll(activity, 0L);
                    } else if (MAIN_ACTIVITY.equals(name)) {
                        isSplashActive = false;
                        splashAdSeen = false;
                    }
                }
            });

            XposedHelpers.findAndHookMethod(Activity.class, "onDestroy", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Activity activity = (Activity) param.thisObject;
                    if (activity != null && isSplashActivity(activity.getClass().getName())) {
                        isSplashActive = false;
                        splashAdSeen = false;
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            log("hookActivities failed: " + t);
            return false;
        }
    }

    private static void onActivityCreateBefore(Activity activity, String source) {
        if (activity == null) {
            return;
        }
        String name = activity.getClass().getName();
        if (isSplashActivity(name)) {
            ensureIds(activity);
            isSplashActive = true;
            splashAdSeen = false;
            splashStartMs = SystemClock.uptimeMillis();
            lastSkipClickMs = 0L;
            splashInfoLogged = false;
            log("Splash active (" + source + "): " + name);
        } else if (MAIN_ACTIVITY.equals(name)) {
            isSplashActive = false;
            splashAdSeen = false;
            log("MainActivity active (" + source + ")");
        }
    }

    private static void onActivityCreateAfter(Activity activity, String source) {
        if (activity == null) {
            return;
        }
        String name = activity.getClass().getName();
        if (isSplashActivity(name)) {
            scheduleSplashPoll(activity, 0L);
        } else if (CONFIRM_DIALOG_ACTIVITY.equals(name)) {
            checkPromoActivity(activity);
        }
    }

    private static void checkPromoActivity(final Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        ensureIds(activity);
        String reason = matchPromoViews(
                idRlActivity != 0 ? activity.findViewById(idRlActivity) : null,
                idIvBg != 0 ? activity.findViewById(idIvBg) : null,
                idClose != 0 ? activity.findViewById(idClose) : null,
                idCbNoMore != 0 ? activity.findViewById(idCbNoMore) : null,
                idTvAdMark != 0 ? activity.findViewById(idTvAdMark) : null,
                idLottieSolar != 0 ? activity.findViewById(idLottieSolar) : null,
                idIvClose != 0 ? activity.findViewById(idIvClose) : null);
        if (reason != null) {
            log("Closing ConfirmDialogActivity promo (" + reason + ")");
            Window w = activity.getWindow();
            if (w != null) {
                w.setDimAmount(0f);
                View d = w.getDecorView();
                if (d != null) {
                    d.setAlpha(0f);
                    d.setVisibility(View.GONE);
                }
            }
            MAIN_HANDLER.post(() -> {
                try {
                    if (idCbNoMore != 0) {
                        View cb = activity.findViewById(idCbNoMore);
                        if (cb instanceof CheckBox && !((CheckBox) cb).isChecked()) {
                            ((CheckBox) cb).setChecked(true);
                        }
                    }
                    View closeBtn = idClose != 0 ? activity.findViewById(idClose) : null;
                    if (closeBtn != null && closeBtn.hasOnClickListeners()) {
                        closeBtn.performClick();
                    }
                    if (!activity.isFinishing()) {
                        activity.finish();
                        activity.overridePendingTransition(0, 0);
                    }
                } catch (Throwable t) {
                    try {
                        activity.finish();
                    } catch (Throwable ignored) {
                    }
                }
            });
        } else {
            log("ConfirmDialogActivity kept (not promo layout)");
        }
    }

    private static boolean isSplashActivity(String name) {
        return SPLASH_ACTIVITY.equals(name) || WARM_START_ACTIVITY.equals(name);
    }

    private static void scheduleSplashPoll(final Activity activity, long delayMs) {
        MAIN_HANDLER.postDelayed(() -> attemptSplashSkip(activity), delayMs);
    }

    private static void attemptSplashSkip(Activity activity) {
        if (!isSplashActive || activity == null || activity.isFinishing()) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        long elapsed = now - splashStartMs;
        if (elapsed > MAX_SPLASH_POLL_MS) {
            if (!splashInfoLogged) {
                splashInfoLogged = true;
                log("Splash poll timeout (" + elapsed + "ms), adSeen=" + splashAdSeen);
            }
            return;
        }
        try {
            ensureIds(activity);

            View shareBtn = idTvShare != 0 ? activity.findViewById(idTvShare) : null;
            View linkBox = idRlLink != 0 ? activity.findViewById(idRlLink) : null;
            View skipBtn = idBtSkip != 0 ? activity.findViewById(idBtSkip) : null;

            boolean adVisible = (shareBtn != null && shareBtn.getVisibility() == View.VISIBLE)
                    || (linkBox != null && linkBox.getVisibility() == View.VISIBLE)
                    || (skipBtn != null && skipBtn.getVisibility() == View.VISIBLE);

            if (adVisible) {
                splashAdSeen = true;
                hideSplashPromoViews(activity, shareBtn, linkBox);
            }

            if (skipBtn == null || skipBtn.getVisibility() != View.VISIBLE) {
                View textSkip = findSkipViewByText(activity.getWindow() != null
                        ? activity.getWindow().getDecorView() : null);
                if (textSkip != null) {
                    skipBtn = textSkip;
                    splashAdSeen = true;
                }
            }

            if (!splashInfoLogged && (adVisible || elapsed >= 1000L)) {
                splashInfoLogged = true;
                log("Splash state @" + elapsed + "ms:"
                        + " adVisible=" + adVisible
                        + " skip=" + (skipBtn == null ? "null"
                        : ("vis=" + skipBtn.getVisibility() + ",click=" + skipBtn.hasOnClickListeners()))
                        + " share=" + (shareBtn == null ? "null" : shareBtn.getVisibility())
                        + " link=" + (linkBox == null ? "null" : linkBox.getVisibility()));
            }

            if (skipBtn != null && (now - lastSkipClickMs >= 250L)) {
                boolean canClick = skipBtn.getVisibility() == View.VISIBLE
                        || (skipBtn.hasOnClickListeners() && elapsed >= 150L);
                if (canClick) {
                    lastSkipClickMs = now;
                    boolean clicked = skipBtn.performClick();
                    if (!clicked && skipBtn.isEnabled()) {
                        skipBtn.callOnClick();
                    }
                    log("Triggered skip click=" + clicked
                            + " vis=" + skipBtn.getVisibility()
                            + " elapsed=" + elapsed + "ms");
                }
            }
        } catch (Throwable t) {
            log("attemptSplashSkip failed: " + t);
        }

        if (isSplashActive && !activity.isFinishing()) {
            long nextDelay = elapsed < 600L ? 40L : (elapsed < 2500L ? 100L : 200L);
            scheduleSplashPoll(activity, nextDelay);
        }
    }

    private static void hideSplashPromoViews(Activity activity, View shareBtn, View linkBox) {
        try {
            if (idIvLogo != 0) {
                View logo = activity.findViewById(idIvLogo);
                if (logo != null) {
                    logo.setAlpha(0f);
                }
            }
            if (shareBtn != null) {
                shareBtn.setVisibility(View.GONE);
            }
            if (linkBox != null) {
                linkBox.setVisibility(View.GONE);
            }
        } catch (Throwable ignored) {
        }
    }

    private static View findSkipViewByText(View root) {
        if (root == null) {
            return null;
        }
        if (root instanceof TextView && root.getVisibility() == View.VISIBLE) {
            CharSequence text = ((TextView) root).getText();
            if (text != null) {
                String s = text.toString().trim();
                if (s.startsWith("跳过") || s.equalsIgnoreCase("skip")) {
                    return root;
                }
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                View found = findSkipViewByText(vg.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static boolean hookDialogs() {
        try {
            XposedHelpers.findAndHookMethod(Dialog.class, "show", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Dialog dialog = (Dialog) param.thisObject;
                    if (dialog == null) {
                        return;
                    }
                    ensureIds(dialog.getContext());
                    if (matchPromoPopupReason(dialog) != null) {
                        suppressDialogWindow(dialog);
                    }
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Dialog dialog = (Dialog) param.thisObject;
                    if (dialog == null) {
                        return;
                    }
                    ensureIds(dialog.getContext());
                    String reason = matchPromoPopupReason(dialog);
                    if (reason != null) {
                        suppressDialogWindow(dialog);
                        log("Dismissing popup ad (" + reason + "): " + dialog.getClass().getName());
                        dismissPopupCleanly(dialog);
                    } else {
                        String cls = dialog.getClass().getName();
                        if (cls.startsWith("com.ct.client.") && hasCbNoMore(dialog)) {
                            log("Observed dialog with cbNoMore: " + cls);
                        }
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            log("hookDialogs failed: " + t);
            return false;
        }
    }

    private static String matchPromoPopupReason(Dialog dialog) {
        try {
            return matchPromoViews(
                    idRlActivity != 0 ? dialog.findViewById(idRlActivity) : null,
                    idIvBg != 0 ? dialog.findViewById(idIvBg) : null,
                    idClose != 0 ? dialog.findViewById(idClose) : null,
                    idCbNoMore != 0 ? dialog.findViewById(idCbNoMore) : null,
                    idTvAdMark != 0 ? dialog.findViewById(idTvAdMark) : null,
                    idLottieSolar != 0 ? dialog.findViewById(idLottieSolar) : null,
                    idIvClose != 0 ? dialog.findViewById(idIvClose) : null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String matchPromoViews(View rlActivity, View ivBg, View closeBtn,
                                          View cbNoMore, View tvAdMark,
                                          View lottie, View ivClose) {
        if (rlActivity != null && ivBg != null && closeBtn != null && cbNoMore != null) {
            return tvAdMark != null ? "dialog_for_login+adMark" : "dialog_for_login";
        }
        if (lottie != null && ivClose != null) {
            return "dialog_for_lottie";
        }
        return null;
    }

    private static boolean hasCbNoMore(Dialog dialog) {
        try {
            return idCbNoMore != 0 && dialog.findViewById(idCbNoMore) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void suppressDialogWindow(Dialog dialog) {
        try {
            Window window = dialog.getWindow();
            if (window != null) {
                window.setDimAmount(0f);
                View decor = window.getDecorView();
                if (decor != null) {
                    decor.setAlpha(0f);
                    decor.setVisibility(View.GONE);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void dismissPopupCleanly(final Dialog dialog) {
        MAIN_HANDLER.post(() -> {
            try {
                if (idCbNoMore != 0) {
                    View cb = dialog.findViewById(idCbNoMore);
                    if (cb instanceof CheckBox && !((CheckBox) cb).isChecked()) {
                        ((CheckBox) cb).setChecked(true);
                    }
                }
                View closeBtn = idClose != 0 ? dialog.findViewById(idClose) : null;
                if (closeBtn == null && idIvClose != 0) {
                    closeBtn = dialog.findViewById(idIvClose);
                }
                if (closeBtn != null && closeBtn.hasOnClickListeners()) {
                    closeBtn.performClick();
                }
                if (dialog.isShowing()) {
                    dialog.dismiss();
                }
            } catch (Throwable t) {
                try {
                    if (dialog.isShowing()) {
                        dialog.dismiss();
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static boolean hookSplashTimers() {
        try {
            Method sendAtTime = Handler.class.getDeclaredMethod(
                    "sendMessageAtTime", Message.class, long.class);
            XposedBridge.hookFast(sendAtTime, chain -> {
                if (!isSplashActive) {
                    return chain.proceed();
                }
                Object arg1 = chain.getArg(1);
                if (!(arg1 instanceof Long)) {
                    return chain.proceed();
                }
                long now = SystemClock.uptimeMillis();
                long uptimeMillis = (Long) arg1;
                long delay = uptimeMillis - now;
                if (delay < 500L || delay > 10000L) {
                    return chain.proceed();
                }
                String caller = findSplashStackFrame();
                if (caller != null) {
                    log("Accelerated splash timer " + delay + "ms -> 50ms (" + caller + ")");
                    return chain.proceed(new Object[]{chain.getArg(0), now + 50L});
                }
                return chain.proceed();
            });
            return true;
        } catch (Throwable t) {
            log("hookSplashTimers failed: " + t);
            return false;
        }
    }

    private static String findSplashStackFrame() {
        for (StackTraceElement el : Thread.currentThread().getStackTrace()) {
            String cls = el.getClassName();
            if (cls.startsWith(SPLASH_ACTIVITY)
                    || cls.startsWith(WARM_START_ACTIVITY)
                    || (splashAdSeen && "android.os.CountDownTimer".equals(cls))) {
                return cls + "." + el.getMethodName();
            }
        }
        return null;
    }
}

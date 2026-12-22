package com.telecom.adblock;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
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

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Splash-ad and popup-dialog ad blocker for China Telecom (com.ct.client).
 *
 * Bangcle (s.h.e.l.l.S / libexec.so / MSEC) silently bypasses/restores ArtMethod hooks on
 * Activity/Instrumentation/Dialog bootclasspath methods. Therefore the primary mechanism uses
 * Application.registerActivityLifecycleCallbacks(...) obtained via ActivityThread.currentApplication(),
 * which is pure Android API and cannot be undone by ArtMethod restoration.
 *
 * Zero global View hooks.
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
    private static final int MAX_APP_ATTACH_RETRIES = 400;

    private static volatile boolean earlyInstalled = false;
    private static final Set<Application> REGISTERED_APPS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static volatile boolean realAppRegistered = false;
    private static volatile boolean isSplashActive = false;
    private static volatile boolean splashAdSeen = false;
    private static volatile long splashStartMs = 0L;
    private static volatile long lastSkipClickMs = 0L;
    private static volatile boolean splashInfoLogged = false;
    private static volatile boolean idsResolved = false;

    // Splash resource IDs (layout/activity_splash_new)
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
    }

    public static synchronized void installEarly() {
        if (earlyInstalled) {
            return;
        }
        earlyInstalled = true;
        scheduleLifecycleAttach(0);
        hookAttachBaseContextFallback();
        hookDialogShowFallback();
        hookSplashTimers();
        log("installEarly scheduled lifecycle attach + fallbacks");
    }

    /**
     * Pure-Java watcher: polls ActivityThread.currentApplication() on the main thread until
     * Bangcle (s.h.e.l.l.S / libexec.so) finishes creating the Application, then registers
     * standard ActivityLifecycleCallbacks (completely immune to ArtMethod unhooking).
     */
    private static void scheduleLifecycleAttach(final int attempt) {
        if (realAppRegistered || attempt > MAX_APP_ATTACH_RETRIES) {
            return;
        }
        MAIN_HANDLER.postDelayed(() -> {
            if (realAppRegistered) {
                return;
            }
            Application app = getCurrentApplication();
            if (app != null) {
                registerLifecycleCallbacks(app, "currentApplication@" + attempt);
            }
            if (!realAppRegistered) {
                scheduleLifecycleAttach(attempt + 1);
            }
        }, attempt < 10 ? 0L : 15L);
    }

    private static Application getCurrentApplication() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method m = at.getDeclaredMethod("currentApplication");
            m.setAccessible(true);
            Object res = m.invoke(null);
            return res instanceof Application ? (Application) res : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isStubApplication(Application app) {
        String name = app.getClass().getName();
        return name.startsWith("s.h.e.l.l.") || name.contains("StubApp");
    }

    private static synchronized void registerLifecycleCallbacks(Application app, String source) {
        if (app == null || !REGISTERED_APPS.add(app)) {
            return;
        }
        if (!isStubApplication(app)) {
            realAppRegistered = true;
        }
        ensureIds(app);
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                handleActivityCreated(activity, "lifecycle");
            }

            @Override
            public void onActivityStarted(Activity activity) {
            }

            @Override
            public void onActivityResumed(Activity activity) {
                handleActivityResumed(activity);
            }

            @Override
            public void onActivityPaused(Activity activity) {
            }

            @Override
            public void onActivityStopped(Activity activity) {
            }

            @Override
            public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
            }

            @Override
            public void onActivityDestroyed(Activity activity) {
                if (activity != null && isSplashActivity(activity.getClass().getName())) {
                    isSplashActive = false;
                    splashAdSeen = false;
                }
            }
        });
        log("Registered ActivityLifecycleCallbacks via " + source
                + " app=" + app.getClass().getName()
                + " real=" + (!isStubApplication(app)));
    }

    private static void hookAttachBaseContextFallback() {
        try {
            Method attach = ContextWrapper.class.getDeclaredMethod("attachBaseContext", Context.class);
            XposedBridge.hookMethod(attach, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof Application) {
                        registerLifecycleCallbacks((Application) param.thisObject, "attachBaseContext");
                    }
                }
            });
        } catch (Throwable t) {
            log("hook ContextWrapper.attachBaseContext failed: " + t);
        }
    }

    private static void hookDialogShowFallback() {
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
                        log("Dismissing popup dialog (" + reason + "): " + dialog.getClass().getName());
                        dismissPopupCleanly(dialog);
                    }
                }
            });
        } catch (Throwable t) {
            log("hook Dialog.show failed: " + t);
        }
    }

    private static void handleActivityCreated(Activity activity, String source) {
        if (activity == null) {
            return;
        }
        String name = activity.getClass().getName();
        ensureIds(activity);
        if (isSplashActivity(name)) {
            isSplashActive = true;
            splashAdSeen = false;
            splashStartMs = SystemClock.uptimeMillis();
            lastSkipClickMs = 0L;
            splashInfoLogged = false;
            log("Splash active (" + source + "): " + name);
            scheduleSplashPoll(activity, 0L);
        } else if (MAIN_ACTIVITY.equals(name)) {
            isSplashActive = false;
            splashAdSeen = false;
            log("MainActivity created (" + source + ")");
            schedulePopupWindowScan(activity);
        } else if (CONFIRM_DIALOG_ACTIVITY.equals(name)) {
            checkPromoActivity(activity);
        }
    }

    private static void handleActivityResumed(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        String name = activity.getClass().getName();
        if (isSplashActivity(name)) {
            isSplashActive = true;
            if (splashStartMs == 0L) {
                splashStartMs = SystemClock.uptimeMillis();
            }
            scheduleSplashPoll(activity, 0L);
        } else if (MAIN_ACTIVITY.equals(name)) {
            isSplashActive = false;
            splashAdSeen = false;
            schedulePopupWindowScan(activity);
        } else if (CONFIRM_DIALOG_ACTIVITY.equals(name)) {
            checkPromoActivity(activity);
        }
    }

    /**
     * Scans WindowManagerGlobal's top-level decor views briefly after MainActivity opens,
     * catching promo Dialogs even when Bangcle (libexec.so) bypasses Dialog.show() ArtMethod hooks.
     */
    private static void schedulePopupWindowScan(final Activity activity) {
        long[] delays = {400L, 1000L, 1800L, 2800L};
        for (long d : delays) {
            MAIN_HANDLER.postDelayed(() -> scanGlobalWindowsForPromo(activity), d);
        }
    }

    @SuppressWarnings("unchecked")
    private static void scanGlobalWindowsForPromo(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        try {
            ensureIds(activity);
            Class<?> wmgCls = Class.forName("android.view.WindowManagerGlobal");
            Object wmg = wmgCls.getDeclaredMethod("getInstance").invoke(null);
            Field fViews = wmgCls.getDeclaredField("mViews");
            fViews.setAccessible(true);
            Object obj = fViews.get(wmg);
            if (!(obj instanceof List)) {
                return;
            }
            List<View> views = (List<View>) obj;
            for (int i = 0; i < views.size(); i++) {
                View root = views.get(i);
                if (root == null || root.getVisibility() != View.VISIBLE) {
                    continue;
                }
                String reason = matchPromoViews(
                        idRlActivity != 0 ? root.findViewById(idRlActivity) : null,
                        idIvBg != 0 ? root.findViewById(idIvBg) : null,
                        idClose != 0 ? root.findViewById(idClose) : null,
                        idCbNoMore != 0 ? root.findViewById(idCbNoMore) : null,
                        idTvAdMark != 0 ? root.findViewById(idTvAdMark) : null,
                        idLottieSolar != 0 ? root.findViewById(idLottieSolar) : null,
                        idIvClose != 0 ? root.findViewById(idIvClose) : null);
                if (reason != null) {
                    log("Dismissing popup via WindowManagerGlobal (" + reason + ")");
                    root.setAlpha(0f);
                    root.setVisibility(View.GONE);
                    clickCloseAndSuppress(root);
                }
            }
        } catch (Throwable ignored) {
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
                    if (w != null && w.getDecorView() != null) {
                        clickCloseAndSuppress(w.getDecorView());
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

    private static void clickCloseAndSuppress(View root) {
        try {
            if (idCbNoMore != 0) {
                View cb = root.findViewById(idCbNoMore);
                if (cb instanceof CheckBox && !((CheckBox) cb).isChecked()) {
                    ((CheckBox) cb).setChecked(true);
                }
            }
            View closeBtn = idClose != 0 ? root.findViewById(idClose) : null;
            if (closeBtn == null && idIvClose != 0) {
                closeBtn = root.findViewById(idIvClose);
            }
            if (closeBtn != null && closeBtn.hasOnClickListeners()) {
                closeBtn.performClick();
            }
        } catch (Throwable ignored) {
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
                Window w = dialog.getWindow();
                if (w != null && w.getDecorView() != null) {
                    clickCloseAndSuppress(w.getDecorView());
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

    private static void hookSplashTimers() {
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
        } catch (Throwable t) {
            log("hookSplashTimers failed: " + t);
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

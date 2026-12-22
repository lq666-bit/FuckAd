package com.telecom.adblock;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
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

/**
 * Splash-ad and popup-dialog ad blocker for China Telecom (com.ct.client).
 *
 * Designed specifically for China Telecom's Bangcle (s.h.e.l.l.S / libmsec.so) packed binary:
 * installs lightweight system hooks (Activity / Dialog / Splash-gated Handler) in
 * onPackageLoaded without relying on onPackageReady, and avoids global View hooks so normal
 * UI scrolling stays completely native and lag-free.
 *
 * Verified layouts from com.ct.client 13.1.0 (resources.arsc):
 * - Splash promo: layout/activity_splash_new (rlSplashImage, ivLogo, tvShare, btSkip, rlLink, ivLink)
 * - Home promo popup: layout/dialog_for_login (rlBg, rlActivity, ivBg, tvAdMark, rlIcon, ivIcon, close, cbNoMore)
 * - Lottie promo popup: layout/dialog_for_lottie (lottieSolar, ivClose)
 */
public class MainHook {

    static final String TAG = "[TelecomAdBlock] ";
    private static final String TARGET_PKG = "com.ct.client";
    private static final String SPLASH_ACTIVITY = "com.ct.client.activity.SplashActivity";
    private static final String WARM_START_ACTIVITY = "com.ct.client.push.WarmStartActivity";
    private static final String MAIN_ACTIVITY = "com.ct.client.activity.MainActivity";

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final long MAX_SPLASH_POLL_MS = 8000L;

    private static volatile boolean earlyInstalled = false;
    private static volatile boolean isSplashActive = false;
    private static volatile boolean splashAdSeen = false;
    private static volatile long splashStartMs = 0L;
    private static volatile long lastSkipClickMs = 0L;
    private static volatile boolean splashInfoLogged = false;
    private static volatile boolean idsResolved = false;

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

    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !TARGET_PKG.equals(lpparam.packageName)) {
            return;
        }
        XposedBridge.log(TAG + "Loaded process: " + lpparam.processName);
        installEarly();
    }

    public static synchronized void installEarly() {
        if (earlyInstalled) {
            return;
        }
        int ok = 0;
        if (hookActivities()) ok++;
        if (hookDialogs()) ok++;
        if (hookSplashTimers()) ok++;
        earlyInstalled = true;
        XposedBridge.log(TAG + "installEarly done groups=" + ok + "/3");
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
                XposedBridge.log(TAG + "Resolved IDs: btSkip=" + hex(idBtSkip)
                        + " rlActivity=" + hex(idRlActivity)
                        + " ivBg=" + hex(idIvBg)
                        + " close=" + hex(idClose)
                        + " cbNoMore=" + hex(idCbNoMore)
                        + " lottieSolar=" + hex(idLottieSolar));
            } catch (Throwable t) {
                XposedBridge.log(TAG + "ensureIds failed: " + t);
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
                    Activity activity = (Activity) param.thisObject;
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
                        XposedBridge.log(TAG + "Splash active: " + name);
                    } else if (MAIN_ACTIVITY.equals(name)) {
                        isSplashActive = false;
                        splashAdSeen = false;
                    }
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Activity activity = (Activity) param.thisObject;
                    if (activity == null) {
                        return;
                    }
                    if (isSplashActivity(activity.getClass().getName())) {
                        scheduleSplashPoll(activity, 0L);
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
            XposedBridge.log(TAG + "hookActivities failed: " + t);
            return false;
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
                XposedBridge.log(TAG + "Splash poll timeout (" + elapsed + "ms), adSeen=" + splashAdSeen);
            }
            return;
        }
        try {
            ensureIds(activity);

            // Detect splash promo screen and suppress its visual flash immediately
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

            if (!splashInfoLogged && (adVisible || elapsed >= 1200L)) {
                splashInfoLogged = true;
                XposedBridge.log(TAG + "Splash state @" + elapsed + "ms:"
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
                    XposedBridge.log(TAG + "Triggered skip click=" + clicked
                            + " vis=" + skipBtn.getVisibility()
                            + " elapsed=" + elapsed + "ms");
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "attemptSplashSkip failed: " + t);
        }

        // Keep polling while SplashActivity is still on screen (stops as soon as MainActivity starts)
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
                    if (isPromoPopupDialog(dialog)) {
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
                        XposedBridge.log(TAG + "Dismissing popup ad (" + reason + "): "
                                + dialog.getClass().getName());
                        dismissPopupCleanly(dialog);
                    } else {
                        String cls = dialog.getClass().getName();
                        if (cls.startsWith("com.ct.client.") && hasCbNoMore(dialog)) {
                            XposedBridge.log(TAG + "Observed dialog with cbNoMore: " + cls);
                        }
                    }
                }
            });
            return true;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hookDialogs failed: " + t);
            return false;
        }
    }

    private static boolean isPromoPopupDialog(Dialog dialog) {
        return matchPromoPopupReason(dialog) != null;
    }

    private static String matchPromoPopupReason(Dialog dialog) {
        try {
            // Exact signature #1: layout/dialog_for_login (home/login promo poster popup)
            // Contains rlActivity + ivBg + close + cbNoMore (and optional tvAdMark).
            if (idRlActivity != 0 && idIvBg != 0 && idClose != 0 && idCbNoMore != 0) {
                View rlActivity = dialog.findViewById(idRlActivity);
                View ivBg = dialog.findViewById(idIvBg);
                View closeBtn = dialog.findViewById(idClose);
                View cbNoMore = dialog.findViewById(idCbNoMore);
                if (rlActivity != null && ivBg != null && closeBtn != null && cbNoMore != null) {
                    boolean hasAdMark = idTvAdMark != 0 && dialog.findViewById(idTvAdMark) != null;
                    return hasAdMark ? "dialog_for_login+adMark" : "dialog_for_login";
                }
            }
            // Exact signature #2: layout/dialog_for_lottie (fullscreen Lottie promo popup)
            if (idLottieSolar != 0 && idIvClose != 0) {
                View lottie = dialog.findViewById(idLottieSolar);
                View ivClose = dialog.findViewById(idIvClose);
                if (lottie != null && ivClose != null) {
                    return "dialog_for_lottie";
                }
            }
        } catch (Throwable ignored) {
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
                // Check "7天内不再提示" / "不再弹出" if present so app state records suppression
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
                    XposedBridge.log(TAG + "Accelerated splash timer "
                            + delay + "ms -> 50ms (" + caller + ")");
                    return chain.proceed(new Object[]{chain.getArg(0), now + 50L});
                }
                return chain.proceed();
            });
            return true;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hookSplashTimers failed: " + t);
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

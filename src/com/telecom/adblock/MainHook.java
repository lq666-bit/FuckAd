package com.telecom.adblock;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.CheckBox;
import android.widget.TextView;

import com.fuckad.xposed.XposedBridge;
import com.fuckad.xposed.callbacks.XC_LoadPackage;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Splash-ad and popup-dialog ad blocker for China Telecom (com.ct.client).
 *
 * Instead of relying on ArtMethod hooks (which Bangcle s.h.e.l.l.S / libexec.so / MSEC bypasses)
 * or GKD/Accessibility, this replaces WindowManagerGlobal.mViews with a lightweight ArrayList<View>
 * subclass. Every Activity, Dialog, and PopupWindow decor view added in the process passes through
 * mViews.add(View) with zero polling overhead during normal use.
 */
public class MainHook {

    static final String TAG = "[TelecomAdBlock] ";
    private static final String LOGCAT_TAG = "FuckAdTelecom";
    private static final String TARGET_PKG = "com.ct.client";
    private static final long MAX_SPLASH_POLL_MS = 8000L;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Set<View> WATCHED_WINDOWS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private static volatile boolean installed = false;
    private static volatile boolean wmgHooked = false;
    private static volatile boolean idsResolved = false;

    // Splash resource IDs (layout/activity_splash_new)
    private static volatile int idRlSplashImage = 0;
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
        Log.e(LOGCAT_TAG, msg);
    }

    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !TARGET_PKG.equals(lpparam.packageName)) {
            return;
        }
        log("Loaded process: " + lpparam.processName);
        installEarly();
    }

    public static synchronized void installEarly() {
        if (installed) {
            return;
        }
        installed = true;
        tryInstallWindowWatcher(0);
        startColdStartWatcherThread();
    }

    /**
     * One-shot cold-start watcher thread (exits after ~6s, zero ongoing CPU).
     * Never depends on MAIN_HANDLER created during onPackageLoaded.
     */
    private static void startColdStartWatcherThread() {
        Thread t = new Thread(() -> {
            try {
                Class<?> wmgCls = Class.forName("android.view.WindowManagerGlobal");
                Method getInst = wmgCls.getDeclaredMethod("getInstance");
                getInst.setAccessible(true);
                Field fViews = wmgCls.getDeclaredField("mViews");
                fViews.setAccessible(true);

                int lastLoggedSize = -1;
                for (int i = 0; i < 40; i++) {
                    Thread.sleep(150L);
                    Object wmg = getInst.invoke(null);
                    if (wmg == null) {
                        continue;
                    }
                    Object cur = fViews.get(wmg);
                    if (!(cur instanceof ArrayList)) {
                        continue;
                    }
                    @SuppressWarnings("unchecked")
                    ArrayList<View> list = (ArrayList<View>) cur;
                    View[] snapshot;
                    synchronized (list) {
                        snapshot = list.toArray(new View[0]);
                    }
                    if (i == 1 || i == 6 || i == 12 || snapshot.length != lastLoggedSize) {
                        lastLoggedSize = snapshot.length;
                        log("WatchThread t=" + (i * 150) + "ms mViews=" + cur.getClass().getSimpleName()
                                + " size=" + snapshot.length);
                    }
                    for (final View v : snapshot) {
                        if (v != null && !WATCHED_WINDOWS.contains(v)) {
                            v.post(() -> onWindowAdded(v));
                        }
                    }
                }
            } catch (Throwable err) {
                log("WatchThread error: " + err);
            }
        }, "TelecomWatch");
        t.setDaemon(true);
        t.start();
    }

    private static void tryInstallWindowWatcher(final int attempt) {
        if (wmgHooked || attempt > 60) {
            return;
        }
        try {
            Class<?> wmgCls = Class.forName("android.view.WindowManagerGlobal");
            Method getInst = wmgCls.getDeclaredMethod("getInstance");
            getInst.setAccessible(true);
            Object wmg = getInst.invoke(null);
            if (wmg == null) {
                MAIN_HANDLER.postDelayed(() -> tryInstallWindowWatcher(attempt + 1), 20L);
                return;
            }
            Field fViews = wmgCls.getDeclaredField("mViews");
            fViews.setAccessible(true);
            Object current = fViews.get(wmg);
            if (current instanceof WatchingViewList) {
                wmgHooked = true;
                return;
            }
            WatchingViewList replacement = new WatchingViewList();
            if (current instanceof ArrayList) {
                @SuppressWarnings("unchecked")
                ArrayList<View> existing = (ArrayList<View>) current;
                synchronized (existing) {
                    replacement.addAllRaw(existing);
                }
            }
            fViews.set(wmg, replacement);
            wmgHooked = true;
            log("Installed WindowManagerGlobal.mViews watcher (existing=" + replacement.size() + ")");
            for (int i = 0; i < replacement.size(); i++) {
                final View v = replacement.get(i);
                MAIN_HANDLER.post(() -> onWindowAdded(v));
            }
        } catch (Throwable t) {
            log("tryInstallWindowWatcher failed (@" + attempt + "): " + t);
        }
    }

    private static final class WatchingViewList extends ArrayList<View> {
        void addAllRaw(ArrayList<View> items) {
            super.addAll(items);
        }

        @Override
        public boolean add(View view) {
            boolean ok = super.add(view);
            if (view != null) {
                log("mViews.add: " + describeWindow(view));
                view.post(() -> onWindowAdded(view));
            }
            return ok;
        }

        @Override
        public void add(int index, View view) {
            super.add(index, view);
            if (view != null) {
                log("mViews.add@" + index + ": " + describeWindow(view));
                view.post(() -> onWindowAdded(view));
            }
        }
    }

    private static void onWindowAdded(View root) {
        if (root == null || !WATCHED_WINDOWS.add(root)) {
            return;
        }
        try {
            ensureIds(root.getContext());

            // 1. Check popup promo immediately (dialog_for_login / dialog_for_lottie / ConfirmDialogActivity)
            if (checkAndDismissPromo(root, "windowAdd")) {
                return;
            }

            // 2. Check splash promo (layout/activity_splash_new)
            boolean isSplash = (idRlSplashImage != 0 && root.findViewById(idRlSplashImage) != null)
                    || (idBtSkip != 0 && root.findViewById(idBtSkip) != null);
            String title = describeWindow(root);
            log("Window added: " + title + " splash=" + isSplash);

            if (isSplash) {
                pollSplashWindow(root, SystemClock.uptimeMillis(), 0L, false);
            } else {
                // Re-check briefly in case the promo layout inflates right after attach
                long[] delays = {120L, 350L, 800L};
                for (long d : delays) {
                    root.postDelayed(() -> {
                        if (root.isAttachedToWindow()) {
                            checkAndDismissPromo(root, "windowDelayed@" + d);
                        }
                    }, d);
                }
            }
        } catch (Throwable t) {
            log("onWindowAdded error: " + t);
        }
    }

    private static String describeWindow(View root) {
        StringBuilder sb = new StringBuilder(root.getClass().getSimpleName());
        Activity act = unwrapActivity(root.getContext());
        if (act != null) {
            sb.append("[").append(act.getClass().getSimpleName()).append("]");
        }
        return sb.toString();
    }

    private static void pollSplashWindow(final View root, final long startMs,
                                         final long lastClickMs, final boolean infoLogged) {
        if (root == null || !root.isAttachedToWindow()) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        long elapsed = now - startMs;
        if (elapsed > MAX_SPLASH_POLL_MS) {
            if (!infoLogged) {
                log("Splash window poll ended @" + elapsed + "ms (no ad button seen)");
            }
            return;
        }

        boolean logged = infoLogged;
        long nextLastClick = lastClickMs;
        try {
            ensureIds(root.getContext());
            View shareBtn = idTvShare != 0 ? root.findViewById(idTvShare) : null;
            View linkBox = idRlLink != 0 ? root.findViewById(idRlLink) : null;
            View skipBtn = idBtSkip != 0 ? root.findViewById(idBtSkip) : null;

            boolean adVisible = (shareBtn != null && shareBtn.getVisibility() == View.VISIBLE)
                    || (linkBox != null && linkBox.getVisibility() == View.VISIBLE)
                    || (skipBtn != null && skipBtn.getVisibility() == View.VISIBLE);

            if (adVisible) {
                hideSplashPromoViews(root, shareBtn, linkBox);
            }

            if (skipBtn == null || skipBtn.getVisibility() != View.VISIBLE) {
                View textSkip = findSkipViewByText(root);
                if (textSkip != null) {
                    skipBtn = textSkip;
                }
            }

            if (!logged && (adVisible || elapsed >= 800L)) {
                logged = true;
                log("Splash state @" + elapsed + "ms: adVisible=" + adVisible
                        + " skip=" + (skipBtn == null ? "null"
                        : ("vis=" + skipBtn.getVisibility() + ",click=" + skipBtn.hasOnClickListeners()))
                        + " share=" + (shareBtn == null ? "null" : shareBtn.getVisibility())
                        + " link=" + (linkBox == null ? "null" : linkBox.getVisibility()));
            }

            if (skipBtn != null && (now - lastClickMs >= 200L)) {
                boolean canClick = skipBtn.getVisibility() == View.VISIBLE
                        || (skipBtn.hasOnClickListeners() && elapsed >= 120L);
                if (canClick) {
                    nextLastClick = now;
                    boolean clicked = skipBtn.performClick();
                    if (!clicked && skipBtn.isEnabled()) {
                        skipBtn.callOnClick();
                    }
                    log("Splash skip click=" + clicked + " vis=" + skipBtn.getVisibility()
                            + " elapsed=" + elapsed + "ms");
                }
            }
        } catch (Throwable t) {
            log("pollSplashWindow error: " + t);
        }

        final long fLastClick = nextLastClick;
        final boolean fLogged = logged;
        long nextDelay = elapsed < 600L ? 40L : (elapsed < 2500L ? 100L : 200L);
        root.postDelayed(() -> pollSplashWindow(root, startMs, fLastClick, fLogged), nextDelay);
    }

    private static void hideSplashPromoViews(View root, View shareBtn, View linkBox) {
        try {
            if (idIvLogo != 0) {
                View logo = root.findViewById(idIvLogo);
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

    private static boolean checkAndDismissPromo(View root, String source) {
        try {
            View rlActivity = idRlActivity != 0 ? root.findViewById(idRlActivity) : null;
            View ivBg = idIvBg != 0 ? root.findViewById(idIvBg) : null;
            View closeBtn = idClose != 0 ? root.findViewById(idClose) : null;
            View cbNoMore = idCbNoMore != 0 ? root.findViewById(idCbNoMore) : null;
            View tvAdMark = idTvAdMark != 0 ? root.findViewById(idTvAdMark) : null;
            View lottie = idLottieSolar != 0 ? root.findViewById(idLottieSolar) : null;
            View ivClose = idIvClose != 0 ? root.findViewById(idIvClose) : null;

            String reason = null;
            if (rlActivity != null && ivBg != null && closeBtn != null && cbNoMore != null) {
                reason = tvAdMark != null ? "dialog_for_login+adMark" : "dialog_for_login";
            } else if (lottie != null && ivClose != null) {
                reason = "dialog_for_lottie";
            }
            if (reason == null) {
                return false;
            }

            log("Dismissing popup (" + reason + ") via " + source + " win=" + describeWindow(root));
            root.setAlpha(0f);
            root.setVisibility(View.GONE);

            Activity act = unwrapActivity(root.getContext());
            if (act != null && act.getWindow() != null) {
                act.getWindow().setDimAmount(0f);
            }

            if (cbNoMore instanceof CheckBox && !((CheckBox) cbNoMore).isChecked()) {
                ((CheckBox) cbNoMore).setChecked(true);
            }
            View targetClose = closeBtn != null ? closeBtn : ivClose;
            if (targetClose != null && targetClose.hasOnClickListeners()) {
                targetClose.performClick();
            }
            if (act != null && !act.isFinishing()
                    && "com.ct.client.common.ConfirmDialogActivity".equals(act.getClass().getName())) {
                act.finish();
                act.overridePendingTransition(0, 0);
            }
            return true;
        } catch (Throwable t) {
            log("checkAndDismissPromo error: " + t);
            return false;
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

    private static Activity unwrapActivity(Context ctx) {
        int depth = 0;
        while (ctx instanceof ContextWrapper && depth++ < 8) {
            if (ctx instanceof Activity) {
                return (Activity) ctx;
            }
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return null;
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
                idRlSplashImage = resId(ctx, "rlSplashImage");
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
                log("Resolved IDs: rlSplash=" + hex(idRlSplashImage)
                        + " btSkip=" + hex(idBtSkip)
                        + " ivLogo=" + hex(idIvLogo)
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
}

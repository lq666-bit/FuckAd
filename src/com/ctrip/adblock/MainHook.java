package com.ctrip.adblock;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import com.fuckad.xposed.XC_MethodHook;
import com.fuckad.xposed.XposedBridge;
import com.fuckad.xposed.XposedHelpers;
import com.fuckad.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed/Xposed module for Ctrip (ctrip.android.view).
 * Targets 8.98.x (also expected to work on nearby 8.9x releases).
 *
 *  - kills splash / popup / banner ad loading at Ctrip's own ad bus
 *  - keeps only the circled home widgets: main grid + order card + 4 bottom tabs
 *  - hides home search, channel row, feed, "more products", AI bubble and header content
 *  - removes the "community" bottom tab
 */
public class MainHook {

    private static final String TAG = "[CtripAdBlock] ";
    private static final String TARGET_PACKAGE = "ctrip.android.view";

    private static final String HEAD_CLASS =
            "ctrip.android.publicproduct.home.business.head.HomeHeadWidget";
    private static final String TAB_LIST_CLASS =
            "ctrip.android.publicproduct.home.business.activity.tabbar.HomeTabbarListWidget";
    private static final String TAB_HOST_CLASS =
            "ctrip.android.publicproduct.home.business.activity.tabcontent.CtripFragmentTabHost";
    private static final String COMMUNITY_TAB_CLASS =
            "ctrip.android.publicproduct.home.business.activity.tabbar.community.HomeCommunityTabWidget";
    private static final String COMMUNITY_TAG = "community";

    /**
     * Widgets that are NOT part of the circled layout. They are hidden whenever
     * they are added to a parent or become visible again.
     */
    private static final Set<String> HIDE_WIDGET_CLASSES = new HashSet<>(Arrays.asList(
            // Home: search box + hot keywords, channel row, feed (also contains banner ads)
            "ctrip.android.publicproduct.home.business.search.vb.HomeSearchWidget",
            "ctrip.android.publicproduct.home.business.content.vb.HomeContentWidget",
            "ctrip.android.publicproduct.home.business.flowview.HomeFlowWidget",
            // "+14 more products" entrance
            "ctrip.android.publicproduct.home.business.grid.more.widget.HomeMoreGridEntranceWidget",
            // AI voice bubble
            "ctrip.android.publicproduct.home.business.wendao.HomeWendaoWidget",
            // Grid urgent-notice / promo strip
            "ctrip.android.publicproduct.home.business.grid.urgentnotice.HomeUrgentNoticeContainerWidget",
            // Sticky translucent header that overlays the status bar while scrolling
            "ctrip.android.publicproduct.home.business.fragment.layout.hotkeysearch.HomeFloatWidget",
            // Ad containers created by Ctrip's own ad SDK
            "ctrip.android.adlib.banner.AdBannerView",
            "ctrip.android.adlib.insert.InsertRootView",
            "ctrip.android.adlib.insert.AdInsertDialog",
            "ctrip.android.adlib.nativead.view.TripAdSdkView",
            // Community tab (also removed from the tab list itself, this is a fallback)
            COMMUNITY_TAB_CLASS,
            // TripGenie "问AI或按住说话" floating capsule (used by schedule and other RN pages)
            "ctrip.android.wdtgcommon.business.tripgenie.view.TGInputCapsuleView",
            // Guest wallet card
            "ctrip.android.view.myctrip.myhomefeed.widget.GuestWalletView"
    ));

    /**
     * Specific views, resolved by field name at runtime, that must stay GONE.
     * A WeakHashMap keyed by the View instance avoids leaking old fragments.
     */
    private static final Set<View> EXTRA_HIDDEN_VIEWS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<View, Boolean>()));

    /** Root views of the new schedule page. CTFlowView inside these is the recommendation feed. */
    private static final Set<View> SCHEDULE_ROOTS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<View, Boolean>()));

    private static final String FLOW_VIEW_CLASS = "ctrip.base.ui.flowview.CTFlowView";

    /** Texts that only exist above the wallet section on the My tab. */
    private static final String[] MY_UPPER_MARKERS = {
            "待付款", "待出行", "退款/售后", "待点评", "全部订单",
            "常用信息", "收藏", "浏览历史"
    };

    private static final Set<String> ASYNC_BLOCK_KEYS = new HashSet<>(Arrays.asList(
            "adsdk/getInsertAd",
            "adsdk/getBannerAd",
            "adsdk/refreshBannerAd",
            "adsdk/displaySplashAd",
            "adsdk/crnShowDialogAds",
            "adsdk/getPasswordCmdPop"
    ));

    private static final Set<String> SYNC_NULL_KEYS = new HashSet<>(Arrays.asList(
            "adsdk/getBannerAd",
            "adsdk/getLinkBannerAd",
            "adsdk/getTaskFloat",
            "adsdk/getOldFriClubFloatView"
    ));

    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!TARGET_PACKAGE.equals(lpparam.packageName)) {
            return;
        }
        XposedBridge.log(TAG + "loaded process=" + lpparam.processName);

        hookSplashAd(lpparam.classLoader);
        hookAdBus(lpparam.classLoader);
        hookAdUtils(lpparam.classLoader);
        hookAdDialogs(lpparam.classLoader);
        hookHomeUi(lpparam.classLoader);
        hookBottomTabs(lpparam.classLoader);
        hookScheduleTab(lpparam.classLoader);
        hookMyTab(lpparam.classLoader);
    }

    /** The home splash ad is only requested when this intent extra is true. */
    private static void hookSplashAd(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(Intent.class, "getBooleanExtra",
                    String.class, boolean.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if ("home_needShowAd".equals(param.args[0])) {
                                param.setResult(false);
                            }
                        }
                    });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "splash Intent hook failed: " + t);
        }

    }

    /** Central hook point used by Ctrip's own ad placements. */
    private static void hookAdBus(ClassLoader cl) {
        Class<?> adBus = XposedHelpers.findClassIfExists("ctrip.android.ad.ADBusObject", cl);
        if (adBus == null) {
            XposedBridge.log(TAG + "ADBusObject not found");
            return;
        }

        try {
            XposedBridge.hookAllMethods(adBus, "doDataJob", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args.length < 2 || !(param.args[1] instanceof String)) {
                        return;
                    }
                    String key = (String) param.args[1];
                    if (SYNC_NULL_KEYS.contains(key)) {
                        param.setResult(null);
                    } else if ("adsdk/splashAdClick".equals(key)
                            || "adsdk/hasDisplayBannerEffect".equals(key)) {
                        param.setResult(false);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hook doDataJob failed: " + t);
        }

        try {
            XposedBridge.hookAllMethods(adBus, "doAsyncDataJob", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args.length < 3 || !(param.args[1] instanceof String)) {
                        return;
                    }
                    String key = (String) param.args[1];
                    if (!ASYNC_BLOCK_KEYS.contains(key)) {
                        return;
                    }
                    param.setResult(null);
                    Object listener = param.args[2];
                    if (listener != null) {
                        try {
                            // Same "no ad" callback Ctrip uses in auto-test / aging mode.
                            XposedHelpers.callMethod(listener, "asyncCallResult", "-1", "autoTest");
                        } catch (Throwable ignored) {
                        }
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hook doAsyncDataJob failed: " + t);
        }

        // Block the actual banner/insert loading entry points as a second layer.
        try {
            Class<?> adUtilsE = XposedHelpers.findClassIfExists("ctrip.android.ad.utils.e", cl);
            if (adUtilsE != null) {
                XposedBridge.hookAllMethods(adUtilsE, "j", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Object r = param.getResult();
                        if (r instanceof View) {
                            ((View) r).setVisibility(View.GONE);
                        }
                    }
                });
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hook banner util failed: " + t);
        }
    }

    /**
     * Block the lower-level Ctrip ad utilities too. Some popup ad tasks (AdsPopTask)
     * call these directly instead of going through the adsdk/... bus keys.
     */
    private static void hookAdUtils(ClassLoader cl) {
        Class<?> g = XposedHelpers.findClassIfExists("ctrip.android.ad.utils.g", cl);
        if (g != null) {
            hookAsyncUtil(g, "b");
            hookAsyncUtil(g, "c");
        }

        Class<?> e = XposedHelpers.findClassIfExists("ctrip.android.ad.utils.e", cl);
        if (e != null) {
            try {
                XposedBridge.hookAllMethods(e, "j", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        param.setResult(null);
                    }
                });
                hookAsyncUtil(e, "q");
            } catch (Throwable t) {
                XposedBridge.log(TAG + "ad utils e hook failed: " + t);
            }
        }
    }

    /**
     * Ctrip's ad utils take a BusObject.AsyncCallResultListener as their last argument and
     * signal "no ad" with callback ("-1", "autoTest"). Return that callback without loading.
     */
    private static void hookAsyncUtil(Class<?> owner, final String methodName) {
        try {
            XposedBridge.hookAllMethods(owner, methodName, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args.length == 0) {
                        return;
                    }
                    param.setResult(null);
                    Object listener = param.args[param.args.length - 1];
                    if (listener == null) {
                        return;
                    }
                    try {
                        XposedHelpers.callMethod(listener, "asyncCallResult", "-1", "autoTest");
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "ad util hook " + owner.getSimpleName() + "." + methodName
                    + " failed: " + t);
        }
    }

    /** Ad popups are normal Dialogs in Ctrip; hide ones whose class belongs to the ad SDK. */
    private static void hookAdDialogs(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(Dialog.class, "show", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.thisObject == null) {
                        return;
                    }
                    String name = param.thisObject.getClass().getName();
                    if (isBlockedAdClass(name)) {
                        XposedBridge.log(TAG + "blocked ad dialog: " + name);
                        param.setResult(null);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Dialog.show hook failed: " + t);
        }

        try {
            Class<?> appCompat = XposedHelpers.findClassIfExists(
                    "androidx.appcompat.app.AppCompatDialog", cl);
            if (appCompat != null) {
                XposedBridge.hookAllMethods(appCompat, "show", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.thisObject != null
                                && isBlockedAdClass(param.thisObject.getClass().getName())) {
                            param.setResult(null);
                        }
                    }
                });
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean isBlockedAdClass(String name) {
        return name.startsWith("ctrip.android.ad.dialogtask.")
                || name.startsWith("ctrip.android.adlib.insert.")
                || name.equals("ctrip.android.adlib.insert.AdInsertDialog")
                || name.startsWith("ctrip.android.ad.insert.")
                || name.contains("InsertAdDialog")
                || name.contains("HomeAdDialog");
    }

    /** Hide the non-circled home widgets as soon as they are attached. */
    private static void hookHomeUi(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(ViewGroup.class, "addView",
                    View.class, int.class, ViewGroup.LayoutParams.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.args.length < 1 || !(param.args[0] instanceof View)) {
                                return;
                            }
                            View child = (View) param.args[0];
                            if (shouldHide(child)) {
                                child.setVisibility(View.GONE);
                            }
                            maybeHideScheduleFlow(child);
                        }
                    });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "ViewGroup.addView hook failed: " + t);
        }

        // Some Ctrip widgets are re-shown from data-observation callbacks, so enforce GONE.
        // Fast zero-alloc interceptor skips View.GONE immediately without creating HookParam/Object[].
        try {
            java.lang.reflect.Method setVis = View.class.getDeclaredMethod("setVisibility", int.class);
            XposedBridge.hookFast(setVis, chain -> {
                Object vis = chain.getArg(0);
                if (vis instanceof Integer && (Integer) vis != View.GONE) {
                    Object self = chain.getThisObject();
                    if (self instanceof View && shouldHide((View) self)) {
                        return chain.proceed(new Object[]{View.GONE});
                    }
                }
                return chain.proceed();
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "View.setVisibility hook failed: " + t);
        }

        // CTFlowView is created inside React Native. Hide it only when it is the
        // recommendation feed of the schedule page, leaving the trip card list intact.
        try {
            java.lang.reflect.Method onAttach = View.class.getDeclaredMethod("onAttachedToWindow");
            XposedBridge.hookFast(onAttach, chain -> {
                Object ret = chain.proceed();
                Object self = chain.getThisObject();
                if (self instanceof View && self.getClass().getName().contains("CTFlowView")) {
                    maybeHideScheduleFlow((View) self);
                }
                return ret;
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "View.onAttachedToWindow hook failed: " + t);
        }
    }

    private static boolean shouldHide(View view) {
        if (view == null) {
            return false;
        }
        String name = view.getClass().getName();
        if (HIDE_WIDGET_CLASSES.contains(name) || EXTRA_HIDDEN_VIEWS.contains(view)) {
            return true;
        }
        // Keep the blue status-bar strip, but hide the logo and VIP widgets inside the header.
        ViewParent parent = view.getParent();
        return parent instanceof View && HEAD_CLASS.equals(parent.getClass().getName());
    }

    /** Remove the "community" entry from the bottom navigation, keeping 4 tabs. */
    private static void hookBottomTabs(ClassLoader cl) {
        Class<?> tabList = XposedHelpers.findClassIfExists(TAB_LIST_CLASS, cl);
        if (tabList != null) {
            try {
                XposedBridge.hookAllConstructors(tabList, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Object obj = param.thisObject;
                        if (obj == null) {
                            return;
                        }
                        // Remove the community tab view itself.
                        if (obj instanceof ViewGroup) {
                            ViewGroup group = (ViewGroup) obj;
                            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                                View child = group.getChildAt(i);
                                if (child != null
                                        && COMMUNITY_TAB_CLASS.equals(child.getClass().getName())) {
                                    group.removeView(child);
                                }
                            }
                        }
                        // Remove its entry from the tab map so the remaining tabs spread evenly.
                        try {
                            for (Field f : obj.getClass().getDeclaredFields()) {
                                if (!Map.class.isAssignableFrom(f.getType())) {
                                    continue;
                                }
                                f.setAccessible(true);
                                Object value = f.get(obj);
                                if (value instanceof Map) {
                                    Map<?, ?> map = (Map<?, ?>) value;
                                    if (map.containsKey(COMMUNITY_TAG)) {
                                        map.remove(COMMUNITY_TAG);
                                        break;
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "tab list hook failed: " + t);
            }
        }

        // Do not register the community fragment in the tab host at all.
        Class<?> tabHost = XposedHelpers.findClassIfExists(TAB_HOST_CLASS, cl);
        if (tabHost != null) {
            try {
                XposedBridge.hookAllMethods(tabHost, "a", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args.length > 0 && COMMUNITY_TAG.equals(param.args[0])) {
                            param.setResult(null);
                        }
                    }
                });
                XposedBridge.hookAllMethods(tabHost, "b", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args.length > 0 && COMMUNITY_TAG.equals(param.args[0])) {
                            param.setResult(null);
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "tab host hook failed: " + t);
            }
        }
    }
    /**
     * Keep the trip schedule list but remove the recommendation FlowView at the bottom.
     * Do NOT hide rnContainer: that would also hide the user's real trip cards.
     */
    private static void hookScheduleTab(ClassLoader cl) {
        String[] fragmentClasses = {
                "ctrip.android.schedule.rnschedule.ScheduleTripFragment",
                "ctrip.android.schedule.rnschedule.ScheduleNoTripFragment",
                "ctrip.android.schedule.rnschedule.ScheduleNoTripFragmentV2"
        };
        for (String className : fragmentClasses) {
            Class<?> cls = XposedHelpers.findClassIfExists(className, cl);
            if (cls == null) {
                continue;
            }
            try {
                XposedBridge.hookAllMethods(cls, "initViewID", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (param.args.length > 0 && param.args[0] instanceof View) {
                            SCHEDULE_ROOTS.add((View) param.args[0]);
                        }
                        Object fragment = param.thisObject;
                        if (fragment == null) {
                            return;
                        }
                        Object rn = getViewField(fragment, "rnContainer");
                        if (rn instanceof View) {
                            SCHEDULE_ROOTS.add((View) rn);
                        }
                        Object nsv = getViewField(fragment, "nsvNoTripContainer");
                        if (nsv instanceof View) {
                            SCHEDULE_ROOTS.add((View) nsv);
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "schedule UI hook failed for " + className + ": " + t);
            }
        }
    }

    private static void maybeHideScheduleFlow(View view) {
        if (view == null || !FLOW_VIEW_CLASS.equals(view.getClass().getName())) {
            return;
        }
        if (!isInsideSchedule(view)) {
            return;
        }
        hideView(view);
        // The JS wrapper around FlowView has a screen-height. If it only contains
        // the FlowView, collapse that wrapper too so no large blank area remains.
        ViewParent parent = view.getParent();
        if (parent instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) parent;
            if (group.getChildCount() == 1 && !SCHEDULE_ROOTS.contains(group)) {
                hideView(group);
            }
        }
    }

    private static boolean isInsideSchedule(View view) {
        ViewParent parent = view.getParent();
        int depth = 0;
        while (parent instanceof View && depth++ < 40) {
            View ancestor = (View) parent;
            if (SCHEDULE_ROOTS.contains(ancestor)) {
                return true;
            }
            String name = ancestor.getClass().getName();
            String lower = name.toLowerCase();
            if (lower.contains("schedule") && lower.contains("nestedscrollview")) {
                return true;
            }
            parent = ancestor.getParent();
        }
        return false;
    }

    /** Hide everything from 我的钱包 downward on the My tab, keeping the upper sections. */
    private static void hookMyTab(ClassLoader cl) {
        Class<?> cls = XposedHelpers.findClassIfExists(
                "ctrip.android.view.myctrip.myhomefeed.MyHomeIndexFeedContainerFragment", cl);
        if (cls == null) {
            return;
        }
        XC_MethodHook cleanupHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.thisObject == null) {
                    return;
                }
                View rootView = null;
                for (Object arg : param.args) {
                    if (arg instanceof View) {
                        rootView = (View) arg;
                        break;
                    }
                }
                cleanupMyTab(param.thisObject, rootView);
            }
        };
        try {
            XposedBridge.hookAllMethods(cls, "initViewID", cleanupHook);
            XposedBridge.hookAllMethods(cls, "onViewCreated", cleanupHook);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "my tab hook failed: " + t);
        }
    }

    private static void cleanupMyTab(Object fragment, View suppliedRoot) {
        View root = suppliedRoot;
        if (root == null) {
            try {
                Object v = XposedHelpers.callMethod(fragment, "getView");
                if (v instanceof View) {
                    root = (View) v;
                }
            } catch (Throwable ignored) {
            }
        }

        Object binding = null;
        try {
            binding = XposedHelpers.getObjectField(fragment, "loginViews");
        } catch (Throwable ignored) {
        }

        // Field names inside the generated binding class are obfuscated (E0, t1, ...).
        // Try them first for the current release, then rely on the text-based fallback.
        if (binding != null) {
            Object wallet = getViewAnyField(binding, "E0", "flRootWalletInfo");
            if (wallet instanceof View) {
                hideWalletAndFollowing((View) wallet);
            }
            hideViewFieldAny(binding, "t1", "flMyCtripHomeFeedContainer");
            hideViewFieldAny(binding, "e1", "mhInteractiveLayout");
            hideViewFieldAny(binding, "f1", "mhSurveyEntrance");
            hideViewFieldAny(binding, "g1", "bannerSenate");
            hideViewFieldAny(binding, "y1", "myHomeBottomPlaceholder");
        }

        // Text/hierarchy based fallback: works even if the binding field names change.
        if (root != null) {
            TextView walletTitle = findText(root, "我的钱包");
            if (walletTitle != null) {
                View section = findWalletSection(walletTitle, root);
                if (section != null) {
                    hideWalletAndFollowing(section);
                }
            }
        }
    }

    /** Find the wallet section, i.e. the highest ancestor whose parent still contains upper cards. */
    private static View findWalletSection(TextView walletTitle, View root) {
        View child = walletTitle;
        ViewParent parent = child.getParent();
        while (parent instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) parent;
            if (group == root) {
                break;
            }
            if (containsAnyText(group, MY_UPPER_MARKERS)) {
                return child;
            }
            child = group;
            parent = group.getParent();
        }
        return null;
    }

    private static void hideWalletAndFollowing(View walletSection) {
        if (walletSection == null) {
            return;
        }
        hideView(walletSection);
        ViewParent parent = walletSection.getParent();
        if (!(parent instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) parent;
        int index = group.indexOfChild(walletSection);
        if (index >= 0) {
            for (int i = index; i < group.getChildCount(); i++) {
                hideView(group.getChildAt(i));
            }
        }
        // The feed container / bottom placeholders are often siblings of the
        // content LinearLayout in the outer ConstraintLayout.
        ViewParent grandParent = group.getParent();
        if (grandParent instanceof ViewGroup) {
            ViewGroup outer = (ViewGroup) grandParent;
            int contentIndex = outer.indexOfChild(group);
            if (contentIndex >= 0) {
                for (int i = contentIndex + 1; i < outer.getChildCount(); i++) {
                    hideView(outer.getChildAt(i));
                }
            }
        }
    }

    private static TextView findText(View root, String text) {
        if (root instanceof TextView) {
            CharSequence cs = ((TextView) root).getText();
            if (cs != null && cs.toString().equals(text)) {
                return (TextView) root;
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findText(group.getChildAt(i), text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static boolean containsAnyText(ViewGroup group, String[] markers) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof TextView) {
                CharSequence cs = ((TextView) child).getText();
                if (cs != null) {
                    String value = cs.toString();
                    for (String marker : markers) {
                        if (value.contains(marker)) {
                            return true;
                        }
                    }
                }
            }
            if (child instanceof ViewGroup && containsAnyText((ViewGroup) child, markers)) {
                return true;
            }
        }
        return false;
    }

    private static Object getViewAnyField(Object holder, String... fieldNames) {
        for (String name : fieldNames) {
            Object value = getViewField(holder, name);
            if (value instanceof View) {
                return value;
            }
        }
        return null;
    }

    private static void hideViewFieldAny(Object holder, String... fieldNames) {
        Object value = getViewAnyField(holder, fieldNames);
        if (value instanceof View) {
            hideView((View) value);
        }
    }

    private static Object getViewField(Object holder, String fieldName) {
        try {
            Object value = XposedHelpers.getObjectField(holder, fieldName);
            return value instanceof View ? value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void hideViewField(Object holder, String fieldName) {
        Object value = getViewField(holder, fieldName);
        if (value instanceof View) {
            hideView((View) value);
        }
    }

    private static void hideView(View view) {
        if (view == null) {
            return;
        }
        EXTRA_HIDDEN_VIEWS.add(view);
        if (view.getVisibility() != View.GONE) {
            view.setVisibility(View.GONE);
        }
    }

}

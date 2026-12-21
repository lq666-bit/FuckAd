package com.market.adblock;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RelativeLayout;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class MainHook implements IXposedHookLoadPackage {

    private static final String TARGET_PKG = "com.xiaomi.market";
    private static final String TAG = "MarketAdBlock";

    private static final Map<String, Integer> ID_CACHE = new HashMap<>();

    private static final Set<String> KEEP_TAB_TAGS = new HashSet<>(Arrays.asList(
            "native_market_home",
            "native_market_mine",
            "home",
            "index",
            "mine"
    ));

    private static final Set<String> KEEP_TAB_TITLES = new HashSet<>(Arrays.asList(
            "首页",
            "我的"
    ));

    private static final Set<String> ALWAYS_GONE_VIEW_CLASSES = new HashSet<>(Arrays.asList(
            "com.xiaomi.market.ui.entrance.EntranceView",
            "com.xiaomi.market.widget.DownloadWithCheckin",
            "com.xiaomi.market.business_ui.main.home.view.OpenRecommendFloatView",
            "com.xiaomi.market.business_ui.main.mine.app_security.MineAppSecurityView",
            "com.xiaomi.market.business_ui.main.mine.app_security.MineBaseSecurityView",
            "com.xiaomi.market.common.component.mine_middle.MineMiddleView",
            "com.xiaomi.market.common.component.mine_middle.MineStandardProductView",
            "com.xiaomi.market.common.component.mine_feedback.MineFeedbackBannerView",
            "com.xiaomi.market.business_ui.main.mine.MineAiHistoryEntryView",
            "com.xiaomi.market.business_ui.main.mine.message_box.MessageBoxView",
            "com.xiaomi.market.business_ui.main.mine.view.MineWelfareView",
            "com.xiaomi.market.ui.update.OrchardGuideBannerView"
    ));

    private static final String[] HOME_HIDE_IDS = new String[]{
            "sticky_header_wrapper",
            "web_pager",
            "header_normal_full_bg",
            "quick_app_second_container",
            "player_view_stub",
            "cms_video_view_stub",
            "overlay_mask_view",
            "native_home_page_bg",
            "entrance",
            "download_with_checkin",
            "setting_icon",
            "elder_download_view_with_text"
    };

    private static final String[] MINE_HIDE_IDS = new String[]{
            "mine_ai_history_entry_layout",
            "mine_message_box",
            "mineSecurityView",
            "mine_feedback_banner_layout",
            "mine_middle_menu_container",
            "mine_standard_product_menu_container",
            "mine_ad_container",
            "phone_clear_layout",
            "phone_clear_forbid_layout",
            "mine_uninstall_app_layout",
            "pager_tab_container",
            "web_pager",
            "orchard_water_button_layout",
            "orchard_tag_img"
    };

    private static final String[] ACTIVITY_HIDE_IDS = new String[]{
            "default_splash_cover",
            "float_icon",
            "click_view"
    };

    private static final String[] UPDATE_HIDE_IDS = new String[]{
            "orchard_guide_banner",
            "orchard_guide_push"
    };

    private static void log(String msg) {
        XposedBridge.log("[" + TAG + "] " + msg);
    }

    private static void logErr(String where, Throwable t) {
        XposedBridge.log("[" + TAG + "] " + where + " failed: " + t);
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!TARGET_PKG.equals(lpparam.packageName)) {
            return;
        }
        ClassLoader cl = lpparam.classLoader;
        log("Loaded " + lpparam.packageName + " (process=" + lpparam.processName + ")");

        hookSplashAndPopups(cl);
        hookBottomTabs(cl);
        hookSearchSwitcher(cl);
        hookHomeAndMineFragments(cl);
        hookFeedFilters(cl);
        hookDownloadList(cl);
        hookUpdateList(cl);
        hookAlwaysGoneViews(cl);
        hookMainActivity(cl);
    }

    // -------------------------------------------------------------------------
    // 1. Splash Ads, First-Open Recommend, Focus Video, Exit Popup, Float Ad
    // -------------------------------------------------------------------------
    private void hookSplashAndPopups(ClassLoader cl) {
        // SplashManager
        try {
            Class<?> splashMgr = XposedHelpers.findClass("com.xiaomi.market.ui.splash.SplashManager", cl);
            XposedHelpers.findAndHookMethod(splashMgr, "canShowSplash", Activity.class,
                    XC_MethodReplacement.returnConstant(false));
            XposedHelpers.findAndHookMethod(splashMgr, "needShowSplash", Activity.class,
                    XC_MethodReplacement.returnConstant(false));
            XposedHelpers.findAndHookMethod(splashMgr, "preLoadSplashCover",
                    XC_MethodReplacement.DO_NOTHING);
            XposedHelpers.findAndHookMethod(splashMgr, "tryAdSplash", Activity.class, String.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            Object self = param.thisObject;
                            Object activity = param.args[0];
                            try {
                                XposedHelpers.callMethod(self, "onSplashEnd", activity, "", -1, false);
                            } catch (Throwable t) {
                                try {
                                    XposedHelpers.callMethod(self, "notifySplashDismiss");
                                } catch (Throwable ignored) {
                                }
                            }
                            if (activity instanceof Activity) {
                                hideIds(((Activity) activity).getWindow().getDecorView(), ACTIVITY_HIDE_IDS);
                            }
                            return null;
                        }
                    });
            XposedHelpers.findAndHookMethod(splashMgr, "trySplashWhenApplicationForeground", Activity.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            Object self = param.thisObject;
                            Object activity = param.args[0];
                            try {
                                XposedHelpers.callMethod(self, "resetBackgroundTime");
                                XposedHelpers.callMethod(self, "notifySplashDismiss");
                            } catch (Throwable ignored) {
                            }
                            if (activity instanceof Activity) {
                                hideIds(((Activity) activity).getWindow().getDecorView(), ACTIVITY_HIDE_IDS);
                            }
                            return null;
                        }
                    });
            log("Hooked SplashManager");
        } catch (Throwable t) {
            logErr("hookSplashManager", t);
        }

        // DetailSplashAdManager
        try {
            Class<?> detailSplash = XposedHelpers.findClass("com.xiaomi.market.ui.splash.DetailSplashAdManager", cl);
            for (Method m : detailSplash.getDeclaredMethods()) {
                if ("canRequestSplashAd".equals(m.getName())) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.returnConstant(false));
                } else if ("tryToRequestSplashAd".equals(m.getName())) {
                    XposedBridge.hookMethod(m, new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length >= 3 && param.args[2] instanceof Runnable) {
                                try {
                                    ((Runnable) param.args[2]).run();
                                } catch (Throwable ignored) {
                                }
                            }
                            return null;
                        }
                    });
                }
            }
            log("Hooked DetailSplashAdManager");
        } catch (Throwable t) {
            logErr("hookDetailSplashAdManager", t);
        }

        // MSA SystemSplashAd
        try {
            Class<?> sysSplash = XposedHelpers.findClass("com.msa.sdk.core.splash.SystemSplashAd", cl);
            for (Method m : sysSplash.getDeclaredMethods()) {
                if ("j".equals(m.getName()) && m.getParameterCount() == 3) {
                    XposedBridge.hookMethod(m, new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            Object listener = param.args[1];
                            if (listener != null) {
                                try {
                                    XposedHelpers.callMethod(listener, "onAdError");
                                } catch (Throwable ignored) {
                                }
                            }
                            return null;
                        }
                    });
                }
            }
            log("Hooked SystemSplashAd");
        } catch (Throwable t) {
            logErr("hookSystemSplashAd", t);
        }

        // FocusVideoAdManager
        try {
            Class<?> focusMgr = XposedHelpers.findClass("com.xiaomi.market.common.component.focus_video.FocusVideoAdManager", cl);
            for (Method m : focusMgr.getDeclaredMethods()) {
                String name = m.getName();
                if (("hasFocusVideo".equals(name) || "needShowActionTips".equals(name)) && m.getReturnType() == boolean.class) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.returnConstant(false));
                } else if ("setFocusVideoSplashAdInfo".equals(name) && m.getParameterCount() == 1) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.args[0] = null;
                        }
                    });
                }
            }
            log("Hooked FocusVideoAdManager");
        } catch (Throwable t) {
            logErr("hookFocusVideoAdManager", t);
        }

        // RecommendPageController (first-open / recall full-screen recommend pages)
        try {
            Class<?> recCtrl = XposedHelpers.findClass("com.xiaomi.market.model.RecommendPageController", cl);
            for (Method m : recCtrl.getDeclaredMethods()) {
                String name = m.getName();
                if ("needShowFirstRecommend".equals(name)
                        || "needShowFirstRecommendV2".equals(name)
                        || "needShowRecallRecommend".equals(name)) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.returnConstant(false));
                } else if ("tryShowFirstRecommendV2".equals(name)
                        || "tryShowRecallRecommend".equals(name)
                        || "showRecommend".equals(name)) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.DO_NOTHING);
                }
            }
            log("Hooked RecommendPageController");
        } catch (Throwable t) {
            logErr("hookRecommendPageController", t);
        }

        // ActivePopManager (exit popup)
        try {
            Class<?> activePop = XposedHelpers.findClass("com.xiaomi.market.business_ui.popup.active.ActivePopManager", cl);
            for (Method m : activePop.getDeclaredMethods()) {
                if ("showActiveDialog".equals(m.getName()) && m.getReturnType() == boolean.class) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.returnConstant(false));
                }
            }
            log("Hooked ActivePopManager");
        } catch (Throwable t) {
            logErr("hookActivePopManager", t);
        }

        // PopWindowManager (bottom-right floating ad icon)
        try {
            Class<?> popMgr = XposedHelpers.findClass("com.xiaomi.market.business_ui.main.home.PopWindowManager", cl);
            for (Method m : popMgr.getDeclaredMethods()) {
                String name = m.getName();
                if ("fetchDataAndShow".equals(name) || "show".equals(name) || "parseResponseAndShow".equals(name)) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.DO_NOTHING);
                }
            }
            log("Hooked PopWindowManager");
        } catch (Throwable t) {
            logErr("hookPopWindowManager", t);
        }
    }

    // -------------------------------------------------------------------------
    // 2. Bottom Navigation: Keep only Home (首页) and Mine (我的)
    // -------------------------------------------------------------------------
    private void hookBottomTabs(ClassLoader cl) {
        try {
            final Class<?> pageConfigClass = XposedHelpers.findClass("com.xiaomi.market.model.PageConfig", cl);

            XposedHelpers.findAndHookMethod(pageConfigClass, "updateTabs", boolean.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    filterPageConfigTabs(param.thisObject, pageConfigClass);
                }
            });

            XposedHelpers.findAndHookMethod(pageConfigClass, "getDefaultPageConfig", String.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (res != null) {
                        filterPageConfigTabs(res, pageConfigClass);
                    }
                }
            });

            log("Hooked PageConfig");
        } catch (Throwable t) {
            logErr("hookPageConfig", t);
        }

        // Extra safeguard right before DoubleTabProxyActivityWrapper creates bottom tab views
        try {
            Class<?> wrapperClass = XposedHelpers.findClass("com.xiaomi.market.ui.DoubleTabProxyActivityWrapper", cl);
            for (Method m : wrapperClass.getDeclaredMethods()) {
                String name = m.getName();
                if (("addFragmentTabsMiux4".equals(name) || "addFragmentTabsLegacy".equals(name))
                        && m.getParameterCount() == 1 && m.getParameterTypes()[0] == int.class) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                Object pageConfig = XposedHelpers.getObjectField(param.thisObject, "mPageConfig");
                                if (pageConfig != null && !pageConfig.getClass().getName().contains("ZoneConfig")) {
                                    int newSize = filterPageConfigTabs(pageConfig, pageConfig.getClass());
                                    if (newSize > 0) {
                                        param.args[0] = newSize;
                                    }
                                }
                            } catch (Throwable t) {
                                logErr("filterInWrapper", t);
                            }
                        }
                    });
                }
            }
            log("Hooked DoubleTabProxyActivityWrapper");
        } catch (Throwable t) {
            logErr("hookDoubleTabProxyActivityWrapper", t);
        }
    }

    @SuppressWarnings("unchecked")
    private int filterPageConfigTabs(Object pageConfig, Class<?> pageConfigClass) {
        if (pageConfig == null || pageConfig.getClass().getName().contains("ZoneConfig")) {
            return -1;
        }
        try {
            Object tabsObj = XposedHelpers.getObjectField(pageConfig, "tabs");
            if (!(tabsObj instanceof List)) {
                return -1;
            }
            List<Object> orig = (List<Object>) tabsObj;
            if (orig.isEmpty()) {
                return 0;
            }

            List<Object> byTag = new ArrayList<>();
            for (Object tab : orig) {
                if (tab == null) continue;
                String tag = safeCallString(tab, "getTag");
                if (tag != null && KEEP_TAB_TAGS.contains(tag)) {
                    byTag.add(tab);
                }
            }

            List<Object> filtered = byTag;
            if (filtered.size() < 2) {
                List<Object> byTitle = new ArrayList<>();
                for (Object tab : orig) {
                    if (tab == null) continue;
                    String tag = safeCallString(tab, "getTag");
                    String title = safeCallString(tab, "getTitle");
                    if ((tag != null && KEEP_TAB_TAGS.contains(tag))
                            || (title != null && KEEP_TAB_TITLES.contains(title))) {
                        byTitle.add(tab);
                    }
                }
                if (!byTitle.isEmpty()) {
                    filtered = byTitle;
                }
            }

            if (filtered.isEmpty()) {
                return orig.size();
            }

            if (filtered.size() != orig.size()) {
                XposedHelpers.setObjectField(pageConfig, "tabs", filtered);
                log("Filtered bottom tabs: " + orig.size() + " -> " + filtered.size());
            }

            // Ensure defaultSelectedBottomTabIndex stays valid and prefers Home (index 0)
            try {
                Field f = XposedHelpers.findField(pageConfigClass, "defaultSelectedBottomTabIndex");
                int cur = f.getInt(null);
                if (cur < 0 || cur >= filtered.size()) {
                    f.setInt(null, 0);
                } else {
                    String selTag = safeCallString(filtered.get(cur), "getTag");
                    if ("native_market_mine".equals(selTag) || "mine".equals(selTag)) {
                        // Avoid PageConfig.updateTabs jumping default tab to Mine when size changed
                        f.setInt(null, 0);
                    }
                }
            } catch (Throwable ignored) {
            }

            return filtered.size();
        } catch (Throwable t) {
            logErr("filterPageConfigTabs", t);
            return -1;
        }
    }

    private String safeCallString(Object obj, String method) {
        try {
            Object v = XposedHelpers.callMethod(obj, method);
            return v instanceof String ? (String) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // 3. Search Bar: Keep box, remove all rotating / default / hint text
    // -------------------------------------------------------------------------
    private void hookSearchSwitcher(ClassLoader cl) {
        try {
            Class<?> switcherBase = XposedHelpers.findClass("com.xiaomi.market.widget.TextViewSwitcher", cl);
            XposedHelpers.findAndHookMethod(switcherBase, "setTextList", List.class, new XC_MethodReplacement() {
                @Override
                protected Object replaceHookedMethod(MethodHookParam param) {
                    if (isSearchSwitcher(param.thisObject)) {
                        clearSwitcherTextList(param.thisObject);
                        clearSwitcherTextViews((View) param.thisObject);
                        return param.thisObject;
                    }
                    return invokeOriginal(param);
                }
            });
            XposedHelpers.findAndHookMethod(switcherBase, "start", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (isSearchSwitcher(param.thisObject)) {
                        clearSwitcherTextList(param.thisObject);
                        clearSwitcherTextViews((View) param.thisObject);
                        param.setResult(null);
                    }
                }
            });
            XposedHelpers.findAndHookMethod(switcherBase, "showNext", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (isSearchSwitcher(param.thisObject)) {
                        clearSwitcherTextViews((View) param.thisObject);
                        param.setResult(null);
                    }
                }
            });
            log("Hooked TextViewSwitcher");
        } catch (Throwable t) {
            logErr("hookTextViewSwitcher", t);
        }

        try {
            Class<?> searchSwitcher = XposedHelpers.findClass("com.xiaomi.market.widget.SearchTextViewSwitcher", cl);
            XposedHelpers.findAndHookMethod(searchSwitcher, "setData", List.class, new XC_MethodReplacement() {
                @Override
                protected Object replaceHookedMethod(MethodHookParam param) {
                    try {
                        XposedHelpers.setObjectField(param.thisObject, "mData", null);
                    } catch (Throwable ignored) {
                    }
                    clearSwitcherTextList(param.thisObject);
                    clearSwitcherTextViews((View) param.thisObject);
                    return param.thisObject;
                }
            });
            XposedHelpers.findAndHookMethod(searchSwitcher, "getArgsForSearchActivity", new XC_MethodReplacement() {
                @Override
                protected Object replaceHookedMethod(MethodHookParam param) {
                    return new Bundle();
                }
            });
            XposedHelpers.findAndHookMethod(searchSwitcher, "trackCurrentHotWordExpose",
                    XC_MethodReplacement.DO_NOTHING);
            XposedHelpers.findAndHookMethod(searchSwitcher, "onNextShow",
                    XC_MethodReplacement.DO_NOTHING);
            log("Hooked SearchTextViewSwitcher");
        } catch (Throwable t) {
            logErr("hookSearchTextViewSwitcher", t);
        }

        // Clear initial XML default_search_hint immediately on inflate/attach
        try {
            Class<?> searchSwitcher = XposedHelpers.findClass("com.xiaomi.market.widget.SearchTextViewSwitcher", cl);
            XposedHelpers.findAndHookMethod(View.class, "onFinishInflate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject != null && searchSwitcher.isInstance(param.thisObject)) {
                        clearSwitcherTextViews((View) param.thisObject);
                    } else if (param.thisObject instanceof View) {
                        View v = (View) param.thisObject;
                        String cls = v.getClass().getName();
                        if ("com.xiaomi.market.widget.MainSearchContainer".equals(cls)) {
                            cleanMainSearchContainer(v);
                        }
                    }
                }
            });
            XposedHelpers.findAndHookMethod(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof View) {
                        View v = (View) param.thisObject;
                        if (searchSwitcher.isInstance(v)) {
                            clearSwitcherTextViews(v);
                        } else if ("com.xiaomi.market.widget.MainSearchContainer".equals(v.getClass().getName())) {
                            cleanMainSearchContainer(v);
                        }
                    }
                }
            });
        } catch (Throwable t) {
            logErr("hookSearchViewInflate", t);
        }
    }

    private Object invokeOriginal(XC_MethodHook.MethodHookParam param) {
        try {
            return XposedBridge.invokeOriginalMethod(param.method, param.thisObject, param.args);
        } catch (Throwable t) {
            return param.thisObject;
        }
    }

    private boolean isSearchSwitcher(Object obj) {
        return obj != null && obj.getClass().getName().contains("SearchTextViewSwitcher");
    }

    @SuppressWarnings("unchecked")
    private void clearSwitcherTextList(Object switcher) {
        try {
            Object list = XposedHelpers.getObjectField(switcher, "mTextList");
            if (list instanceof List) {
                ((List<Object>) list).clear();
            }
        } catch (Throwable ignored) {
        }
    }

    private void clearSwitcherTextViews(View switcher) {
        if (switcher == null) return;
        try {
            if (switcher instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) switcher;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    View child = vg.getChildAt(i);
                    if (child instanceof TextView) {
                        TextView tv = (TextView) child;
                        if (tv.getText() != null && tv.getText().length() > 0) {
                            tv.setText("");
                        }
                        if (tv.getHint() != null && tv.getHint().length() > 0) {
                            tv.setHint("");
                        }
                    }
                }
            }
            View one = findByName(switcher, "search_text_switcher_one");
            if (one instanceof TextView) {
                ((TextView) one).setText("");
                ((TextView) one).setHint("");
            }
            View two = findByName(switcher, "search_text_switcher_two");
            if (two instanceof TextView) {
                ((TextView) two).setText("");
                ((TextView) two).setHint("");
            }
        } catch (Throwable ignored) {
        }
    }

    private void cleanMainSearchContainer(View container) {
        if (container == null) return;
        try {
            hideIds(container, new String[]{
                    "entrance",
                    "download_with_checkin",
                    "setting_icon",
                    "elder_download_view_with_text"
            });

            View searchView = findByName(container, "search_view");
            if (searchView != null) {
                int marginPx = dp(container.getContext(), 16f);
                searchView.setPadding(0, searchView.getPaddingTop(), 0, searchView.getPaddingBottom());
                ViewGroup.LayoutParams lp = searchView.getLayoutParams();
                if (lp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
                    if (mlp.getMarginStart() != marginPx || mlp.getMarginEnd() != marginPx) {
                        mlp.setMarginStart(marginPx);
                        mlp.setMarginEnd(marginPx);
                        if (mlp instanceof RelativeLayout.LayoutParams) {
                            RelativeLayout.LayoutParams rlp = (RelativeLayout.LayoutParams) mlp;
                            rlp.addRule(RelativeLayout.ALIGN_PARENT_START, RelativeLayout.TRUE);
                            rlp.addRule(RelativeLayout.ALIGN_PARENT_END, RelativeLayout.TRUE);
                            rlp.removeRule(RelativeLayout.START_OF);
                            rlp.removeRule(RelativeLayout.END_OF);
                        }
                        searchView.setLayoutParams(mlp);
                    }
                }
            }

            View switcher = findByName(container, "search_text_switcher");
            if (switcher != null) {
                clearSwitcherTextViews(switcher);
            }
        } catch (Throwable t) {
            logErr("cleanMainSearchContainer", t);
        }
    }

    // -------------------------------------------------------------------------
    // 4. Home & Mine Fragments
    // -------------------------------------------------------------------------
    private void hookHomeAndMineFragments(ClassLoader cl) {
        // Home fragment
        try {
            Class<?> homeFrag = XposedHelpers.findClass(
                    "com.xiaomi.market.business_ui.main.home.NativeHomePagePagerFragment", cl);
            hookFragmentClean(homeFrag, true);
            log("Hooked NativeHomePagePagerFragment");
        } catch (Throwable t) {
            logErr("hookHomeFragment", t);
        }

        // Mine fragment (v2 + base)
        try {
            Class<?> mineV2 = XposedHelpers.findClass(
                    "com.xiaomi.market.business_ui.main.mine.v2.NativeMinePagerV2Fragment", cl);
            hookFragmentClean(mineV2, false);
            log("Hooked NativeMinePagerV2Fragment");
        } catch (Throwable t) {
            logErr("hookMineV2Fragment", t);
        }

        try {
            Class<?> mineBase = XposedHelpers.findClass(
                    "com.xiaomi.market.business_ui.main.mine.NativeMinePagerFragment", cl);
            for (Method m : mineBase.getDeclaredMethods()) {
                String name = m.getName();
                if ("isAppBarLayoutCanDrag".equals(name) && m.getReturnType() == boolean.class) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.returnConstant(false));
                } else if ("bindAdFragmentView".equals(name)) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.DO_NOTHING);
                }
            }
            hookFragmentClean(mineBase, false);
            log("Hooked NativeMinePagerFragment");
        } catch (Throwable t) {
            logErr("hookMineBaseFragment", t);
        }

        // Mine bottom ad feed fragment safeguard
        try {
            Class<?> mineAdFrag = XposedHelpers.findClass(
                    "com.xiaomi.market.business_ui.main.mine.ad.MineAdRecommendFragment", cl);
            for (Method m : mineAdFrag.getDeclaredMethods()) {
                String name = m.getName();
                if ("loadSuccess".equals(name)) {
                    XposedBridge.hookMethod(m, new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            try {
                                XposedHelpers.callMethod(param.thisObject, "hideModule");
                            } catch (Throwable ignored) {
                            }
                            return null;
                        }
                    });
                } else if ("onViewCreated".equals(name)) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                if (param.args != null && param.args.length > 0 && param.args[0] instanceof View) {
                                    ((View) param.args[0]).setVisibility(View.GONE);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
            }
            log("Hooked MineAdRecommendFragment");
        } catch (Throwable t) {
            logErr("hookMineAdRecommendFragment", t);
        }
    }

    // -------------------------------------------------------------------------
    // 4b. Search guide & Mine ad feed filtering (NativeFeedFragment.tryFilter)
    // -------------------------------------------------------------------------
    private void hookFeedFilters(ClassLoader cl) {
        try {
            Class<?> feedFrag = XposedHelpers.findClass(
                    "com.xiaomi.market.business_ui.base.NativeFeedFragment", cl);
            XposedHelpers.findAndHookMethod(feedFrag, "tryFilter", List.class, new XC_MethodHook() {
                @Override
                @SuppressWarnings("unchecked")
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject == null) return;
                    String cls = param.thisObject.getClass().getName();
                    if ("com.xiaomi.market.business_ui.search.NativeSearchGuideFragment".equals(cls)) {
                        Object res = param.getResult();
                        if (res instanceof List) {
                            List<Object> orig = (List<Object>) res;
                            List<Object> keep = new ArrayList<>();
                            for (Object item : orig) {
                                if (item != null && item.getClass().getName().contains("SearchHistory")) {
                                    keep.add(item);
                                }
                            }
                            param.setResult(keep);
                            log("Filtered search guide items: " + orig.size() + " -> " + keep.size());
                        }
                    } else if ("com.xiaomi.market.business_ui.main.mine.ad.MineAdRecommendFragment".equals(cls)) {
                        param.setResult(new ArrayList<>());
                    } else if ("com.xiaomi.market.ui.update.UpdateListV2Fragment".equals(cls)) {
                        Object res = param.getResult();
                        if (res instanceof List) {
                            param.setResult(filterUpdateComponents((List<?>) res, "tryFilter"));
                        }
                        clearUpdateFragmentRecommends(param.thisObject);
                    }
                }
            });

            XposedHelpers.findAndHookMethod(feedFrag, "appendDataList", List.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.thisObject == null) return;
                    if ("com.xiaomi.market.ui.update.UpdateListV2Fragment"
                            .equals(param.thisObject.getClass().getName())) {
                        if (param.args != null && param.args.length > 0 && param.args[0] instanceof List) {
                            param.args[0] = filterUpdateComponents((List<?>) param.args[0], "appendDataList");
                        }
                        clearUpdateFragmentRecommends(param.thisObject);
                    }
                }
            });

            XposedHelpers.findAndHookMethod(feedFrag, "setDataList", List.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.thisObject == null) return;
                    if ("com.xiaomi.market.ui.update.UpdateListV2Fragment"
                            .equals(param.thisObject.getClass().getName())) {
                        if (param.args != null && param.args.length > 0 && param.args[0] instanceof List) {
                            param.args[0] = filterUpdateComponents((List<?>) param.args[0], "setDataList");
                        }
                        clearUpdateFragmentRecommends(param.thisObject);
                    }
                }
            });

            XposedHelpers.findAndHookMethod(feedFrag, "setMComponentList", List.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.thisObject == null) return;
                    if ("com.xiaomi.market.ui.update.UpdateListV2Fragment"
                            .equals(param.thisObject.getClass().getName())) {
                        if (param.args != null && param.args.length > 0 && param.args[0] instanceof List) {
                            param.args[0] = filterUpdateComponents((List<?>) param.args[0], "setMComponentList");
                        }
                        clearUpdateFragmentRecommends(param.thisObject);
                    }
                }
            });

            XposedHelpers.findAndHookMethod(feedFrag, "insertDataList", List.class, int.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.thisObject == null) return;
                    if ("com.xiaomi.market.ui.update.UpdateListV2Fragment"
                            .equals(param.thisObject.getClass().getName())) {
                        if (param.args != null && param.args.length > 0 && param.args[0] instanceof List) {
                            param.args[0] = filterUpdateComponents((List<?>) param.args[0], "insertDataList");
                        }
                        clearUpdateFragmentRecommends(param.thisObject);
                    }
                }
            });

            XposedHelpers.findAndHookMethod(feedFrag, "parseResponseData",
                    XposedHelpers.findClass("org.json.JSONObject", cl), boolean.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.thisObject == null) return;
                            if ("com.xiaomi.market.ui.update.UpdateListV2Fragment"
                                    .equals(param.thisObject.getClass().getName())) {
                                Object res = param.getResult();
                                if (res instanceof List) {
                                    param.setResult(filterUpdateComponents((List<?>) res, "parseResponseData"));
                                }
                                clearUpdateFragmentRecommends(param.thisObject);
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(feedFrag, "isLoadMoreEndGone", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.thisObject != null && "com.xiaomi.market.ui.update.UpdateListV2Fragment"
                            .equals(param.thisObject.getClass().getName())) {
                        param.setResult(true);
                    }
                }
            });

            XposedHelpers.findAndHookMethod(feedFrag, "loadSuccess", int.class,
                    XposedHelpers.findClass("org.json.JSONObject", cl), new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.thisObject == null) return;
                            String cls = param.thisObject.getClass().getName();
                            if ("com.xiaomi.market.business_ui.search.NativeSearchGuideFragment".equals(cls)) {
                                disableFeedLoadMore(param.thisObject);
                            } else if ("com.xiaomi.market.ui.update.UpdateListV2Fragment".equals(cls)) {
                                clearUpdateFragmentRecommends(param.thisObject);
                                disableFeedLoadMore(param.thisObject);
                            }
                        }
                    });
            log("Hooked NativeFeedFragment.tryFilter");
        } catch (Throwable t) {
            logErr("hookFeedFilters", t);
        }

        try {
            Class<?> guideFrag = XposedHelpers.findClass(
                    "com.xiaomi.market.business_ui.search.NativeSearchGuideFragment", cl);
            XposedHelpers.findAndHookMethod(guideFrag, "isLoadMoreEndGone",
                    XC_MethodReplacement.returnConstant(true));
            XposedHelpers.findAndHookMethod(guideFrag, "onViewCreated", View.class, Bundle.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            disableFeedLoadMore(param.thisObject);
                        }
                    });
            log("Hooked NativeSearchGuideFragment");
        } catch (Throwable t) {
            logErr("hookSearchGuideFragment", t);
        }
    }

    private void disableFeedLoadMore(Object frag) {
        try {
            Boolean init = (Boolean) XposedHelpers.callMethod(frag, "isAdapterInitialized");
            if (Boolean.TRUE.equals(init)) {
                Object adapter = XposedHelpers.callMethod(frag, "getAdapter");
                if (adapter != null) {
                    Object lm = XposedHelpers.callMethod(adapter, "getLoadMoreModule");
                    if (lm != null) {
                        XposedHelpers.callMethod(lm, "x", false);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void hookFragmentClean(Class<?> fragClass, final boolean isHome) {
        XC_MethodHook hook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    final View root = (View) XposedHelpers.callMethod(param.thisObject, "getView");
                    if (root == null) return;
                    if (isHome) {
                        cleanHomeRoot(root);
                        root.post(() -> cleanHomeRoot(root));
                    } else {
                        cleanMineRoot(root);
                        root.post(() -> cleanMineRoot(root));
                    }
                } catch (Throwable t) {
                    logErr("cleanFragment(" + (isHome ? "home" : "mine") + ")", t);
                }
            }
        };

        for (Method m : fragClass.getDeclaredMethods()) {
            String name = m.getName();
            if ("onViewCreated".equals(name) || "onResume".equals(name) || "onHiddenChanged".equals(name)) {
                XposedBridge.hookMethod(m, hook);
            }
        }
    }

    private void cleanHomeRoot(View root) {
        if (root == null) return;
        hideIds(root, HOME_HIDE_IDS);

        View swipe = findByName(root, "native_home_page_swipe_refresh_layout");
        if (swipe != null) {
            swipe.setEnabled(false);
        }

        View searchContainer = findByName(root, "search_view_container");
        if (searchContainer != null) {
            cleanMainSearchContainer(searchContainer);
        }
    }

    private void cleanMineRoot(View root) {
        if (root == null) return;
        hideIds(root, MINE_HIDE_IDS);

        // Hide the entire right column (手机清理 + 应用卸载) in component_mine_update_root
        View updateRoot = findByName(root, "component_mine_update_root");
        if (updateRoot instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) updateRoot;
            if (vg.getChildCount() >= 2) {
                View rightCol = vg.getChildAt(1);
                if (rightCol != null && rightCol.getVisibility() != View.GONE) {
                    rightCol.setVisibility(View.GONE);
                }
            }
        }

        // Make sure kept areas stay visible
        String[] keepIds = new String[]{
                "title_bar",
                "setting_layout",
                "t_download_view",
                "mine_summary_root",
                "mine_update_layout",
                "update_layout"
        };
        for (String name : keepIds) {
            View v = findByName(root, name);
            if (v != null && v.getVisibility() != View.VISIBLE) {
                v.setVisibility(View.VISIBLE);
            }
        }
    }

    // -------------------------------------------------------------------------
    // 4c. Download Queue (下载队列): remove "为你优选" and recommendation groups
    // -------------------------------------------------------------------------
    private void hookDownloadList(ClassLoader cl) {
        try {
            Class<?> dlFrag = XposedHelpers.findClass("com.xiaomi.market.ui.DownloadListFragment", cl);
            for (Method m : dlFrag.getDeclaredMethods()) {
                String name = m.getName();
                if ("initNetworkData".equals(name) || "setRecommendGroup".equals(name)) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.DO_NOTHING);
                }
            }
            log("Hooked DownloadListFragment");
        } catch (Throwable t) {
            logErr("hookDownloadList", t);
        }
    }

    // -------------------------------------------------------------------------
    // 4d. App Upgrade (应用升级) & Upgrade History (查看升级记录)
    //     - Remove top orchard banner (种果树，领水果 / 去果园)
    //     - Remove 精选推荐 & 已安装应用精彩内容
    //     - Keep real updatable apps, empty state, 查看已忽略应用, 查看升级记录
    //     - Remove recommended apps inside 查看升级记录
    // -------------------------------------------------------------------------
    private void hookUpdateList(ClassLoader cl) {
        // 1. Hide OrchardGuideBannerView (种果树，领水果) and collapse its height
        try {
            Class<?> bannerCls = XposedHelpers.findClass(
                    "com.xiaomi.market.ui.update.OrchardGuideBannerView", cl);
            for (Method m : bannerCls.getDeclaredMethods()) {
                if ("bind".equals(m.getName())) {
                    XposedBridge.hookMethod(m, new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            if (param.thisObject instanceof View) {
                                collapseOrchardBanner((View) param.thisObject);
                            }
                            return null;
                        }
                    });
                }
            }
            XposedBridge.hookAllConstructors(bannerCls, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof View) {
                        collapseOrchardBanner((View) param.thisObject);
                    }
                }
            });
            log("Hooked OrchardGuideBannerView");
        } catch (Throwable t) {
            logErr("hookOrchardGuideBannerView", t);
        }

        // 2. Hook UpdateListV2Fragment (remove mRecommendComponentList & server rec items)
        try {
            Class<?> fragCls = XposedHelpers.findClass(
                    "com.xiaomi.market.ui.update.UpdateListV2Fragment", cl);
            for (Method m : fragCls.getDeclaredMethods()) {
                String name = m.getName();
                if ("initRecommendCardPosition".equals(name)) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.DO_NOTHING);
                } else if ("onRefreshPageData".equals(name)) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length > 0 && param.args[0] instanceof List) {
                                param.args[0] = filterUpdateComponents((List<?>) param.args[0], "onRefreshPageData");
                            }
                            clearUpdateFragmentRecommends(param.thisObject);
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            clearUpdateFragmentRecommends(param.thisObject);
                        }
                    });
                } else if ("loadSuccess".equals(name)) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            clearUpdateFragmentRecommends(param.thisObject);
                            disableFeedLoadMore(param.thisObject);
                        }
                    });
                } else if ("buildComponentList".equals(name) && m.getParameterCount() == 0) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            clearUpdateFragmentRecommends(param.thisObject);
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.getResult() instanceof List) {
                                param.setResult(filterUpdateComponents((List<?>) param.getResult(), "frag.buildComponentList"));
                            }
                        }
                    });
                } else if ("onViewCreated".equals(name) || "onResume".equals(name)) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                final View root = (View) XposedHelpers.callMethod(param.thisObject, "getView");
                                if (root != null) {
                                    hideUpdateBannerIds(root);
                                    root.post(() -> hideUpdateBannerIds(root));
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
            }
            log("Hooked UpdateListV2Fragment");
        } catch (Throwable t) {
            logErr("hookUpdateListV2Fragment", t);
        }

        // 3. Hook UpdateComponentManager.buildComponentList as extra safety net
        try {
            Class<?> mgrCls = XposedHelpers.findClass(
                    "com.xiaomi.market.ui.update.UpdateComponentManager", cl);
            for (Method m : mgrCls.getDeclaredMethods()) {
                if ("buildComponentList".equals(m.getName())) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.getResult() instanceof List) {
                                param.setResult(filterUpdateComponents((List<?>) param.getResult(), "mgr.buildComponentList"));
                            }
                        }
                    });
                }
            }
            log("Hooked UpdateComponentManager");
        } catch (Throwable t) {
            logErr("hookUpdateComponentManager", t);
        }

        // 4. Hook legacy UpdateListFragment (actual 应用升级 screen on 4.133.s.00!)
        //    IMPORTANT: Do NOT NO-OP loadRecommendData/loadRecommendList/loadGridRecommend/onLoadFinished,
        //    or mLoadingView ("努力加载中") stays stuck forever! Clear the result payloads instead.
        try {
            Class<?> legacyFrag = XposedHelpers.findClass("com.xiaomi.market.ui.UpdateListFragment", cl);
            for (Method m : legacyFrag.getDeclaredMethods()) {
                String name = m.getName();
                if (name.startsWith("lambda$initListViewModel$")
                        || name.startsWith("lambda$onLoadFinished$")) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length > 0) {
                                clearRecommendGroupResult(param.args[0]);
                            }
                            clearLegacyUpdateRecommends(param.thisObject);
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            clearLegacyUpdateRecommends(param.thisObject);
                        }
                    });
                } else if (name.startsWith("lambda$initGridViewModel$")) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length > 0) {
                                clearGridResult(param.args[0]);
                            }
                            clearLegacyUpdateRecommends(param.thisObject);
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            clearLegacyUpdateRecommends(param.thisObject);
                        }
                    });
                } else if (name.startsWith("lambda$initRelatedAppsViewModel$")) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length >= 2) {
                                clearRelatedAppsResult(param.args[1]);
                            }
                            clearLegacyUpdateRecommends(param.thisObject);
                        }
                    });
                } else if ("onCreateView".equals(name)
                        || "onResume".equals(name)
                        || "onActivityCreated".equals(name)
                        || "refreshUIWhenUpdateAppsChanged".equals(name)) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            clearLegacyUpdateRecommends(param.thisObject);
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            clearLegacyUpdateRecommends(param.thisObject);
                            try {
                                final View root = (View) XposedHelpers.callMethod(param.thisObject, "getView");
                                if (root != null) {
                                    hideUpdateBannerIds(root);
                                    root.post(() -> {
                                        clearLegacyUpdateRecommends(param.thisObject);
                                        hideUpdateBannerIds(root);
                                    });
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
            }
            log("Hooked UpdateListFragment (legacy, non-blocking)");
        } catch (Throwable t) {
            logErr("hookUpdateListFragment", t);
        }

        // 4b. Hook UpdateListRvAdapter directly — cleanest, zero-spinner, zero-leak cut
        try {
            Class<?> rvAdapterCls = XposedHelpers.findClass("com.xiaomi.market.ui.UpdateListRvAdapter", cl);
            for (Method m : rvAdapterCls.getDeclaredMethods()) {
                String name = m.getName();
                if ("generateRecommendGroupItems".equals(name)
                        || "generateVerticalRecommendItems".equals(name)
                        || "addRelatedRecommend".equals(name)) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.DO_NOTHING);
                } else if ("setRecommendData".equals(name) && m.getParameterCount() == 1) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            clearRecommendGroupResult(param.args[0]);
                        }
                    });
                }
            }
            log("Hooked UpdateListRvAdapter");
        } catch (Throwable t) {
            logErr("hookUpdateListRvAdapter", t);
        }

        // 5. Hook UpdateListActivity for banner cleanup
        try {
            Class<?> actCls = XposedHelpers.findClass("com.xiaomi.market.ui.UpdateListActivity", cl);
            XC_MethodHook cleanUpdateAct = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof Activity) {
                        final Activity act = (Activity) param.thisObject;
                        View decor = act.getWindow().getDecorView();
                        hideUpdateBannerIds(decor);
                        decor.post(() -> hideUpdateBannerIds(act.getWindow().getDecorView()));
                    }
                }
            };
            for (Method m : actCls.getDeclaredMethods()) {
                if ("onCreate".equals(m.getName()) || "onResume".equals(m.getName())) {
                    XposedBridge.hookMethod(m, cleanUpdateAct);
                }
            }
            log("Hooked UpdateListActivity");
        } catch (Throwable t) {
            logErr("hookUpdateListActivity", t);
        }

        // 6. Hook UpdateHistoryAdapterPhone (查看升级记录): remove recommended apps
        try {
            Class<?> histAdapter = XposedHelpers.findClass(
                    "com.xiaomi.market.ui.UpdateHistoryAdapterPhone", cl);
            for (Method m : histAdapter.getDeclaredMethods()) {
                if ("setListRecommends".equals(m.getName()) && m.getParameterCount() == 1) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.args[0] = new ArrayList<>();
                            clearListField(param.thisObject, "mRecommendGroups");
                        }
                    });
                } else if ("setData".equals(m.getName()) && m.getParameterCount() == 1) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args[0] instanceof List) {
                                param.args[0] = filterUpdateHistoryItems((List<?>) param.args[0]);
                            }
                            clearListField(param.thisObject, "mRecommendGroups");
                        }
                    });
                }
            }
            log("Hooked UpdateHistoryAdapterPhone");
        } catch (Throwable t) {
            logErr("hookUpdateHistoryAdapterPhone", t);
        }
    }

    private void collapseOrchardBanner(View v) {
        if (v == null) return;
        try {
            v.setVisibility(View.GONE);
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp != null && lp.height != 0) {
                lp.height = 0;
                v.setLayoutParams(lp);
            }
        } catch (Throwable ignored) {
        }
    }

    private void hideUpdateBannerIds(View root) {
        if (root == null) return;
        for (String name : UPDATE_HIDE_IDS) {
            View v = findByName(root, name);
            if (v != null) {
                collapseOrchardBanner(v);
            }
        }
    }

    private void clearRecommendGroupResult(Object res) {
        if (res == null) return;
        try {
            Object list = XposedHelpers.getObjectField(res, "recommendGroupList");
            if (list instanceof List) {
                ((List<?>) list).clear();
            } else {
                XposedHelpers.setObjectField(res, "recommendGroupList", new ArrayList<>());
            }
        } catch (Throwable ignored) {
        }
    }

    private void clearGridResult(Object res) {
        if (res == null) return;
        try {
            Object list = XposedHelpers.getObjectField(res, "grids");
            if (list instanceof List) {
                ((List<?>) list).clear();
            } else {
                XposedHelpers.setObjectField(res, "grids", new ArrayList<>());
            }
        } catch (Throwable ignored) {
        }
    }

    private void clearRelatedAppsResult(Object res) {
        if (res == null) return;
        try {
            Object list = XposedHelpers.getObjectField(res, "recommendAppList");
            if (list instanceof List) {
                ((List<?>) list).clear();
            } else {
                XposedHelpers.setObjectField(res, "recommendAppList", new ArrayList<>());
            }
        } catch (Throwable ignored) {
        }
    }

    private void clearLegacyUpdateRecommends(Object frag) {
        if (frag == null) return;
        clearListField(frag, "mRecommendGroupList");
        try {
            Object map = XposedHelpers.getObjectField(frag, "mRelateRecommendMap");
            if (map instanceof Map) {
                ((Map<?, ?>) map).clear();
            }
        } catch (Throwable ignored) {
        }
        try {
            XposedHelpers.setBooleanField(frag, "mNeedScrollToRecommendGroup", false);
        } catch (Throwable ignored) {
        }
        try {
            XposedHelpers.setObjectField(frag, "mHotCollectionResult", null);
        } catch (Throwable ignored) {
        }
        try {
            Object hotView = XposedHelpers.getObjectField(frag, "mHotCollectionView");
            if (hotView instanceof View) {
                collapseOrchardBanner((View) hotView);
            }
        } catch (Throwable ignored) {
        }
    }

    private void clearUpdateFragmentRecommends(Object frag) {
        if (frag == null) return;
        clearListField(frag, "mRecommendComponentList");
        try {
            XposedHelpers.setIntField(frag, "mRecommendGroupPosition", -1);
        } catch (Throwable ignored) {
        }
        try {
            XposedHelpers.setBooleanField(frag, "isNeedScrollToRecommendGroup", false);
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private void clearListField(Object target, String fieldName) {
        if (target == null) return;
        try {
            Object val = XposedHelpers.getObjectField(target, fieldName);
            if (val instanceof List) {
                ((List<Object>) val).clear();
            }
        } catch (Throwable ignored) {
        }
    }

    private List<Object> filterUpdateComponents(List<?> orig, String where) {
        List<Object> kept = new ArrayList<>();
        if (orig == null) return kept;
        Set<String> removedCls = new HashSet<>();
        Set<String> keptCls = new HashSet<>();
        for (Object item : orig) {
            if (item == null) continue;
            String cls = item.getClass().getName();
            if (isAllowedUpdateComponent(cls)) {
                kept.add(item);
                keptCls.add(item.getClass().getSimpleName());
            } else {
                removedCls.add(item.getClass().getSimpleName());
            }
        }
        if (!removedCls.isEmpty()) {
            log("UpdateList filtered (" + where + "): kept=" + keptCls + " removed=" + removedCls);
        }
        return kept;
    }

    private boolean isAllowedUpdateComponent(String cls) {
        if (cls == null) return false;
        String lower = cls.toLowerCase();
        // Always reject orchard banner, highlights, active cards, recommendations, ads, welfare
        if (lower.contains("orchard")
                || lower.contains("recommend")
                || lower.contains("horizontalactive")
                || lower.contains("nativeactive")
                || lower.contains("unactive")
                || lower.contains("banner")
                || lower.contains("welfare")) {
            return false;
        }
        // Strict allowlist of genuine update-management components
        return cls.startsWith("com.xiaomi.market.common.component.componentbeans.UpdateList")
                || cls.startsWith("com.xiaomi.market.common.component.componentbeans.UpdateAutoDownload")
                || cls.startsWith("com.xiaomi.market.ui.update.ignore_history.")
                || cls.startsWith("com.xiaomi.market.ui.update.update_fold.")
                || cls.startsWith("com.xiaomi.market.ui.update.fail_hint.")
                || cls.startsWith("com.xiaomi.market.ui.update.rarely_use_update.")
                || cls.contains("UpdateAppItem")
                || cls.contains("UpdateAllAppItem")
                || cls.contains("UpdateException")
                || cls.contains("RarelyUseUpdate");
    }

    private List<Object> filterUpdateHistoryItems(List<?> orig) {
        List<Object> kept = new ArrayList<>();
        if (orig == null) return kept;
        int removed = 0;
        for (Object item : orig) {
            if (item == null) continue;
            String cls = item.getClass().getName();
            if (cls.contains("ItemRecommendedApp")) {
                removed++;
                continue;
            }
            if (cls.contains("ItemGroupHeader")) {
                try {
                    Object label = XposedHelpers.getObjectField(item, "mLabel");
                    if (label instanceof String) {
                        String s = (String) label;
                        if (s.contains("推荐") || s.contains("精选") || s.contains("猜你喜欢")) {
                            removed++;
                            continue;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            kept.add(item);
        }
        if (removed > 0) {
            log("UpdateHistory removed " + removed + " recommended item(s)");
        }
        return kept;
    }

    // -------------------------------------------------------------------------
    // 5. Force unwanted views to stay GONE
    // -------------------------------------------------------------------------
    private void hookAlwaysGoneViews(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(View.class, "setVisibility", int.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Object self = param.thisObject;
                    if (self == null) return;
                    Integer vis = (Integer) param.args[0];
                    if (vis == null || vis == View.GONE) return;

                    if (ALWAYS_GONE_VIEW_CLASSES.contains(self.getClass().getName())) {
                        param.args[0] = View.GONE;
                    }
                }
            });
            log("Hooked View.setVisibility guard");
        } catch (Throwable t) {
            logErr("hookAlwaysGoneViews", t);
        }
    }

    // -------------------------------------------------------------------------
    // 6. MarketTabActivity hooks
    // -------------------------------------------------------------------------
    private void hookMainActivity(ClassLoader cl) {
        try {
            Class<?> actClass = XposedHelpers.findClass("com.xiaomi.market.business_ui.main.MarketTabActivity", cl);
            for (Method m : actClass.getDeclaredMethods()) {
                String name = m.getName();
                if ("preLoadSplashCover".equals(name)
                        || "trySplash".equals(name)
                        || "tryShowRecommend".equals(name)
                        || "tryShowRecallReCommend".equals(name)) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.DO_NOTHING);
                } else if ("isShowActivePopDialog".equals(name) && m.getReturnType() == boolean.class) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.returnConstant(false));
                }
            }

            XC_MethodHook cleanAct = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof Activity) {
                        final Activity act = (Activity) param.thisObject;
                        View decor = act.getWindow().getDecorView();
                        hideIds(decor, ACTIVITY_HIDE_IDS);
                        decor.post(() -> hideIds(act.getWindow().getDecorView(), ACTIVITY_HIDE_IDS));
                    }
                }
            };
            XposedHelpers.findAndHookMethod(actClass, "onCreate", Bundle.class, cleanAct);
            XposedHelpers.findAndHookMethod(actClass, "onResume", cleanAct);
            log("Hooked MarketTabActivity");
        } catch (Throwable t) {
            logErr("hookMainActivity", t);
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------
    private void hideIds(View root, String[] names) {
        if (root == null) return;
        for (String name : names) {
            View v = findByName(root, name);
            if (v != null && v.getVisibility() != View.GONE) {
                v.setVisibility(View.GONE);
            }
        }
    }

    private View findByName(View root, String name) {
        int id = getResId(root.getContext(), name);
        return id != 0 ? root.findViewById(id) : null;
    }

    private int getResId(Context ctx, String name) {
        if (ctx == null || name == null) return 0;
        Integer cached = ID_CACHE.get(name);
        if (cached != null) return cached;
        try {
            Resources res = ctx.getResources();
            int id = res.getIdentifier(name, "id", TARGET_PKG);
            if (id != 0) {
                ID_CACHE.put(name, id);
            }
            return id;
        } catch (Throwable t) {
            return 0;
        }
    }

    private int dp(Context ctx, float dpVal) {
        if (ctx == null) return (int) dpVal;
        return Math.round(dpVal * ctx.getResources().getDisplayMetrics().density);
    }
}

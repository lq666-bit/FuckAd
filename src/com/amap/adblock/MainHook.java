package com.amap.adblock;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed/Xposed hook for Amap / 高德地图 (com.autonavi.minimap 17.06.0.2020).
 *
 *  - Blocks cold & hot splash ads and continue-launch mask views
 *  - Keeps only bottom tabs: 首页 (Main), 打车 (Taxi), 我的 (Mine)
 *  - Removes rotating/promo preset words from the home search bar
 *  - Home (QuickService AJX3): hides weather/顺风车成为车主/扫街榜/问问AI/feed tab strip and everything below
 *  - Mine (MineAjx3Page AJX3): keeps top icons, profile header, 足迹 card, and 订单~借钱 row;
 *    hides 水豚噜噜/语音包/车标, closes the blank gap by moving 订单~借钱 up right below 足迹,
 *    hides 水豚噜噜全景地图/猜你喜欢 and everything below 订单~借钱, and pins scroll at top
 */
public class MainHook implements IXposedHookLoadPackage {

    private static final String TAG = "[AmapAdBlock] ";
    private static final String TARGET_PKG = "com.autonavi.minimap";

    private static final Set<String> KEEP_TAB_IDS = new HashSet<>(Arrays.asList(
            "Main",
            "Taxi",
            "Mine"
    ));

    private static final Set<String> KEEP_TAB_TITLES = new HashSet<>(Arrays.asList(
            "首页",
            "打车",
            "我的"
    ));

    // Home AJX3 keep anchors (never hide any ancestor containing these)
    private static final String[] HOME_KEEP_KEYS = new String[]{
            "火车票机票",
            "高德扫街榜",
            "代驾",
            "景点游玩",
            "离线地图",
            "通行费助手",
            "更多工具",
            "设置家",
            "设置单位",
            "常去地点"
    };

    // Home AJX3 cut-off triggers (red box and everything below)
    private static final String[] HOME_HIDE_KEYS = new String[]{
            "成为车主",
            "顺路接送",
            "首单奖",
            "小吃快餐榜",
            "电竞网咖榜",
            "足疗按摩榜",
            "饺子榜",
            "文物古迹",
            "必吃榜",
            "热门榜",
            "人气榜",
            "好评榜",
            "去看看",
            "高德指南",
            "今日天气",
            "空气优",
            "空气良",
            "问问AI",
            "猜你喜欢",
            "周末出游",
            "休闲玩乐"
    };

    // Bottom feed category tab strip shown on Home waterfall
    private static final String[] HOME_FEED_TAB_KEYS = new String[]{
            "关注",
            "推荐",
            "附近",
            "美食",
            "周末出游",
            "休闲玩乐",
            "酒店",
            "景点"
    };

    private static final Pattern WEATHER_TEMP_PATTERN = Pattern.compile("^-?\\d{1,2}°$");
    private static final Pattern RANK_CARD_PATTERN = Pattern.compile(".*榜$");

    // Mine AJX3 keep anchors (never hide any ancestor containing these)
    // NOTE: Do NOT include "公里" here — waterfall cards in 猜你喜欢 contain distances like "2.9 公里"!
    private static final String[] MINE_KEEP_KEYS = new String[]{
            "加入达人",
            "高德达人",
            "编辑资料",
            "粉丝",
            "贡献",
            "主页",
            "足迹",
            "订单",
            "待评价",
            "钱包卡券",
            "借钱"
    };

    // Mine AJX3 explicit unwanted card anchors
    private static final String[] MINE_HIDE_KEYS = new String[]{
            "水豚噜噜",
            "跟着TA出发",
            "语音包",
            "小高老师",
            "车标",
            "3D跑车",
            "达人任务",
            "达人权益",
            "去完成",
            "去评价",
            "导航过",
            "全景地图",
            "首发上线",
            "沉浸体验",
            "噜噜世界",
            "抢先用",
            "猜你喜欢",
            "啾啾环游记",
            "天天领现金",
            "逛冬日去处",
            "长征星"
    };

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<View, String> AJX_URLS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<View> WATCHED_AJX =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static final Map<View, Runnable> PENDING_PRUNE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, Long> LAST_SCROLL_SCHEDULE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, Boolean> HIDDEN_VIEWS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<String> LOGGED_EVENTS =
            Collections.synchronizedSet(new HashSet<>());
    private static final int MAX_LOGGED_EVENTS = 256;

    private static void log(String msg) {
        XposedBridge.log(TAG + msg);
    }

    private static void logOnce(String key, String msg) {
        if (LOGGED_EVENTS.size() > MAX_LOGGED_EVENTS) {
            LOGGED_EVENTS.clear();
        }
        if (LOGGED_EVENTS.add(key)) {
            XposedBridge.log(TAG + msg);
        }
    }

    private static void logErr(String where, Throwable t) {
        XposedBridge.log(TAG + where + " failed: " + t);
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!TARGET_PKG.equals(lpparam.packageName)) {
            return;
        }
        ClassLoader cl = lpparam.classLoader;
        log("Loaded " + lpparam.packageName + " (process=" + lpparam.processName + ")");

        hookSplash(cl);
        hookBottomTabs(cl);
        hookSearchBar(cl);
        hookAjxPages(cl);
    }

    // -------------------------------------------------------------------------
    // 1. Splash Ad Blocking
    // -------------------------------------------------------------------------
    private void hookSplash(final ClassLoader cl) {
        try {
            Class<?> splashSvc = XposedHelpers.findClass(
                    "com.autonavi.minimap.impl.SplashScreenServiceImpl", cl);
            for (Method m : splashSvc.getDeclaredMethods()) {
                String name = m.getName();
                if ("fetchRealTime".equals(name)
                        || ("a".equals(name) && m.getParameterCount() == 0)
                        || "showSplashMaskView".equals(name)) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.DO_NOTHING);
                } else if ("addContinueLaunchMaskView".equals(name)
                        || "isContinueLaunchMaskViewShowing".equals(name)
                        || "isSplashShowing".equals(name)
                        || "interceptSchema".equals(name)) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.returnConstant(false));
                } else if ("tryShowSplashView".equals(name)) {
                    XposedBridge.hookMethod(m, new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            finishSplashImmediately(cl);
                            return null;
                        }
                    });
                }
            }
            log("Hooked SplashScreenServiceImpl");
        } catch (Throwable t) {
            logErr("hookSplashScreenServiceImpl", t);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void finishSplashImmediately(ClassLoader cl) {
        try {
            Class<?> mgrClass = XposedHelpers.findClass("com.autonavi.minimap.SplashViewManager", cl);
            Object mgr = XposedHelpers.callStaticMethod(mgrClass, "d");
            Class<? extends Enum> reasonCls = (Class<? extends Enum>) XposedHelpers.findClass(
                    "com.autonavi.minimap.bundle.splashscreen.api.SplashFinishReason", cl);
            Object noSplash = Enum.valueOf(reasonCls, "NO_SPLASH");
            XposedHelpers.callMethod(mgr, "c", noSplash);
        } catch (Throwable t) {
            logErr("finishSplashImmediately", t);
        }
    }

    // -------------------------------------------------------------------------
    // 2. Bottom Navigation Bar: Keep ONLY 首页 (Main), 打车 (Taxi), 我的 (Mine)
    // -------------------------------------------------------------------------
    private void hookBottomTabs(ClassLoader cl) {
        String[] disableConfigs = new String[]{
                "com.autonavi.bundle.amaphome.model.HomeTabInitConfigNearbyV2",
                "com.autonavi.bundle.amaphome.model.HomeTabInitConfigMessageV2"
        };
        for (String clsName : disableConfigs) {
            try {
                Class<?> cfg = XposedHelpers.findClass(clsName, cl);
                XposedHelpers.findAndHookMethod(cfg, "isEnable",
                        XC_MethodReplacement.returnConstant(false));
                log("Disabled tab config " + clsName);
            } catch (Throwable t) {
                logErr("disableTab(" + clsName + ")", t);
            }
        }

        try {
            Class<?> bootTabPage = XposedHelpers.findClass(
                    "com.autonavi.bundle.amaphome.page.BootHomeTabPage", cl);
            XposedHelpers.findAndHookMethod(bootTabPage, "a", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (res instanceof List) {
                        List<Object> filtered = filterTabs((List<?>) res);
                        if (!filtered.isEmpty()) {
                            param.setResult(filtered);
                        }
                    }
                }
            });
            XposedHelpers.findAndHookMethod(bootTabPage, "c", List.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] instanceof List) {
                        List<Object> filtered = filterTabs((List<?>) param.args[0]);
                        if (!filtered.isEmpty()) {
                            param.args[0] = filtered;
                        }
                    }
                }
            });
            log("Hooked BootHomeTabPage tab filters");
        } catch (Throwable t) {
            logErr("hookBootHomeTabPage", t);
        }
    }

    private List<Object> filterTabs(List<?> orig) {
        List<Object> keep = new ArrayList<>();
        if (orig == null) return keep;
        for (Object tab : orig) {
            if (tab == null) continue;
            try {
                String id = (String) XposedHelpers.getObjectField(tab, "a");
                if (id != null && KEEP_TAB_IDS.contains(id)) {
                    keep.add(tab);
                    continue;
                }
                // Fallback by bottom title
                Object style = XposedHelpers.getObjectField(tab, "e");
                if (style != null) {
                    Object bottom = XposedHelpers.getObjectField(style, "z");
                    if (bottom != null) {
                        String title = (String) XposedHelpers.getObjectField(bottom, "y");
                        if (title != null && KEEP_TAB_TITLES.contains(title)) {
                            keep.add(tab);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (keep.size() != orig.size() && !keep.isEmpty()) {
            logOnce("tabs:" + orig.size() + "->" + keep.size(),
                    "Filtered bottom tabs: " + orig.size() + " -> " + keep.size());
        }
        return keep;
    }

    // -------------------------------------------------------------------------
    // 3. Home Search Bar: Remove rotating/promo preset words
    // -------------------------------------------------------------------------
    private void hookSearchBar(ClassLoader cl) {
        try {
            Class<?> preSetUnit = XposedHelpers.findClass(
                    "com.autonavi.bundle.amaphome.page.bizunit.PreSetWordBizUnit", cl);
            XposedHelpers.findAndHookMethod(preSetUnit, "doBizLogic",
                    XC_MethodReplacement.DO_NOTHING);
            log("Hooked PreSetWordBizUnit");
        } catch (Throwable t) {
            logErr("hookPreSetWordBizUnit", t);
        }

        try {
            Class<?> searchBar = XposedHelpers.findClass(
                    "com.autonavi.bundle.amaphome.components.searchbar.BaseSearchBar", cl);
            for (Method m : searchBar.getDeclaredMethods()) {
                String name = m.getName();
                if ("requestPreSetWord".equals(name)) {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.DO_NOTHING);
                } else if ("setHotWordTxt".equals(name)) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length >= 2) {
                                if (param.args[0] instanceof String) param.args[0] = "";
                                if (param.args[1] instanceof String) param.args[1] = "";
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            clearSearchBarViews(param.thisObject);
                        }
                    });
                } else if ("resumeUI".equals(name) || "refreshHotWordTxt".equals(name)
                        || "setPreSetWord".equals(name)) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            clearSearchBarViews(param.thisObject);
                        }
                    });
                }
            }
            log("Hooked BaseSearchBar");
        } catch (Throwable t) {
            logErr("hookBaseSearchBar", t);
        }
    }

    private void clearSearchBarViews(final Object searchBar) {
        if (searchBar == null) return;
        Runnable r = new Runnable() {
            @Override
            public void run() {
                try {
                    Object tv = XposedHelpers.getObjectField(searchBar, "mHotWordTxtView");
                    if (tv instanceof TextView) {
                        TextView t = (TextView) tv;
                        t.setText("");
                        t.setHint("");
                    }
                    Object leftIcon = XposedHelpers.getObjectField(searchBar, "mHotWordIconImg");
                    if (leftIcon instanceof View) {
                        ((View) leftIcon).setVisibility(View.GONE);
                    }
                    Object rightIcon = XposedHelpers.getObjectField(searchBar, "mRightHotWordIconImg");
                    if (rightIcon instanceof View) {
                        ((View) rightIcon).setVisibility(View.GONE);
                    }
                } catch (Throwable ignored) {
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
        } else {
            MAIN.post(r);
        }
    }

    // -------------------------------------------------------------------------
    // 4. AJX3 Home (QuickService) & Mine Page Pruning
    // -------------------------------------------------------------------------
    private void hookAjxPages(ClassLoader cl) {
        try {
            Class<?> ajxViewCls = XposedHelpers.findClass(
                    "com.autonavi.minimap.ajx3.views.AmapAjxView", cl);
            for (Method m : ajxViewCls.getDeclaredMethods()) {
                String name = m.getName();
                if ("loadInternal".equals(name) || "loadDirectly".equals(name)) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.thisObject instanceof View && param.args != null
                                    && param.args.length > 0 && param.args[0] instanceof String) {
                                View v = (View) param.thisObject;
                                String url = (String) param.args[0];
                                AJX_URLS.put(v, url);
                                logOnce("ajx:" + url, "AJX load url=" + url);
                                attachAjxWatcher(v);
                                schedulePrune(v, 300);
                                schedulePrune(v, 900);
                            }
                        }
                    });
                }
            }
            log("Hooked AmapAjxView");
        } catch (Throwable t) {
            logErr("hookAmapAjxView", t);
        }

        // Hook NewQuickServiceView constructors instead of global View.onAttachedToWindow
        try {
            Class<?> qsCls = XposedHelpers.findClass(
                    "com.autonavi.bundle.amaphome.lite.NewQuickServiceView", cl);
            XposedBridge.hookAllConstructors(qsCls, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof View) {
                        View v = (View) param.thisObject;
                        attachAjxWatcher(v);
                        schedulePrune(v, 350);
                        schedulePrune(v, 1100);
                    }
                }
            });
            for (Method m : qsCls.getDeclaredMethods()) {
                if ("onPanelStateChanged".equals(m.getName())) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.thisObject instanceof View) {
                                schedulePrune((View) param.thisObject, 80);
                            }
                        }
                    });
                }
            }
            log("Hooked NewQuickServiceView");
        } catch (Throwable t) {
            logErr("hookNewQuickServiceView", t);
        }
    }

    private void attachAjxWatcher(final View root) {
        if (root == null || !WATCHED_AJX.add(root)) {
            return;
        }
        Runnable attach = new Runnable() {
            @Override
            public void run() {
                try {
                    ViewTreeObserver vto = root.getViewTreeObserver();
                    vto.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
                        @Override
                        public void onGlobalLayout() {
                            schedulePrune(root, 140);
                        }
                    });
                    // Catch RecyclerView / AjxList / Scroller / SpringScrollView lazy binding during scroll
                    vto.addOnScrollChangedListener(new ViewTreeObserver.OnScrollChangedListener() {
                        @Override
                        public void onScrollChanged() {
                            schedulePruneThrottled(root, 70);
                        }
                    });
                    root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                        @Override
                        public void onViewAttachedToWindow(View v) {
                            schedulePrune(v, 180);
                            schedulePrune(v, 700);
                            schedulePrune(v, 1500);
                        }

                        @Override
                        public void onViewDetachedFromWindow(View v) {
                            Runnable r = PENDING_PRUNE.remove(v);
                            if (r != null) MAIN.removeCallbacks(r);
                        }
                    });
                } catch (Throwable t) {
                    logErr("attachAjxWatcher", t);
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            attach.run();
        } else {
            MAIN.post(attach);
        }
    }

    private void schedulePruneThrottled(final View root, long minIntervalMs) {
        if (root == null) return;
        long now = android.os.SystemClock.uptimeMillis();
        Long last = LAST_SCROLL_SCHEDULE.get(root);
        if (last != null && now - last < minIntervalMs && PENDING_PRUNE.containsKey(root)) {
            return;
        }
        LAST_SCROLL_SCHEDULE.put(root, now);
        schedulePrune(root, 40);
    }

    private void schedulePrune(final View root, long delayMs) {
        if (root == null) return;
        Runnable old = PENDING_PRUNE.get(root);
        if (old != null) {
            MAIN.removeCallbacks(old);
        }
        Runnable task = new Runnable() {
            @Override
            public void run() {
                PENDING_PRUNE.remove(root);
                if (!root.isAttachedToWindow()) return;
                try {
                    pruneRoot(root);
                } catch (Throwable t) {
                    logErr("pruneRoot", t);
                }
            }
        };
        PENDING_PRUNE.put(root, task);
        MAIN.postDelayed(task, delayMs);
    }

    private void pruneRoot(View root) {
        String url = AJX_URLS.get(root);
        String urlLower = url != null ? url.toLowerCase() : "";

        boolean isHome = urlLower.contains("quickservice")
                || root.getClass().getName().contains("NewQuickServiceView")
                || containsAnyText(root, new String[]{"火车票机票", "离线地图", "更多工具", "设置家", "常去地点"});

        boolean isMine = urlLower.contains("mine")
                || urlLower.contains("ucenter")
                || urlLower.contains("personal")
                || urlLower.contains("my_page")
                || (containsText(root, "足迹") && (containsText(root, "钱包卡券") || containsText(root, "加入达人") || containsText(root, "编辑资料") || containsText(root, "待评价")));

        // Catch standalone feed waterfall / Mine sub-AJX pages that didn't match URL or top keep anchors
        boolean isLooseFeed = !isHome && !isMine && (
                containsText(root, "猜你喜欢")
                        || containsText(root, "水豚噜噜全景地图")
                        || containsText(root, "小吃快餐榜")
                        || containsText(root, "电竞网咖榜")
                        || containsText(root, "足疗按摩榜")
        );

        if (isMine && !isHome) {
            pruneMinePage(root);
        } else if (isHome) {
            pruneHomePage(root);
        } else if (isLooseFeed) {
            pruneLooseFeed(root);
        }
    }

    // -------------------------------------------------------------------------
    // Home Pruning
    // -------------------------------------------------------------------------
    private void pruneHomePage(View root) {
        restoreRecycledKeepViews(root, HOME_KEEP_KEYS);

        List<TextHit> hits = new ArrayList<>();
        collectTextViews(root, hits);
        if (hits.isEmpty()) return;

        int cutTop = Integer.MAX_VALUE;
        View cutCard = null;
        int shortcutBottom = -1;
        View shortcutAnchor = null;
        int commuteBottom = -1;
        View commuteAnchor = null;

        // 1. Locate kept Home anchors (设置家/设置单位/常去地点 row)
        for (TextHit h : hits) {
            String txt = normalize(h.text);
            if ("设置家".equals(txt) || "设置单位".equals(txt) || "常去地点".equals(txt) || "+常去地点".equals(txt)) {
                View row = findRowContainer(h.view, root, new String[]{"设置家", "设置单位", "常去地点"}, 2);
                if (row != null) {
                    int bottom = getUnTranslatedTop(row) + row.getHeight();
                    if (bottom > shortcutBottom) {
                        shortcutBottom = bottom;
                        shortcutAnchor = row;
                    }
                }
            }
        }

        // 2. Locate optional commute card directly below shortcut row (contains 打车 + destination hint, NOT bottom tab bar)
        if (shortcutBottom > 0) {
            int maxCommuteBottom = shortcutBottom + dp(root, 180f);
            for (TextHit h : hits) {
                String txt = normalize(h.text);
                if (!txt.contains("打车")) continue;
                int top = getUnTranslatedTop(h.view);
                if (top < shortcutBottom - dp(root, 8f) || top > maxCommuteBottom) continue;
                View card = findSafeCardAncestor(h.view, root, HOME_KEEP_KEYS);
                if (card == null) continue;
                if (containsBottomNavTabs(card)) continue;
                if (isAnyContained(collectAllTextCompact(card), HOME_HIDE_KEYS)) continue;
                int bottom = getUnTranslatedTop(card) + card.getHeight();
                if (bottom > shortcutBottom && bottom <= maxCommuteBottom && card.getHeight() >= dp(root, 36f)) {
                    if (bottom > commuteBottom) {
                        commuteBottom = bottom;
                        commuteAnchor = card;
                    }
                }
            }
        }

        // 3. Hide explicit unwanted cards (weather, 成为车主, 扫街榜, *榜, 问问AI, 猜你喜欢, etc.)
        for (TextHit h : hits) {
            String txt = normalize(h.text);
            String compact = stripSpaces(txt);
            if (compact.isEmpty()) continue;
            if (isAnyContained(txt, HOME_KEEP_KEYS) || isAnyContained(compact, HOME_KEEP_KEYS)) continue;

            boolean matched = isAnyContained(txt, HOME_HIDE_KEYS)
                    || isAnyContained(compact, HOME_HIDE_KEYS)
                    || txt.contains("扫街榜")
                    || compact.contains("问问AI")
                    || WEATHER_TEMP_PATTERN.matcher(compact).matches()
                    || (compact.length() <= 14 && RANK_CARD_PATTERN.matcher(compact).matches());
            if (!matched) continue;

            View card = findSafeCardAncestor(h.view, root, HOME_KEEP_KEYS);
            if (card != null && !containsBottomNavTabs(card)) {
                int y = getUnTranslatedTop(card);
                if (y > 0 && y < cutTop) {
                    cutTop = y;
                    cutCard = card;
                }
                if (card.getVisibility() != View.GONE) {
                    hideView(card);
                    logOnce("home_hide:" + compact,
                            "Home hide card text='" + txt + "' y=" + y + " cls=" + card.getClass().getSimpleName());
                }
            }
        }

        // 4. Hide feed category tab strip (关注 | 推荐 | 附近 | 美食 | 周末出游 | 休闲玩乐)
        hideFeedTabStrip(root);
        View windowRoot = root.getRootView();
        if (windowRoot != null && windowRoot != root) {
            hideFeedTabStrip(windowRoot);
        }

        // 5. Determine bottom cut line and hide ALL sibling cards below it (walk ALL parent levels to root)
        int effectiveCut = cutTop;
        View cutMarker = cutCard;
        if (commuteBottom > 0 && commuteBottom + dp(root, 6f) < effectiveCut) {
            effectiveCut = commuteBottom + dp(root, 6f);
            cutMarker = commuteAnchor;
        }
        if (effectiveCut < Integer.MAX_VALUE && cutMarker != null) {
            hideSiblingsBelow(cutMarker, root, effectiveCut, HOME_KEEP_KEYS, true);
        }
        // Also sweep any RecyclerView / AjxList direct children below effectiveCut
        if (effectiveCut < Integer.MAX_VALUE) {
            hideListItemsBelow(root, effectiveCut, HOME_KEEP_KEYS);
        }
    }

    private void hideFeedTabStrip(View scope) {
        if (!(scope instanceof ViewGroup)) return;
        int maxBarH = dp(scope, 80f);
        int minBarH = dp(scope, 16f);
        findAndHideFeedTabStrip((ViewGroup) scope, minBarH, maxBarH);
    }

    private void findAndHideFeedTabStrip(ViewGroup vg, int minBarH, int maxBarH) {
        if (vg == null || vg.getVisibility() == View.GONE) return;
        int h = vg.getHeight();
        if (h >= minBarH && h <= maxBarH && vg.getChildCount() >= 3) {
            if (!containsBottomNavTabs(vg)
                    && !containsAnyText(vg, HOME_KEEP_KEYS)
                    && !containsAnyText(vg, MINE_KEEP_KEYS)) {
                int matchedTabs = 0;
                for (String key : HOME_FEED_TAB_KEYS) {
                    if (containsExactOrShortText(vg, key, 6)) {
                        matchedTabs++;
                    }
                }
                if (matchedTabs >= 3) {
                    hideView(vg);
                    logOnce("home_feed_tabs", "Home hide feed tab strip h=" + h + " matched=" + matchedTabs
                            + " cls=" + vg.getClass().getSimpleName());
                    return;
                }
            }
        }
        for (int i = 0; i < vg.getChildCount(); i++) {
            View child = vg.getChildAt(i);
            if (child instanceof ViewGroup) {
                findAndHideFeedTabStrip((ViewGroup) child, minBarH, maxBarH);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Mine Pruning
    // -------------------------------------------------------------------------
    private void pruneMinePage(View root) {
        restoreRecycledKeepViews(root, MINE_KEEP_KEYS);

        List<TextHit> hits = new ArrayList<>();
        collectTextViews(root, hits);
        if (hits.isEmpty()) return;

        int rootH = root.getHeight();

        // 1. Find the 足迹 card and the 订单/收藏/待评价/钱包卡券/借钱 shortcut row
        View footprintCard = findMineFootprintCard(hits, root);
        View shortcutRow = findMineShortcutRow(hits, root);

        // If Mine got scrolled down so shortcutRow or footprintCard disappeared, snap back to top
        if (footprintCard == null || shortcutRow == null) {
            clampMineScrollToTop(root);
        }

        // 2. Align direct children inside their common ancestor to close the blank gap cleanly
        View scBlock = shortcutRow;
        int fpBottom = -1;
        int scUnTransTop = -1;
        int scUnTransBottom = -1;

        if (footprintCard != null && shortcutRow != null) {
            ViewGroup common = findCommonAncestor(footprintCard, shortcutRow, root);
            if (common != null) {
                View fpChild = directChildContaining(common, footprintCard);
                View scChild = directChildContaining(common, shortcutRow);
                if (fpChild != null && scChild != null && fpChild != scChild) {
                    int maxScH = dp(root, 140f);
                    if (scChild.getHeight() > 0 && scChild.getHeight() <= maxScH
                            && !containsAnyText(scChild, MINE_HIDE_KEYS)
                            && !containsText(scChild, "足迹")) {
                        scBlock = scChild;
                    }
                    fpBottom = getUnTranslatedTop(fpChild) + fpChild.getHeight();
                    scUnTransTop = getUnTranslatedTop(scBlock);
                    scUnTransBottom = scUnTransTop + scBlock.getHeight();

                    // Hide any sibling strictly between 足迹 card and 订单~借钱 row (e.g. 水豚噜噜/语音包/车标)
                    int tol = dp(root, 8f);
                    for (int i = 0; i < common.getChildCount(); i++) {
                        View sibling = common.getChildAt(i);
                        if (sibling == null || sibling == fpChild || sibling == scChild || sibling.getVisibility() == View.GONE) {
                            continue;
                        }
                        int sTop = getUnTranslatedTop(sibling);
                        int sBottom = sTop + sibling.getHeight();
                        if (sTop >= fpBottom - tol && sBottom <= scUnTransTop + tol
                                && !containsAnyText(sibling, MINE_KEEP_KEYS)) {
                            hideView(sibling);
                        }
                    }

                    // Shift 订单~借钱 row up so gap matches ~12dp (idempotent using un-translated top!)
                    int desiredGap = dp(root, 12f);
                    int gap = scUnTransTop - fpBottom;
                    if (gap > dp(root, 18f) && (rootH <= 0 || gap < rootH * 0.45f)) {
                        float shiftY = -(gap - desiredGap);
                        if (Math.abs(scBlock.getTranslationY() - shiftY) > 1f) {
                            scBlock.setTranslationY(shiftY);
                            logOnce("mine_shift:" + Math.round(shiftY),
                                    "Mine shift shortcutRow translationY=" + shiftY + " (gap=" + gap + "px, fpBottom=" + fpBottom + ", scTop=" + scUnTransTop + ")");
                        }
                    } else if (gap <= desiredGap && Math.abs(scBlock.getTranslationY()) > 1f) {
                        scBlock.setTranslationY(0f);
                    }
                }
            }
        }

        if (scUnTransBottom <= 0 && shortcutRow != null) {
            scUnTransTop = getUnTranslatedTop(scBlock);
            scUnTransBottom = scUnTransTop + scBlock.getHeight();
        }

        // 3. Hide explicit unwanted cards (水豚噜噜/语音包/车标, 达人任务, 去评价, 全景地图, 抢先用, 猜你喜欢, etc.)
        for (TextHit h : hits) {
            String txt = normalize(h.text);
            String compact = stripSpaces(txt);
            if (compact.isEmpty()) continue;
            if (isAnyContained(txt, MINE_KEEP_KEYS) || isAnyContained(compact, MINE_KEEP_KEYS)) continue;
            if (!isAnyContained(txt, MINE_HIDE_KEYS) && !isAnyContained(compact, MINE_HIDE_KEYS)) continue;

            View card = findSafeCardAncestor(h.view, root, MINE_KEEP_KEYS);
            if (card != null && !containsBottomNavTabs(card) && card.getVisibility() != View.GONE) {
                hideView(card);
                logOnce("mine_hide:" + compact,
                        "Mine hide card text='" + txt + "' cls=" + card.getClass().getSimpleName());
            }
        }

        // 4. Hide every sibling/card strictly below the 订单~借钱 row (ALL levels up to root!)
        if (scUnTransBottom > 0 && scBlock != null) {
            int cutY = scUnTransBottom - dp(root, 4f);
            hideSiblingsBelow(scBlock, root, cutY, MINE_KEEP_KEYS, false);
            hideListItemsBelow(root, cutY, MINE_KEEP_KEYS);
        }

        // 5. Keep Mine pinned at top so user can't scroll into hidden banner / 猜你喜欢 void
        clampMineScrollToTop(root);
    }

    private View findMineFootprintCard(List<TextHit> hits, View root) {
        int rootH = root.getHeight();
        for (TextHit h : hits) {
            String txt = normalize(h.text);
            if (!txt.contains("足迹") && !txt.contains("公里")) continue;
            View cur = h.view;
            View best = null;
            while (cur != null && cur != root) {
                if (cur instanceof ViewGroup) {
                    String all = collectAllTextCompact(cur);
                    if (all.contains("订单") || all.contains("收藏") || all.contains("钱包卡券")
                            || all.contains("借钱") || all.contains("编辑资料") || all.contains("粉丝")
                            || all.contains("水豚噜噜") || all.contains("语音包") || all.contains("车标")) {
                        break;
                    }
                    int ch = cur.getHeight();
                    if (rootH > 0 && ch > rootH * 0.45f) {
                        break;
                    }
                    if (all.contains("足迹") && (all.contains("公里") || all.contains("城市") || all.contains("地点"))) {
                        if (ch >= dp(root, 60f)) {
                            best = cur;
                        }
                    }
                }
                if (!(cur.getParent() instanceof View)) break;
                cur = (View) cur.getParent();
            }
            if (best != null) return best;
        }
        return null;
    }

    private View findMineShortcutRow(List<TextHit> hits, View root) {
        String[] keys = new String[]{"订单", "收藏", "待评价", "钱包卡券", "借钱"};
        int rootH = root.getHeight();
        for (TextHit h : hits) {
            String txt = normalize(h.text);
            if (!"订单".equals(txt) && !"钱包卡券".equals(txt) && !"借钱".equals(txt) && !"收藏".equals(txt)) {
                continue;
            }
            View row = findRowContainer(h.view, root, keys, 3);
            if (row == null) continue;
            View cur = row;
            View best = row;
            while (cur.getParent() instanceof ViewGroup && cur.getParent() != root) {
                ViewGroup p = (ViewGroup) cur.getParent();
                int ph = p.getHeight();
                if (rootH > 0 && ph > rootH * 0.22f) break;
                if (ph > dp(root, 130f)) break;
                String all = collectAllTextCompact(p);
                if (all.contains("足迹") || all.contains("公里") || all.contains("编辑资料")
                        || all.contains("粉丝") || all.contains("水豚噜噜") || all.contains("全景地图")
                        || all.contains("猜你喜欢") || all.contains("达人任务") || all.contains("去评价")) {
                    break;
                }
                best = p;
                cur = p;
            }
            return best;
        }
        return null;
    }

    private void clampMineScrollToTop(View v) {
        if (v == null) return;
        String cls = v.getClass().getName();
        boolean isRv = cls.contains("RecyclerView") || cls.contains("AjxList");
        boolean isScroller = cls.contains("ScrollView") || cls.contains("Scroller");

        if (isRv || isScroller) {
            try {
                v.setOverScrollMode(View.OVER_SCROLL_NEVER);
                v.setVerticalScrollBarEnabled(false);
            } catch (Throwable ignored) {
            }
        }
        if (isRv) {
            try {
                Object offsetObj = XposedHelpers.callMethod(v, "computeVerticalScrollOffset");
                if (offsetObj instanceof Integer && (Integer) offsetObj > 0) {
                    XposedHelpers.callMethod(v, "stopScroll");
                    XposedHelpers.callMethod(v, "scrollToPosition", 0);
                    logOnce("mine_clamp_rv:" + cls, "Mine clamped RecyclerView to top (" + cls + ")");
                }
            } catch (Throwable ignored) {
            }
        } else if (isScroller) {
            try {
                if (v.getScrollY() > 0) {
                    v.scrollTo(v.getScrollX(), 0);
                    logOnce("mine_clamp_sc:" + cls, "Mine clamped Scroller to top (" + cls + ")");
                }
            } catch (Throwable ignored) {
            }
        }

        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                clampMineScrollToTop(vg.getChildAt(i));
            }
        }
    }

    // -------------------------------------------------------------------------
    // Loose Feed Fallback (standalone waterfall / Mine sub-AJX container)
    // -------------------------------------------------------------------------
    private void pruneLooseFeed(View root) {
        List<TextHit> hits = new ArrayList<>();
        collectTextViews(root, hits);
        for (TextHit h : hits) {
            String txt = normalize(h.text);
            String compact = stripSpaces(txt);
            if (isAnyContained(txt, HOME_KEEP_KEYS) || isAnyContained(txt, MINE_KEEP_KEYS)) continue;
            boolean bad = isAnyContained(compact, MINE_HIDE_KEYS)
                    || isAnyContained(compact, HOME_HIDE_KEYS)
                    || (compact.length() <= 14 && RANK_CARD_PATTERN.matcher(compact).matches());
            if (!bad) continue;
            View card = findSafeCardAncestor(h.view, root, mergeKeys(HOME_KEEP_KEYS, MINE_KEEP_KEYS));
            if (card != null && !containsBottomNavTabs(card) && card.getVisibility() != View.GONE) {
                hideView(card);
                logOnce("loose_hide:" + compact, "Loose feed hide text='" + txt + "' cls=" + card.getClass().getSimpleName());
            }
        }
        hideFeedTabStrip(root);
    }

    // -------------------------------------------------------------------------
    // View Hierarchy Helpers
    // -------------------------------------------------------------------------
    private void hideSiblingsBelow(View marker, View stopRoot, int cutY, String[] keepKeys, boolean checkBottomNav) {
        int tol = dp(stopRoot, 6f);
        View cur = marker;
        while (cur != null && cur != stopRoot && cur.getParent() instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) cur.getParent();
            for (int i = 0; i < parent.getChildCount(); i++) {
                View child = parent.getChildAt(i);
                if (child == null || child == cur || child.getVisibility() == View.GONE) continue;
                int top = getUnTranslatedTop(child);
                if (top >= cutY - tol
                        && !containsAnyText(child, keepKeys)
                        && (!checkBottomNav || !containsBottomNavTabs(child))) {
                    hideView(child);
                }
            }
            cur = parent;
        }
    }

    private void hideListItemsBelow(View v, int cutY, String[] keepKeys) {
        if (!(v instanceof ViewGroup)) return;
        ViewGroup vg = (ViewGroup) v;
        String cls = v.getClass().getName();
        if (cls.contains("RecyclerView") || cls.contains("AjxList")) {
            int tol = dp(v, 6f);
            for (int i = 0; i < vg.getChildCount(); i++) {
                View child = vg.getChildAt(i);
                if (child == null || child.getVisibility() == View.GONE) continue;
                int top = getUnTranslatedTop(child);
                if (top >= cutY - tol && !containsAnyText(child, keepKeys) && !containsBottomNavTabs(child)) {
                    hideView(child);
                }
            }
        }
        for (int i = 0; i < vg.getChildCount(); i++) {
            hideListItemsBelow(vg.getChildAt(i), cutY, keepKeys);
        }
    }

    private void restoreRecycledKeepViews(View root, String[] keepKeys) {
        if (HIDDEN_VIEWS.isEmpty()) return;
        List<View> toRestore = new ArrayList<>();
        synchronized (HIDDEN_VIEWS) {
            for (View v : HIDDEN_VIEWS.keySet()) {
                if (v == null || !isDescendantOf(v, root)) continue;
                if (v.getVisibility() == View.GONE && containsAnyText(v, keepKeys)) {
                    toRestore.add(v);
                }
            }
        }
        for (View v : toRestore) {
            v.setVisibility(View.VISIBLE);
            v.setAlpha(1f);
            HIDDEN_VIEWS.remove(v);
            logOnce("restore:" + v.getClass().getSimpleName(),
                    "Restored recycled keep view cls=" + v.getClass().getSimpleName());
        }
    }

    private boolean isDescendantOf(View child, View ancestor) {
        View cur = child;
        while (cur != null) {
            if (cur == ancestor) return true;
            if (!(cur.getParent() instanceof View)) return false;
            cur = (View) cur.getParent();
        }
        return false;
    }

    private ViewGroup findCommonAncestor(View a, View b, View stopRoot) {
        Set<View> ancestorsA = new HashSet<>();
        View cur = a;
        while (cur != null) {
            ancestorsA.add(cur);
            if (cur == stopRoot) break;
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        cur = b;
        while (cur != null) {
            if (ancestorsA.contains(cur) && cur instanceof ViewGroup) {
                return (ViewGroup) cur;
            }
            if (cur == stopRoot) break;
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        return null;
    }

    private View directChildContaining(ViewGroup parent, View target) {
        View cur = target;
        while (cur != null && cur.getParent() != parent) {
            if (!(cur.getParent() instanceof View)) return null;
            cur = (View) cur.getParent();
        }
        return cur;
    }

    private int getUnTranslatedTop(View v) {
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        return Math.round(loc[1] - v.getTranslationY());
    }

    private boolean containsBottomNavTabs(View v) {
        return containsExactOrShortText(v, "首页", 4)
                && containsExactOrShortText(v, "打车", 4)
                && containsExactOrShortText(v, "我的", 4);
    }

    private View findRowContainer(View view, View stopRoot, String[] mustContain, int minMatches) {
        View cur = view;
        while (cur != null && cur != stopRoot) {
            if (cur instanceof ViewGroup) {
                int matched = 0;
                for (String k : mustContain) {
                    if (containsText(cur, k)) matched++;
                }
                if (matched >= minMatches) {
                    return cur;
                }
            }
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        return null;
    }

    private View findSafeCardAncestor(View leaf, View stopRoot, String[] keepKeys) {
        View cur = leaf;
        View safe = leaf;
        int rootH = stopRoot.getHeight();
        while (cur != null && cur != stopRoot) {
            if (!(cur.getParent() instanceof ViewGroup)) break;
            ViewGroup parent = (ViewGroup) cur.getParent();
            if (parent == stopRoot) {
                if (!containsAnyText(cur, keepKeys)) safe = cur;
                break;
            }
            // Stop climbing if parent contains any keep anchor OR is too tall (likely full scroll container)
            if (containsAnyText(parent, keepKeys)) {
                break;
            }
            if (rootH > 0 && parent.getHeight() > rootH * 0.7f && parent.getChildCount() > 2) {
                break;
            }
            cur = parent;
            safe = cur;
        }
        return containsAnyText(safe, keepKeys) ? null : safe;
    }

    private void hideView(View v) {
        if (v == null) return;
        v.setVisibility(View.GONE);
        v.setAlpha(0f);
        HIDDEN_VIEWS.put(v, Boolean.TRUE);
    }

    private static class TextHit {
        final View view;
        final String text;

        TextHit(View view, String text) {
            this.view = view;
            this.text = text;
        }
    }

    private void collectTextViews(View v, List<TextHit> out) {
        if (v == null || v.getVisibility() == View.GONE) return;
        String txt = extractText(v);
        if (txt != null && !txt.trim().isEmpty()) {
            out.add(new TextHit(v, txt));
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                collectTextViews(vg.getChildAt(i), out);
            }
        }
    }

    private String collectAllTextCompact(View v) {
        StringBuilder sb = new StringBuilder();
        appendText(v, sb);
        return stripSpaces(sb.toString());
    }

    private void appendText(View v, StringBuilder sb) {
        if (v == null || v.getVisibility() == View.GONE) return;
        String t = extractText(v);
        if (t != null && !t.isEmpty()) {
            sb.append(t).append(' ');
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                appendText(vg.getChildAt(i), sb);
            }
        }
    }

    private String extractText(View v) {
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            if (cs != null && cs.length() > 0) return cs.toString();
        }
        String cls = v.getClass().getName();
        if (cls.endsWith(".Label") || cls.endsWith(".Html")
                || cls.contains("ajx3.widget.view.Label")
                || cls.contains("ajx3.widget.view.Html")) {
            try {
                Object cs = XposedHelpers.callMethod(v, "getText");
                if (cs instanceof CharSequence && ((CharSequence) cs).length() > 0) {
                    return cs.toString();
                }
            } catch (Throwable ignored) {
            }
            try {
                Field f = XposedHelpers.findField(v.getClass(), "mText");
                Object val = f.get(v);
                if (val instanceof String && !((String) val).isEmpty()) {
                    return (String) val;
                }
            } catch (Throwable ignored) {
            }
            try {
                Field lf = XposedHelpers.findField(v.getClass(), "mLayout");
                Object layout = lf.get(v);
                if (layout instanceof android.text.Layout) {
                    CharSequence lt = ((android.text.Layout) layout).getText();
                    if (lt != null && lt.length() > 0) return lt.toString();
                }
            } catch (Throwable ignored) {
            }
        }
        CharSequence cd = v.getContentDescription();
        if (cd != null && cd.length() > 0) {
            return cd.toString();
        }
        return null;
    }

    private boolean containsText(View v, String needle) {
        if (v == null || needle == null) return false;
        String txt = extractText(v);
        if (txt != null && txt.contains(needle)) return true;
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                if (containsText(vg.getChildAt(i), needle)) return true;
            }
        }
        return false;
    }

    private boolean containsExactOrShortText(View v, String needle, int maxLen) {
        if (v == null || needle == null) return false;
        String txt = extractText(v);
        if (txt != null) {
            String compact = stripSpaces(txt);
            if (compact.equals(needle) || (compact.length() <= maxLen && compact.contains(needle))) {
                return true;
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                if (containsExactOrShortText(vg.getChildAt(i), needle, maxLen)) return true;
            }
        }
        return false;
    }

    private boolean containsAnyText(View v, String[] keys) {
        if (v == null || keys == null) return false;
        String txt = extractText(v);
        if (txt != null && (isAnyContained(txt, keys) || isAnyContained(stripSpaces(txt), keys))) {
            return true;
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                if (containsAnyText(vg.getChildAt(i), keys)) return true;
            }
        }
        return false;
    }

    private boolean isAnyContained(String text, String[] keys) {
        if (text == null) return false;
        for (String k : keys) {
            if (text.contains(k)) return true;
        }
        return false;
    }

    private String[] mergeKeys(String[] a, String[] b) {
        String[] res = new String[a.length + b.length];
        System.arraycopy(a, 0, res, 0, a.length);
        System.arraycopy(b, 0, res, a.length, b.length);
        return res;
    }

    private String normalize(String s) {
        return s == null ? "" : s.replace('\u00a0', ' ').trim();
    }

    private String stripSpaces(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isWhitespace(c) && c != '\u00a0') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private int dp(View v, float dpVal) {
        return Math.round(dpVal * v.getResources().getDisplayMetrics().density);
    }
}

package com.amap.adblock;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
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
 *  - Home (QuickService AJX3): hides weather/顺风车成为车主/扫街榜 and everything below
 *  - Mine (MineAjx3Page AJX3): keeps top icons, profile header, 足迹 card, and 订单~借钱 row;
 *    hides 水豚噜噜/语音包/车标 and everything below 订单~借钱 row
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
            "空气良"
    };

    private static final Pattern WEATHER_TEMP_PATTERN = Pattern.compile("^-?\\d{1,2}°$");

    // Mine AJX3 keep anchors (never hide any ancestor containing these)
    private static final String[] MINE_KEEP_KEYS = new String[]{
            "加入达人",
            "高德达人",
            "主页",
            "足迹",
            "公里",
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
            "3D 跑车",
            "达人任务",
            "达人权益",
            "去完成",
            "去评价",
            "导航过",
            "全景地图",
            "首发上线",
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

    private static void log(String msg) {
        XposedBridge.log(TAG + msg);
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
                        || "a".equals(name) && m.getParameterCount() == 0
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
            log("Filtered bottom tabs: " + orig.size() + " -> " + keep.size());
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
                                attachAjxWatcher(v);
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
            log("Hooked NewQuickServiceView constructors");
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
                    root.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
                        @Override
                        public void onGlobalLayout() {
                            schedulePrune(root, 180);
                        }
                    });
                    root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                        @Override
                        public void onViewAttachedToWindow(View v) {
                            schedulePrune(v, 200);
                            schedulePrune(v, 900);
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
                || (containsText(root, "足迹") && (containsText(root, "钱包卡券") || containsText(root, "加入达人") || containsText(root, "待评价")));

        if (isMine && !isHome) {
            pruneMinePage(root);
        } else if (isHome) {
            pruneHomePage(root);
        }
    }

    private void pruneHomePage(View root) {
        List<TextHit> hits = new ArrayList<>();
        collectTextViews(root, hits);
        if (hits.isEmpty()) return;

        int cutTop = Integer.MAX_VALUE;
        View cutCard = null;
        for (TextHit h : hits) {
            String txt = h.text.trim();
            if (txt.isEmpty()) continue;
            if (isAnyContained(txt, HOME_KEEP_KEYS)) continue;

            boolean matched = isAnyContained(txt, HOME_HIDE_KEYS)
                    || ("扫街榜".equals(txt))
                    || WEATHER_TEMP_PATTERN.matcher(txt).matches();
            if (!matched) continue;

            View card = findSafeCardAncestor(h.view, root, HOME_KEEP_KEYS);
            if (card != null && card.getVisibility() != View.GONE) {
                int[] loc = new int[2];
                card.getLocationOnScreen(loc);
                if (loc[1] > 0 && loc[1] < cutTop) {
                    cutTop = loc[1];
                    cutCard = card;
                }
                hideView(card);
                log("Home hide card text='" + txt + "' y=" + loc[1] + " cls=" + card.getClass().getSimpleName());
            }
        }

        // Also hide any sibling card positioned at or below cutTop inside the same parent list/container
        if (cutCard != null && cutCard.getParent() instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) cutCard.getParent();
            int tol = dp(root, 10f);
            for (int i = 0; i < parent.getChildCount(); i++) {
                View child = parent.getChildAt(i);
                if (child == null || child.getVisibility() == View.GONE) continue;
                int[] loc = new int[2];
                child.getLocationOnScreen(loc);
                if (loc[1] >= cutTop - tol && !containsAnyText(child, HOME_KEEP_KEYS)) {
                    hideView(child);
                }
            }
        }
    }

    private void pruneMinePage(View root) {
        List<TextHit> hits = new ArrayList<>();
        collectTextViews(root, hits);
        if (hits.isEmpty()) return;

        // 1. Find the bottom edge of the kept 订单/收藏/待评价/钱包卡券/借钱 row
        int shortcutBottom = -1;
        View shortcutRow = null;
        for (TextHit h : hits) {
            String txt = h.text.trim();
            if ("钱包卡券".equals(txt) || "订单".equals(txt) || "借钱".equals(txt)) {
                View row = findRowContainer(h.view, root, new String[]{"订单", "收藏", "钱包卡券"});
                if (row != null) {
                    int[] loc = new int[2];
                    row.getLocationOnScreen(loc);
                    int bottom = loc[1] + row.getHeight();
                    if (bottom > shortcutBottom) {
                        shortcutBottom = bottom;
                        shortcutRow = row;
                    }
                }
            }
        }

        // 2. Hide explicit unwanted cards (e.g. 水豚噜噜/语音包/车标, 达人任务, 去评价, 全景地图, etc.)
        for (TextHit h : hits) {
            String txt = h.text.trim();
            if (txt.isEmpty()) continue;
            if (isAnyContained(txt, MINE_KEEP_KEYS)) continue;
            if (!isAnyContained(txt, MINE_HIDE_KEYS)) continue;

            View card = findSafeCardAncestor(h.view, root, MINE_KEEP_KEYS);
            if (card != null && card.getVisibility() != View.GONE) {
                hideView(card);
                log("Mine hide card text='" + txt + "' cls=" + card.getClass().getSimpleName());
            }
        }

        // 3. Hide every sibling card strictly below the 订单~借钱 row
        if (shortcutBottom > 0 && shortcutRow != null && shortcutRow.getParent() instanceof ViewGroup) {
            int tol = dp(root, 6f);
            ViewGroup cursor = (ViewGroup) shortcutRow.getParent();
            View marker = shortcutRow;
            // Walk up at most 2 levels to catch separate sibling containers below the shortcut row
            for (int depth = 0; depth < 3 && cursor != null && cursor != root.getParent(); depth++) {
                for (int i = 0; i < cursor.getChildCount(); i++) {
                    View child = cursor.getChildAt(i);
                    if (child == null || child == marker || child.getVisibility() == View.GONE) continue;
                    int[] loc = new int[2];
                    child.getLocationOnScreen(loc);
                    if (loc[1] >= shortcutBottom - tol && !containsAnyText(child, MINE_KEEP_KEYS)) {
                        hideView(child);
                    }
                }
                if (cursor == root || !(cursor.getParent() instanceof ViewGroup)) break;
                marker = cursor;
                cursor = (ViewGroup) cursor.getParent();
            }
        }
    }

    private View findRowContainer(View view, View stopRoot, String[] mustContainAll) {
        View cur = view;
        View best = null;
        while (cur != null && cur != stopRoot) {
            if (cur instanceof ViewGroup) {
                int matched = 0;
                for (String k : mustContainAll) {
                    if (containsText(cur, k)) matched++;
                }
                if (matched >= 2) {
                    best = cur;
                    break;
                }
            }
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        return best;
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

    private String extractText(View v) {
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            return cs != null ? cs.toString() : null;
        }
        String cls = v.getClass().getName();
        if (cls.endsWith(".Label") || cls.endsWith(".Html") || cls.contains("ajx3.widget.view.Label") || cls.contains("ajx3.widget.view.Html")) {
            try {
                Object cs = XposedHelpers.callMethod(v, "getText");
                if (cs instanceof CharSequence) return cs.toString();
            } catch (Throwable ignored) {
            }
            try {
                Field f = XposedHelpers.findField(v.getClass(), "mText");
                Object val = f.get(v);
                if (val instanceof String) return (String) val;
            } catch (Throwable ignored) {
            }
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

    private boolean containsAnyText(View v, String[] keys) {
        if (v == null || keys == null) return false;
        String txt = extractText(v);
        if (txt != null && isAnyContained(txt, keys)) return true;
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

    private int dp(View v, float dpVal) {
        return Math.round(dpVal * v.getResources().getDisplayMetrics().density);
    }
}

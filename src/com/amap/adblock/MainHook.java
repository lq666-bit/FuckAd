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
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import com.fuckad.xposed.XC_MethodHook;
import com.fuckad.xposed.XC_MethodReplacement;
import com.fuckad.xposed.XposedBridge;
import com.fuckad.xposed.XposedHelpers;
import com.fuckad.xposed.callbacks.XC_LoadPackage;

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
public class MainHook {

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
    private static final Map<View, Long> LAST_WINDOW_STRIP_SCAN_AT =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, VtoHolder> ATTACHED_VTOS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, Runnable> PENDING_PRUNE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, Long> LAST_PRUNE_AT =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, Long> FIRST_ATTACH_AT =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, Boolean> DIRTY_ROOTS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, Integer> PRE_DRAW_CANCELS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, Boolean> HIDDEN_VIEWS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, Boolean> LOCKED_HIDDEN = new WeakHashMap<>();

    // Cached reflection lookups (avoid scanning methods/fields on every frame)
    private static final Object MISSING_REFLECT = new Object();
    private static final ConcurrentHashMap<Class<?>, Object> LABEL_GET_TEXT_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Object> LABEL_MTEXT_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Object> LABEL_MLAYOUT_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Object> RV_OFFSET_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Object> RV_STOP_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Object> RV_SCROLL_CACHE = new ConcurrentHashMap<>();

    private static final class VtoHolder {
        final ViewTreeObserver vto;
        final ViewTreeObserver.OnGlobalLayoutListener layoutListener;
        final ViewTreeObserver.OnScrollChangedListener scrollListener;
        final ViewTreeObserver.OnPreDrawListener preDrawListener;

        VtoHolder(ViewTreeObserver vto,
                  ViewTreeObserver.OnGlobalLayoutListener layoutListener,
                  ViewTreeObserver.OnScrollChangedListener scrollListener,
                  ViewTreeObserver.OnPreDrawListener preDrawListener) {
            this.vto = vto;
            this.layoutListener = layoutListener;
            this.scrollListener = scrollListener;
            this.preDrawListener = preDrawListener;
        }
    }
    private static final String CACHE_PREFS_NAME = "fuckad_amap_cache";
    private static final String CACHE_KEY_MINE_SHIFT_Y = "mine_shift_y";
    private static volatile boolean hasLockedHidden = false;
    private static volatile boolean mineShiftLoaded = false;
    private static volatile float cachedMineShiftY = 0f;
    private static boolean lastPruneChanged = false;
    private static final Set<String> LOGGED_EVENTS =
            Collections.synchronizedSet(new HashSet<>());
    private static final Set<String> DUMPED_PAGES =
            Collections.synchronizedSet(new HashSet<>());
    private static final int MAX_LOGGED_EVENTS = 256;
    private static final boolean ENABLE_TREE_DUMP = false;
    private static final int FLAG_HOME_KEEP = 1;
    private static final int FLAG_MINE_KEEP = 1 << 1;
    private static final int FLAG_BOTTOM_NAV = 1 << 2;
    private static final int FLAG_HOME_KEEP_DONE = 1 << 3;
    private static final int FLAG_MINE_KEEP_DONE = 1 << 4;
    private static final int FLAG_BOTTOM_NAV_DONE = 1 << 5;
    private static final Map<View, Integer> IDLE_STREAK =
            Collections.synchronizedMap(new WeakHashMap<>());
    private final IdentityHashMap<View, Integer> subtreeFlagCache = new IdentityHashMap<>();
    private final IdentityHashMap<View, String> textCache = new IdentityHashMap<>();
    private static final String NO_TEXT = "";

    private static final long[] PRUNE_WAVE_DELAYS_MS = new long[]{0L, 80L, 220L, 550L, 1200L, 2200L};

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

    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!TARGET_PKG.equals(lpparam.packageName)) {
            return;
        }
        ClassLoader cl = lpparam.classLoader;
        log("Loaded " + lpparam.packageName + " (process=" + lpparam.processName + ")");

        hookSplash(cl);
        hookBottomTabs(cl);
        hookSearchBar(cl);
        hookLabelDirtyTrigger(cl);
        hookAjxPages(cl);
    }

    /**
     * Label.setText() only calls invalidate() (NOT requestLayout()), so onGlobalLayout does NOT
     * fire when AJX3 fills text into a pre-sized Label. Uses a zero-allocation libxposed API 102
     * interceptor with fast length/keyword pre-filtering and a single WATCHED_AJX lock.
     */
    private void hookLabelDirtyTrigger(ClassLoader cl) {
        try {
            Class<?> labelCls = XposedHelpers.findClass(
                    "com.autonavi.minimap.ajx3.widget.view.Label", cl);
            Method setText = labelCls.getDeclaredMethod("setText", String.class);
            setText.setAccessible(true);
            XposedBridge.hookFast(setText, chain -> {
                Object ret = chain.proceed();
                if (WATCHED_AJX.isEmpty() || Looper.myLooper() != Looper.getMainLooper()) {
                    return ret;
                }
                Object arg0 = chain.getArg(0);
                if (!(arg0 instanceof String)) return ret;
                String s = (String) arg0;
                int len = s.length();
                if (len == 0 || len > 40) return ret;
                if (!fastIsTriggerText(s)) return ret;

                Object self = chain.getThisObject();
                if (!(self instanceof View)) return ret;
                View cur = (View) self;
                View hit = null;
                synchronized (WATCHED_AJX) {
                    for (int depth = 0; depth < 24 && cur != null; depth++) {
                        if (WATCHED_AJX.contains(cur)
                                && !cur.getClass().getName().contains("NewQuickServiceView")) {
                            hit = cur;
                            break;
                        }
                        if (!(cur.getParent() instanceof View)) break;
                        cur = (View) cur.getParent();
                    }
                }
                if (hit != null) {
                    String url = AJX_URLS.get(hit);
                    if (url == null || !isExcludedUrl(url.toLowerCase())) {
                        IDLE_STREAK.remove(hit);
                        DIRTY_ROOTS.put(hit, Boolean.TRUE);
                    }
                }
                return ret;
            });
            log("Hooked Label.setText fast dirty trigger");
        } catch (Throwable t) {
            logErr("hookLabelDirtyTrigger", t);
        }
    }

    private boolean fastIsTriggerText(String raw) {
        // Quick keyword check avoids normalize() / regex / StringBuilder on 95%+ of map/UI labels.
        if (raw.indexOf('榜') >= 0 || raw.indexOf('°') >= 0) {
            return isTriggerText(raw);
        }
        return raw.contains("足迹") || raw.contains("订单") || raw.contains("钱包卡券") || raw.contains("借钱")
                || raw.contains("问问") || raw.contains("猜你喜欢")
                || raw.contains("关注") || raw.contains("推荐") || raw.contains("附近")
                || raw.contains("成为车主") || raw.contains("顺路接送") || raw.contains("水豚噜噜")
                || raw.contains("语音包") || raw.contains("车标") || raw.contains("全景地图")
                || raw.contains("达人任务") || raw.contains("达人权益") || raw.contains("今日天气")
                || raw.contains("空气优") || raw.contains("空气良") || raw.contains("周末出游")
                || raw.contains("休闲玩乐") || raw.contains("去看看") || raw.contains("高德指南")
                || raw.contains("抢先用") || raw.contains("沉浸体验") || raw.contains("首单奖");
    }

    private boolean isTriggerText(String raw) {
        String s = normalize(raw);
        if (s.isEmpty()) return false;
        if (s.contains("足迹") || s.contains("订单") || s.contains("钱包卡券") || s.contains("借钱")
                || s.contains("扫街榜") || s.contains("问问") || s.contains("猜你喜欢")
                || s.contains("关注") || s.contains("推荐") || s.contains("附近")) {
            return true;
        }
        String compact = stripSpaces(s);
        if (isAnyContained(compact, MINE_HIDE_KEYS) || isAnyContained(compact, HOME_HIDE_KEYS)) {
            return true;
        }
        return !compact.contains("入选") && compact.length() <= 14 && RANK_CARD_PATTERN.matcher(compact).matches();
    }

    private void loadCachedMineShiftIfNeeded(View root) {
        if (mineShiftLoaded || root == null) return;
        mineShiftLoaded = true;
        try {
            android.content.SharedPreferences sp = root.getContext()
                    .getSharedPreferences(CACHE_PREFS_NAME, android.content.Context.MODE_PRIVATE);
            cachedMineShiftY = sp.getFloat(CACHE_KEY_MINE_SHIFT_Y, 0f);
            if (cachedMineShiftY < -10f) {
                logOnce("mine_shift_loaded", "Loaded persisted mine_shift_y=" + cachedMineShiftY);
            }
        } catch (Throwable ignored) {
        }
    }

    private void saveCachedMineShift(View root, float shiftY) {
        float prev = cachedMineShiftY;
        cachedMineShiftY = shiftY;
        if (root == null || Math.abs(prev - shiftY) <= 2f) return;
        try {
            root.getContext()
                    .getSharedPreferences(CACHE_PREFS_NAME, android.content.Context.MODE_PRIVATE)
                    .edit()
                    .putFloat(CACHE_KEY_MINE_SHIFT_Y, shiftY)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    private void hookVisibilityLock() {
        try {
            XposedHelpers.findAndHookMethod(View.class, "setVisibility", int.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!hasLockedHidden || Looper.myLooper() != Looper.getMainLooper()) {
                        return;
                    }
                    Object self = param.thisObject;
                    if (!(self instanceof View)) return;
                    int vis = (Integer) param.args[0];
                    if (vis == View.GONE) return;
                    boolean locked;
                    synchronized (LOCKED_HIDDEN) {
                        locked = Boolean.TRUE.equals(LOCKED_HIDDEN.get(self));
                    }
                    if (locked) {
                        param.args[0] = View.GONE;
                    }
                }
            });
            log("Hooked View.setVisibility lock");
        } catch (Throwable t) {
            logErr("hookVisibilityLock", t);
        }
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

    private boolean isExcludedUrl(String urlLower) {
        return urlLower.contains("taxi")
                || urlLower.contains("route")
                || urlLower.contains("search")
                || urlLower.contains("navi")
                || urlLower.contains("drive")
                || urlLower.contains("bus")
                || urlLower.contains("poi")
                || urlLower.contains("detail")
                || urlLower.contains("order")
                || urlLower.contains("comment")
                || urlLower.contains("pay");
    }

    private void detachVtoListeners(View root) {
        VtoHolder holder = ATTACHED_VTOS.remove(root);
        if (holder == null) return;
        try {
            ViewTreeObserver vto = holder.vto;
            if (vto != null && vto.isAlive()) {
                vto.removeOnGlobalLayoutListener(holder.layoutListener);
                vto.removeOnScrollChangedListener(holder.scrollListener);
                vto.removeOnPreDrawListener(holder.preDrawListener);
            }
        } catch (Throwable ignored) {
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
                                String urlLower = url.toLowerCase();
                                if (isExcludedUrl(urlLower)) {
                                    // Never attach listeners on excluded pages (taxi, navi, route, search, etc.)
                                    WATCHED_AJX.remove(v);
                                    DIRTY_ROOTS.remove(v);
                                    detachVtoListeners(v);
                                    return;
                                }
                                logOnce("ajx:" + url, "AJX load url=" + url);
                                attachAjxWatcher(v);
                                schedulePruneWave(v);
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
                        schedulePruneWave(v);
                    }
                }
            });
            for (Method m : qsCls.getDeclaredMethods()) {
                if ("onPanelStateChanged".equals(m.getName())) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.thisObject instanceof View) {
                                schedulePruneThrottled((View) param.thisObject, 60L);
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
        if (root == null) {
            return;
        }
        final boolean firstWatch = WATCHED_AJX.add(root);
        Runnable attach = new Runnable() {
            @Override
            public void run() {
                try {
                    attachVtoListenersIfNeeded(root);
                    if (!firstWatch) return;
                    FIRST_ATTACH_AT.put(root, android.os.SystemClock.uptimeMillis());
                    root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                        @Override
                        public void onViewAttachedToWindow(View v) {
                            FIRST_ATTACH_AT.put(v, android.os.SystemClock.uptimeMillis());
                            attachVtoListenersIfNeeded(v);
                            schedulePruneWave(v);
                        }

                        @Override
                        public void onViewDetachedFromWindow(View v) {
                            Runnable r = PENDING_PRUNE.remove(v);
                            if (r != null) MAIN.removeCallbacks(r);
                            DIRTY_ROOTS.remove(v);
                            PRE_DRAW_CANCELS.remove(v);
                            detachVtoListeners(v);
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

    private void attachVtoListenersIfNeeded(final View root) {
        try {
            ViewTreeObserver vto = root.getViewTreeObserver();
            if (vto == null || !vto.isAlive()) return;
            VtoHolder prev = ATTACHED_VTOS.get(root);
            if (prev != null && prev.vto == vto) return;
            if (prev != null) detachVtoListeners(root);

            final ViewTreeObserver.OnGlobalLayoutListener layoutListener = () -> {
                if (!root.isAttachedToWindow()) {
                    detachVtoListeners(root);
                    return;
                }
                if (!root.isShown()) return;
                Integer streak = IDLE_STREAK.get(root);
                long interval = (streak != null && streak >= 2) ? 600L : 140L;
                schedulePruneThrottled(root, interval);
            };
            // Adaptive scroll throttle: when settled (2+ idle passes), back off to 850ms
            final ViewTreeObserver.OnScrollChangedListener scrollListener = () -> {
                if (!root.isAttachedToWindow()) {
                    detachVtoListeners(root);
                    return;
                }
                if (!root.isShown()) return;
                Integer streak = IDLE_STREAK.get(root);
                long interval = (streak != null && streak >= 2) ? 850L : 200L;
                schedulePruneThrottled(root, interval);
            };
            // Run synchronously before GPU draw ONLY when Label.setText flagged a trigger word
            final ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
                if (!root.isAttachedToWindow()) {
                    detachVtoListeners(root);
                    return true;
                }
                if (!Boolean.TRUE.equals(DIRTY_ROOTS.remove(root))) {
                    PRE_DRAW_CANCELS.remove(root);
                    return true;
                }
                if (!root.isShown()) return true;
                long now = android.os.SystemClock.uptimeMillis();
                Long last = LAST_PRUNE_AT.get(root);
                if (last != null && (now - last) < 100L) {
                    schedulePruneThrottled(root, 120L);
                    return true;
                }
                runPruneSafe(root);
                if (lastPruneChanged) {
                    Integer prevCancels = PRE_DRAW_CANCELS.get(root);
                    int c = prevCancels == null ? 0 : prevCancels;
                    if (c < 1) {
                        PRE_DRAW_CANCELS.put(root, c + 1);
                        return false;
                    }
                }
                PRE_DRAW_CANCELS.remove(root);
                return true;
            };

            ATTACHED_VTOS.put(root, new VtoHolder(vto, layoutListener, scrollListener, preDrawListener));
            vto.addOnGlobalLayoutListener(layoutListener);
            vto.addOnScrollChangedListener(scrollListener);
            vto.addOnPreDrawListener(preDrawListener);
        } catch (Throwable t) {
            logErr("attachVtoListeners", t);
        }
    }

    /**
     * Fires multiple independent prune passes that do NOT cancel each other,
     * covering initial cached hydration (0ms) and delayed network re-renders.
     */
    private void schedulePruneWave(final View root) {
        if (root == null) return;
        for (long delayMs : PRUNE_WAVE_DELAYS_MS) {
            Runnable task = new Runnable() {
                @Override
                public void run() {
                    runPruneSafe(root);
                }
            };
            if (delayMs <= 0L && Looper.myLooper() == Looper.getMainLooper()) {
                runPruneSafe(root);
            } else {
                MAIN.postDelayed(task, delayMs);
            }
        }
    }

    /**
     * True throttle: guarantees prune runs within minIntervalMs even under continuous
     * layout or scroll events (prevents debounce starvation).
     */
    private void schedulePruneThrottled(final View root, long minIntervalMs) {
        if (root == null) return;
        if (PENDING_PRUNE.containsKey(root)) {
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        Long last = LAST_PRUNE_AT.get(root);
        long elapsed = last == null ? minIntervalMs : (now - last);
        long delayMs = elapsed >= minIntervalMs ? 25L : Math.max(25L, minIntervalMs - elapsed);

        Runnable task = new Runnable() {
            @Override
            public void run() {
                PENDING_PRUNE.remove(root);
                runPruneSafe(root);
            }
        };
        PENDING_PRUNE.put(root, task);
        MAIN.postDelayed(task, delayMs);
    }

    private void runPruneSafe(View root) {
        lastPruneChanged = false;
        if (root == null || !root.isAttachedToWindow() || !root.isShown()) return;
        LAST_PRUNE_AT.put(root, android.os.SystemClock.uptimeMillis());
        subtreeFlagCache.clear();
        textCache.clear();
        try {
            pruneRoot(root);
            if (lastPruneChanged) {
                IDLE_STREAK.put(root, 0);
            } else {
                Integer prev = IDLE_STREAK.get(root);
                IDLE_STREAK.put(root, prev == null ? 1 : Math.min(prev + 1, 10));
            }
        } catch (Throwable t) {
            logErr("pruneRoot", t);
        } finally {
            subtreeFlagCache.clear();
            textCache.clear();
        }
    }

    private void pruneRoot(View root) {
        // Never prune the outer NewQuickServiceView wrapper directly — wait for its child AmapAjxView!
        // Pruning the wrapper before AmapAjxView finishes loading caused findSafeCardAncestor to hide AmapAjxView itself.
        String rootCls = root.getClass().getName();
        if (rootCls.contains("NewQuickServiceView")) {
            return;
        }

        String url = AJX_URLS.get(root);
        String urlLower = url != null ? url.toLowerCase() : "";

        // Explicitly skip unrelated tabs/pages (e.g. TaxiMainHome.page.js contains "设置家"/"常去地点")
        if (isExcludedUrl(urlLower)) {
            return;
        }

        boolean hasUrl = !urlLower.isEmpty();
        boolean isHome = hasUrl
                ? urlLower.contains("quickservice")
                : containsAnyText(root, new String[]{"火车票机票", "离线地图", "更多工具", "设置家", "常去地点"});

        boolean isMine = hasUrl
                ? (urlLower.contains("mine")
                    || urlLower.contains("ucenter")
                    || urlLower.contains("personal")
                    || urlLower.contains("my_page"))
                : (containsText(root, "足迹") && (containsText(root, "钱包卡券") || containsText(root, "加入达人") || containsText(root, "编辑资料") || containsText(root, "待评价")));

        // Only allow loose-feed fallback when URL is empty or clearly a feed/home/mine sub-bundle
        boolean isLooseFeed = !isHome && !isMine && !hasUrl && (
                containsText(root, "猜你喜欢")
                        || containsText(root, "水豚噜噜全景地图")
                        || containsText(root, "小吃快餐榜")
                        || containsText(root, "电竞网咖榜")
                        || containsText(root, "足疗按摩榜")
        );

        if (isMine && !isHome) {
            pruneMinePage(root);
            maybeDumpTree("mine", root, url);
        } else if (isHome) {
            pruneHomePage(root, hasUrl);
            maybeDumpTree("home", root, url);
        } else if (isLooseFeed) {
            pruneLooseFeed(root);
            maybeDumpTree("loose", root, url);
        } else if (url != null && root.getHeight() > dp(root, 120f)) {
            logOnce("unmatched_ajx:" + url,
                    "AJX unmatched url=" + url + " size=" + root.getWidth() + "x" + root.getHeight()
                            + " sample='" + sampleVisibleText(root, 3) + "'");
        }
    }

    private void maybeDumpTree(String pageType, View root, String url) {
        if (!ENABLE_TREE_DUMP || root == null || root.getHeight() <= 0) return;
        Long attachedAt = FIRST_ATTACH_AT.get(root);
        long ageMs = attachedAt == null ? 9999L : (android.os.SystemClock.uptimeMillis() - attachedAt);
        if (ageMs < 900L) return;

        String dumpKey = pageType + ":" + (url != null ? url : root.getClass().getSimpleName());
        if (!DUMPED_PAGES.add(dumpKey)) return;

        int[] rootLoc = new int[2];
        root.getLocationOnScreen(rootLoc);
        StringBuilder sb = new StringBuilder();
        sb.append("TREE_DUMP[").append(pageType).append("] url=").append(url)
                .append(" root=").append(root.getClass().getSimpleName())
                .append(" ").append(root.getWidth()).append("x").append(root.getHeight())
                .append(" rootY=").append(rootLoc[1]);
        log(sb.toString());

        int[] count = new int[]{0};
        dumpNode(root, 0, rootLoc[1], count, 90, 9);
    }

    private void dumpNode(View v, int depth, int rootScreenY, int[] count, int maxNodes, int maxDepth) {
        if (v == null || count[0] >= maxNodes || depth > maxDepth) return;
        int vis = v.getVisibility();
        String txt = extractText(v);
        boolean isGroup = v instanceof ViewGroup;
        int childCount = isGroup ? ((ViewGroup) v).getChildCount() : 0;
        String cls = v.getClass().getSimpleName();
        boolean interesting = (txt != null && !txt.trim().isEmpty())
                || cls.contains("RecyclerView")
                || cls.contains("AjxList")
                || cls.contains("Scroller")
                || cls.contains("ScrollView")
                || cls.contains("AmapAjxView")
                || (isGroup && childCount >= 2 && depth <= 5);
        if (interesting || depth <= 2) {
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            int relY = loc[1] - rootScreenY;
            String visCh = vis == View.VISIBLE ? "V" : (vis == View.INVISIBLE ? "I" : "G");
            String cleanTxt = "";
            if (txt != null && !txt.trim().isEmpty()) {
                cleanTxt = normalize(txt).replace('\n', ' ');
                if (cleanTxt.length() > 32) cleanTxt = cleanTxt.substring(0, 32) + "...";
            }
            StringBuilder indent = new StringBuilder();
            for (int i = 0; i < depth; i++) indent.append("  ");
            log("  " + indent + cls + "[" + visCh + "] y=" + relY + " h=" + v.getHeight()
                    + (Math.abs(v.getTranslationY()) > 0.5f ? " ty=" + Math.round(v.getTranslationY()) : "")
                    + (isGroup ? " ch=" + childCount : "")
                    + (!cleanTxt.isEmpty() ? " '" + cleanTxt + "'" : ""));
            count[0]++;
        }
        if (isGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < childCount && count[0] < maxNodes; i++) {
                dumpNode(vg.getChildAt(i), depth + 1, rootScreenY, count, maxNodes, maxDepth);
            }
        }
    }

    private String sampleVisibleText(View root, int maxItems) {
        List<TextHit> hits = new ArrayList<>();
        collectTextViews(root, hits);
        StringBuilder sb = new StringBuilder();
        int n = Math.min(maxItems, hits.size());
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(" | ");
            String t = normalize(hits.get(i).text).replace('\n', ' ');
            if (t.length() > 20) t = t.substring(0, 20);
            sb.append(t);
        }
        return sb.toString();
    }

    // -------------------------------------------------------------------------
    // Home Pruning
    // -------------------------------------------------------------------------
    private void pruneHomePage(View root, boolean hasConfirmedUrl) {
        restoreRecycledKeepViews(root, HOME_KEEP_KEYS);

        List<TextHit> hits = new ArrayList<>();
        collectTextViews(root, hits);
        if (hits.size() < 2) return;

        // If URL was NOT confirmed as quickservice, require at least one keep anchor before hiding anything.
        // When URL IS confirmed as QuickServiceRedesign.page.js, still hide explicit waterfall cards even
        // if the user scrolled past the upper icon grid (where keep anchors get recycled offscreen).
        boolean hasKeepAnchor = false;
        for (TextHit h : hits) {
            String t = normalize(h.text);
            if (isAnyContained(t, HOME_KEEP_KEYS)) {
                hasKeepAnchor = true;
                break;
            }
        }
        if (!hasConfirmedUrl && !hasKeepAnchor) return;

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
                    || (!compact.contains("入选") && compact.length() <= 14 && RANK_CARD_PATTERN.matcher(compact).matches());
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
            long now = android.os.SystemClock.uptimeMillis();
            Long lastWinScan = LAST_WINDOW_STRIP_SCAN_AT.get(root);
            if (lastWinScan == null || (now - lastWinScan) >= 1500L) {
                LAST_WINDOW_STRIP_SCAN_AT.put(root, now);
                hideFeedTabStrip(windowRoot);
            }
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

        // Keep QuickService inner RecyclerView / AjxList pinned at top so user cannot scroll
        // past the kept icons + commute card into hidden waterfall / blank void.
        // (SlidableLayout dragging between map-only and icons+commute remains unaffected!)
        if (hasConfirmedUrl) {
            clampScrollToTop(root, "Home");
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
        loadCachedMineShiftIfNeeded(root);
        restoreRecycledKeepViews(root, MINE_KEEP_KEYS);

        List<TextHit> hits = new ArrayList<>();
        collectTextViews(root, hits);
        if (hits.size() < 3) return;

        // Wait until at least one core kept Mine anchor has rendered before hiding anything.
        // Prevents over-pruning during skeleton loading frames (Image 4).
        boolean hasKeepAnchor = false;
        for (TextHit h : hits) {
            String t = normalize(h.text);
            if (isAnyContained(t, MINE_KEEP_KEYS)) {
                hasKeepAnchor = true;
                break;
            }
        }
        if (!hasKeepAnchor) return;

        int rootH = root.getHeight();

        // 1. Find the 足迹 card and the 订单/收藏/待评价/钱包卡券/借钱 shortcut row
        View footprintCard = findMineFootprintCard(hits, root);
        View shortcutRow = findMineShortcutRow(hits, root);

        // If Mine got scrolled down so shortcutRow or footprintCard disappeared, snap back to top
        if (footprintCard == null || shortcutRow == null) {
            clampScrollToTop(root, "Mine");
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
                    // Reset any skeleton pre-shift previously applied directly on shortcutRow
                    if (scBlock != shortcutRow && Math.abs(shortcutRow.getTranslationY()) > 1f) {
                        shortcutRow.setTranslationY(0f);
                        lastPruneChanged = true;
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
                        saveCachedMineShift(root, shiftY);
                        if (Math.abs(scBlock.getTranslationY() - shiftY) > 1f) {
                            scBlock.setTranslationY(shiftY);
                            lastPruneChanged = true;
                            logOnce("mine_shift:" + Math.round(shiftY),
                                    "Mine shift shortcutRow translationY=" + shiftY + " (gap=" + gap + "px, fpBottom=" + fpBottom + ", scTop=" + scUnTransTop + ")");
                        }
                    } else if (gap <= desiredGap && Math.abs(scBlock.getTranslationY()) > 1f) {
                        scBlock.setTranslationY(0f);
                        saveCachedMineShift(root, 0f);
                        lastPruneChanged = true;
                    }
                }
            }
        } else if (shortcutRow != null && cachedMineShiftY < -10f) {
            // While 足迹 card is still a skeleton, pre-apply last measured shift so icons don't jump!
            if (Math.abs(shortcutRow.getTranslationY() - cachedMineShiftY) > 1f) {
                shortcutRow.setTranslationY(cachedMineShiftY);
                lastPruneChanged = true;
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
        clampScrollToTop(root, "Mine");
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

    private void clampScrollToTop(View v, String tag) {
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
                Method mOffset = getCachedMethod(RV_OFFSET_CACHE, v.getClass(), "computeVerticalScrollOffset");
                if (mOffset != null) {
                    Object offsetObj = mOffset.invoke(v);
                    if (offsetObj instanceof Integer && (Integer) offsetObj > 0) {
                        Method mStop = getCachedMethod(RV_STOP_CACHE, v.getClass(), "stopScroll");
                        if (mStop != null) mStop.invoke(v);
                        Method mScroll = getCachedMethod(RV_SCROLL_CACHE, v.getClass(), "scrollToPosition", int.class);
                        if (mScroll != null) mScroll.invoke(v, 0);
                        lastPruneChanged = true;
                        logOnce("clamp_rv:" + tag + ":" + cls, tag + " clamped RecyclerView to top (" + cls + ")");
                    }
                }
            } catch (Throwable ignored) {
            }
        } else if (isScroller) {
            try {
                if (v.getScrollY() > 0) {
                    v.scrollTo(v.getScrollX(), 0);
                    lastPruneChanged = true;
                    logOnce("clamp_sc:" + tag + ":" + cls, tag + " clamped Scroller to top (" + cls + ")");
                }
            } catch (Throwable ignored) {
            }
        }

        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                clampScrollToTop(vg.getChildAt(i), tag);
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
        List<View> toReLock = new ArrayList<>();
        synchronized (HIDDEN_VIEWS) {
            for (View v : HIDDEN_VIEWS.keySet()) {
                if (v == null || !isDescendantOf(v, root)) continue;
                if (containsAnyText(v, keepKeys)) {
                    if (v.getVisibility() == View.GONE) {
                        toRestore.add(v);
                    }
                } else if (v.getVisibility() != View.GONE) {
                    toReLock.add(v);
                }
            }
        }
        for (View v : toRestore) {
            synchronized (LOCKED_HIDDEN) {
                LOCKED_HIDDEN.remove(v);
                hasLockedHidden = !LOCKED_HIDDEN.isEmpty();
            }
            v.setVisibility(View.VISIBLE);
            v.setAlpha(1f);
            HIDDEN_VIEWS.remove(v);
            logOnce("restore:" + v.getClass().getSimpleName(),
                    "Restored recycled keep view cls=" + v.getClass().getSimpleName());
        }
        for (View v : toReLock) {
            v.setVisibility(View.GONE);
            v.setAlpha(0f);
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

    private String extractTextCached(View v) {
        if (v == null) return null;
        String cached = textCache.get(v);
        if (cached != null) {
            return cached == NO_TEXT ? null : cached;
        }
        String raw = extractText(v);
        textCache.put(v, raw == null ? NO_TEXT : raw);
        return raw;
    }

    private int getSubtreeFlag(View v, int flagBit, int doneBit, String[] keys, boolean isBottomNav) {
        if (v == null) return 0;
        Integer cached = subtreeFlagCache.get(v);
        int bits = cached == null ? 0 : cached;
        if ((bits & doneBit) != 0) {
            return bits & flagBit;
        }
        boolean hit = false;
        if (isBottomNav) {
            hit = containsExactOrShortText(v, "首页", 4)
                    && containsExactOrShortText(v, "打车", 4)
                    && containsExactOrShortText(v, "我的", 4);
        } else {
            String txt = extractTextCached(v);
            if (txt != null && (isAnyContained(txt, keys) || isAnyContained(stripSpaces(txt), keys))) {
                hit = true;
            } else if (v instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) v;
                int count = vg.getChildCount();
                for (int i = 0; i < count; i++) {
                    if (getSubtreeFlag(vg.getChildAt(i), flagBit, doneBit, keys, false) != 0) {
                        hit = true;
                        break;
                    }
                }
            }
        }
        bits |= doneBit;
        if (hit) bits |= flagBit;
        subtreeFlagCache.put(v, bits);
        return hit ? flagBit : 0;
    }

    private boolean containsBottomNavTabs(View v) {
        return getSubtreeFlag(v, FLAG_BOTTOM_NAV, FLAG_BOTTOM_NAV_DONE, null, true) != 0;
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
            // Stop climbing if parent contains any keep anchor, is a protected core container, or is too tall
            if (containsAnyText(parent, keepKeys) || isProtectedContainer(parent)) {
                break;
            }
            if (rootH > 0 && parent.getHeight() > rootH * 0.42f && parent.getChildCount() >= 2) {
                break;
            }
            cur = parent;
            safe = cur;
        }
        if (isProtectedContainer(safe) || containsAnyText(safe, keepKeys)) {
            return null;
        }
        return safe;
    }

    private boolean isProtectedContainer(View v) {
        if (v == null) return true;
        String cls = v.getClass().getName();
        return cls.contains("AmapAjxView")
                || cls.contains("NewQuickServiceView")
                || cls.contains("QSScrollContainer")
                || cls.contains("RecyclerView")
                || cls.contains("AjxList")
                || cls.contains("SpringScrollView");
    }

    private void hideView(View v) {
        if (v == null || isProtectedContainer(v)) return;
        if (v.getVisibility() != View.GONE) {
            lastPruneChanged = true;
        }
        synchronized (LOCKED_HIDDEN) {
            LOCKED_HIDDEN.put(v, Boolean.TRUE);
            hasLockedHidden = true;
        }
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

    private static Method getCachedMethod(ConcurrentHashMap<Class<?>, Object> cache,
                                          Class<?> cls, String name, Class<?>... params) {
        Object cached = cache.get(cls);
        if (cached == MISSING_REFLECT) return null;
        if (cached instanceof Method) return (Method) cached;
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(name, params);
                m.setAccessible(true);
                cache.put(cls, m);
                return m;
            } catch (NoSuchMethodException ignored) {
            }
        }
        cache.put(cls, MISSING_REFLECT);
        return null;
    }

    private static Field getCachedField(ConcurrentHashMap<Class<?>, Object> cache,
                                        Class<?> cls, String name) {
        Object cached = cache.get(cls);
        if (cached == MISSING_REFLECT) return null;
        if (cached instanceof Field) return (Field) cached;
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                cache.put(cls, f);
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        cache.put(cls, MISSING_REFLECT);
        return null;
    }

    private String extractText(View v) {
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            if (cs != null && cs.length() > 0) return cs.toString();
        }
        Class<?> clsObj = v.getClass();
        String cls = clsObj.getName();
        if (cls.endsWith(".Label") || cls.endsWith(".Html")
                || cls.contains("ajx3.widget.view.Label")
                || cls.contains("ajx3.widget.view.Html")) {
            try {
                Method mGetText = getCachedMethod(LABEL_GET_TEXT_CACHE, clsObj, "getText");
                if (mGetText != null) {
                    Object cs = mGetText.invoke(v);
                    if (cs instanceof CharSequence && ((CharSequence) cs).length() > 0) {
                        return cs.toString();
                    }
                }
            } catch (Throwable ignored) {
            }
            try {
                Field f = getCachedField(LABEL_MTEXT_CACHE, clsObj, "mText");
                if (f != null) {
                    Object val = f.get(v);
                    if (val instanceof String && !((String) val).isEmpty()) {
                        return (String) val;
                    }
                }
            } catch (Throwable ignored) {
            }
            try {
                Field lf = getCachedField(LABEL_MLAYOUT_CACHE, clsObj, "mLayout");
                if (lf != null) {
                    Object layout = lf.get(v);
                    if (layout instanceof android.text.Layout) {
                        CharSequence lt = ((android.text.Layout) layout).getText();
                        if (lt != null && lt.length() > 0) return lt.toString();
                    }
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
        String txt = extractTextCached(v);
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
        String txt = extractTextCached(v);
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
        if (keys == HOME_KEEP_KEYS) {
            return getSubtreeFlag(v, FLAG_HOME_KEEP, FLAG_HOME_KEEP_DONE, keys, false) != 0;
        }
        if (keys == MINE_KEEP_KEYS) {
            return getSubtreeFlag(v, FLAG_MINE_KEEP, FLAG_MINE_KEEP_DONE, keys, false) != 0;
        }
        String txt = extractTextCached(v);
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

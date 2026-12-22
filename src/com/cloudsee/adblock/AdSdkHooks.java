package com.cloudsee.adblock;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import com.fuckad.xposed.XC_MethodHook;
import com.fuckad.xposed.XposedBridge;
import com.fuckad.xposed.XposedHelpers;

/**
 * Intercepts ad loading and display across the mediation and ad SDKs bundled in CloudSee.
 * Caches constructor-passed listeners and unwraps WeakReferences so SplashActivity receives
 * failure/dismiss callbacks immediately without waiting for splash fetch timeouts.
 */
final class AdSdkHooks {

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Set<Class<?>> HOOKED_IMPL_CLASSES =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static final Map<Object, Object> CONSTRUCTOR_LISTENERS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final String[] LOAD_FAIL_METHODS = {
            "onNoAdError",
            "onNoAD",
            "onSplashLoadFail",
            "onSplashAdLoadFail",
            "onSplashAdLoadError",
            "onSplashRenderFail",
            "onInterstitialAdLoadFail",
            "onRewardedVideoAdFailed",
            "onNativeAdLoadFail",
            "onBannerFailed",
            "onAdFailed",
            "onAdLoadFailed",
            "onError",
            "onFail",
            "onFailed"
    };

    private static final String[] SHOW_CLOSE_METHODS = {
            "onAdDismiss",
            "onAdDismissed",
            "onSplashAdDismissed",
            "onSplashAdClosed",
            "onAdClosed",
            "onAdClose",
            "onInterstitialAdClose",
            "onRewardedVideoAdClosed",
            "onADDismissed",
            "onAdComplete"
    };

    private static final HookSpec[] SDK_HOOKS = {
            // TopOn / AnyThink
            new HookSpec("com.anythink.splashad.api.ATSplashAd",
                    new String[]{"loadAd"}, new String[]{"show", "showAd"}, false),
            new HookSpec("com.anythink.interstitial.api.ATInterstitial",
                    new String[]{"load"}, new String[]{"show"}, false),
            new HookSpec("com.anythink.rewardvideo.api.ATRewardVideoAd",
                    new String[]{"load"}, new String[]{"show"}, false),
            new HookSpec("com.anythink.nativead.api.ATNative",
                    new String[]{"makeAdRequest"}, null, false),
            new HookSpec("com.anythink.banner.api.ATBannerView",
                    new String[]{"loadAd"}, null, true),

            // GroMore / Pangle MSDK
            new HookSpec("com.bytedance.msdk.api.v2.ad.splash.GMSplashAd",
                    new String[]{"loadAd"}, new String[]{"showAd"}, false),
            new HookSpec("com.bytedance.msdk.api.v2.ad.interstitialFull.GMInterstitialFullAd",
                    new String[]{"loadAd"}, new String[]{"showAd"}, false),
            new HookSpec("com.bytedance.msdk.api.v2.ad.interstitial.GMInterstitialAd",
                    new String[]{"loadAd"}, new String[]{"showAd"}, false),
            new HookSpec("com.bytedance.msdk.api.v2.ad.reward.GMRewardAd",
                    new String[]{"loadAd"}, new String[]{"showRewardAd"}, false),
            new HookSpec("com.bytedance.msdk.api.v2.ad.banner.GMBannerAd",
                    new String[]{"loadAd"}, null, false),
            new HookSpec("com.bytedance.msdk.api.v2.ad.nativeAd.GMUnifiedNativeAd",
                    new String[]{"loadAd"}, null, false),

            // Tencent GDT
            new HookSpec("com.qq.e.ads.splash.SplashAD",
                    new String[]{"fetchAdOnly", "fetchAndShowIn", "fetchFullScreenAdOnly", "fetchFullScreenAndShowIn"},
                    new String[]{"showAd", "showFullScreenAd"}, false),
            new HookSpec("com.qq.e.ads.interstitial2.UnifiedInterstitialAD",
                    new String[]{"loadAD", "loadFullScreenAD"}, new String[]{"show", "showFullScreenAD"}, false),
            new HookSpec("com.qq.e.ads.rewardvideo.RewardVideoAD",
                    new String[]{"loadAD"}, new String[]{"showAD"}, false),
            new HookSpec("com.qq.e.ads.banner2.UnifiedBannerView",
                    new String[]{"loadAD"}, null, true),
            new HookSpec("com.qq.e.ads.nativ.NativeExpressAD",
                    new String[]{"loadAD"}, null, false),
            new HookSpec("com.qq.e.ads.nativ.NativeUnifiedAD",
                    new String[]{"loadData"}, null, false),

            // Baidu MobAds
            new HookSpec("com.baidu.mobads.sdk.api.SplashAd",
                    new String[]{"load", "loadAndShow", "fetchAd"}, new String[]{"show"}, false),
            new HookSpec("com.baidu.mobads.sdk.api.ExpressInterstitialAd",
                    new String[]{"load"}, new String[]{"show"}, false),
            new HookSpec("com.baidu.mobads.sdk.api.RewardVideoAd",
                    new String[]{"load"}, new String[]{"show"}, false),
            new HookSpec("com.baidu.mobads.sdk.api.AdView",
                    null, null, true),
            new HookSpec("com.baidu.mobads.sdk.api.BaiduNativeManager",
                    new String[]{"loadFeedAd", "loadExpressAd", "loadPortraitVideoAd"}, null, false),

            // ToBid / Windmill / Sigmob
            new HookSpec("com.windmill.sdk.splash.WMSplashAd",
                    new String[]{"loadAd", "loadAdOnly", "loadAndShow"}, new String[]{"showAd"}, false),
            new HookSpec("com.windmill.sdk.interstitial.WMInterstitialAd",
                    new String[]{"loadAd"}, new String[]{"showAd"}, false),
            new HookSpec("com.windmill.sdk.reward.WMRewardAd",
                    new String[]{"loadAd"}, new String[]{"showAd"}, false),
            new HookSpec("com.windmill.sdk.banner.WMBannerView",
                    new String[]{"loadAd"}, null, true),
            new HookSpec("com.windmill.sdk.nativeAd.WMNativeAd",
                    new String[]{"loadAd"}, null, false),
            new HookSpec("com.sigmob.windad.Splash.WindSplashAD",
                    new String[]{"loadAndShow", "loadAd"}, new String[]{"showAd"}, false),
            new HookSpec("com.sigmob.windad.interstitial.WindInterstitialAd",
                    new String[]{"loadAd"}, new String[]{"show"}, false),

            // BeiZi
            new HookSpec("com.beizi.fusion.SplashAd",
                    new String[]{"loadAd"}, new String[]{"showAd"}, false),
            new HookSpec("com.beizi.fusion.InterstitialAd",
                    new String[]{"loadAd"}, new String[]{"showAd"}, false),
            new HookSpec("com.beizi.fusion.BannerAd",
                    new String[]{"loadAd"}, null, false),
            new HookSpec("com.beizi.fusion.NativeAd",
                    new String[]{"loadAd"}, null, false),
            new HookSpec("com.beizi.ad.SplashAd",
                    new String[]{"loadAd"}, null, false),

            // AdGain / AdProf / Alliance (YTSDK) / MeiShu / PTG / Octopus / UBiX / ZongLiang / FL / YD / WangMai / Huawei / UMeng
            new HookSpec("com.adgain.sdk.api.SplashAd",
                    new String[]{"loadAd", "load"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.adgain.sdk.api.InterstitialAd",
                    new String[]{"loadAd", "load"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.adprof.sdk.api.SplashAd",
                    new String[]{"loadAd", "load", "loadOnly", "loadAndShow"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.adprof.sdk.api.AdprofSplashAd",
                    new String[]{"loadAd", "load", "loadOnly", "loadAndShow"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.adprof.sdk.api.AFSplashAd",
                    new String[]{"loadAd", "load", "loadOnly", "loadAndShow"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.adprof.sdk.api.InterstitialAd",
                    new String[]{"loadAd", "load"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.adprof.sdk.api.AdprofInterstitialAd",
                    new String[]{"loadAd", "load"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.adprof.sdk.api.BannerAd",
                    new String[]{"loadAd", "load"}, null, false),
            new HookSpec("com.adprof.sdk.api.NativeAd",
                    new String[]{"loadAd", "load"}, null, false),
            new HookSpec("com.alliance.ssp.ad.api.splash.NMSplashAd",
                    new String[]{"loadAd", "load"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.yd.saas.base.interfaces.AdSpread",
                    new String[]{"loadAd", "load", "show"}, new String[]{"show", "showAd"}, false),
            new HookSpec("com.yd.saas.base.interfaces.AdInterstitial",
                    new String[]{"loadAd", "load"}, new String[]{"show", "showAd"}, false),
            new HookSpec("com.yd.saas.base.interfaces.AdBanner",
                    new String[]{"loadAd", "load"}, null, false),
            new HookSpec("com.yd.saas.zj.adx.open.ZjSplashAd",
                    new String[]{"loadAd", "load"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.yd.saas.hm.sdk.AdbidSplashAd",
                    new String[]{"loadAd", "load"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.yd.saas.rs.ad.splash.VlionSplashAd",
                    new String[]{"loadAd", "load"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.yd.saas.s2s.sdk.ad.splash.S2SSplashAd",
                    new String[]{"loadAd", "load"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.fl.saas.adx.base.ad.FLSpreadAd",
                    new String[]{"loadAd", "load"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.wangmai.ad.dex.allmodules.api.splash.WMSplashAd",
                    new String[]{"loadAd", "load"}, new String[]{"showAd", "show"}, false),
            new HookSpec("com.meishu.sdk.core.ad.splash.SplashAdLoader",
                    new String[]{"loadAd"}, new String[]{"showAd"}, false),
            new HookSpec("com.ptg.ptgapi.ad.splash.PtgSplashAd",
                    new String[]{"loadAd"}, new String[]{"showAd"}, false),
            new HookSpec("com.octopus.ad.SplashAd",
                    new String[]{"loadAd"}, new String[]{"show"}, false),
            new HookSpec("com.ubix.ssp.open.comm.UBiXSplashAd",
                    new String[]{"loadAd"}, new String[]{"showAd"}, false),
            new HookSpec("com.zongliang.sdk.core.ad.SplashAd",
                    new String[]{"loadAd"}, new String[]{"showAd"}, false),
            new HookSpec("com.huawei.hms.ads.splash.SplashView",
                    new String[]{"load"}, null, true),
            new HookSpec("com.umeng.union.UMUnionSdk",
                    new String[]{"loadSplashAd", "loadInterstitialAd", "loadFeedAd"}, null, false)
    };

    private AdSdkHooks() {
    }

    static int install(ClassLoader cl) {
        int matched = 0;
        for (HookSpec spec : SDK_HOOKS) {
            if (applySpec(cl, spec)) {
                matched++;
            }
        }
        hookDynamicFactories(cl);
        hookAdBidRiskChecker(cl);
        return matched;
    }

    private static void hookAdBidRiskChecker(ClassLoader cl) {
        Class<?> riskChecker = XposedHelpers.findClassIfExists(
                "com.adbid.adx.core.risk.RiskChecker", cl);
        if (riskChecker == null) {
            return;
        }
        for (Method m : riskChecker.getDeclaredMethods()) {
            Class<?> rt = m.getReturnType();
            if (rt == boolean.class) {
                try {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            param.setResult(false);
                        }
                    });
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static boolean applySpec(ClassLoader cl, HookSpec spec) {
        Class<?> clazz = XposedHelpers.findClassIfExists(spec.className, cl);
        if (clazz == null) {
            return false;
        }
        hookConcreteClass(clazz, spec.loadMethods, spec.showMethods, spec.collapseView);
        return true;
    }

    private static void hookDynamicFactories(ClassLoader cl) {
        // Pangle TTAdSdk.getAdManager() -> createAdNative(...)
        Class<?> ttAdSdk = XposedHelpers.findClassIfExists("com.bytedance.sdk.openadsdk.TTAdSdk", cl);
        if (ttAdSdk != null) {
            try {
                XposedBridge.hookAllMethods(ttAdSdk, "getAdManager", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Object mgr = param.getResult();
                        if (mgr != null && HOOKED_IMPL_CLASSES.add(mgr.getClass())) {
                            XposedBridge.log(MainHook.TAG + "Hooked TTAdManager: " + mgr.getClass().getName());
                            XposedBridge.hookAllMethods(mgr.getClass(), "createAdNative",
                                    new XC_MethodHook() {
                                        @Override
                                        protected void afterHookedMethod(MethodHookParam p) {
                                            Object adNative = p.getResult();
                                            if (adNative != null) {
                                                hookConcreteClass(adNative.getClass(),
                                                        new String[]{
                                                                "loadSplashAd",
                                                                "loadBannerExpressAd",
                                                                "loadNativeExpressAd",
                                                                "loadFeedAd",
                                                                "loadStream",
                                                                "loadFullScreenVideoAd",
                                                                "loadRewardVideoAd",
                                                                "loadInteractionExpressAd",
                                                                "loadDrawFeedAd"
                                                        },
                                                        null, false);
                                            }
                                        }
                                    });
                        }
                    }
                });
            } catch (Throwable ignored) {
            }
        }

        // Kuaishou KsAdSDK.getLoadManager()
        Class<?> ksSdk = XposedHelpers.findClassIfExists("com.kwad.sdk.api.KsAdSDK", cl);
        if (ksSdk != null) {
            try {
                XposedBridge.hookAllMethods(ksSdk, "getLoadManager", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Object loadMgr = param.getResult();
                        if (loadMgr != null) {
                            hookConcreteClass(loadMgr.getClass(),
                                    new String[]{
                                            "loadSplashScreenAd",
                                            "loadInterstitialAd",
                                            "loadFeedAd",
                                            "loadConfigFeedAd",
                                            "loadFullScreenVideoAd",
                                            "loadRewardVideoAd",
                                            "loadDrawAd"
                                    },
                                    null, false);
                        }
                    }
                });
            } catch (Throwable ignored) {
            }
        }
    }

    private static void hookConcreteClass(
            Class<?> clazz, String[] loadMethods, String[] showMethods, boolean collapseView) {
        if (clazz == null || !HOOKED_IMPL_CLASSES.add(clazz)) {
            return;
        }
        XposedBridge.log(MainHook.TAG + "Hooked SDK class: " + clazz.getName());

        try {
            XposedBridge.hookAllConstructors(clazz, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject == null) {
                        return;
                    }
                    if (collapseView && param.thisObject instanceof View) {
                        ActivityViewHooks.collapseView((View) param.thisObject, null);
                    }
                    cacheListenerFromArgs(param.thisObject, param.args);
                }
            });
        } catch (Throwable ignored) {
        }

        hookReadyFalse(clazz, "isAdReady");
        hookReadyFalse(clazz, "isReady");

        if (loadMethods != null) {
            for (String m : loadMethods) {
                hookBlockAndCallback(clazz, m, false);
            }
        }
        if (showMethods != null) {
            for (String m : showMethods) {
                hookBlockAndCallback(clazz, m, true);
            }
        }
    }

    private static void hookReadyFalse(Class<?> clazz, String methodName) {
        try {
            XposedBridge.hookAllMethods(clazz, methodName, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(false);
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static void cacheListenerFromArgs(Object target, Object[] args) {
        if (args == null) {
            return;
        }
        for (Object rawArg : args) {
            Object arg = unwrapWeak(rawArg);
            if (isListenerCandidate(arg) && hasAnyCallbackMethod(arg)) {
                CONSTRUCTOR_LISTENERS.put(target, arg);
                return;
            }
        }
    }

    private static void hookBlockAndCallback(Class<?> clazz, String methodName, boolean isShow) {
        try {
            XposedBridge.hookAllMethods(clazz, methodName, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    XposedBridge.log(MainHook.TAG + "Blocked " + clazz.getSimpleName() + "." + methodName);
                    if (param.thisObject instanceof View) {
                        ActivityViewHooks.collapseView((View) param.thisObject, null);
                    }
                    boolean fired = dispatchListenerCallback(param.thisObject, param.args, isShow);
                    XposedBridge.log(MainHook.TAG + "  -> listener callback fired=" + fired);
                    param.setResult(null);
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static boolean dispatchListenerCallback(Object target, Object[] args, boolean isShow) {
        String[] candidateMethods = isShow ? SHOW_CLOSE_METHODS : LOAD_FAIL_METHODS;

        // 1. Direct arguments
        if (args != null) {
            for (Object rawArg : args) {
                Object arg = unwrapWeak(rawArg);
                if (isListenerCandidate(arg) && invokeFirstMatchingCallback(arg, candidateMethods)) {
                    return true;
                }
            }
        }

        // 2. Listener captured at constructor time
        if (target != null) {
            Object ctorListener = CONSTRUCTOR_LISTENERS.get(target);
            if (ctorListener != null && invokeFirstMatchingCallback(ctorListener, candidateMethods)) {
                return true;
            }
        }

        // 3. Fallback: inspect all fields (including WeakReference & obfuscated field names)
        if (target != null) {
            for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    try {
                        f.setAccessible(true);
                        Object val = unwrapWeak(f.get(target));
                        if (isListenerCandidate(val) && hasAnyCallbackMethod(val)
                                && invokeFirstMatchingCallback(val, candidateMethods)) {
                            return true;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return false;
    }

    private static Object unwrapWeak(Object obj) {
        if (obj instanceof WeakReference) {
            return ((WeakReference<?>) obj).get();
        }
        return obj;
    }

    private static boolean isListenerCandidate(Object obj) {
        return obj != null
                && !(obj instanceof Context)
                && !(obj instanceof View)
                && !(obj instanceof String)
                && !(obj instanceof Number)
                && !(obj instanceof Boolean)
                && !(obj instanceof Class<?>);
    }

    private static boolean hasAnyCallbackMethod(Object obj) {
        for (Method m : obj.getClass().getMethods()) {
            String name = m.getName();
            for (String candidate : LOAD_FAIL_METHODS) {
                if (candidate.equals(name)) {
                    return true;
                }
            }
            for (String candidate : SHOW_CLOSE_METHODS) {
                if (candidate.equals(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean invokeFirstMatchingCallback(Object listener, String[] methodNames) {
        Method[] methods = listener.getClass().getMethods();
        for (String targetName : methodNames) {
            for (Method m : methods) {
                if (!m.getName().equals(targetName)) {
                    continue;
                }
                Runnable call = () -> {
                    try {
                        m.setAccessible(true);
                        Class<?>[] paramTypes = m.getParameterTypes();
                        Object[] callArgs = new Object[paramTypes.length];
                        for (int i = 0; i < paramTypes.length; i++) {
                            callArgs[i] = defaultArgValue(paramTypes[i]);
                        }
                        m.invoke(listener, callArgs);
                    } catch (Throwable t) {
                        XposedBridge.log(MainHook.TAG + "Callback invoke failed (" + targetName + "): " + t);
                    }
                };
                MAIN_HANDLER.post(call);
                return true;
            }
        }
        return false;
    }

    private static Object defaultArgValue(Class<?> type) {
        if (type == int.class || type == Integer.class) return -1;
        if (type == long.class || type == Long.class) return -1L;
        if (type == boolean.class || type == Boolean.class) return false;
        if (type == float.class || type == Float.class) return 0f;
        if (type == double.class || type == Double.class) return 0d;
        if (type == String.class) return "blocked";
        if (!type.isInterface()) {
            try {
                Constructor<?>[] ctors = type.getDeclaredConstructors();
                Arrays.sort(ctors, Comparator.comparingInt(Constructor::getParameterCount));
                for (Constructor<?> ctor : ctors) {
                    ctor.setAccessible(true);
                    Class<?>[] pts = ctor.getParameterTypes();
                    if (pts.length <= 6) {
                        Object[] args = new Object[pts.length];
                        for (int i = 0; i < pts.length; i++) {
                            args[i] = pts[i] == type ? null : defaultArgValue(pts[i]);
                        }
                        return ctor.newInstance(args);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static final class HookSpec {
        final String className;
        final String[] loadMethods;
        final String[] showMethods;
        final boolean collapseView;

        HookSpec(String className, String[] loadMethods, String[] showMethods, boolean collapseView) {
            this.className = className;
            this.loadMethods = loadMethods;
            this.showMethods = showMethods;
            this.collapseView = collapseView;
        }
    }
}

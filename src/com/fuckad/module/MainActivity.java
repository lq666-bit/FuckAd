package com.fuckad.module;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

public class MainActivity extends Activity {

    private static class TargetApp {
        final String displayName;
        final String packageName;
        final String prefKey;
        final String description;
        final String fallbackLetter;
        final int fallbackColor;

        TargetApp(String displayName, String packageName, String prefKey,
                  String description, String fallbackLetter, int fallbackColor) {
            this.displayName = displayName;
            this.packageName = packageName;
            this.prefKey = prefKey;
            this.description = description;
            this.fallbackLetter = fallbackLetter;
            this.fallbackColor = fallbackColor;
        }
    }

    private static final TargetApp[] TARGETS = new TargetApp[]{
            new TargetApp(
                    "携程旅行",
                    Prefs.PKG_CTRIP,
                    Prefs.KEY_CTRIP,
                    "开屏 / 弹窗 / 横幅 · 精简首页、行程与我的（移除社区）",
                    "携",
                    0xFF2563EB
            ),
            new TargetApp(
                    "小米应用商店",
                    Prefs.PKG_MARKET,
                    Prefs.KEY_MARKET,
                    "开屏 / 弹窗 · 精简首页、我的、搜索页与下载队列",
                    "商",
                    0xFFEA580C
            ),
            new TargetApp(
                    "云视通",
                    Prefs.PKG_CLOUDSEE,
                    Prefs.KEY_CLOUDSEE,
                    "开屏 / 热启动 / 横幅 / 插屏与信息流 · 极简设备首页",
                    "云",
                    0xFF0891B2
            ),
            new TargetApp(
                    "高德地图",
                    Prefs.PKG_AMAP,
                    Prefs.KEY_AMAP,
                    "仅去除开屏广告",
                    "高",
                    0xFF0284C7
            ),
            new TargetApp(
                    "中国电信",
                    Prefs.PKG_TELECOM,
                    Prefs.KEY_TELECOM,
                    "去除开屏广告与首页弹窗广告",
                    "电",
                    0xFF1D4ED8
            )
    };

    private boolean isDark;
    private int bgColor;
    private int cardColor;
    private int cardBorderColor;
    private int textPrimary;
    private int textSecondary;
    private int textMuted;
    private int accentGreen = 0xFF10B981;
    private int accentGreenBg;
    private int accentAmber = 0xFFF59E0B;
    private int accentAmberBg;
    private int badgeBg;
    private int switchOffTrack;

    private SharedPreferences prefs;
    private boolean moduleActive;
    private String frameworkInfo = "";
    private boolean isRefreshingUi;

    private TextView statusDotView;
    private TextView statusTextView;
    private TextView countBadgeView;
    private LinearLayout statusCardView;
    private final List<TextView> itemStatusViews = new ArrayList<>();
    private final List<Switch> itemSwitches = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        initColors();
        configureSystemBars();
        buildUi();
        bindXposedService();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshState();
    }

    private void initColors() {
        int nightMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        isDark = nightMode == Configuration.UI_MODE_NIGHT_YES;
        if (isDark) {
            bgColor = 0xFF0E1116;
            cardColor = 0xFF171B22;
            cardBorderColor = 0xFF262C36;
            textPrimary = 0xFFF3F4F6;
            textSecondary = 0xFFA1A7B3;
            textMuted = 0xFF6B7280;
            accentGreenBg = 0xFF0E2920;
            accentAmberBg = 0xFF2C220E;
            badgeBg = 0xFF222833;
            switchOffTrack = 0xFF333B48;
        } else {
            bgColor = 0xFFF4F6F9;
            cardColor = 0xFFFFFFFF;
            cardBorderColor = 0xFFE6EAF0;
            textPrimary = 0xFF111827;
            textSecondary = 0xFF4B5563;
            textMuted = 0xFF9CA3AF;
            accentGreenBg = 0xFFE6F7F1;
            accentAmberBg = 0xFFFEF5E4;
            badgeBg = 0xFFEEF2F6;
            switchOffTrack = 0xFFD1D5DB;
        }
    }

    private void configureSystemBars() {
        Window window = getWindow();
        if (window != null) {
            window.setStatusBarColor(bgColor);
            window.setNavigationBarColor(bgColor);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                View decor = window.getDecorView();
                int flags = decor.getSystemUiVisibility();
                if (!isDark) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    }
                } else {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    }
                }
                decor.setSystemUiVisibility(flags);
            }
        }
    }

    private void bindXposedService() {
        try {
            XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
                @Override
                public void onServiceBind(final XposedService service) {
                    runOnUiThread(() -> {
                        try {
                            SharedPreferences remote = service.getRemotePreferences(Prefs.PREFS_NAME);
                            moduleActive = true;
                            frameworkInfo = service.getFrameworkName() + " " + service.getFrameworkVersion()
                                    + " · API " + service.getApiVersion();
                            prefs = remote;
                            if (prefs.getAll().isEmpty()) {
                                SharedPreferences.Editor ed = prefs.edit();
                                for (TargetApp app : TARGETS) {
                                    ed.putBoolean(app.prefKey, true);
                                }
                                ed.commit();
                            }
                        } catch (Throwable t) {
                            moduleActive = false;
                        }
                        refreshUiOnly();
                    });
                }

                @Override
                public void onServiceDied(XposedService service) {
                    runOnUiThread(() -> {
                        moduleActive = false;
                        prefs = Prefs.getFallbackPrefs(MainActivity.this);
                        refreshUiOnly();
                    });
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private void loadPrefs() {
        if (prefs == null) {
            prefs = Prefs.getFallbackPrefs(this);
        }
    }

    private void buildUi() {
        loadPrefs();

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bgColor);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), getStatusBarHeight() + dp(20), dp(20), dp(32));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Header
        root.addView(buildHeader());

        // Activation status card
        statusCardView = buildStatusCard();
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(20);
        root.addView(statusCardView, statusLp);

        // Section label
        TextView section = new TextView(this);
        section.setText("目标应用 · 打开开关即实施去广告");
        section.setTextSize(13f);
        section.setTextColor(textSecondary);
        section.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams secLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        secLp.topMargin = dp(24);
        secLp.bottomMargin = dp(10);
        secLp.leftMargin = dp(4);
        root.addView(section, secLp);

        // Target app cards
        itemStatusViews.clear();
        itemSwitches.clear();
        for (int i = 0; i < TARGETS.length; i++) {
            View card = buildTargetCard(TARGETS[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = dp(12);
            root.addView(card, lp);
        }

        // Footer hint card
        root.addView(buildFooterHint(), makeTopMarginLp(24));

        setContentView(scroll);
        updateStatusUi();
    }

    private View buildHeader() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable clipBg = new GradientDrawable();
        clipBg.setCornerRadius(dp(14));
        logo.setBackground(clipBg);
        logo.setClipToOutline(true);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(56), dp(56));
        row.addView(logo, logoLp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.leftMargin = dp(14);
        row.addView(texts, textLp);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        texts.addView(titleRow);

        TextView title = new TextView(this);
        title.setText("FuckAd");
        title.setTextSize(24f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(textPrimary);
        titleRow.addView(title);

        TextView ver = new TextView(this);
        ver.setText("v" + getSelfVersionName());
        ver.setTextSize(11f);
        ver.setTextColor(textSecondary);
        ver.setPadding(dp(8), dp(2), dp(8), dp(2));
        ver.setBackground(roundedRect(badgeBg, 8, 0, 0));
        LinearLayout.LayoutParams verLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        verLp.leftMargin = dp(8);
        titleRow.addView(ver, verLp);

        TextView sub = new TextView(this);
        sub.setText("统一去广告与界面精简模块");
        sub.setTextSize(13f);
        sub.setTextColor(textSecondary);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(2);
        texts.addView(sub, subLp);

        return row;
    }

    private LinearLayout buildStatusCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(13), dp(14), dp(13));

        statusDotView = new TextView(this);
        statusDotView.setText("●");
        statusDotView.setTextSize(12f);
        card.addView(statusDotView);

        statusTextView = new TextView(this);
        statusTextView.setTextSize(13f);
        statusTextView.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        stLp.leftMargin = dp(8);
        stLp.rightMargin = dp(8);
        card.addView(statusTextView, stLp);

        countBadgeView = new TextView(this);
        countBadgeView.setTextSize(11.5f);
        countBadgeView.setTypeface(Typeface.DEFAULT_BOLD);
        countBadgeView.setPadding(dp(10), dp(4), dp(10), dp(4));
        card.addView(countBadgeView);

        return card;
    }

    private View buildTargetCard(final TargetApp app) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(16), dp(14), dp(16));

        GradientDrawable bg = roundedRect(cardColor, 18, 1, cardBorderColor);
        int rippleColor = isDark ? 0x22FFFFFF : 0x14000000;
        card.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), bg, roundedRect(0xFFFFFFFF, 18, 0, 0)));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> openAppDetails(app.packageName));

        // App icon (real or fallback monogram)
        View iconView = buildAppIcon(app);
        card.addView(iconView, new LinearLayout.LayoutParams(dp(48), dp(48)));

        // Text column
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        infoLp.leftMargin = dp(14);
        infoLp.rightMargin = dp(10);
        card.addView(info, infoLp);

        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        info.addView(nameRow);

        TextView nameTv = new TextView(this);
        nameTv.setText(getInstalledAppLabel(app));
        nameTv.setTextSize(16f);
        nameTv.setTypeface(Typeface.DEFAULT_BOLD);
        nameTv.setTextColor(textPrimary);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        nameRow.addView(nameTv);

        String verStr = getInstalledVersion(app.packageName);
        TextView verBadge = new TextView(this);
        verBadge.setText(verStr != null ? "v" + verStr : "未安装");
        verBadge.setTextSize(10.5f);
        verBadge.setTextColor(verStr != null ? textSecondary : accentAmber);
        verBadge.setPadding(dp(6), dp(2), dp(6), dp(2));
        verBadge.setBackground(roundedRect(verStr != null ? badgeBg : accentAmberBg, 6, 0, 0));
        LinearLayout.LayoutParams vbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vbLp.leftMargin = dp(7);
        nameRow.addView(verBadge, vbLp);

        TextView descTv = new TextView(this);
        descTv.setText(app.description);
        descTv.setTextSize(12f);
        descTv.setTextColor(textSecondary);
        descTv.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = dp(4);
        info.addView(descTv, descLp);

        final TextView stateTv = new TextView(this);
        stateTv.setTextSize(11.5f);
        stateTv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams stateLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stateLp.topMargin = dp(6);
        info.addView(stateTv, stateLp);
        itemStatusViews.add(stateTv);

        // Toggle switch
        boolean enabled = prefs.getBoolean(app.prefKey, true);
        Switch sw = createStyledSwitch(enabled);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isRefreshingUi) return;
            SharedPreferences.Editor editor = prefs.edit();
            editor.putBoolean(app.prefKey, isChecked);
            boolean saved = editor.commit();
            updateItemStatusText(stateTv, isChecked);
            updateStatusUi();
            String msg;
            if (!moduleActive) {
                msg = "未激活 LSPosed，开关暂存但不会生效";
            } else if (!saved) {
                msg = app.displayName + "：配置保存失败，请检查 LSPosed 状态";
            } else {
                msg = app.displayName + (isChecked ? "：已开启去广告，强行停止后生效" : "：已关闭去广告，强行停止后生效");
            }
            Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
        });
        card.addView(sw, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        itemSwitches.add(sw);

        updateItemStatusText(stateTv, enabled);
        return card;
    }

    private Switch createStyledSwitch(boolean checked) {
        Switch sw = new Switch(this);
        sw.setChecked(checked);
        sw.setShowText(false);
        sw.setTextOff("");
        sw.setTextOn("");
        sw.setPadding(dp(4), dp(8), dp(2), dp(8));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_checked},
                    new int[]{}
            };
            ColorStateList trackTint = new ColorStateList(states, new int[]{accentGreen, switchOffTrack});
            ColorStateList thumbTint = new ColorStateList(states, new int[]{Color.WHITE, Color.WHITE});
            sw.setTrackTintList(trackTint);
            sw.setThumbTintList(thumbTint);
        }
        return sw;
    }

    private View buildAppIcon(TargetApp app) {
        Drawable realIcon = null;
        try {
            PackageManager pm = getPackageManager();
            realIcon = pm.getApplicationIcon(app.packageName);
        } catch (Throwable ignored) {
        }

        if (realIcon != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(realIcon);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            GradientDrawable clip = new GradientDrawable();
            clip.setCornerRadius(dp(12));
            iv.setBackground(clip);
            iv.setClipToOutline(true);
            return iv;
        }

        TextView mono = new TextView(this);
        mono.setText(app.fallbackLetter);
        mono.setTextColor(Color.WHITE);
        mono.setTextSize(20f);
        mono.setTypeface(Typeface.DEFAULT_BOLD);
        mono.setGravity(Gravity.CENTER);
        mono.setBackground(roundedRect(app.fallbackColor, 12, 0, 0));
        return mono;
    }

    private View buildFooterHint() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(14));
        box.setBackground(roundedRect(cardColor, 16, 1, cardBorderColor));

        TextView tipTitle = new TextView(this);
        tipTitle.setText("使用说明");
        tipTitle.setTextSize(12.5f);
        tipTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tipTitle.setTextColor(textPrimary);
        box.addView(tipTitle);

        TextView tipBody = new TextView(this);
        tipBody.setText("• 开关打开时，对对应应用实施去广告与界面精简；关闭时则跳过 Hook。\n"
                + "• 修改开关后，点击对应应用卡片即可跳转系统「应用详情」，点击「强行停止」后重新打开生效。\n"
                + "• 合并后可在 LSPosed 中仅保留 FuckAd 并勾选对应目标应用。");
        tipBody.setTextSize(12f);
        tipBody.setTextColor(textSecondary);
        tipBody.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = dp(6);
        box.addView(tipBody, bodyLp);

        return box;
    }

    private void refreshState() {
        loadPrefs();
        refreshUiOnly();
    }

    private void refreshUiOnly() {
        isRefreshingUi = true;
        try {
            for (int i = 0; i < TARGETS.length && i < itemSwitches.size(); i++) {
                boolean enabled = prefs.getBoolean(TARGETS[i].prefKey, true);
                itemSwitches.get(i).setChecked(enabled);
                updateItemStatusText(itemStatusViews.get(i), enabled);
            }
            updateStatusUi();
        } finally {
            isRefreshingUi = false;
        }
    }

    private void updateItemStatusText(TextView tv, boolean enabled) {
        if (enabled) {
            tv.setText("● 已开启去广告");
            tv.setTextColor(accentGreen);
        } else {
            tv.setText("○ 已关闭去广告");
            tv.setTextColor(textMuted);
        }
    }

    private void updateStatusUi() {
        int onCount = 0;
        for (TargetApp app : TARGETS) {
            if (prefs.getBoolean(app.prefKey, true)) {
                onCount++;
            }
        }

        if (moduleActive) {
            statusCardView.setBackground(roundedRect(accentGreenBg, 14, 1, isDark ? 0xFF174535 : 0xFFB8EAD7));
            statusDotView.setTextColor(accentGreen);
            statusTextView.setText(frameworkInfo.isEmpty()
                    ? "LSPosed API 102 已激活 · 远程配置已连接"
                    : frameworkInfo + " · 远程配置已连接");
            statusTextView.setTextColor(accentGreen);
            countBadgeView.setText("已启用 " + onCount + " / " + TARGETS.length);
            countBadgeView.setTextColor(Color.WHITE);
            countBadgeView.setBackground(roundedRect(accentGreen, 999, 0, 0));
        } else {
            statusCardView.setBackground(roundedRect(accentAmberBg, 14, 1, isDark ? 0xFF523C14 : 0xFFFADCA2));
            statusDotView.setTextColor(accentAmber);
            statusTextView.setText("未在 LSPosed 中激活，请先启用并勾选作用域");
            statusTextView.setTextColor(accentAmber);
            countBadgeView.setText("未激活");
            countBadgeView.setTextColor(Color.WHITE);
            countBadgeView.setBackground(roundedRect(accentAmber, 999, 0, 0));
        }
    }

    private void openAppDetails(String pkg) {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + pkg));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开应用详情：" + pkg, Toast.LENGTH_SHORT).show();
        }
    }

    private String getInstalledAppLabel(TargetApp app) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(app.packageName, 0);
            CharSequence label = pm.getApplicationLabel(ai);
            if (label != null && label.length() > 0) {
                return label.toString();
            }
        } catch (Throwable ignored) {
        }
        return app.displayName;
    }

    private String getInstalledVersion(String pkg) {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(pkg, 0);
            return pi.versionName;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private String getSelfVersionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
            return "1.0.0";
        }
    }

    private GradientDrawable roundedRect(int fillColor, float radiusDp, float strokeDp, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setCornerRadius(dp(radiusDp));
        gd.setColor(fillColor);
        if (strokeDp > 0) {
            gd.setStroke(Math.max(1, dp(strokeDp)), strokeColor);
        }
        return gd;
    }

    private LinearLayout.LayoutParams makeTopMarginLp(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private int getStatusBarHeight() {
        int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return resId > 0 ? getResources().getDimensionPixelSize(resId) : dp(28);
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}

package com.petitpad.gamepad;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/**
 * PetitPad Android 主窗口（0.4.0 Rust ARM64 平板仪表盘）：
 * - 清新明朗 · 轻拟物工作台美学，适配 2560×1600 横屏与竖屏自适应
 * - 纯 Android SDK 原生绘制圆角卡片、徽章与阴影，零外部依赖
 * - 完整处理 WindowInsets（API 30+ 与旧版本），杜绝状态栏/导航栏遮挡
 * - 通过 window.AndroidPad 桥接 WebView 键位工作台（含 goHome() 返回首页）
 */
public final class MainActivity extends Activity {

    private static final long UI_PUSH_INTERVAL_MS = 45L;

    // 视觉色板（清新明朗 · 轻拟物工作台）
    private static final int COLOR_BG = 0xFFF5F7FB;
    private static final int COLOR_SURFACE = 0xFFFFFFFF;
    private static final int COLOR_SURFACE_ALT = 0xFFF8FAFC;
    private static final int COLOR_BORDER = 0xFFE5E9F2;
    private static final int COLOR_INK = 0xFF0F172A;
    private static final int COLOR_MUTED = 0xFF64748B;
    private static final int COLOR_FAINT = 0xFF94A3B8;

    private static final int COLOR_BLUE = 0xFF2563EB;
    private static final int COLOR_BLUE_SOFT = 0xFFEFF6FF;
    private static final int COLOR_BLUE_LINE = 0xFFBFDBFE;

    private static final int COLOR_GREEN = 0xFF059669;
    private static final int COLOR_GREEN_SOFT = 0xFFECFDF5;
    private static final int COLOR_GREEN_LINE = 0xFFA7F3D0;

    private static final int COLOR_AMBER = 0xFFD97706;
    private static final int COLOR_AMBER_SOFT = 0xFFFFFBEB;
    private static final int COLOR_AMBER_LINE = 0xFFFDE68A;

    private static final int COLOR_RED = 0xFFDC2626;
    private static final int COLOR_RED_SOFT = 0xFFFEF2F2;
    private static final int COLOR_RED_LINE = 0xFFFECACA;

    private static final int COLOR_INDIGO = 0xFF4F46E5;
    private static final int COLOR_INDIGO_SOFT = 0xFFEEF2FF;

    private static final int COLOR_CYAN = 0xFF0891B2;
    private static final int COLOR_CYAN_SOFT = 0xFFECFEFF;

    private static final int COLOR_SLATE = 0xFF334155;
    private static final int COLOR_SLATE_SOFT = 0xFFF1F5F9;

    private WebView webView;
    private FrameLayout webContainer;
    private PadState padState;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private boolean pageReady = false;
    private boolean running = false;
    private boolean stateInFlight;
    private String lastPushedState;

    private ScrollView home;
    private LinearLayout homeInner;
    private boolean lastTwoColumn;

    // 动态刷新的首页视图引用
    private TextView engineBadge;
    private TextView controllerPillText;
    private View controllerDot;
    private LinearLayout controllerPill;
    private TextView mappingPillText;
    private View mappingDot;
    private LinearLayout mappingPill;
    private TextView heroHint;
    private Button toggleBtn;
    private Button a11yQuickBtn;
    private TextView telemetryNativeVal;
    private TextView telemetryNativeSub;
    private TextView telemetryTuningVal;
    private TextView telemetryTuningSub;
    private TextView cardDeviceSubtitle;
    private String lastHomeStatus = "";

    private final Runnable pushStateLoop = new Runnable() {
        @Override
        public void run() {
            if (!running) {
                return;
            }
            if (!padState.isCaptureActive() && padState.nextChordDeadline() <= SystemClock.uptimeMillis()) {
                padState.stepResolver();
            }
            if (webView == null) {
                refreshHome();
            } else {
                pushStateToWeb();
            }
            uiHandler.postDelayed(this, UI_PUSH_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window w = getWindow();
        w.setStatusBarColor(COLOR_BG);
        w.setNavigationBarColor(COLOR_BG);
        if (Build.VERSION.SDK_INT >= 23) {
            View decor = w.getDecorView();
            int flags = decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            decor.setSystemUiVisibility(flags);
        }

        padState = PadState.getInstance(this);
        showHome();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (webView == null) {
            boolean wantTwoCol = shouldUseTwoColumns();
            if (wantTwoCol != lastTwoColumn) {
                home = null;
                lastHomeStatus = "";
                showHome();
            }
        }
    }

    private boolean shouldUseTwoColumns() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float widthDp = dm.widthPixels / Math.max(dm.density, 1f);
        return widthDp >= 720f;
    }

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private GradientDrawable roundRect(int fillColor, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(radiusDp));
        d.setColor(fillColor);
        if (strokeDp > 0 && strokeColor != Color.TRANSPARENT) {
            d.setStroke(Math.max(1, dp(strokeDp)), strokeColor);
        }
        return d;
    }

    private RippleDrawable rippleCard(int fillColor, float radiusDp, int strokeColor, int rippleColor) {
        GradientDrawable content = roundRect(fillColor, radiusDp, strokeColor, 1f);
        GradientDrawable mask = roundRect(Color.WHITE, radiusDp, Color.TRANSPARENT, 0f);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    private View dotView(int color, int sizeDp) {
        View v = new View(this);
        int s = dp(sizeDp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
        lp.rightMargin = dp(6);
        v.setLayoutParams(lp);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        v.setBackground(d);
        return v;
    }

    private void setDotColor(View dot, int color) {
        if (dot == null) return;
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        dot.setBackground(d);
    }

    private void applySystemBarInsets(View target, int baseH, int baseTop, int baseBottom) {
        target.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottom, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                top = bars.top;
                bottom = bars.bottom;
                left = bars.left;
                right = bars.right;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            v.setPadding(left + baseH, top + baseTop, right + baseH, bottom + baseBottom);
            return insets;
        });
        target.requestApplyInsets();
    }

    private void showHome() {
        if (webView != null) {
            WebView previous = webView;
            webView = null;
            webContainer = null;
            previous.destroy();
        }
        if (home == null) {
            buildHome();
        }
        setContentView(home);
        home.requestApplyInsets();
        lastHomeStatus = "";
        refreshHome();
    }

    private void buildHome() {
        lastTwoColumn = shouldUseTwoColumns();

        home = new ScrollView(this);
        home.setBackgroundColor(COLOR_BG);
        home.setFillViewport(true);
        home.setClipToPadding(false);
        home.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);

        // 外层居中容器，支持 2560×1600 横屏最大宽度约束
        FrameLayout centerWrap = new FrameLayout(this);
        centerWrap.setClipToPadding(false);
        home.addView(centerWrap, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        homeInner = new LinearLayout(this);
        homeInner.setOrientation(LinearLayout.VERTICAL);
        homeInner.setClipChildren(false);
        homeInner.setClipToPadding(false);

        int maxWidthPx = dp(1080);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int targetW = Math.min(screenW, maxWidthPx);
        FrameLayout.LayoutParams innerLp = new FrameLayout.LayoutParams(
                targetW == screenW ? ViewGroup.LayoutParams.MATCH_PARENT : targetW,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL);
        centerWrap.addView(homeInner, innerLp);

        int padH = lastTwoColumn ? dp(28) : dp(16);
        int padV = lastTwoColumn ? dp(20) : dp(14);
        applySystemBarInsets(home, padH, padV, dp(28));

        // 1. 顶部 Hero 状态卡片
        homeInner.addView(buildHeroCard(), marginBottom(dp(16)));

        // 2. 3 格实时遥测条
        homeInner.addView(buildTelemetryStrip(), marginBottom(dp(20)));

        // 3. 分区标题
        TextView sectionLabel = new TextView(this);
        sectionLabel.setText("控制与调校");
        sectionLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sectionLabel.setTypeface(Typeface.DEFAULT_BOLD);
        sectionLabel.setTextColor(COLOR_MUTED);
        sectionLabel.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams secLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        secLp.leftMargin = dp(4);
        secLp.bottomMargin = dp(10);
        homeInner.addView(sectionLabel, secLp);

        // 4. 6 张功能卡片（横屏 2 列 / 竖屏 1 列）
        addFeatureGrid(homeInner, lastTwoColumn);

        // 5. 页脚版本信息
        TextView footer = new TextView(this);
        footer.setText("PetitPad 0.4.0 · TB321FU 2560×1600 优化 · 纯本地离线映射");
        footer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        footer.setTextColor(COLOR_FAINT);
        footer.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(18);
        homeInner.addView(footer, fLp);
    }

    private LinearLayout.LayoutParams marginBottom(int px) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px;
        return lp;
    }

    private View buildHeroCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(lastTwoColumn ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        card.setGravity(lastTwoColumn ? Gravity.CENTER_VERTICAL : Gravity.START);
        card.setBackground(roundRect(COLOR_SURFACE, 20f, COLOR_BORDER, 1f));
        card.setElevation(dp(3));
        card.setPadding(dp(24), dp(22), dp(24), dp(22));

        // 左侧品牌 + 徽章 + 状态胶囊
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams leftLp = lastTwoColumn
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (lastTwoColumn) leftLp.rightMargin = dp(20);
        else leftLp.bottomMargin = dp(16);
        card.addView(left, leftLp);

        // 标题行
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        left.addView(titleRow);

        // 品牌蓝底图标块
        TextView brandIcon = new TextView(this);
        brandIcon.setText("P");
        brandIcon.setTextColor(Color.WHITE);
        brandIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        brandIcon.setTypeface(Typeface.DEFAULT_BOLD);
        brandIcon.setGravity(Gravity.CENTER);
        brandIcon.setBackground(roundRect(COLOR_BLUE, 12f, Color.TRANSPARENT, 0f));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(42), dp(42));
        iconLp.rightMargin = dp(12);
        titleRow.addView(brandIcon, iconLp);

        TextView title = new TextView(this);
        title.setText("PetitPad");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(COLOR_INK);
        titleRow.addView(title);

        engineBadge = new TextView(this);
        engineBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        engineBadge.setTypeface(Typeface.DEFAULT_BOLD);
        engineBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.leftMargin = dp(10);
        titleRow.addView(engineBadge, badgeLp);

        // 状态胶囊行
        LinearLayout pills = new LinearLayout(this);
        pills.setOrientation(LinearLayout.HORIZONTAL);
        pills.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams pillsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillsLp.topMargin = dp(14);
        left.addView(pills, pillsLp);

        controllerPill = new LinearLayout(this);
        controllerPill.setOrientation(LinearLayout.HORIZONTAL);
        controllerPill.setGravity(Gravity.CENTER_VERTICAL);
        controllerPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        controllerDot = dotView(COLOR_FAINT, 8);
        controllerPill.addView(controllerDot);
        controllerPillText = new TextView(this);
        controllerPillText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        controllerPillText.setTypeface(Typeface.DEFAULT_BOLD);
        controllerPillText.setSingleLine(true);
        controllerPillText.setEllipsize(TextUtils.TruncateAt.END);
        controllerPill.addView(controllerPillText);
        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cpLp.rightMargin = dp(10);
        pills.addView(controllerPill, cpLp);

        mappingPill = new LinearLayout(this);
        mappingPill.setOrientation(LinearLayout.HORIZONTAL);
        mappingPill.setGravity(Gravity.CENTER_VERTICAL);
        mappingPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        mappingDot = dotView(COLOR_GREEN, 8);
        mappingPill.addView(mappingDot);
        mappingPillText = new TextView(this);
        mappingPillText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        mappingPillText.setTypeface(Typeface.DEFAULT_BOLD);
        mappingPillText.setSingleLine(true);
        mappingPill.addView(mappingPillText);
        pills.addView(mappingPill);

        heroHint = new TextView(this);
        heroHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        heroHint.setTextColor(COLOR_MUTED);
        LinearLayout.LayoutParams hhLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hhLp.topMargin = dp(10);
        left.addView(heroHint, hhLp);

        // 右侧主操作按钮区
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(lastTwoColumn ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        actions.setGravity(lastTwoColumn ? Gravity.END : Gravity.START);
        card.addView(actions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        toggleBtn = new Button(this);
        toggleBtn.setAllCaps(false);
        toggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        toggleBtn.setTypeface(Typeface.DEFAULT_BOLD);
        toggleBtn.setMinHeight(dp(48));
        toggleBtn.setMinimumWidth(dp(156));
        toggleBtn.setPadding(dp(24), dp(10), dp(24), dp(10));
        toggleBtn.setStateListAnimator(null);
        toggleBtn.setOnClickListener(v -> {
            padState.callApi("/api/toggle", "{}");
            refreshHome();
        });
        actions.addView(toggleBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        a11yQuickBtn = new Button(this);
        a11yQuickBtn.setAllCaps(false);
        a11yQuickBtn.setText("开启无障碍服务 ›");
        a11yQuickBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        a11yQuickBtn.setTypeface(Typeface.DEFAULT_BOLD);
        a11yQuickBtn.setTextColor(COLOR_AMBER);
        a11yQuickBtn.setBackground(rippleCard(COLOR_AMBER_SOFT, 14f, COLOR_AMBER_LINE, 0x22D97706));
        a11yQuickBtn.setMinHeight(dp(40));
        a11yQuickBtn.setPadding(dp(18), dp(6), dp(18), dp(6));
        a11yQuickBtn.setStateListAnimator(null);
        a11yQuickBtn.setOnClickListener(v -> openAccessibilitySettings());
        LinearLayout.LayoutParams a11yLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (lastTwoColumn) a11yLp.topMargin = dp(10);
        else a11yLp.leftMargin = dp(10);
        actions.addView(a11yQuickBtn, a11yLp);

        return card;
    }

    private View buildTelemetryStrip() {
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(lastTwoColumn ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        // ① 原生内核
        LinearLayout c1 = createTelemetryCard("原生内核");
        telemetryNativeVal = addTelemetryPrimary(c1);
        telemetryNativeSub = addTelemetrySub(c1);

        // ② 当前手感参数
        LinearLayout c2 = createTelemetryCard("当前手感参数");
        telemetryTuningVal = addTelemetryPrimary(c2);
        telemetryTuningSub = addTelemetrySub(c2);

        // ③ 已启用智能特性
        LinearLayout c3 = createTelemetryCard("已启用智能特性");
        TextView featVal = addTelemetryPrimary(c3);
        featVal.setText("4 项守护已就绪");
        featVal.setTextColor(COLOR_GREEN);
        TextView featSub = addTelemetrySub(c3);
        featSub.setText("单帧识屏防冷却 · 沐雪节地图 · 世界防误B · 长按看门狗");

        if (lastTwoColumn) {
            LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            p1.rightMargin = dp(12);
            strip.addView(c1, p1);
            LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            p2.rightMargin = dp(12);
            strip.addView(c2, p2);
            strip.addView(c3, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        } else {
            strip.addView(c1, marginBottom(dp(10)));
            strip.addView(c2, marginBottom(dp(10)));
            strip.addView(c3, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return strip;
    }

    private LinearLayout createTelemetryCard(String label) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(COLOR_SURFACE, 16f, COLOR_BORDER, 1f));
        card.setElevation(dp(1));
        card.setPadding(dp(18), dp(14), dp(18), dp(14));

        TextView k = new TextView(this);
        k.setText(label);
        k.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        k.setTypeface(Typeface.DEFAULT_BOLD);
        k.setTextColor(COLOR_MUTED);
        card.addView(k);
        return card;
    }

    private TextView addTelemetryPrimary(LinearLayout card) {
        TextView v = new TextView(this);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(COLOR_INK);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(5);
        card.addView(v, lp);
        return v;
    }

    private TextView addTelemetrySub(LinearLayout card) {
        TextView s = new TextView(this);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        s.setTextColor(COLOR_MUTED);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        card.addView(s, lp);
        return s;
    }

    private void addFeatureGrid(LinearLayout parent, boolean twoCol) {
        View[] cards = new View[]{
                createFeatureCard("⌘", COLOR_BLUE, COLOR_BLUE_SOFT,
                        "键位与组合键工作台",
                        "进入升级版线稿手柄控制台，实时遥测按键与改键",
                        this::showWorkbench),
                createFeatureCard("◎", COLOR_INDIGO, COLOR_INDIGO_SOFT,
                        "摇杆手感与预设",
                        "死区、轻推响应与右杆速度，内置 4 套一键预设",
                        this::showStickTuning),
                createFeatureCard("≋", COLOR_CYAN, COLOR_CYAN_SOFT,
                        "响应节拍与按键震动",
                        "分段/重划/落指节拍调校与马达强度试震",
                        this::showResponse),
                createFeatureCard("✦", COLOR_AMBER, COLOR_AMBER_SOFT,
                        "星布谷地操作速查",
                        "互动收获、NPC对话、沐雪节地图与LT工具环",
                        this::showToolAim),
                createFeatureCard("✓", COLOR_GREEN, COLOR_GREEN_SOFT,
                        "Rust 内核自检与诊断",
                        "运行 ARM64 自检、查看识屏耗时与输入时序开关",
                        this::showDiagnostics),
                createFeatureCard("⚙", COLOR_SLATE, COLOR_SLATE_SOFT,
                        "无障碍权限与手柄管理",
                        "跳转系统无障碍设置、重新扫描与多手柄切换",
                        this::showDeviceAndPermission),
        };

        if (twoCol) {
            for (int i = 0; i < cards.length; i += 2) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                lpL.rightMargin = dp(12);
                row.addView(cards[i], lpL);
                if (i + 1 < cards.length) {
                    LinearLayout.LayoutParams lpR = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                    row.addView(cards[i + 1], lpR);
                }
                parent.addView(row, marginBottom(dp(12)));
            }
        } else {
            for (View c : cards) {
                parent.addView(c, marginBottom(dp(10)));
            }
        }
    }

    private View createFeatureCard(String glyph, int accent, int accentSoft,
                                   String title, String subtitle, Runnable action) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(rippleCard(COLOR_SURFACE, 18f, COLOR_BORDER, (accent & 0x00FFFFFF) | 0x1F000000));
        card.setElevation(dp(2));
        card.setMinimumHeight(dp(84));
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> action.run());

        // 彩色圆角图标徽标
        TextView badge = new TextView(this);
        badge.setText(glyph);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(accent);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(roundRect(accentSoft, 14f, Color.TRANSPARENT, 0f));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        bLp.rightMargin = dp(14);
        card.addView(badge, bLp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(COLOR_INK);
        texts.addView(t);

        TextView s = new TextView(this);
        s.setText(subtitle);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        s.setTextColor(COLOR_MUTED);
        s.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(3);
        texts.addView(s, sLp);

        if (title.startsWith("无障碍")) {
            cardDeviceSubtitle = s;
        }

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        arrow.setTextColor(COLOR_FAINT);
        arrow.setPadding(dp(10), 0, dp(2), dp(2));
        card.addView(arrow);

        return card;
    }

    private String feedbackLevelLabel(int level) {
        if (level == 0) return "关";
        if (level == 2) return "强";
        return "轻";
    }

    private void refreshHome() {
        if (home == null || engineBadge == null) return;
        PadState.DeviceInfo device = padState.getActiveDevice();
        boolean enabled = padState.isEnabled();
        boolean service = padState.isAccessibilityRunning();
        boolean rustLoaded = NativeCore.isLoaded();
        long lastUs = NativeCore.lastAnalysisUs();
        long totalAnalyses = NativeCore.totalAnalyses();
        float[] stick = padState.stickTuning();
        int seg = padState.segmentMs();
        int gap = padState.gapMs();
        int fb = padState.feedbackLevel();
        int devCount = padState.listDevices().size();

        String status = !enabled ? "映射已暂停"
                : !service ? "无障碍未开启"
                : device == null ? "等待手柄连接"
                : Build.VERSION.SDK_INT >= 34 ? "映射就绪"
                : "仅按键就绪";

        String hint = !enabled ? "已暂停触控映射，点击右侧按钮随时恢复。"
                : !service ? "请先在系统设置中开启 PetitPad 无障碍服务，再切回横屏《星布谷地》。"
                : device == null ? "无障碍服务已连接，打开蓝牙或插入 USB 手柄即可自动识别。"
                : Build.VERSION.SDK_INT >= 34 ? "切回横屏《星布谷地》即可使用摇杆、互动长按与组合键。"
                : "游戏内按键已就绪；摇杆连续拖动需要 Android 14+。";

        String controller = device == null ? "未连接手柄" : "已连接 · " + device.name;

        String snapshot = controller + "|" + status + "|" + rustLoaded + "|" + lastUs + "|" + totalAnalyses
                + "|" + seg + "|" + gap + "|" + fb + "|" + String.format(Locale.ROOT, "%.2f", stick[3])
                + "|" + service + "|" + enabled + "|" + devCount;
        if (snapshot.equals(lastHomeStatus)) return;
        lastHomeStatus = snapshot;

        // 引擎徽章
        if (rustLoaded) {
            engineBadge.setText("v0.4.0 · Rust ARM64");
            engineBadge.setTextColor(COLOR_GREEN);
            engineBadge.setBackground(roundRect(COLOR_GREEN_SOFT, 99f, COLOR_GREEN_LINE, 1f));
        } else {
            engineBadge.setText("v0.4.0 · Java 回退");
            engineBadge.setTextColor(COLOR_AMBER);
            engineBadge.setBackground(roundRect(COLOR_AMBER_SOFT, 99f, COLOR_AMBER_LINE, 1f));
        }

        // 手柄胶囊
        controllerPillText.setText(controller);
        if (device != null) {
            controllerPillText.setTextColor(COLOR_BLUE);
            controllerPill.setBackground(roundRect(COLOR_BLUE_SOFT, 99f, COLOR_BLUE_LINE, 1f));
            setDotColor(controllerDot, COLOR_BLUE);
        } else {
            controllerPillText.setTextColor(COLOR_MUTED);
            controllerPill.setBackground(roundRect(COLOR_SLATE_SOFT, 99f, COLOR_BORDER, 1f));
            setDotColor(controllerDot, COLOR_FAINT);
        }

        // 映射状态胶囊
        mappingPillText.setText(status);
        if (!enabled) {
            mappingPillText.setTextColor(COLOR_RED);
            mappingPill.setBackground(roundRect(COLOR_RED_SOFT, 99f, COLOR_RED_LINE, 1f));
            setDotColor(mappingDot, COLOR_RED);
        } else if (!service || device == null) {
            mappingPillText.setTextColor(COLOR_AMBER);
            mappingPill.setBackground(roundRect(COLOR_AMBER_SOFT, 99f, COLOR_AMBER_LINE, 1f));
            setDotColor(mappingDot, COLOR_AMBER);
        } else {
            mappingPillText.setTextColor(COLOR_GREEN);
            mappingPill.setBackground(roundRect(COLOR_GREEN_SOFT, 99f, COLOR_GREEN_LINE, 1f));
            setDotColor(mappingDot, COLOR_GREEN);
        }

        heroHint.setText(hint);

        // 主开关按钮
        if (enabled) {
            toggleBtn.setText("暂停映射");
            toggleBtn.setTextColor(Color.WHITE);
            toggleBtn.setBackground(rippleCard(COLOR_RED, 14f, COLOR_RED, 0x33FFFFFF));
        } else {
            toggleBtn.setText("启用映射");
            toggleBtn.setTextColor(Color.WHITE);
            toggleBtn.setBackground(rippleCard(COLOR_BLUE, 14f, COLOR_BLUE, 0x33FFFFFF));
        }

        // 无障碍快捷胶囊
        a11yQuickBtn.setVisibility(service ? View.GONE : View.VISIBLE);

        // 遥测条 ① 原生内核
        telemetryNativeVal.setText(NativeCore.version());
        telemetryNativeVal.setTextColor(rustLoaded ? COLOR_BLUE : COLOR_AMBER);
        telemetryNativeSub.setText(totalAnalyses > 0
                ? String.format(Locale.ROOT, "最近识屏 %d µs · 累计 %d 次", lastUs, totalAnalyses)
                : (rustLoaded ? "ARM64 引擎已加载 · 等待首次识屏" : "当前环境未加载 libpetitpad_core.so"));

        // 遥测条 ② 当前手感参数
        telemetryTuningVal.setText(String.format(Locale.ROOT, "%dms · 重划 %dms · 震动 %s",
                seg, gap, feedbackLevelLabel(fb)));
        telemetryTuningSub.setText(String.format(Locale.ROOT,
                "右杆 %.2f× · 死区 %.0f%%/%.0f%% · 落指 %dms",
                stick[3], stick[0] * 100f, stick[1] * 100f, padState.landingMs()));

        if (cardDeviceSubtitle != null) {
            cardDeviceSubtitle.setText(devCount > 1
                    ? String.format(Locale.ROOT, "已识别 %d 个手柄，点击切换或打开无障碍设置", devCount)
                    : (service ? "无障碍已就绪，点击可刷新扫描手柄" : "点击快捷打开系统无障碍设置并启用 PetitPad"));
        }
    }

    // ---------- 通用美化弹窗容器 ----------

    private AlertDialog createStyledDialog(String title, String subtitle, View body,
                                           String positiveLabel, Runnable onPositive,
                                           String negativeLabel) {
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setBackground(roundRect(COLOR_SURFACE, 22f, COLOR_BORDER, 1f));
        wrapper.setPadding(dp(24), dp(22), dp(24), dp(18));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(COLOR_INK);
        wrapper.addView(t);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = new TextView(this);
            sub.setText(subtitle);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            sub.setTextColor(COLOR_MUTED);
            sub.setLineSpacing(dp(2), 1f);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(4);
            slp.bottomMargin = dp(12);
            wrapper.addView(sub, slp);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(body);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        wrapper.addView(scroll, bodyLp);

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(16);
        wrapper.addView(footer, fLp);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(wrapper)
                .create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        if (negativeLabel != null) {
            Button cancel = makeDialogButton(negativeLabel, false);
            cancel.setOnClickListener(v -> dialog.dismiss());
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(10);
            footer.addView(cancel, clp);
        }

        if (positiveLabel != null) {
            Button ok = makeDialogButton(positiveLabel, true);
            ok.setOnClickListener(v -> {
                if (onPositive != null) onPositive.run();
                dialog.dismiss();
            });
            footer.addView(ok);
        }

        return dialog;
    }

    private Button makeDialogButton(String label, boolean primary) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinHeight(dp(44));
        b.setMinimumWidth(dp(96));
        b.setPadding(dp(20), dp(8), dp(20), dp(8));
        b.setStateListAnimator(null);
        if (primary) {
            b.setTextColor(Color.WHITE);
            b.setBackground(rippleCard(COLOR_BLUE, 12f, COLOR_BLUE, 0x33FFFFFF));
        } else {
            b.setTextColor(COLOR_SLATE);
            b.setBackground(rippleCard(COLOR_SLATE_SOFT, 12f, COLOR_BORDER, 0x1A0F172A));
        }
        return b;
    }

    private Button makePresetPill(String label, int fg, int bg, int line, Runnable onClick) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(fg);
        b.setMinHeight(dp(38));
        b.setPadding(dp(14), dp(4), dp(14), dp(4));
        b.setStateListAnimator(null);
        b.setBackground(rippleCard(bg, 99f, line, (fg & 0x00FFFFFF) | 0x22000000));
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private View makeInfoCard(String title, String body, int accent, int accentSoft) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundRect(COLOR_SURFACE_ALT, 14f, COLOR_BORDER, 1f));
        box.setPadding(dp(16), dp(12), dp(16), dp(12));

        TextView badge = new TextView(this);
        badge.setText(title);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(accent);
        badge.setBackground(roundRect(accentSoft, 8f, Color.TRANSPARENT, 0f));
        badge.setPadding(dp(10), dp(4), dp(10), dp(4));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = dp(6);
        box.addView(badge, blp);

        TextView text = new TextView(this);
        text.setText(body);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        text.setTextColor(COLOR_INK);
        text.setLineSpacing(dp(3), 1f);
        box.addView(text);
        return box;
    }

    private void showControllerPicker() {
        List<PadState.DeviceInfo> devices = padState.listDevices();
        if (devices.isEmpty()) return;
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        PadState.DeviceInfo active = padState.getActiveDevice();
        final AlertDialog[] holder = new AlertDialog[1];
        for (PadState.DeviceInfo d : devices) {
            boolean isActive = active != null && active.id.equals(d.id);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(14), dp(16), dp(14));
            row.setBackground(rippleCard(
                    isActive ? COLOR_BLUE_SOFT : COLOR_SURFACE_ALT, 14f,
                    isActive ? COLOR_BLUE_LINE : COLOR_BORDER, 0x1A2563EB));
            TextView name = new TextView(this);
            name.setText(d.name);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(isActive ? COLOR_BLUE : COLOR_INK);
            row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView tag = new TextView(this);
            tag.setText(isActive ? "当前使用" : "切换");
            tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            tag.setTextColor(isActive ? COLOR_BLUE : COLOR_MUTED);
            row.addView(tag);
            row.setOnClickListener(v -> {
                padState.selectDevice(d.id);
                if (holder[0] != null) holder[0].dismiss();
                refreshHome();
            });
            body.addView(row, marginBottom(dp(8)));
        }
        holder[0] = createStyledDialog("切换手柄", "检测到多个已连接手柄，点击即可设为当前映射设备。", body, null, null, "关闭");
        holder[0].show();
    }

    private void showDeviceAndPermission() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        boolean a11y = padState.isAccessibilityRunning();
        List<PadState.DeviceInfo> devices = padState.listDevices();
        PadState.DeviceInfo active = padState.getActiveDevice();

        body.addView(makeInfoCard(
                a11y ? "无障碍服务 · 已连接" : "无障碍服务 · 未开启",
                a11y ? "PetitPad 无障碍服务正常运行中，可向《星布谷地》注入触控手势。"
                        : "请在系统设置 → 无障碍 → 已下载服务中开启「PetitPad」。",
                a11y ? COLOR_GREEN : COLOR_AMBER,
                a11y ? COLOR_GREEN_SOFT : COLOR_AMBER_SOFT), marginBottom(dp(12)));

        Button openBtn = makeDialogButton("打开系统无障碍设置", !a11y);
        openBtn.setOnClickListener(v -> openAccessibilitySettings());
        body.addView(openBtn, marginBottom(dp(12)));

        TextView listTitle = new TextView(this);
        listTitle.setText(String.format(Locale.ROOT, "已识别手柄（%d）", devices.size()));
        listTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        listTitle.setTypeface(Typeface.DEFAULT_BOLD);
        listTitle.setTextColor(COLOR_MUTED);
        body.addView(listTitle, marginBottom(dp(8)));

        final AlertDialog[] holder = new AlertDialog[1];
        if (devices.isEmpty()) {
            body.addView(makeInfoCard("暂未检测到手柄", "请确认蓝牙已配对或 USB OTG 线已插稳，然后点击下方「重新扫描」。",
                    COLOR_MUTED, COLOR_SLATE_SOFT), marginBottom(dp(10)));
        } else {
            for (PadState.DeviceInfo d : devices) {
                boolean isActive = active != null && active.id.equals(d.id);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(14), dp(12), dp(14), dp(12));
                row.setBackground(rippleCard(
                        isActive ? COLOR_BLUE_SOFT : COLOR_SURFACE_ALT, 12f,
                        isActive ? COLOR_BLUE_LINE : COLOR_BORDER, 0x1A2563EB));
                TextView n = new TextView(this);
                n.setText(d.name);
                n.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                n.setTypeface(Typeface.DEFAULT_BOLD);
                n.setTextColor(isActive ? COLOR_BLUE : COLOR_INK);
                row.addView(n, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView s = new TextView(this);
                s.setText(isActive ? "使用中" : "点击切换");
                s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                s.setTextColor(isActive ? COLOR_BLUE : COLOR_MUTED);
                row.addView(s);
                row.setOnClickListener(v -> {
                    padState.selectDevice(d.id);
                    if (holder[0] != null) holder[0].dismiss();
                    refreshHome();
                });
                body.addView(row, marginBottom(dp(8)));
            }
        }

        Button rescan = makePresetPill("重新扫描手柄", COLOR_BLUE, COLOR_BLUE_SOFT, COLOR_BLUE_LINE, () -> {
            padState.requestDeviceScan();
            refreshHome();
            if (holder[0] != null) holder[0].dismiss();
            showDeviceAndPermission();
        });
        body.addView(rescan, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        holder[0] = createStyledDialog("无障碍权限与手柄管理",
                "管理免 Root 触控权限与多手柄设备切换。", body, "完成", null, null);
        holder[0].show();
    }

    private void showDiagnostics() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        boolean rustLoaded = NativeCore.isLoaded();
        body.addView(makeInfoCard(
                rustLoaded ? "Rust ARM64 原生引擎 · 正常" : "Rust 原生引擎 · 未加载（Java 回退）",
                String.format(Locale.ROOT,
                        "版本：%s\n最近识屏耗时：%d µs\n累计识屏次数：%d 次\n无障碍服务：%s · 系统 API %d",
                        NativeCore.version(), NativeCore.lastAnalysisUs(), NativeCore.totalAnalyses(),
                        padState.isAccessibilityRunning() ? "已连接" : "未开启", Build.VERSION.SDK_INT),
                rustLoaded ? COLOR_GREEN : COLOR_AMBER,
                rustLoaded ? COLOR_GREEN_SOFT : COLOR_AMBER_SOFT), marginBottom(dp(12)));

        LinearLayout testBox = new LinearLayout(this);
        testBox.setOrientation(LinearLayout.VERTICAL);
        testBox.setBackground(roundRect(COLOR_SURFACE_ALT, 14f, COLOR_BORDER, 1f));
        testBox.setPadding(dp(16), dp(14), dp(16), dp(14));

        TextView testResult = new TextView(this);
        testResult.setText("点击下方按钮执行 Rust 内核自检（验证视觉识屏、相机规划与看门狗）。");
        testResult.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        testResult.setTextColor(COLOR_MUTED);
        testResult.setLineSpacing(dp(3), 1f);

        Button runBtn = makeDialogButton("执行 ARM64 内核自检", true);
        runBtn.setOnClickListener(v -> {
            long t0 = SystemClock.elapsedRealtimeNanos();
            String raw = NativeCore.runSelfTest();
            long elapsedUs = (SystemClock.elapsedRealtimeNanos() - t0) / 1000L;
            try {
                JSONObject obj = new JSONObject(raw);
                boolean loaded = obj.optBoolean("loaded", rustLoaded);
                int passed = obj.optInt("passed", 0);
                int total = obj.optInt("total", 0);
                long reportedUs = obj.optLong("elapsed_us", obj.optLong("duration_us", elapsedUs));
                if (loaded && total > 0) {
                    testResult.setText(String.format(Locale.ROOT,
                            "✓ 自检通过 %d / %d 项  ·  耗时 %d µs\n%s", passed, total, reportedUs, raw));
                    testResult.setTextColor(COLOR_GREEN);
                } else {
                    testResult.setText("自检结果：" + raw);
                    testResult.setTextColor(COLOR_AMBER);
                }
            } catch (Exception e) {
                testResult.setText(String.format(Locale.ROOT, "耗时 %d µs · %s", elapsedUs, raw));
                testResult.setTextColor(COLOR_INK);
            }
            refreshHome();
        });
        testBox.addView(runBtn, marginBottom(dp(10)));
        testBox.addView(testResult);
        body.addView(testBox, marginBottom(dp(12)));

        // 输入时序调试开关
        LinearLayout timingRow = new LinearLayout(this);
        timingRow.setOrientation(LinearLayout.HORIZONTAL);
        timingRow.setGravity(Gravity.CENTER_VERTICAL);
        timingRow.setBackground(roundRect(COLOR_SURFACE_ALT, 14f, COLOR_BORDER, 1f));
        timingRow.setPadding(dp(14), dp(10), dp(14), dp(10));
        CheckBox timing = new CheckBox(this);
        timing.setText("记录输入时序（调试用，进程重启后自动关闭）");
        timing.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        timing.setTextColor(COLOR_INK);
        timing.setChecked(padState.timingEnabled());
        timing.setOnCheckedChangeListener((btn, checked) -> padState.setResponse(
                padState.segmentMs(), padState.gapMs(), padState.feedbackLevel(), checked,
                padState.rightPercent(), padState.leftCenter(), padState.landingMs(), padState.overlap()));
        timingRow.addView(timing);
        body.addView(timingRow);

        createStyledDialog("Rust 内核自检与诊断",
                "查看 NativeCore 实时状态并验证核心算法链路。", body, "关闭", null, null).show();
    }

    private void openAccessibilitySettings() {
        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    private void showToolAim() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        body.addView(makeInfoCard("世界互动与长按收获",
                "靠近可采集物、作物或道具时按 A 触发互动；支持长按连续收获，目标消失或位移过大时由看门狗自动松手。",
                COLOR_GREEN, COLOR_GREEN_SOFT), marginBottom(dp(10)));

        body.addView(makeInfoCard("NPC 对话选项",
                "进入对话后用左杆或十字键 ↑↓ 切换选项，按 A 确认选择，或轻按跳过继续推进对话。",
                COLOR_BLUE, COLOR_BLUE_SOFT), marginBottom(dp(10)));

        body.addView(makeInfoCard("沐雪节 ↑ 地图",
                "按十字键 ↑ 一键打开或关闭地图，智能识别平板手机菜单与世界画面，避免误点返回。",
                COLOR_INDIGO, COLOR_INDIGO_SOFT), marginBottom(dp(10)));

        body.addView(makeInfoCard("背包 R3 光标",
                "按 X 打开背包后按一下 R3（按下右摇杆）：左杆移动光标、回中后按 A 点选；光标位于列表内时推右杆即可翻页滑动。按 B 或 R3 退出光标，再按 B 关闭背包。",
                COLOR_CYAN, COLOR_CYAN_SOFT), marginBottom(dp(10)));

        body.addView(makeInfoCard("鱼竿与手持工具瞄准",
                "先按住「使用手持工具」（默认 RT）再推右杆：轻推微调，持续推外圈继续拖动，回中保留触点。松开工具键按游戏规则抛竿或释放。若想边转视角边用工具，先推右杆再按工具键。",
                COLOR_AMBER, COLOR_AMBER_SOFT), marginBottom(dp(10)));

        body.addView(makeInfoCard("LT 工具环（16:10 平板）",
                "按住 LT 弹出工具列表后用左杆上下选格、A 确认；也可用 ↑ → ↓ ← Y X A RB 直接选八格。LB 空手，普通 HUD 连续松 LB 两次可收起工具。B 或未选时松 LT 关闭。",
                COLOR_SLATE, COLOR_SLATE_SOFT));

        createStyledDialog("星布谷地操作速查",
                "针对 16:10 平板（TB321FU）优化的常用操作指南。", body, "知道了", null, null).show();
    }

    private Spinner choice(LinearLayout panel, String title, String[] options, int index) {
        TextView label = new TextView(this);
        label.setText(title);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextColor(COLOR_INK);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(4);
        panel.addView(label, lp);

        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(Math.max(0, Math.min(options.length - 1, index)));
        spinner.setBackground(roundRect(COLOR_SURFACE_ALT, 12f, COLOR_BORDER, 1f));
        spinner.setPadding(dp(12), dp(6), dp(12), dp(6));
        spinner.setMinimumHeight(dp(44));
        panel.addView(spinner, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return spinner;
    }

    private void showResponse() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);

        Spinner segment = choice(panel, "摇杆分段", new String[]{"16 毫秒 · 默认", "24 毫秒", "32 毫秒"},
                (padState.segmentMs() - 16) / 8);
        Spinner gap = choice(panel, "右杆重划间隔", new String[]{"立即续划", "8 毫秒", "16 毫秒", "24 毫秒", "32 毫秒 · 推荐", "40 毫秒"},
                padState.gapMs() / 8);
        int[] rightPositions = {60, 52, 45};
        Spinner right = choice(panel, "向右转时落指点 · 屏宽比例", new String[]{"60% · 旧位置", "52%", "45% · 默认"},
                padState.rightPercent() == 60 ? 0 : padState.rightPercent() == 52 ? 1 : 2);
        Spinner left = choice(panel, "向左转时落指点 · 屏宽比例", new String[]{"74% · 默认", "60% · 旧位置"},
                padState.leftCenter() ? 1 : 0);
        int[] landings = {0, 8, 16, 33};
        Spinner landing = choice(panel, "落指后再拖动", new String[]{"立即拖动 · 默认", "等 8 毫秒", "等 16 毫秒", "等 33 毫秒 · 约一帧（30 帧/秒）"},
                padState.landingMs() == 33 ? 3 : padState.landingMs() / 8);

        CheckBox overlap = new CheckBox(this);
        overlap.setText("实验 · 交替拖动（新指先落，旧指后抬）");
        overlap.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        overlap.setTextColor(COLOR_INK);
        overlap.setChecked(padState.overlap());
        LinearLayout.LayoutParams ovLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ovLp.topMargin = dp(10);
        panel.addView(overlap, ovLp);
        gap.setEnabled(!overlap.isChecked());
        landing.setEnabled(!overlap.isChecked());
        overlap.setOnCheckedChangeListener((v, on) -> {
            gap.setEnabled(!on);
            landing.setEnabled(!on);
        });

        TextView help = new TextView(this);
        help.setText("TB321FU 推荐 32 毫秒重划。若需更慢转向，请在「摇杆手感」调低右杆速度。");
        help.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        help.setTextColor(COLOR_MUTED);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(4);
        hlp.bottomMargin = dp(10);
        panel.addView(help, hlp);

        // 按键震动区块
        LinearLayout vibCard = new LinearLayout(this);
        vibCard.setOrientation(LinearLayout.VERTICAL);
        vibCard.setBackground(roundRect(COLOR_SURFACE_ALT, 14f, COLOR_BORDER, 1f));
        vibCard.setPadding(dp(14), dp(10), dp(14), dp(12));

        Spinner level = choice(vibCard, "按键震动强度", new String[]{"关闭", "轻 · 默认", "强"}, padState.feedbackLevel());
        TextView status = new TextView(this);
        status.setText(padState.feedbackStatus());
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        status.setTextColor(COLOR_MUTED);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(8);

        Button testBtn = makePresetPill("立即试震", COLOR_CYAN, COLOR_CYAN_SOFT, 0xFFA5F3FC, () -> {
            ButtonFeedback.Result r = padState.testFeedback(level.getSelectedItemPosition());
            status.setText(r.message);
            status.setTextColor(r.sent() ? COLOR_GREEN : COLOR_AMBER);
        });
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tbLp.topMargin = dp(10);
        vibCard.addView(testBtn, tbLp);
        vibCard.addView(status, stLp);
        panel.addView(vibCard, marginBottom(dp(10)));

        CheckBox timing = new CheckBox(this);
        timing.setText("记录输入时序（进程重启后自动关闭）");
        timing.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        timing.setTextColor(COLOR_MUTED);
        timing.setChecked(padState.timingEnabled());
        panel.addView(timing);

        createStyledDialog("响应节拍与按键震动",
                "优先使用手柄马达，不支持时自动回退到平板震动。", panel,
                "保存设置", () -> {
                    padState.setResponse(
                            16 + 8 * segment.getSelectedItemPosition(), 8 * gap.getSelectedItemPosition(),
                            level.getSelectedItemPosition(), timing.isChecked(),
                            rightPositions[right.getSelectedItemPosition()], left.getSelectedItemPosition() == 1,
                            landings[landing.getSelectedItemPosition()], overlap.isChecked());
                    refreshHome();
                }, "取消").show();
    }

    private void showStickTuning() {
        LinearLayout settings = new LinearLayout(this);
        settings.setOrientation(LinearLayout.VERTICAL);

        float[] current = padState.stickTuning();
        SeekBar left = addStickSlider(settings, "左杆死区", 2, 45, current[0], true);
        SeekBar right = addStickSlider(settings, "右杆死区", 2, 45, current[1], true);
        SeekBar move = addStickSlider(settings, "左杆轻推响应", 50, 200, current[2], false);
        SeekBar look = addStickSlider(settings, "右杆转向速度", 25, 300, current[3], false);

        TextView presetLabel = new TextView(this);
        presetLabel.setText("一键预设");
        presetLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        presetLabel.setTypeface(Typeface.DEFAULT_BOLD);
        presetLabel.setTextColor(COLOR_MUTED);
        LinearLayout.LayoutParams plLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plLp.topMargin = dp(8);
        plLp.bottomMargin = dp(8);
        settings.addView(presetLabel, plLp);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout.LayoutParams pLeft = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pLeft.rightMargin = dp(8);
        LinearLayout.LayoutParams pRight = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);

        Runnable applyToBarsRecommended = () -> {
            left.setProgress(Math.round(PadState.DEFAULT_LEFT_DEADZONE * 100));
            right.setProgress(Math.round(PadState.DEFAULT_RIGHT_DEADZONE * 100));
            move.setProgress(100);
            look.setProgress(100);
        };
        row1.addView(makePresetPill("TB321FU 推荐", COLOR_BLUE, COLOR_BLUE_SOFT, COLOR_BLUE_LINE, applyToBarsRecommended), pLeft);
        row1.addView(makePresetPill("灵敏", COLOR_INDIGO, COLOR_INDIGO_SOFT, 0xFFC7D2FE, () -> {
            left.setProgress(8);
            right.setProgress(7);
            move.setProgress(130);
            look.setProgress(125);
        }), pRight);

        LinearLayout.LayoutParams pLeft2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pLeft2.rightMargin = dp(8);
        LinearLayout.LayoutParams pRight2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row2.addView(makePresetPill("柔和", COLOR_GREEN, COLOR_GREEN_SOFT, COLOR_GREEN_LINE, () -> {
            left.setProgress(14);
            right.setProgress(12);
            move.setProgress(85);
            look.setProgress(75);
        }), pLeft2);
        row2.addView(makePresetPill("恢复默认", COLOR_SLATE, COLOR_SLATE_SOFT, COLOR_BORDER, applyToBarsRecommended), pRight2);

        settings.addView(row1, marginBottom(dp(8)));
        settings.addView(row2, marginBottom(dp(4)));

        createStyledDialog("摇杆手感与预设",
                "轻推左杆慢走，推到底跑动；轻推右杆微调视角。若回中自走可适当提高死区。",
                settings, "保存手感", () -> {
                    padState.setStickTuning(
                            left.getProgress() / 100f, right.getProgress() / 100f,
                            move.getProgress() / 100f, look.getProgress() / 100f);
                    refreshHome();
                }, "取消").show();
    }

    private SeekBar addStickSlider(LinearLayout settings, String title, int min, int max,
                                   float current, boolean percent) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundRect(COLOR_SURFACE_ALT, 14f, COLOR_BORDER, 1f));
        box.setPadding(dp(14), dp(10), dp(14), dp(10));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView label = new TextView(this);
        label.setText(title);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextColor(COLOR_INK);
        header.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = new TextView(this);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(COLOR_BLUE);
        badge.setBackground(roundRect(COLOR_BLUE_SOFT, 99f, COLOR_BLUE_LINE, 1f));
        badge.setPadding(dp(10), dp(3), dp(10), dp(3));
        header.addView(badge);

        box.addView(header);

        SeekBar slider = new SeekBar(this);
        slider.setMin(min);
        slider.setMax(max);
        slider.setProgress(Math.max(min, Math.min(max, Math.round(current * 100))));
        slider.setContentDescription(title);
        slider.setProgressTintList(ColorStateList.valueOf(COLOR_BLUE));
        slider.setThumbTintList(ColorStateList.valueOf(COLOR_BLUE));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(6);
        box.addView(slider, slp);

        updateStickBadge(badge, slider.getProgress(), percent);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                updateStickBadge(badge, progress, percent);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        settings.addView(box, marginBottom(dp(10)));
        return slider;
    }

    private void updateStickBadge(TextView badge, int value, boolean percent) {
        badge.setText(percent ? value + "%" : String.format(Locale.ROOT, "%.2f×", value / 100f));
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void showWorkbench() {
        pageReady = false;
        stateInFlight = false;
        lastPushedState = null;

        webContainer = new FrameLayout(this);
        webContainer.setBackgroundColor(COLOR_BG);
        applySystemBarInsets(webContainer, 0, 0, 0);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.WHITE);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);

        webView.addJavascriptInterface(new AndroidPadBridge(), "AndroidPad");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (webView != view) return;
                pageReady = true;
                Log.d("PetitPadTablet", "workbench ready");
                pushStateToWeb();
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                showHome();
                return true;
            }
        });

        webContainer.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(webContainer);
        webView.loadUrl("file:///android_asset/index.html");
    }

    @Override
    public void onBackPressed() {
        if (webView == null) {
            super.onBackPressed();
        } else {
            padState.setCaptureActive(false);
            showHome();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        padState.setGameFocused(false);
        padState.clearInputState();
        running = true;
        padState.requestDeviceScan();
        uiHandler.removeCallbacks(pushStateLoop);
        uiHandler.post(pushStateLoop);
    }

    @Override
    protected void onPause() {
        running = false;
        uiHandler.removeCallbacks(pushStateLoop);
        if (padState != null) {
            padState.setCaptureActive(false);
            padState.clearInputState();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        running = false;
        uiHandler.removeCallbacks(pushStateLoop);
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int sources = event.getSource();
        boolean fromGamepad = (sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                || (sources & InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD;
        if (fromGamepad && padState.matchesActiveDevice(event.getDeviceId())) {
            String btn = PetitPadAccessibilityService.mapKeyCodeToButton(event.getKeyCode(), padState);
            if (btn != null) {
                boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
                boolean up = event.getAction() == KeyEvent.ACTION_UP;
                if (down || up) {
                    padState.setButtonPressed(btn, down);
                    if (!padState.isCaptureActive()) {
                        padState.stepResolver();
                        padState.stepTouchpad();
                    }
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        int sources = event.getSource();
        PadState.DeviceInfo active = padState.getActiveDevice();
        if (active == null || active.inputDeviceId != event.getDeviceId()) {
            return super.dispatchGenericMotionEvent(event);
        }
        InputDevice dev = active.inputDevice;

        // DualSense 触控板事件（Android 12+ 暴露为 SOURCE_TOUCHPAD）
        if ((sources & InputDevice.SOURCE_TOUCHPAD) == InputDevice.SOURCE_TOUCHPAD) {
            handleGamepadTouchpad(event, dev);
            return true;
        }

        if (PadMotion.readJoystick(event, dev, padState)) {
            if (!padState.isCaptureActive()) {
                padState.stepResolver();
            }
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }

    private void handleGamepadTouchpad(MotionEvent event, InputDevice dev) {
        int action = event.getActionMasked();
        boolean active = (action == MotionEvent.ACTION_DOWN
                || action == MotionEvent.ACTION_MOVE
                || action == MotionEvent.ACTION_HOVER_MOVE
                || action == MotionEvent.ACTION_HOVER_ENTER);
        boolean clicked = (event.getButtonState() & MotionEvent.BUTTON_PRIMARY) != 0;

        float nx = 0.5f;
        float ny = 0.5f;
        InputDevice.MotionRange xr = dev.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_TOUCHPAD);
        InputDevice.MotionRange yr = dev.getMotionRange(MotionEvent.AXIS_Y, InputDevice.SOURCE_TOUCHPAD);
        if (xr != null && xr.getRange() > 0f) {
            nx = (event.getX() - xr.getMin()) / xr.getRange();
        }
        if (yr != null && yr.getRange() > 0f) {
            ny = (event.getY() - yr.getMin()) / yr.getRange();
        }
        int pid = event.getPointerCount() > 0 ? event.getPointerId(0) : 0;
        padState.updateTouchpad(active, nx, ny, pid, clicked);
        if (!padState.isCaptureActive()) {
            padState.stepTouchpad();
        }
    }

    private void pushStateToWeb() {
        if (!running || !pageReady || webView == null || stateInFlight) {
            return;
        }
        final String stateJson = padState.buildStateJson();
        if (stateJson.equals(lastPushedState)) return;
        final String js = "window.__onAndroidState && window.__onAndroidState(" + JSONObject.quote(stateJson) + ");";
        lastPushedState = stateJson;
        stateInFlight = true;
        webView.evaluateJavascript(js, result -> stateInFlight = false);
    }

    private final class AndroidPadBridge {
        @JavascriptInterface
        public String getState() {
            return padState.buildStateJson();
        }

        @JavascriptInterface
        public String callApi(String url, String bodyJson) {
            String res = padState.callApi(url, bodyJson);
            uiHandler.post(MainActivity.this::pushStateToWeb);
            return res;
        }

        @JavascriptInterface
        public void openAccessibilitySettings() {
            uiHandler.post(MainActivity.this::openAccessibilitySettings);
        }

        @JavascriptInterface
        public void goHome() {
            uiHandler.post(() -> {
                padState.setCaptureActive(false);
                showHome();
            });
        }
    }
}

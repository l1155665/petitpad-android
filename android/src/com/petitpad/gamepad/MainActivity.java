package com.petitpad.gamepad;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.Spinner;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/**
 * PetitPad Android 主窗口：
 * - 加载纯白 Muse 风格 + Steam 线稿控制台 UI (file:///android_asset/index.html)
 * - 实时监听蓝牙 / OTG USB 手柄热插拔、摇杆、扳机、按键与 DualSense 触控板
 * - 通过 window.AndroidPad 桥接所有自定义改键、组合键、触控板模式与震动测试
 */
public final class MainActivity extends Activity {

    private static final long UI_PUSH_INTERVAL_MS = 45L;

    private WebView webView;
    private PadState padState;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private boolean pageReady = false;
    private boolean running = false;
    private boolean stateInFlight;
    private String lastPushedState;
    private ScrollView home;
    private TextView controllerText;
    private TextView mappingText;
    private Button toggle;
    private Button selectController;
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
            if (webView == null) refreshHome();
            else pushStateToWeb();
            uiHandler.postDelayed(this, UI_PUSH_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window w = getWindow();
        w.setStatusBarColor(Color.WHITE);
        w.setNavigationBarColor(Color.WHITE);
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

    private void showHome() {
        if (webView != null) {
            WebView previous = webView;
            webView = null;
            setContentView(home);
            previous.destroy();
        }
        if (home == null) {
            home = new ScrollView(this);
            LinearLayout content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            int inset = Math.round(24 * getResources().getDisplayMetrics().density);
            content.setPadding(inset, inset, inset, inset);
            home.addView(content);
            TextView title = new TextView(this);
            title.setText("PetitPad");
            title.setTextSize(28);
            content.addView(title);
            controllerText = new TextView(this);
            controllerText.setPadding(0, inset, 0, inset / 3);
            content.addView(controllerText);
            mappingText = new TextView(this);
            mappingText.setPadding(0, 0, 0, inset);
            content.addView(mappingText);
            toggle = addButton(content, "暂停映射", () -> {
                padState.callApi("/api/toggle", "{}");
                refreshHome();
            });
            addButton(content, "打开无障碍设置", this::openAccessibilitySettings);
            addButton(content, "键位和参数", this::showWorkbench);
            selectController = addButton(content, "选择手柄", this::showControllerPicker);
            addButton(content, "摇杆手感", this::showStickTuning);
            addButton(content, "响应与按键震动", this::showResponse);
            addButton(content, "菜单、鱼竿与工具操作", this::showToolAim);
            setContentView(home);
        }
        refreshHome();
    }

    private Button addButton(LinearLayout content, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(view -> action.run());
        content.addView(button);
        return button;
    }

    private void refreshHome() {
        PadState.DeviceInfo device = padState.getActiveDevice();
        boolean enabled = padState.isEnabled();
        boolean service = padState.isAccessibilityRunning();
        String status = !enabled ? "映射已暂停" : !service ? "请在无障碍设置开启 PetitPad"
                : device == null ? "无障碍服务已连接，等待手柄"
                : Build.VERSION.SDK_INT >= 34 ? "切回横屏《星布谷地》即可映射"
                : "游戏内按键已就绪。摇杆需要 Android 14+";
        String controller = device == null ? "未连接手柄" : "已连接 " + device.name;
        selectController.setVisibility(padState.hasMultipleDevices() ? View.VISIBLE : View.GONE);
        String snapshot = controller + ' ' + status;
        if (!snapshot.equals(lastHomeStatus)) {
            lastHomeStatus = snapshot;
            controllerText.setText(controller);
            mappingText.setText(status);
            toggle.setText(enabled ? "暂停映射" : "启用映射");
        }
    }

    private void showControllerPicker() {
        List<PadState.DeviceInfo> devices = padState.listDevices();
        if (devices.size() < 2) return;
        String[] names = new String[devices.size()];
        int checked = -1;
        PadState.DeviceInfo active = padState.getActiveDevice();
        for (int i = 0; i < devices.size(); i++) {
            PadState.DeviceInfo device = devices.get(i);
            names[i] = device.name;
            if (active != null && active.id.equals(device.id)) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("选择手柄")
                .setSingleChoiceItems(names, checked, (dialog, position) -> {
                    padState.selectDevice(devices.get(position).id);
                    dialog.dismiss();
                    refreshHome();
                })
                .show();
    }

    private void openAccessibilitySettings() {
        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    private void showToolAim() {
        new AlertDialog.Builder(this)
                .setTitle("菜单、鱼竿与工具操作")
                .setMessage("先按住「使用手持工具」（默认 RT），再推右杆。轻推微调，持续推外圈能继续拖动，回中保留当前触点位置。松开工具键按游戏规则结束，有效落点可能会抛竿。"
                        + "想边转视角边使用工具时，先推右杆，再按工具键。这套按法对当前手持工具生效。\n\n"
                        + "背包：按 X 后按一下 R3（按下右摇杆），左杆移动光标，回中后按 A 点选；光标放在列表内，右杆推一下即可滑动，回中后可继续翻页。按 B 或 R3 退出光标，随后 B 关闭背包。其他菜单也可按 R3 使用光标。\n\n"
                        + "16:10 平板：按住 LT，看到工具列表后用左杆上下选格、A 确认。也可用 ↑、→、↓、←、Y、X、A、RB 直接选八格（左杆尚未选格时）。LB 空手，B 或未选时松 LT 关闭。普通 HUD 单独松 LB 两次可收起工具。翻越 Y 暂停等待校准。餐食仅在图标可见时使用。自定义绑定按对应动作键操作。")
                .setPositiveButton("返回", null)
                .show();
    }

    private Spinner choice(LinearLayout panel, String title, String[] options, int index) {
        TextView label = new TextView(this);
        label.setText(title);
        panel.addView(label);
        Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, options));
        spinner.setSelection(index);
        panel.addView(spinner);
        return spinner;
    }

    private void showResponse() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int inset = Math.round(20 * getResources().getDisplayMetrics().density);
        panel.setPadding(inset, inset / 2, inset, inset);
        scroll.addView(panel);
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
        overlap.setChecked(padState.overlap());
        panel.addView(overlap);
        gap.setEnabled(!overlap.isChecked());
        landing.setEnabled(!overlap.isChecked());
        overlap.setOnCheckedChangeListener((v, on) -> {
            gap.setEnabled(!on);
            landing.setEnabled(!on);
        });
        TextView help = new TextView(this);
        help.setText("TB321FU 推荐 32 毫秒重划。若需要更慢的转向，请在「摇杆手感」调低右杆速度。交替拖动可能触发缩放，建议保持关闭。\n");
        panel.addView(help);
        Spinner level = choice(panel, "按键震动", new String[]{"关闭", "轻 · 默认", "强"}, padState.feedbackLevel());
        TextView info = new TextView(this);
        info.setText("优先使用手柄马达，手柄不支持时使用平板。仅对映射按键反馈，不读取游戏震动。平板放在支架上可能感觉较弱。");
        panel.addView(info);
        TextView status = new TextView(this);
        status.setText(padState.feedbackStatus());
        addButton(panel, "试一下所选强度", () -> status.setText(padState.testFeedback(level.getSelectedItemPosition()).message));
        panel.addView(status);
        CheckBox timing = new CheckBox(this);
        timing.setText("记录输入时序（进程重启后关闭）");
        timing.setChecked(padState.timingEnabled());
        panel.addView(timing);
        new AlertDialog.Builder(this).setTitle("响应与按键震动").setView(scroll)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) -> padState.setResponse(
                        16 + 8 * segment.getSelectedItemPosition(), 8 * gap.getSelectedItemPosition(),
                        level.getSelectedItemPosition(), timing.isChecked(),
                        rightPositions[right.getSelectedItemPosition()], left.getSelectedItemPosition() == 1,
                        landings[landing.getSelectedItemPosition()], overlap.isChecked())).show();
    }

    private void showStickTuning() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout settings = new LinearLayout(this);
        settings.setOrientation(LinearLayout.VERTICAL);
        int inset = Math.round(24 * getResources().getDisplayMetrics().density);
        settings.setPadding(inset, 0, inset, inset);
        scroll.addView(settings);
        TextView help = new TextView(this);
        help.setText("轻推左杆慢走，推到底跑动。轻推右杆微调视角。回中后若自行移动，可略增对应死区。");
        settings.addView(help);
        float[] current = padState.stickTuning();
        SeekBar left = addStickSlider(settings, "左杆死区", 2, 45, current[0], true);
        SeekBar right = addStickSlider(settings, "右杆死区", 2, 45, current[1], true);
        SeekBar move = addStickSlider(settings, "左杆轻推响应", 50, 200, current[2], false);
        SeekBar look = addStickSlider(settings, "右杆转向速度", 25, 300, current[3], false);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("摇杆手感")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (unused, which) -> padState.setStickTuning(
                        left.getProgress() / 100f, right.getProgress() / 100f,
                        move.getProgress() / 100f, look.getProgress() / 100f))
                .create();
        addButton(settings, "灵敏预设", () -> {
            padState.setStickTuning(0.08f, 0.07f, 1.30f, 1.25f);
            dialog.dismiss();
        });
        addButton(settings, "恢复默认", () -> {
            padState.setStickTuning(PadState.DEFAULT_LEFT_DEADZONE, PadState.DEFAULT_RIGHT_DEADZONE, 1f, 1f);
            dialog.dismiss();
        });
        dialog.show();
    }

    private SeekBar addStickSlider(LinearLayout settings, String title, int min, int max,
                                 float current, boolean percent) {
        TextView label = new TextView(this);
        settings.addView(label);
        SeekBar slider = new SeekBar(this);
        slider.setMin(min);
        slider.setMax(max);
        slider.setProgress(Math.round(current * 100));
        slider.setContentDescription(title);
        settings.addView(slider);
        updateStickLabel(label, title, slider.getProgress(), percent);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                updateStickLabel(label, title, progress, percent);
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        return slider;
    }

    private void updateStickLabel(TextView label, String title, int value, boolean percent) {
        label.setText(title + "  " + (percent ? value + "%"
                : String.format(Locale.ROOT, "%.2f×", value / 100f)));
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void showWorkbench() {
        pageReady = false;
        stateInFlight = false;
        lastPushedState = null;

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

        setContentView(webView);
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
    }
}

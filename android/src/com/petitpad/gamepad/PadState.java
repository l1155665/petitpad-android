package com.petitpad.gamepad;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * PetitPad Android 原生状态与算法引擎（进程单例，MainActivity 与 AccessibilityService 共享）。
 *
 * 与 Windows 桌面端完全对齐：
 * - 全部 20 项《星布谷地》动作目录 + 默认键位 + 组合键（如 LB/L1 + 方向键）
 * - 国产手柄品牌识别并归入 Xbox 布局
 * - ChordResolver 修饰键防误触组合键解析器
 * - DualSense 触控板四向手势 / 分半鼠标模式状态机
 * - SharedPreferences 本地持久化自定义按键与参数
 */
public final class PadState implements InputManager.InputDeviceListener {

    static final String GAME_PACKAGE = "com.miHoYo.Planet";
    private static final int SONY_VID = 0x054C;
    private static final int NINTENDO_VID = 0x057E;
    private static final int MICROSOFT_VID = 0x045E;

    private static final Set<String> VALID_BUTTONS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "south", "east", "west", "north",
            "l1", "r1", "l2", "r2", "l3", "r3",
            "dpad_up", "dpad_down", "dpad_left", "dpad_right",
            "start", "back", "guide", "share", "touchpad"
    )));

    public static final class ActionSpec {
        public final String id;
        public final String name;
        public final String group;
        public final String output;
        public final String keyLabel;
        public final String mode;
        public final String defaultChord;
        /** 默认横屏移动端 HUD 映射归一化坐标 (nx, ny)，用于免 Root 无障碍点击 */
        public final float touchX;
        public final float touchY;

        ActionSpec(String id, String name, String group, String output, String keyLabel,
                   String mode, String defaultChord, float touchX, float touchY) {
            this.id = id;
            this.name = name;
            this.group = group;
            this.output = output;
            this.keyLabel = keyLabel;
            this.mode = mode;
            this.defaultChord = defaultChord;
            this.touchX = touchX;
            this.touchY = touchY;
        }

        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            o.put("group", group);
            o.put("output", output);
            o.put("key_label", keyLabel);
            o.put("mode", mode);
            o.put("default_chord", defaultChord);
            return o;
        }
    }

    public static final class DeviceInfo {
        public final String id;
        public final int inputDeviceId;
        public final int index;
        public final String kind;
        public final String name;
        public final String vendor;
        public final boolean domestic;
        public final String usbId;
        public final String transport;
        final InputDevice inputDevice;

        DeviceInfo(String id, int inputDeviceId, int index, String kind, String name, String vendor,
                   boolean domestic, String usbId, String transport, InputDevice inputDevice) {
            this.id = id;
            this.inputDeviceId = inputDeviceId;
            this.index = index;
            this.kind = kind;
            this.name = name;
            this.vendor = vendor;
            this.domestic = domestic;
            this.usbId = usbId;
            this.transport = transport;
            this.inputDevice = inputDevice;
        }

        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("index", index);
            o.put("kind", kind);
            o.put("name", name);
            o.put("vendor", vendor);
            o.put("domestic", domestic);
            o.put("usb_id", usbId);
            o.put("transport", transport);
            o.put("connected", true);
            o.put("native_hid", "playstation".equals(kind) || "switch".equals(kind));
            o.put("battery", JSONObject.NULL);
            return o;
        }
    }

    public static final class ActionFrame {
        public final Set<String> heldActions;
        public final Set<String> tappedActions;
        public final Set<String> activeModifiers;

        ActionFrame(Set<String> held, Set<String> tapped, Set<String> mods) {
            this.heldActions = held;
            this.tappedActions = tapped;
            this.activeModifiers = mods;
        }
    }

    public static final class TouchpadEvent {
        public final String mode;
        public final boolean modeChanged;
        public final String swipe;
        public final float mouseDx;
        public final float mouseDy;
        public final boolean leftTap;
        public final boolean rightTap;

        TouchpadEvent(String mode, boolean modeChanged, String swipe,
                      float mouseDx, float mouseDy, boolean leftTap, boolean rightTap) {
            this.mode = mode;
            this.modeChanged = modeChanged;
            this.swipe = swipe;
            this.mouseDx = mouseDx;
            this.mouseDy = mouseDy;
            this.leftTap = leftTap;
            this.rightTap = rightTap;
        }
    }

    private static final class BrandRule {
        final String keyword;
        final String kind;
        final String vendor;
        final boolean domestic;

        BrandRule(String keyword, String kind, String vendor, boolean domestic) {
            this.keyword = keyword;
            this.kind = kind;
            this.vendor = vendor;
            this.domestic = domestic;
        }
    }

    private static final List<BrandRule> BRAND_RULES = Arrays.asList(
            new BrandRule("dualsense", "playstation", "Sony", false),
            new BrandRule("dualshock", "playstation", "Sony", false),
            new BrandRule("playstation", "playstation", "Sony", false),
            new BrandRule("wireless controller", "playstation", "Sony", false),
            new BrandRule("switch", "switch", "Nintendo", false),
            new BrandRule("joy-con", "switch", "Nintendo", false),
            new BrandRule("pro controller", "switch", "Nintendo", false),
            new BrandRule("flydigi", "xbox", "飞智 Flydigi", true),
            new BrandRule("飞智", "xbox", "飞智 Flydigi", true),
            new BrandRule("direwolf", "xbox", "飞智 Flydigi", true),
            new BrandRule("冰原狼", "xbox", "飞智 Flydigi", true),
            new BrandRule("vader", "xbox", "飞智 Flydigi", true),
            new BrandRule("黑武士", "xbox", "飞智 Flydigi", true),
            new BrandRule("apex 4", "xbox", "飞智 Flydigi", true),
            new BrandRule("apex 3", "xbox", "飞智 Flydigi", true),
            new BrandRule("八爪鱼", "xbox", "飞智 Flydigi", true),
            new BrandRule("betop", "xbox", "北通 BETOP", true),
            new BrandRule("beitong", "xbox", "北通 BETOP", true),
            new BrandRule("北通", "xbox", "北通 BETOP", true),
            new BrandRule("asura", "xbox", "北通 BETOP", true),
            new BrandRule("gamesir", "xbox", "盖世小鸡 GameSir", true),
            new BrandRule("小鸡", "xbox", "盖世小鸡 GameSir", true),
            new BrandRule("cyclone", "xbox", "盖世小鸡 GameSir", true),
            new BrandRule("kaleid", "xbox", "盖世小鸡 GameSir", true),
            new BrandRule("8bitdo", "xbox", "八位堂 8BitDo", true),
            new BrandRule("八位堂", "xbox", "八位堂 8BitDo", true),
            new BrandRule("bigbigwon", "xbox", "墨将 BIGBIG WON", true),
            new BrandRule("bigbig won", "xbox", "墨将 BIGBIG WON", true),
            new BrandRule("墨将", "xbox", "墨将 BIGBIG WON", true),
            new BrandRule("gulikit", "xbox", "谷粒 GuliKit", true),
            new BrandRule("谷粒", "xbox", "谷粒 GuliKit", true),
            new BrandRule("kingkong", "xbox", "谷粒 GuliKit", true),
            new BrandRule("machenike", "xbox", "雷神 Machenike", true),
            new BrandRule("雷神", "xbox", "雷神 Machenike", true),
            new BrandRule("mobapad", "xbox", "魔派 Mobapad", true),
            new BrandRule("魔派", "xbox", "魔派 Mobapad", true),
            new BrandRule("easysmx", "xbox", "EasySMX 易速马", true),
            new BrandRule("iine", "xbox", "良值 IINE", true),
            new BrandRule("pxn", "xbox", "莱仕达 PXN", true),
            new BrandRule("aolion", "xbox", "澳加狮 Aolion", true),
            new BrandRule("dareu", "xbox", "达尔优 Dareu", true),
            new BrandRule("rapoo", "xbox", "雷柏 Rapoo", true),
            new BrandRule("hori", "xbox", "HORI", false),
            new BrandRule("powera", "xbox", "PowerA", false),
            new BrandRule("logitech", "xbox", "Logitech 罗技", false),
            new BrandRule("razer", "xbox", "Razer 雷蛇", false),
            new BrandRule("xbox", "xbox", "Microsoft", false)
    );

    private static final Map<Integer, String> DOMESTIC_VIDS = new HashMap<>();
    static {
        DOMESTIC_VIDS.put(0x3285, "飞智 Flydigi");
        DOMESTIC_VIDS.put(0x0B43, "飞智 Flydigi");
        DOMESTIC_VIDS.put(0x2F24, "飞智 Flydigi");
        DOMESTIC_VIDS.put(0x37D7, "飞智 Flydigi");
        DOMESTIC_VIDS.put(0x20BC, "北通 BETOP");
        DOMESTIC_VIDS.put(0x1A34, "北通 BETOP");
        DOMESTIC_VIDS.put(0x0E6F, "北通 BETOP");
        DOMESTIC_VIDS.put(0x24C6, "北通 BETOP");
        DOMESTIC_VIDS.put(0x3537, "盖世小鸡 GameSir");
        DOMESTIC_VIDS.put(0x2E24, "盖世小鸡 GameSir");
        DOMESTIC_VIDS.put(0x357B, "盖世小鸡 GameSir");
        DOMESTIC_VIDS.put(0x2DC8, "八位堂 8BitDo");
        DOMESTIC_VIDS.put(0x2563, "八位堂 8BitDo");
        DOMESTIC_VIDS.put(0x352D, "墨将 BIGBIG WON");
        DOMESTIC_VIDS.put(0x31E3, "谷粒 GuliKit");
        DOMESTIC_VIDS.put(0x2345, "雷神 Machenike");
        DOMESTIC_VIDS.put(0x12BD, "EasySMX 易速马");
        DOMESTIC_VIDS.put(0x0079, "国产通用手柄");
    }

    public static final List<ActionSpec> ACTION_CATALOG = Collections.unmodifiableList(Arrays.asList(
            new ActionSpec("use_tool", "使用手持工具", "core", "mouse_left", "鼠标左键", "hold", "r2", 0.88f, 0.78f),
            new ActionSpec("sprint", "冲刺 / 取消冲刺", "core", "mouse_right", "鼠标右键", "tap", "r1", 0.79f, 0.82f),
            new ActionSpec("interact", "交互 / 拾取", "core", "F", "F", "hold", "south", 0.78f, 0.62f),
            new ActionSpec("vault", "翻越（看到黄色提示）", "core", "SPACE", "Space", "hold", "north", 0.89f, 0.58f),
            new ActionSpec("close_ui", "关闭当前界面", "core", "ESC", "Esc", "tap", "east", 0.94f, 0.09f),
            new ActionSpec("slow_walk", "慢走", "core", "LCTRL", "LeftCtrl", "hold", "l3", 0.14f, 0.86f),
            new ActionSpec("meal", "便携餐食", "core", "Z", "Z", "tap", "dpad_down", 0.68f, 0.84f),
            new ActionSpec("show_mouse", "菜单光标（切换）", "core", "LALT", "Alt", "hold", "r3", 0.50f, 0.50f),
            new ActionSpec("stow_tool", "收起工具（平板两次）", "core", "R", "R", "tap", "l1", 0.72f, 0.72f),
            new ActionSpec("tool_wheel", "工具列表（平板按住选格）", "menu", "TAB", "Tab", "hold", "l2", 0.91f, 0.44f),
            new ActionSpec("bag", "背包", "menu", "E", "E", "tap", "west", 0.92f, 0.12f),
            new ActionSpec("phone", "手机", "menu", "ESC", "Esc", "tap", "start", 0.06f, 0.11f),
            new ActionSpec("map", "地图", "menu", "M", "M", "tap", "dpad_up", 0.11f, 0.14f),
            new ActionSpec("camera", "相机", "menu", "C", "C", "tap", "dpad_right", 0.82f, 0.11f),
            new ActionSpec("emote", "表情动作", "menu", "Q", "Q", "tap", "dpad_left", 0.75f, 0.11f),
            new ActionSpec("starbay", "星湾", "menu", "X", "X", "tap", "l1+dpad_up", 0.87f, 0.11f),
            new ActionSpec("guidebook", "生活指南", "menu", "G", "G", "tap", "l1+dpad_down", 0.70f, 0.11f),
            new ActionSpec("lomi_trace", "络米足迹", "menu", "L", "L", "tap", "l1+dpad_left", 0.64f, 0.11f),
            new ActionSpec("memo", "备忘录", "menu", "J", "J", "tap", "l1+dpad_right", 0.58f, 0.11f),
            new ActionSpec("chat", "聊天打字", "menu", "ENTER", "Enter", "tap", "l1+north", 0.14f, 0.92f)
    ));

    private static final Map<String, ActionSpec> ACTIONS_BY_ID = new LinkedHashMap<>();
    static {
        for (ActionSpec spec : ACTION_CATALOG) {
            ACTIONS_BY_ID.put(spec.id, spec);
        }
    }

    private static volatile PadState instance;

    public static PadState getInstance(Context ctx) {
        if (instance == null) {
            synchronized (PadState.class) {
                if (instance == null) {
                    instance = new PadState(ctx.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private final Context appContext;
    private final PadPreferences preferences;

    private boolean enabled = true;
    private boolean captureActive = false;
    private volatile boolean accessibilityRunning = false;
    private boolean gameFocused;

    private final List<DeviceInfo> devices = new ArrayList<>();
    private final Handler deviceHandler;
    private final Runnable rescan = this::scanDevices;
    private InputManager inputManager;
    private String selectedDeviceId = "";

    // 实时输入状态
    private final Set<String> pressedButtons = new HashSet<>();
    private final Set<String> axisButtons = new HashSet<>();
    private float lx = 0f, ly = 0f, rx = 0f, ry = 0f, lt = 0f, rt = 0f;
    private boolean touchActive = false;
    private float touchX = 0f, touchY = 0f;
    private int touchPointerId = -1;
    private final Set<String> activeActions = new HashSet<>();
    private final Set<String> activeModifiers = new HashSet<>();

    // 用户键位与配置
    private final Map<String, String> bindings = new LinkedHashMap<>();
    private final Map<String, String> touchpadSwipes = new LinkedHashMap<>();
    static final float DEFAULT_LEFT_DEADZONE = 0.10f;
    static final float DEFAULT_RIGHT_DEADZONE = 0.09f;
    private float deadzoneLeft = DEFAULT_LEFT_DEADZONE;
    private float deadzoneRight = DEFAULT_RIGHT_DEADZONE;
    private float moveSensitivity = 1f;
    private float sprintThreshold = 0.88f;
    private float triggerThreshold = 0.35f;
    private float triggerRelease = 0.20f;
    private float lookSensitivity = 1.0f;
    private volatile int segmentMs = CameraMotion.DEFAULT_SEGMENT;
    private volatile int gapMs = CameraMotion.DEFAULT_GAP;
    private volatile int rightPercent = CameraMotion.DEFAULT_ANCHOR;
    private volatile boolean leftCenter;
    private volatile int landingMs;
    private volatile boolean overlap;
    private volatile int feedbackLevel = ButtonFeedback.LIGHT;
    private volatile boolean timingEnabled;
    private long lastFeedbackMs = -ButtonFeedback.COOLDOWN_MS;
    private int inputGeneration;
    private volatile String feedbackStatus = "尚未测试";
    private float touchpadSensitivity = 1.0f;
    private boolean invertY = false;
    private boolean nintendoConfirmEast = false;
    private boolean autoAltMouseMode = false;

    private final PadChordResolver chordResolver = new PadChordResolver();

    // Touchpad 状态机
    private String touchpadMode = "gesture";
    private String touchpadLastEvent = "";
    private double touchpadLastEventAt = 0.0;
    private boolean tpPrevClick = false;
    private boolean tpTouching = false;
    private int tpTouchId = -1;
    private float tpStartX = 0f, tpStartY = 0f, tpPrevX = 0f, tpPrevY = 0f;
    private long tpStartTimeMs = 0L;
    private float tpMaxTravel = 0f;
    private boolean tpSwipeFired = false;
    private boolean tpClickedDuringTouch = false;

    private PadState(Context ctx) {
        this.appContext = ctx;
        this.preferences = new PadPreferences(ctx);
        resetDefaultsInMemory();
        preferences.load(bindings, touchpadSwipes, ACTIONS_BY_ID.keySet(), this::loadConfigLocked);
        sanitizeIncompatibleBindings(bindings);
        HandlerThread thread = new HandlerThread("PetitPadDevice");
        thread.start();
        deviceHandler = new Handler(thread.getLooper());
        deviceHandler.post(() -> {
            inputManager = appContext.getSystemService(InputManager.class);
            if (inputManager != null) {
                inputManager.registerInputDeviceListener(this, deviceHandler);
                scanDevices();
            }
        });
    }

    private void resetDefaultsInMemory() {
        bindings.clear();
        for (ActionSpec spec : ACTION_CATALOG) {
            bindings.put(spec.id, spec.defaultChord);
        }
        touchpadSwipes.clear();
        touchpadSwipes.put("up", "map");
        touchpadSwipes.put("down", "camera");
        touchpadSwipes.put("left", "lomi_trace");
        touchpadSwipes.put("right", "memo");
    }

    private void saveToPrefsLocked() {
        try {
            preferences.save(bindings, touchpadSwipes, configToJsonLocked());
        } catch (Exception ignored) {
        }
    }

    private void saveConfigLocked() {
        try {
            preferences.saveConfig(configToJsonLocked());
        } catch (JSONException ignored) {
        }
    }

    public static String normalizeChord(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "";
        }
        String[] parts = raw.split("\\+");
        List<String> clean = new ArrayList<>(2);
        for (String p : parts) {
            String token = p.trim().toLowerCase(Locale.ROOT);
            if (VALID_BUTTONS.contains(token) && !clean.contains(token)) {
                clean.add(token);
                if (clean.size() == 2) {
                    break;
                }
            }
        }
        if (clean.isEmpty()) {
            return "";
        }
        return clean.size() == 1 ? clean.get(0) : (clean.get(0) + "+" + clean.get(1));
    }

    public static String validateBindings(Map<String, String> candidate) {
        Map<String, String> modifierFirstChord = new HashMap<>();
        List<String[]> singles = new ArrayList<>();
        for (Map.Entry<String, String> entry : candidate.entrySet()) {
            String actId = entry.getKey();
            if (!ACTIONS_BY_ID.containsKey(actId)) {
                continue;
            }
            String norm = normalizeChord(entry.getValue());
            if (norm.isEmpty()) {
                continue;
            }
            int plus = norm.indexOf('+');
            if (plus > 0) {
                String mod = norm.substring(0, plus);
                if (!modifierFirstChord.containsKey(mod)) {
                    modifierFirstChord.put(mod, actId);
                }
            } else {
                singles.add(new String[]{actId, norm});
            }
        }
        for (String[] s : singles) {
            String actId = s[0];
            String key = s[1];
            ActionSpec spec = ACTIONS_BY_ID.get(actId);
            if (spec != null && "hold".equals(spec.mode) && modifierFirstChord.containsKey(key)) {
                ActionSpec chordSpec = ACTIONS_BY_ID.get(modifierFirstChord.get(key));
                String chordName = chordSpec != null ? chordSpec.name : modifierFirstChord.get(key);
                return "按键 " + key + " 已用于按住操作「" + spec.name
                        + "」，不能同时作为组合键「" + chordName + "」的修饰键";
            }
        }
        return null;
    }

    public static List<String> sanitizeIncompatibleBindings(Map<String, String> map) {
        List<String> cleared = new ArrayList<>();
        Map<String, List<String>> modifierChords = new HashMap<>();
        Map<String, List<String>> holdSingles = new HashMap<>();

        for (Map.Entry<String, String> entry : map.entrySet()) {
            String actId = entry.getKey();
            ActionSpec spec = ACTIONS_BY_ID.get(actId);
            if (spec == null) {
                continue;
            }
            String norm = normalizeChord(entry.getValue());
            if (norm.isEmpty()) {
                continue;
            }
            int plus = norm.indexOf('+');
            if (plus > 0) {
                String mod = norm.substring(0, plus);
                List<String> list = modifierChords.get(mod);
                if (list == null) {
                    list = new ArrayList<>();
                    modifierChords.put(mod, list);
                }
                list.add(actId);
            } else if ("hold".equals(spec.mode)) {
                List<String> list = holdSingles.get(norm);
                if (list == null) {
                    list = new ArrayList<>();
                    holdSingles.put(norm, list);
                }
                list.add(actId);
            }
        }

        for (Map.Entry<String, List<String>> entry : holdSingles.entrySet()) {
            String btn = entry.getKey();
            List<String> chordIds = modifierChords.get(btn);
            if (chordIds == null || chordIds.isEmpty()) {
                continue;
            }
            boolean allChordsDefault = true;
            for (String cid : chordIds) {
                ActionSpec cSpec = ACTIONS_BY_ID.get(cid);
                String cur = normalizeChord(map.get(cid));
                if (cSpec == null || !cur.equals(cSpec.defaultChord)) {
                    allChordsDefault = false;
                    break;
                }
            }
            List<String> customHolds = new ArrayList<>();
            for (String hid : entry.getValue()) {
                ActionSpec hSpec = ACTIONS_BY_ID.get(hid);
                String cur = normalizeChord(map.get(hid));
                if (hSpec != null && !cur.equals(hSpec.defaultChord)) {
                    customHolds.add(hid);
                }
            }
            if (allChordsDefault && !customHolds.isEmpty()) {
                for (String hid : customHolds) {
                    map.put(hid, "");
                    cleared.add(hid);
                }
            } else {
                for (String cid : chordIds) {
                    map.put(cid, "");
                    cleared.add(cid);
                }
            }
        }
        return cleared;
    }

    public synchronized void setAccessibilityRunning(boolean running) {
        this.accessibilityRunning = running;
        if (!running) {
            clearInputStateLocked();
        }
    }

    public boolean isAccessibilityRunning() {
        return accessibilityRunning;
    }

    synchronized void setGameFocused(boolean focused) {
        if (gameFocused != focused) {
            gameFocused = focused;
            clearInputStateLocked();
            PetitPadAccessibilityService.cancelActiveGesturesIfRunning();
        }
    }

    public synchronized boolean matchesActiveDevice(int eventDeviceId) {
        DeviceInfo active = getActiveDevice();
        return active != null && active.inputDeviceId == eventDeviceId;
    }

    public synchronized boolean canDispatchGestures() {
        return accessibilityRunning
                && enabled
                && !captureActive
                && gameFocused
                && getActiveDevice() != null;
    }

    public synchronized void clearInputState() {
        clearInputStateLocked();
        PetitPadAccessibilityService.cancelActiveGesturesIfRunning();
    }

    private void clearInputStateLocked() {
        inputGeneration++;
        lastFeedbackMs = -ButtonFeedback.COOLDOWN_MS;
        pressedButtons.clear();
        axisButtons.clear();
        lx = 0f;
        ly = 0f;
        rx = 0f;
        ry = 0f;
        lt = 0f;
        rt = 0f;
        touchActive = false;
        touchX = 0f;
        touchY = 0f;
        touchPointerId = -1;
        tpPrevClick = false;
        tpTouching = false;
        tpTouchId = -1;
        tpMaxTravel = 0f;
        tpSwipeFired = false;
        tpClickedDuringTouch = false;
        resetResolverLocked();
    }

    public synchronized boolean isEnabled() {
        return enabled;
    }

    public synchronized boolean isCaptureActive() {
        return captureActive;
    }

    synchronized void setCaptureActive(boolean active) {
        if (captureActive == active) return;
        captureActive = active;
        clearInputStateLocked();
        PetitPadAccessibilityService.cancelActiveGesturesIfRunning();
    }

    synchronized float[] movementAxes() {
        return movementAxes(lx, ly, rx, ry, deadzoneLeft, deadzoneRight,
                moveSensitivity, lookSensitivity, invertY);
    }

    synchronized float[] toolAimAxes() {
        return ToolAim.axes(rx, ry, deadzoneRight);
    }

    synchronized float[] menuAxes() {
        float[] left = ToolAim.axes(lx, ly, deadzoneLeft);
        float[] right = ToolAim.axes(rx, ry, deadzoneRight);
        return new float[]{left[0], left[1], right[0], right[1]};
    }

    synchronized boolean buttonsNeutral() {
        return pressedButtons.isEmpty() && axisButtons.isEmpty();
    }

    static float[] movementAxes(float lx, float ly, float rx, float ry, float deadzoneLeft,
                                float deadzoneRight, float moveSensitivity, float lookSensitivity, boolean invertY) {
        float left = (float) Math.hypot(lx, ly);
        float right = (float) Math.hypot(rx, ry);
        // Lift light input past the virtual joystick's own inner dead zone.
        float move = axisScale(left, deadzoneLeft, 0.34f, 0.70f / moveSensitivity);
        float look = axisScale(right, deadzoneRight, 0.08f, 1.10f) * lookSensitivity;
        return new float[]{lx * move, -ly * move, rx * look, (invertY ? ry : -ry) * look};
    }

    private static float axisScale(float magnitude, float deadzone, float initialResponse, float exponent) {
        if (magnitude <= deadzone) {
            return 0f;
        }
        float travel = (Math.min(magnitude, 1f) - deadzone) / (1f - deadzone);
        return (initialResponse + (1f - initialResponse) * (float) Math.pow(travel, exponent)) / magnitude;
    }

    public synchronized boolean isNintendoConfirmEast() {
        return nintendoConfirmEast;
    }

    public ActionSpec getActionSpec(String id) {
        return ACTIONS_BY_ID.get(id);
    }

    public synchronized DeviceInfo getActiveDevice() {
        if (devices.isEmpty()) {
            return null;
        }
        if (!selectedDeviceId.isEmpty()) {
            for (DeviceInfo d : devices) {
                if (d.id.equals(selectedDeviceId)) {
                    return d;
                }
            }
        }
        return devices.get(0);
    }

    synchronized List<DeviceInfo> listDevices() {
        return new ArrayList<>(devices);
    }

    synchronized boolean hasMultipleDevices() {
        return devices.size() > 1;
    }

    synchronized boolean selectDevice(String id) {
        for (DeviceInfo device : devices) {
            if (device.id.equals(id)) {
                if (!selectedDeviceId.equals(id)) {
                    selectedDeviceId = id;
                    clearInputStateLocked();
                    PetitPadAccessibilityService.cancelActiveGesturesIfRunning();
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public void onInputDeviceAdded(int deviceId) { requestDeviceScan(); }

    @Override
    public void onInputDeviceRemoved(int deviceId) {
        removeDevice(deviceId);
        requestDeviceScan();
    }

    private synchronized void removeDevice(int deviceId) {
        List<DeviceInfo> remaining = new ArrayList<>(devices);
        if (remaining.removeIf(device -> device.inputDeviceId == deviceId)) updateDevices(remaining);
    }

    @Override
    public void onInputDeviceChanged(int deviceId) { requestDeviceScan(); }

    void requestDeviceScan() {
        deviceHandler.removeCallbacks(rescan);
        deviceHandler.post(rescan);
    }

    private void scanDevices() {
        if (inputManager == null) return;
        int[] ids = inputManager.getInputDeviceIds();
        List<InputDevice> candidates = new ArrayList<>();
        Set<String> joystickDescriptors = new HashSet<>();
        for (int devId : ids) {
            InputDevice dev = inputManager.getInputDevice(devId);
            if (dev == null || dev.isVirtual()) {
                continue;
            }
            if (dev.supportsSource(InputDevice.SOURCE_JOYSTICK)) {
                String descriptor = dev.getDescriptor();
                if (descriptor != null && !descriptor.isEmpty()) joystickDescriptors.add(descriptor);
                candidates.add(dev);
            } else if (dev.supportsSource(InputDevice.SOURCE_GAMEPAD)) {
                candidates.add(dev);
            }
        }
        List<DeviceInfo> detected = new ArrayList<>();
        for (InputDevice dev : candidates) {
            // Keep both full controllers even when their descriptors match.
            if (!dev.supportsSource(InputDevice.SOURCE_JOYSTICK)
                    && joystickDescriptors.contains(dev.getDescriptor())) continue;
            int vid = dev.getVendorId();
            int pid = dev.getProductId();
            String rawName = dev.getName() == null ? "" : dev.getName().trim();
            detected.add(classifyDevice(dev, detected.size(), vid, pid, rawName));
        }
        updateDevices(detected);
    }

    private synchronized void updateDevices(List<DeviceInfo> detected) {
        DeviceInfo prevActive = getActiveDevice();
        String prevId = prevActive == null ? "" : prevActive.id;
        devices.clear();
        devices.addAll(detected);
        if (!devices.isEmpty()) {
            boolean found = false;
            for (DeviceInfo d : devices) {
                if (d.id.equals(selectedDeviceId)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                selectedDeviceId = devices.get(0).id;
            }
        } else {
            selectedDeviceId = "";
        }
        DeviceInfo nextActive = getActiveDevice();
        String nextId = nextActive == null ? "" : nextActive.id;
        if (!prevId.equals(nextId) || (prevActive != null && nextActive != null
                && prevActive.inputDeviceId != nextActive.inputDeviceId)) {
            clearInputStateLocked();
            PetitPadAccessibilityService.cancelActiveGesturesIfRunning();
            Log.d("PetitPadTablet", nextActive == null ? "controller disconnected"
                    : "controller detected " + nextActive.usbId);
        }
        PetitPadAccessibilityService.refreshRoutingIfRunning();
    }

    private DeviceInfo classifyDevice(InputDevice dev, int index, int vid, int pid, String rawName) {
        String lower = rawName.toLowerCase(Locale.ROOT);
        String kind = "xbox";
        String vendor = "第三方";
        String displayName = rawName.isEmpty() ? "通用 Xbox 手柄" : rawName;
        boolean domestic = false;
        boolean matched = false;

        for (BrandRule r : BRAND_RULES) {
            if (lower.contains(r.keyword)) {
                kind = r.kind;
                vendor = r.vendor;
                domestic = r.domestic;
                matched = true;
                break;
            }
        }
        if (!matched) {
            if (vid == SONY_VID) {
                kind = "playstation";
                vendor = "Sony";
                if (pid == 0x0CE6) {
                    displayName = "DualSense Wireless Controller";
                } else if (pid == 0x0DF2) {
                    displayName = "DualSense Edge Wireless Controller";
                } else if (pid == 0x05C4 || pid == 0x09CC) {
                    displayName = "DualShock 4 无线控制器";
                }
            } else if (vid == NINTENDO_VID) {
                kind = "switch";
                vendor = "Nintendo";
                if (pid == 0x2009) {
                    displayName = "Nintendo Switch Pro Controller";
                }
            } else if (vid == MICROSOFT_VID) {
                kind = "xbox";
                vendor = "Microsoft";
                if (rawName.isEmpty()) {
                    displayName = "Xbox Wireless Controller";
                }
            } else if (DOMESTIC_VIDS.containsKey(vid)) {
                kind = "xbox";
                vendor = DOMESTIC_VIDS.get(vid);
                domestic = true;
                if (rawName.isEmpty()) {
                    displayName = vendor + " 手柄";
                }
            }
        }

        String usbId = (vid > 0 || pid > 0)
                ? String.format(Locale.ROOT, "%04X:%04X", vid & 0xFFFF, pid & 0xFFFF)
                : "";
        String desc = dev.getDescriptor() == null ? "" : dev.getDescriptor().toLowerCase(Locale.ROOT);
        String transport = (desc.contains("usb") || lower.contains("usb")) ? "android-usb" : "android-bt";

        String id = "android:" + dev.getId();
        return new DeviceInfo(id, dev.getId(), index, kind, displayName, vendor, domestic, usbId, transport, dev);
    }

    int segmentMs() { return segmentMs; }
    int gapMs() { return gapMs; }
    int rightPercent() { return rightPercent; }
    boolean leftCenter() { return leftCenter; }
    int landingMs() { return landingMs; }
    boolean overlap() { return overlap; }
    int feedbackLevel() { return feedbackLevel; }
    String feedbackStatus() { return feedbackStatus; }
    boolean timingEnabled() { return timingEnabled; }

    void traceInput(String stage, long eventMs) {
        if (timingEnabled) Log.d("PetitPadTiming", stage + " t=" + SystemClock.uptimeMillis() + " event=" + eventMs);
    }

    synchronized void setResponse(int segment, int gap, int feedback, boolean timing,
                                  int right, boolean centerLeft, int landing, boolean alternate) {
        rightPercent = CameraMotion.rightAnchor(right);
        leftCenter = centerLeft;
        landingMs = CameraMotion.landing(landing);
        overlap = alternate;
        segmentMs = CameraMotion.segment(segment);
        gapMs = CameraMotion.gap(gap);
        feedbackLevel = Math.max(0, Math.min(ButtonFeedback.STRONG, feedback));
        timingEnabled = timing; // Diagnostic logging is never restored after a process restart.
        saveConfigLocked();
    }

    ButtonFeedback.Result testFeedback(int level) {
        DeviceInfo active = getActiveDevice();
        ButtonFeedback.Result result = ButtonFeedback.send(appContext, active == null ? null : active.inputDevice, level);
        feedbackStatus = result.message;
        return result;
    }

    synchronized void requestButtonFeedback() {
        long now = SystemClock.uptimeMillis();
        if (feedbackLevel == 0 || !canDispatchGestures() || now - lastFeedbackMs < ButtonFeedback.COOLDOWN_MS) return;
        lastFeedbackMs = now;
        int generation = inputGeneration;
        DeviceInfo target = getActiveDevice();
        deviceHandler.post(() -> {
            synchronized (PadState.this) {
                if (generation != inputGeneration || !canDispatchGestures() || !matchesActiveDevice(target.inputDeviceId)
                        || SystemClock.uptimeMillis() - now > 100) return;
            }
            ButtonFeedback.Result result = ButtonFeedback.send(appContext, target.inputDevice, feedbackLevel);
            feedbackStatus = result.message;
            traceInput(result.name(), 0);
        });
    }

    public synchronized void setButtonPressed(String button, boolean down) {
        if (!VALID_BUTTONS.contains(button)) {
            return;
        }
        if (down) {
            pressedButtons.add(button);
        } else {
            pressedButtons.remove(button);
        }
    }

    public synchronized void updateAxes(float lx, float ly, float rx, float ry, float lt, float rt,
                                        float hatX, float hatY) {
        this.lx = clamp(lx, -1f, 1f);
        this.ly = clamp(ly, -1f, 1f);
        this.rx = clamp(rx, -1f, 1f);
        this.ry = clamp(ry, -1f, 1f);
        this.lt = clamp(lt, 0f, 1f);
        this.rt = clamp(rt, 0f, 1f);

        boolean ltPressed = PadMotion.triggerPressed(this.lt, axisButtons.contains("l2"), triggerThreshold, triggerRelease);
        boolean rtPressed = PadMotion.triggerPressed(this.rt, axisButtons.contains("r2"), triggerThreshold, triggerRelease);
        axisButtons.clear();
        if (ltPressed) axisButtons.add("l2");
        if (rtPressed) axisButtons.add("r2");
        if (hatX < -0.5f) axisButtons.add("dpad_left");
        if (hatX > 0.5f) axisButtons.add("dpad_right");
        if (hatY < -0.5f) axisButtons.add("dpad_up");
        if (hatY > 0.5f) axisButtons.add("dpad_down");
    }

    private Set<String> allPressedButtons() {
        Set<String> all = new HashSet<>(pressedButtons);
        all.addAll(axisButtons);
        return all;
    }

    public synchronized void updateTouchpad(boolean active, float x, float y, int pointerId, boolean clicked) {
        this.touchActive = active;
        this.touchX = clamp(x, 0f, 1f);
        this.touchY = clamp(y, 0f, 1f);
        this.touchPointerId = active ? pointerId : -1;
        setButtonPressed("touchpad", clicked);
    }

    synchronized long nextChordDeadline() { return chordResolver.nextDeadline(); }

    public synchronized ActionFrame stepResolver() {
        ActionFrame frame = chordResolver.step(allPressedButtons(), bindings, ACTIONS_BY_ID, SystemClock.uptimeMillis());
        activeActions.clear();
        activeActions.addAll(frame.heldActions);
        activeActions.addAll(frame.tappedActions);
        activeModifiers.clear();
        activeModifiers.addAll(frame.activeModifiers);
        return frame;
    }

    public synchronized TouchpadEvent stepTouchpad() {
        long nowMs = SystemClock.uptimeMillis();
        boolean clicked = pressedButtons.contains("touchpad");
        boolean modeChanged = false;
        if (clicked && !tpPrevClick) {
            touchpadMode = "gesture".equals(touchpadMode) ? "mouse" : "gesture";
            modeChanged = true;
            tpClickedDuringTouch = true;
            tpSwipeFired = true;
            markTouchpad("mode_" + touchpadMode);
        }
        tpPrevClick = clicked;
        if (clicked) {
            tpClickedDuringTouch = true;
        }

        String swipe = "";
        float mdx = 0f, mdy = 0f;
        boolean leftTap = false, rightTap = false;

        if (touchActive) {
            boolean isNew = (!tpTouching) || (touchPointerId != tpTouchId);
            if (isNew) {
                tpTouching = true;
                tpTouchId = touchPointerId;
                tpStartX = touchX;
                tpStartY = touchY;
                tpPrevX = touchX;
                tpPrevY = touchY;
                tpStartTimeMs = nowMs;
                tpMaxTravel = 0f;
                tpSwipeFired = false;
                tpClickedDuringTouch = clicked;
            } else {
                float dxTotal = touchX - tpStartX;
                float dyTotal = touchY - tpStartY;
                float dist = (float) Math.hypot(dxTotal, dyTotal);
                if (dist > tpMaxTravel) {
                    tpMaxTravel = dist;
                }
                if ("gesture".equals(touchpadMode)) {
                    if (!tpSwipeFired && !tpClickedDuringTouch) {
                        if (Math.abs(dxTotal) >= 0.22f || Math.abs(dyTotal) >= 0.22f) {
                            if (Math.abs(dyTotal) >= Math.abs(dxTotal)) {
                                swipe = dyTotal < 0f ? "up" : "down";
                            } else {
                                swipe = dxTotal < 0f ? "left" : "right";
                            }
                            tpSwipeFired = true;
                            markTouchpad("swipe_" + swipe);
                        }
                    }
                } else if (!clicked) {
                    float stepDx = touchX - tpPrevX;
                    float stepDy = touchY - tpPrevY;
                    if (Math.abs(stepDx) < 0.35f && Math.abs(stepDy) < 0.35f) {
                        float scale = 1550f * clamp(touchpadSensitivity, 0.3f, 2.5f);
                        mdx = stepDx * scale;
                        mdy = stepDy * scale * 0.62f;
                    }
                }
                tpPrevX = touchX;
                tpPrevY = touchY;
            }
        } else if (tpTouching) {
            long elapsed = nowMs - tpStartTimeMs;
            if ("mouse".equals(touchpadMode) && !tpClickedDuringTouch && !modeChanged
                    && elapsed <= 250L && tpMaxTravel <= 0.065f) {
                if (tpStartX < 0.5f) {
                    leftTap = true;
                    markTouchpad("tap_left");
                } else {
                    rightTap = true;
                    markTouchpad("tap_right");
                }
            }
            tpTouching = false;
            tpTouchId = -1;
            tpSwipeFired = false;
            tpClickedDuringTouch = false;
        }

        if (!swipe.isEmpty()) {
            String swipeAction = touchpadSwipes.get(swipe);
            if (swipeAction != null && !swipeAction.isEmpty()) {
                activeActions.add(swipeAction);
            }
        }
        return new TouchpadEvent(touchpadMode, modeChanged, swipe, mdx, mdy, leftTap, rightTap);
    }

    public synchronized String getSwipeAction(String direction) {
        String act = touchpadSwipes.get(direction);
        return act == null ? "" : act;
    }

    private void markTouchpad(String label) {
        touchpadLastEvent = label;
        touchpadLastEventAt = System.currentTimeMillis() / 1000.0;
    }

    public synchronized String callApi(String path, String bodyJson) {
        try {
            JSONObject payload = (bodyJson == null || bodyJson.trim().isEmpty())
                    ? new JSONObject()
                    : new JSONObject(bodyJson);

            if ("/api/toggle".equals(path)) {
                enabled = payload.has("enabled") ? payload.optBoolean("enabled", !enabled) : !enabled;
                if (!enabled) {
                    clearInputStateLocked();
                    PetitPadAccessibilityService.cancelActiveGesturesIfRunning();
                }
                PetitPadAccessibilityService.refreshRoutingIfRunning();
                return new JSONObject().put("enabled", enabled).toString();
            }
            if ("/api/config".equals(path)) {
                applyConfigPatchLocked(payload);
                if (!gameFocused) {
                    clearInputStateLocked();
                    PetitPadAccessibilityService.cancelActiveGesturesIfRunning();
                }
                saveToPrefsLocked();
                return new JSONObject().put("config", configToJsonLocked()).toString();
            }
            if ("/api/device".equals(path)) {
                return new JSONObject().put("ok", selectDevice(payload.optString("id", ""))).toString();
            }
            if ("/api/rescan".equals(path)) {
                requestDeviceScan();
                JSONArray arr = new JSONArray();
                for (DeviceInfo d : devices) {
                    arr.put(d.toJson());
                }
                return new JSONObject().put("devices", arr).toString();
            }
            if ("/api/rumble".equals(path)) {
                ButtonFeedback.Result result = testFeedback(feedbackLevel);
                return new JSONObject().put("ok", result.sent()).put("message", result.message).toString();
            }
            if ("/api/bindings".equals(path)) {
                Map<String, String> nextBindings = new LinkedHashMap<>(bindings);
                JSONObject bPatch = payload.optJSONObject("bindings");
                if (bPatch != null) {
                    Iterator<String> it = bPatch.keys();
                    while (it.hasNext()) {
                        String actId = it.next();
                        if (!ACTIONS_BY_ID.containsKey(actId)) {
                            continue;
                        }
                        String norm = normalizeChord(bPatch.optString(actId, ""));
                        if (!norm.isEmpty()) {
                            String identity = PadChordResolver.bindingIdentity(norm);
                            for (Map.Entry<String, String> entry : nextBindings.entrySet()) {
                                if (!entry.getKey().equals(actId)
                                        && identity.equals(PadChordResolver.bindingIdentity(entry.getValue()))) {
                                    entry.setValue("");
                                }
                            }
                        }
                        nextBindings.put(actId, norm);
                    }
                }
                String validationError = validateBindings(nextBindings);
                if (validationError != null) {
                    JSONObject err = bindingsPayloadLocked();
                    err.put("ok", false);
                    err.put("error", validationError);
                    return err.toString();
                }
                bindings.clear();
                bindings.putAll(nextBindings);
                JSONObject sPatch = payload.optJSONObject("touchpad_swipes");
                if (sPatch != null) {
                    for (String dir : new String[]{"up", "down", "left", "right"}) {
                        if (sPatch.has(dir)) {
                            String actId = sPatch.optString(dir, "");
                            if (actId.isEmpty() || ACTIONS_BY_ID.containsKey(actId)) {
                                touchpadSwipes.put(dir, actId);
                            }
                        }
                    }
                }
                resetResolverLocked();
                saveToPrefsLocked();
                return bindingsPayloadLocked().toString();
            }
            if ("/api/bindings/reset".equals(path)) {
                resetDefaultsInMemory();
                resetResolverLocked();
                saveToPrefsLocked();
                return bindingsPayloadLocked().toString();
            }
            if ("/api/touchpad/mode".equals(path)) {
                String mode = payload.optString("mode", "gesture");
                if ("gesture".equals(mode) || "mouse".equals(mode)) {
                    touchpadMode = mode;
                    tpSwipeFired = true;
                    tpClickedDuringTouch = true;
                    markTouchpad("mode_" + mode);
                }
                return new JSONObject().put("mode", touchpadMode).toString();
            }
            if ("/api/capture".equals(path)) {
                setCaptureActive(payload.optBoolean("active", false));
                return new JSONObject().put("capture_active", captureActive).toString();
            }
        } catch (Exception ignored) {
        }
        return "{}";
    }

    private void resetResolverLocked() {
        chordResolver.reset();
        activeActions.clear();
        activeModifiers.clear();
    }

    private void loadConfigLocked(JSONObject config) {
        applyConfigPatchLocked(config);
        segmentMs = CameraMotion.segment(config.optInt("gesture_segment_ms", CameraMotion.DEFAULT_SEGMENT));
        rightPercent = CameraMotion.rightAnchor(config.optInt("look_right_percent", CameraMotion.DEFAULT_ANCHOR));
        leftCenter = config.optBoolean("look_left_center", false);
        landingMs = CameraMotion.landing(config.optInt("look_landing_ms", 0));
        overlap = config.optBoolean("look_overlap", false);
        int timingVersion = config.optInt("look_timing_version", 0);
        gapMs = CameraMotion.migrateGap(config.optInt("look_gap_ms", CameraMotion.DEFAULT_GAP), timingVersion,
                segmentMs, rightPercent, leftCenter, landingMs, overlap);
        feedbackLevel = Math.max(0, Math.min(ButtonFeedback.STRONG, config.optInt("button_feedback", ButtonFeedback.LIGHT)));
        if (config.optInt("stick_tuning_version") < 1) {
            deadzoneLeft = migrateDeadzone(deadzoneLeft, 0.18f, DEFAULT_LEFT_DEADZONE);
            deadzoneRight = migrateDeadzone(deadzoneRight, 0.12f, DEFAULT_RIGHT_DEADZONE);
            saveConfigLocked();
        } else if (timingVersion == 0) {
            saveConfigLocked();
        }
    }

    static float migrateDeadzone(float value, float oldDefault, float newDefault) {
        return value == oldDefault ? newDefault : value;
    }

    synchronized float[] stickTuning() {
        return new float[]{deadzoneLeft, deadzoneRight, moveSensitivity, lookSensitivity};
    }

    synchronized void setStickTuning(float leftDeadzone, float rightDeadzone, float move, float look) {
        deadzoneLeft = leftDeadzone;
        deadzoneRight = rightDeadzone;
        moveSensitivity = move;
        lookSensitivity = look;
        saveToPrefsLocked();
    }

    private void applyConfigPatchLocked(JSONObject patch) {
        if (patch.has("deadzone_left")) {
            deadzoneLeft = clamp((float) patch.optDouble("deadzone_left", deadzoneLeft), 0.02f, 0.45f);
        }
        if (patch.has("deadzone_right")) {
            deadzoneRight = clamp((float) patch.optDouble("deadzone_right", deadzoneRight), 0.02f, 0.45f);
        }
        if (patch.has("sprint_threshold")) {
            sprintThreshold = clamp((float) patch.optDouble("sprint_threshold", sprintThreshold), 0.55f, 0.99f);
        }
        if (patch.has("trigger_threshold")) {
            triggerThreshold = clamp((float) patch.optDouble("trigger_threshold", triggerThreshold), 0.05f, 0.90f);
        }
        if (patch.has("trigger_release")) {
            triggerRelease = clamp((float) patch.optDouble("trigger_release", triggerRelease), 0.01f, 0.85f);
        }
        if (patch.has("look_sensitivity")) {
            lookSensitivity = clamp((float) patch.optDouble("look_sensitivity", lookSensitivity), 0.25f, 3.0f);
        }
        if (patch.has("move_sensitivity")) {
            moveSensitivity = clamp((float) patch.optDouble("move_sensitivity", moveSensitivity), 0.50f, 2.0f);
        }
        if (patch.has("touchpad_sensitivity")) {
            touchpadSensitivity = clamp((float) patch.optDouble("touchpad_sensitivity", touchpadSensitivity), 0.30f, 2.5f);
        }
        if (patch.has("invert_y")) {
            invertY = patch.optBoolean("invert_y", invertY);
        }
        if (patch.has("nintendo_confirm_east")) {
            nintendoConfirmEast = patch.optBoolean("nintendo_confirm_east", nintendoConfirmEast);
        }
        if (patch.has("auto_alt_mouse_mode")) {
            autoAltMouseMode = patch.optBoolean("auto_alt_mouse_mode", autoAltMouseMode);
        }
    }

    private JSONObject configToJsonLocked() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("stick_tuning_version", 1);
        o.put("gesture_segment_ms", segmentMs);
        o.put("look_gap_ms", gapMs);
        o.put("look_timing_version", 1);
        o.put("look_right_percent", rightPercent);
        o.put("look_left_center", leftCenter);
        o.put("look_landing_ms", landingMs);
        o.put("look_overlap", overlap);
        o.put("button_feedback", feedbackLevel);
        o.put("move_sensitivity", round3(moveSensitivity));
        o.put("deadzone_left", round3(deadzoneLeft));
        o.put("deadzone_right", round3(deadzoneRight));
        o.put("sprint_threshold", round3(sprintThreshold));
        o.put("trigger_threshold", round3(triggerThreshold));
        o.put("trigger_release", round3(triggerRelease));
        o.put("look_sensitivity", round3(lookSensitivity));
        o.put("touchpad_sensitivity", round3(touchpadSensitivity));
        o.put("invert_y", invertY);
        o.put("nintendo_confirm_east", nintendoConfirmEast);
        o.put("target_any_window", false);
        o.put("target_package", GAME_PACKAGE);
        o.put("auto_alt_mouse_mode", autoAltMouseMode);
        return o;
    }

    private JSONObject bindingsPayloadLocked() throws JSONException {
        JSONObject bObj = new JSONObject();
        for (Map.Entry<String, String> e : bindings.entrySet()) {
            bObj.put(e.getKey(), e.getValue());
        }
        JSONObject sObj = new JSONObject();
        for (Map.Entry<String, String> e : touchpadSwipes.entrySet()) {
            sObj.put(e.getKey(), e.getValue());
        }
        JSONObject res = new JSONObject();
        res.put("bindings", bObj);
        res.put("touchpad_swipes", sObj);
        return res;
    }

    public synchronized String buildStateJson() {
        try {
            JSONObject root = new JSONObject();
            DeviceInfo active = getActiveDevice();

            root.put("enabled", enabled);
            root.put("device", active == null ? JSONObject.NULL : active.toJson());
            JSONArray devArr = new JSONArray();
            for (DeviceInfo d : devices) {
                devArr.put(d.toJson());
            }
            root.put("devices", devArr);
            root.put("config", configToJsonLocked());

            JSONArray actArr = new JSONArray();
            for (ActionSpec spec : ACTION_CATALOG) {
                actArr.put(spec.toJson());
            }
            root.put("actions", actArr);

            JSONObject bp = bindingsPayloadLocked();
            root.put("bindings", bp.getJSONObject("bindings"));
            root.put("touchpad_swipes", bp.getJSONObject("touchpad_swipes"));

            JSONObject tpObj = new JSONObject();
            tpObj.put("mode", touchpadMode);
            tpObj.put("last_event", touchpadLastEvent);
            tpObj.put("last_event_at", touchpadLastEventAt);
            root.put("touchpad", tpObj);

            JSONObject readObj = new JSONObject();
            readObj.put("connected", active != null);
            JSONArray pressedArr = new JSONArray();
            List<String> sortedPressed = new ArrayList<>(allPressedButtons());
            Collections.sort(sortedPressed);
            for (String p : sortedPressed) {
                pressedArr.put(p);
            }
            readObj.put("pressed", pressedArr);
            readObj.put("left_stick", new JSONArray().put(round3(lx)).put(round3(ly)));
            readObj.put("right_stick", new JSONArray().put(round3(rx)).put(round3(ry)));
            readObj.put("triggers", new JSONArray().put(round3(lt)).put(round3(rt)));
            JSONObject touchObj = new JSONObject();
            touchObj.put("active", touchActive);
            touchObj.put("x", round3(touchX));
            touchObj.put("y", round3(touchY));
            touchObj.put("click", pressedButtons.contains("touchpad"));
            readObj.put("touch", touchObj);
            root.put("reading", readObj);

            JSONArray aa = new JSONArray();
            List<String> sortedAct = new ArrayList<>(activeActions);
            Collections.sort(sortedAct);
            for (String a : sortedAct) {
                aa.put(a);
            }
            root.put("active_actions", aa);

            JSONArray am = new JSONArray();
            for (String m : activeModifiers) {
                am.put(m);
            }
            root.put("active_modifiers", am);

            root.put("capture_active", captureActive);
            root.put("fps", 60);
            root.put("game_running", accessibilityRunning);
            root.put("foreground", accessibilityRunning && gameFocused);
            root.put("is_admin", true);
            root.put("game_elevated", false);
            root.put("uipi_blocked", false);
            root.put("send_ok", accessibilityRunning);
            root.put("android_a11y", accessibilityRunning);
            root.put("android_axes_supported", Build.VERSION.SDK_INT >= 34);
            root.put("android_routing", canDispatchGestures());
            JSONObject nativeObj = new JSONObject();
            nativeObj.put("loaded", NativeCore.isLoaded());
            nativeObj.put("version", NativeCore.version());
            nativeObj.put("last_analysis_us", NativeCore.lastAnalysisUs());
            nativeObj.put("total_analyses", NativeCore.totalAnalyses());
            root.put("native_engine", nativeObj);
            return root.toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    private static float clamp(float v, float lo, float hi) {
        if (!Float.isFinite(v)) return lo <= 0f && hi >= 0f ? 0f : lo;
        return Math.max(lo, Math.min(hi, v));
    }

    private static double round3(float v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}

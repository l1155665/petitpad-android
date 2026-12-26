package com.petitpad.gamepad;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.function.Consumer;

/** Routes the selected controller to the focused game on the tablet's main display. */
public final class PetitPadAccessibilityService extends AccessibilityService {
    private static final String TAG = "PetitPadTablet";
    private static volatile PetitPadAccessibilityService activeService;

    private PadState padState;
    private GameTouchController touches;
    private HandlerThread windowThread;
    private Handler windowHandler;
    private AccessibilityServiceInfo routingInfo;
    private boolean connected;
    private boolean screenOff;
    private boolean windowQueryInFlight;
    private int windowRevision;
    private int focusedWindowId = -1;
    private int targetWindowHint = -1;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Rect gameBounds = new Rect();
    private final Runnable refreshRouting = this::updateRouting;
    private final Runnable resolvePendingChord = () -> {
        if (connected && padState.canDispatchGestures()) updateInput(true);
    };
    private final Runnable resetGestures = () -> {
        mainHandler.removeCallbacks(resolvePendingChord);
        if (touches != null) touches.release();
        updateRouting();
    };
    private final BroadcastReceiver screenEvents = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            screenOff = Intent.ACTION_SCREEN_OFF.equals(intent.getAction());
            mainHandler.post(() -> {
                if (screenOff) {
                    targetWindowHint = -1;
                    invalidateTarget();
                } else {
                    requestTarget();
                }
            });
        }
    };

    static void cancelActiveGesturesIfRunning() {
        PetitPadAccessibilityService service = activeService;
        if (service != null) {
            service.mainHandler.removeCallbacks(service.resetGestures);
            service.mainHandler.post(service.resetGestures);
        }
    }

    static void refreshRoutingIfRunning() {
        PetitPadAccessibilityService service = activeService;
        if (service != null) {
            service.mainHandler.removeCallbacks(service.refreshRouting);
            service.mainHandler.post(service.refreshRouting);
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        if (connected) return;
        connected = true;
        padState = PadState.getInstance(this);
        touches = new GameTouchController(this, mainHandler, padState, this::capturePrompt);
        windowThread = new HandlerThread("PetitPadWindow");
        windowThread.start();
        windowHandler = new Handler(windowThread.getLooper());
        routingInfo = getServiceInfo();
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screenEvents, filter);
        activeService = this;
        padState.setAccessibilityRunning(true);
        padState.requestDeviceScan();
        Log.d(TAG, "accessibility connected");
        requestTarget();
    }

    private void capturePrompt(String action, Consumer<VaultPrompt.Match> result) {
        if (Build.VERSION.SDK_INT < 34 || focusedWindowId < 0 || !padState.canDispatchGestures()) {
            result.accept(VaultPrompt.Match.FAILED);
            return;
        }
        int windowId = focusedWindowId, revision = windowRevision;
        int width = gameBounds.width(), height = gameBounds.height();
        Handler worker = windowHandler;
        takeScreenshotOfWindow(windowId, getMainExecutor(), new TakeScreenshotCallback() {
            @Override public void onSuccess(ScreenshotResult screenshot) {
                HardwareBuffer buffer = screenshot.getHardwareBuffer();
                if (connected && revision == windowRevision && focusedWindowId == windowId
                        && buffer.getWidth() == width && buffer.getHeight() == height
                        && worker.post(() -> {
                            VaultPrompt.Match match = matchPrompt(action, buffer, screenshot);
                            if (NativeCore.isLoaded()) {
                                padState.traceInput("rust-analyze " + action + " "
                                        + NativeCore.lastAnalysisUs() + "us", 0);
                            }
                            mainHandler.post(() -> result.accept(connected && revision == windowRevision
                                    && focusedWindowId == windowId ? match : VaultPrompt.Match.FAILED));
                        })) return;
                buffer.close();
                result.accept(VaultPrompt.Match.FAILED);
            }

            @Override public void onFailure(int errorCode) {
                padState.traceInput(action + "-capture-error " + errorCode, 0);
                // Error 3 = system says the previous screenshot was too recent. Report it
                // separately so the caller can back off instead of treating it as "absent".
                result.accept(errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
                        ? VaultPrompt.Match.RATE_LIMITED : VaultPrompt.Match.FAILED);
            }
        });
    }

    private static VaultPrompt.Match matchPrompt(String action, HardwareBuffer buffer, ScreenshotResult screenshot) {
        Bitmap hardware = null, pixels = null;
        try {
            hardware = Bitmap.wrapHardwareBuffer(buffer, screenshot.getColorSpace());
            if (hardware == null) return VaultPrompt.Match.FAILED;
            pixels = hardware.copy(Bitmap.Config.ARGB_8888, false);
            if (pixels == null) return VaultPrompt.Match.FAILED;
            if (NativeCore.isLoaded()) {
                return NativeCore.analyzeBitmap(pixels, NativeCore.queryModeForAction(action));
            }
            int width = pixels.getWidth(), height = pixels.getHeight();
            switch (action) {
                case "a_press": {
                    DialogChoices.Match dlg = DialogChoices.find(width, height, pixels::getPixel);
                    if (dlg != null && (dlg.size() > 0 || dlg.continueMarker)) return dlg;
                    return InteractPrompt.find(width, height, pixels::getPixel);
                }
                case "close_ui_smart": {
                    TabletMapScreen.Target t = TabletMapScreen.find("map", width, height, pixels::getPixel);
                    if (t == null) return null;
                    if (t.view == TabletMapScreen.View.WORLD) {
                        return new TabletMapScreen.Target(TabletMapScreen.View.WORLD, 0, 0, false);
                    }
                    if (t.view == TabletMapScreen.View.PHONE) {
                        return new TabletMapScreen.Target(TabletMapScreen.View.PHONE, 157, 220, false);
                    }
                    return new TabletMapScreen.Target(TabletMapScreen.View.MAP, 2427, 91, false);
                }
                case "interact": return InteractPrompt.find(width, height, pixels::getPixel);
                case "dialog": return DialogChoices.find(width, height, pixels::getPixel);
                case "map": case "memo": case "guidebook":
                    return TabletMapScreen.find(action, width, height, pixels::getPixel);
                default: return VaultPrompt.find(width, height, pixels::getPixel);
            }
        } catch (RuntimeException e) {
            return VaultPrompt.Match.FAILED;
        } finally {
            if (pixels != null) pixels.recycle();
            if (hardware != null) hardware.recycle();
            buffer.close();
        }
    }

    @Override
    public boolean onUnbind(Intent intent) {
        stopRouting();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        stopRouting();
        super.onDestroy();
    }

    private void stopRouting() {
        if (!connected) return;
        connected = false;
        windowRevision++;
        windowQueryInFlight = false;
        windowHandler.removeCallbacksAndMessages(null);
        windowThread.quitSafely();
        if (activeService == this) activeService = null;
        unregisterReceiver(screenEvents);
        mainHandler.removeCallbacks(resetGestures);
        mainHandler.removeCallbacks(resolvePendingChord);
        mainHandler.removeCallbacks(refreshRouting);
        padState.setGameFocused(false);
        padState.setAccessibilityRunning(false);
        touches.release();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!connected || screenOff) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            CharSequence pkg = event.getPackageName();
            targetWindowHint = pkg != null && PadState.GAME_PACKAGE.contentEquals(pkg)
                    ? event.getWindowId() : -1;
            if (focusedWindowId != targetWindowHint) invalidateTarget();
            requestTarget();
            return;
        }
        if (Build.VERSION.SDK_INT < 28) {
            requestTarget();
            return;
        }
        int change = event.getWindowChanges();
        boolean targetWindow = event.getWindowId() == focusedWindowId;
        if ((targetWindow && (change & AccessibilityEvent.WINDOWS_CHANGE_REMOVED) != 0)
                || (!targetWindow && (change & AccessibilityEvent.WINDOWS_CHANGE_FOCUSED) != 0)) {
            invalidateTarget();
            requestTarget();
        } else if ((change & AccessibilityEvent.WINDOWS_CHANGE_FOCUSED) != 0) {
            windowRevision++;
            requestTarget();
        } else if (targetWindow && (change & AccessibilityEvent.WINDOWS_CHANGE_BOUNDS) != 0) {
            windowRevision++;
            requestTarget();
        }
    }

    private void invalidateTarget() {
        windowRevision++;
        applyTarget(-1, new Rect());
    }

    private void requestTarget() {
        if (!connected || screenOff || windowQueryInFlight) return;
        windowQueryInFlight = true;
        int revision = windowRevision;
        int hint = targetWindowHint;
        Handler worker = windowHandler;
        worker.post(() -> {
            Rect bounds = new Rect();
            int windowId = focusedGameBounds(bounds, hint);
            mainHandler.post(() -> {
                if (!connected || windowHandler != worker) return;
                windowQueryInFlight = false;
                if (screenOff) return;
                if (revision != windowRevision || hint != targetWindowHint) {
                    requestTarget();
                } else {
                    applyTarget(windowId, bounds);
                }
            });
        });
    }

    private void applyTarget(int windowId, Rect bounds) {
        boolean changedWindow = focusedWindowId != windowId;
        focusedWindowId = windowId;
        if (changedWindow || !gameBounds.equals(bounds)) {
            padState.clearInputState();
            touches.release();
            gameBounds.set(bounds);
            touches.setBounds(bounds);
            Log.d(TAG, bounds.isEmpty() ? "game focus left"
                    : "game window " + bounds.left + "," + bounds.top + " " + bounds.width() + "x" + bounds.height());
        }
        padState.setGameFocused(!bounds.isEmpty());
        refreshRoutingIfRunning();
    }

    private int focusedGameBounds(Rect bounds, int hint) {
        if (!getSystemService(PowerManager.class).isInteractive()
                || getSystemService(KeyguardManager.class).isKeyguardLocked()) return -1;
        for (AccessibilityWindowInfo window : getWindows()) {
            if (!window.isFocused() || window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            if (window.getId() != hint || hint < 0) {
                AccessibilityNodeInfo root = window.getRoot();
                CharSequence packageName = root == null ? null : root.getPackageName();
                if (packageName == null || !PadState.GAME_PACKAGE.contentEquals(packageName)) return -1;
            }
            window.getBoundsInScreen(bounds);
            if (bounds.width() <= bounds.height()) bounds.setEmpty();
            return bounds.isEmpty() ? -1 : window.getId();
        }
        return -1;
    }

    private void updateRouting() {
        if (!connected || routingInfo == null) return;
        AccessibilityServiceInfo info = routingInfo;
        boolean route = !screenOff && padState.canDispatchGestures();
        // Changing the input filter can cancel injection. Let the existing pointers lift
        // first. The event handlers already refuse input once canDispatchGestures is false.
        if (!route && touches.hasPendingGesture()) return;
        int flags = route ? info.flags | AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
                : info.flags & ~AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        boolean changed = flags != info.flags;
        info.flags = flags;
        if (Build.VERSION.SDK_INT >= 34) {
            int sources = route ? InputDevice.SOURCE_JOYSTICK : 0;
            if (info.getMotionEventSources() != sources) {
                info.setMotionEventSources(sources);
                changed = true;
            }
        }
        if (changed) {
            setServiceInfo(info);
            Log.d(TAG, route ? "gamepad routing enabled" : "gamepad routing paused");
        }
    }

    @Override
    public void onInterrupt() {
        if (connected) {
            padState.clearInputState();
            touches.release();
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (!connected || screenOff || event == null || !padState.canDispatchGestures()
                || !padState.matchesActiveDevice(event.getDeviceId())) return false;
        if (!event.isFromSource(InputDevice.SOURCE_GAMEPAD) && !event.isFromSource(InputDevice.SOURCE_JOYSTICK)
                && !event.isFromSource(InputDevice.SOURCE_DPAD)) return false;

        String button = mapKeyCodeToButton(event.getKeyCode(), padState);
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (button == null || (!down && event.getAction() != KeyEvent.ACTION_UP)) return false;
        if (event.isCanceled()) {
            padState.clearInputState();
            touches.release();
        } else if (event.getRepeatCount() == 0) {
            padState.traceInput((down ? "key-down " : "key-up ") + button, event.getEventTime());
            padState.setButtonPressed(button, down);
            updateInput(true);
        }
        return true;
    }

    @Override
    public void onMotionEvent(MotionEvent event) {
        if (!connected || screenOff || !padState.canDispatchGestures()) return;
        PadState.DeviceInfo active = padState.getActiveDevice();
        if (active != null && active.inputDeviceId == event.getDeviceId()) {
            padState.traceInput("motion", event.getEventTime());
            PadMotion.readJoystick(event, active.inputDevice, padState, this::updateInput);
        }
    }

    private void updateInput(boolean latest) {
        PadState.ActionFrame frame = padState.stepResolver();
        for (String action : frame.tappedActions) padState.traceInput("tap " + action, 0);
        touches.update(frame, latest);
        if (latest) {
            mainHandler.removeCallbacks(resolvePendingChord);
            long deadline = padState.nextChordDeadline();
            if (deadline != Long.MAX_VALUE) mainHandler.postAtTime(resolvePendingChord, deadline);
        }
    }

    public static String mapKeyCodeToButton(int keyCode, PadState state) {
        PadState.DeviceInfo active = state.getActiveDevice();
        boolean isSwitch = active != null && "switch".equals(active.kind);
        boolean swapSwitchFace = isSwitch && state.isNintendoConfirmEast();

        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_A:
                return swapSwitchFace ? "east" : "south";
            case KeyEvent.KEYCODE_BUTTON_B:
                return swapSwitchFace ? "south" : "east";
            case KeyEvent.KEYCODE_BUTTON_X:
                return swapSwitchFace ? "north" : "west";
            case KeyEvent.KEYCODE_BUTTON_Y:
                return swapSwitchFace ? "west" : "north";
            case KeyEvent.KEYCODE_BUTTON_L1:
                return "l1";
            case KeyEvent.KEYCODE_BUTTON_R1:
                return "r1";
            case KeyEvent.KEYCODE_BUTTON_L2:
                return "l2";
            case KeyEvent.KEYCODE_BUTTON_R2:
                return "r2";
            case KeyEvent.KEYCODE_BUTTON_THUMBL:
                return "l3";
            case KeyEvent.KEYCODE_BUTTON_THUMBR:
                return "r3";
            case KeyEvent.KEYCODE_BUTTON_START:
                return "start";
            case KeyEvent.KEYCODE_BUTTON_SELECT:
            case KeyEvent.KEYCODE_BACK:
                return keyCode == KeyEvent.KEYCODE_BUTTON_SELECT ? "back" : null;
            case KeyEvent.KEYCODE_BUTTON_MODE:
                return "guide";
            case KeyEvent.KEYCODE_DPAD_UP:
                return "dpad_up";
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return "dpad_down";
            case KeyEvent.KEYCODE_DPAD_LEFT:
                return "dpad_left";
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                return "dpad_right";
            case KeyEvent.KEYCODE_BUTTON_1:
            case KeyEvent.KEYCODE_BUTTON_14:
                return "touchpad";
            case KeyEvent.KEYCODE_MEDIA_RECORD:
            case KeyEvent.KEYCODE_BUTTON_13:
                return "share";
            default:
                return null;
        }
    }
}

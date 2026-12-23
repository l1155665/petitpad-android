package com.petitpad.gamepad;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;
import android.view.InputDevice;

/** Feedback for mapped button edges only. Never reads game vibration data. */
final class ButtonFeedback {
    static final int LIGHT = 1;
    static final int STRONG = 2;
    static final int COOLDOWN_MS = 45;
    enum Result {
        OFF("按键震动已关闭"), CONTROLLER("已请求手柄震动"), TABLET("已请求平板震动"),
        BLOCKED("平板触摸振动已关闭，请在系统设置中查看触感反馈"),
        UNAVAILABLE("手柄和平板均未提供可用马达"), FAILED("系统未接受震动请求");
        final String message;
        Result(String message) { this.message = message; }
        boolean sent() { return this == CONTROLLER || this == TABLET; }
    }

    interface Output { Result pulse(int level); }

    static Result route(int level, Output controller, Output tablet) {
        if (level <= 0) return Result.OFF;
        Result first = controller.pulse(level);
        if (first == Result.CONTROLLER) return first;
        Result second = tablet.pulse(level);
        return second == Result.UNAVAILABLE && first == Result.FAILED ? first : second;
    }

    static Result send(Context context, InputDevice device, int level) {
        return route(level, strength -> {
            if (device == null) return Result.UNAVAILABLE;
            try {
                if (Build.VERSION.SDK_INT >= 31) {
                    VibratorManager manager = device.getVibratorManager();
                    if (manager != null) {
                        for (int id : manager.getVibratorIds()) {
                            Vibrator motor = manager.getVibrator(id);
                            if (motor != null && motor.hasVibrator()) return pulse(motor, strength, true);
                        }
                    }
                }
                return pulse(device.getVibrator(), strength, true);
            } catch (RuntimeException ex) { return Result.FAILED; }
        }, strength -> {
            try {
                if (Settings.System.getInt(context.getContentResolver(),
                        Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return Result.BLOCKED;
                return pulse(context.getSystemService(Vibrator.class), strength, false);
            } catch (RuntimeException ex) { return Result.FAILED; }
        });
    }

    private static Result pulse(Vibrator motor, int level, boolean controller) {
        if (motor == null || !motor.hasVibrator()) return Result.UNAVAILABLE;
        boolean strong = level == STRONG;
        long ms = controller ? (strong ? 52 : 30) : (strong ? 22 : 12);
        int amplitude = motor.hasAmplitudeControl() ? (strong ? 158 : 72) : VibrationEffect.DEFAULT_AMPLITUDE;
        VibrationEffect effect = VibrationEffect.createOneShot(ms, amplitude);
        if (Build.VERSION.SDK_INT >= 33) {
            int usage = controller ? VibrationAttributes.USAGE_HARDWARE_FEEDBACK : VibrationAttributes.USAGE_TOUCH;
            motor.vibrate(effect, VibrationAttributes.createForUsage(usage));
        } else {
            motor.vibrate(effect, new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build());
        }
        return controller ? Result.CONTROLLER : Result.TABLET;
    }
}

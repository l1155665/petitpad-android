package com.petitpad.gamepad;

import android.view.InputDevice;
import android.view.MotionEvent;

final class PadMotion {
    static boolean readJoystick(MotionEvent event, InputDevice device, PadState state) {
        return readJoystick(event, device, state, null);
    }

    interface SampleConsumer { void accept(boolean latest); }

    static boolean readJoystick(MotionEvent event, InputDevice device, PadState state, SampleConsumer onSample) {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK)
                || event.getActionMasked() != MotionEvent.ACTION_MOVE) {
            return false;
        }

        int source = event.getSource();
        boolean hasZPair = bipolar(device.getMotionRange(MotionEvent.AXIS_Z, source))
                && bipolar(device.getMotionRange(MotionEvent.AXIS_RZ, source));
        int rightX = hasZPair ? MotionEvent.AXIS_Z : MotionEvent.AXIS_RX;
        int rightY = hasZPair ? MotionEvent.AXIS_RZ : MotionEvent.AXIS_RY;
        if (onSample != null) {
            long cutoff = event.getEventTime() - 60;
            for (int i = 0; i < event.getHistorySize(); i++) {
                if (event.getHistoricalEventTime(i) < cutoff) continue;
                applySample(event, device, state, rightX, rightY, i);
                onSample.accept(false);
            }
        }
        applySample(event, device, state, rightX, rightY, -1);
        if (onSample != null) onSample.accept(true);
        return true;
    }

    private static boolean bipolar(InputDevice.MotionRange range) {
        return range != null && range.getMin() < 0f && range.getMax() > 0f;
    }

    private static void applySample(MotionEvent event, InputDevice device, PadState state,
                                    int rightX, int rightY, int history) {
        state.updateAxes(centered(event, device, MotionEvent.AXIS_X, history),
                -centered(event, device, MotionEvent.AXIS_Y, history),
                centered(event, device, rightX, history), -centered(event, device, rightY, history),
                Math.max(trigger(event, device, MotionEvent.AXIS_LTRIGGER, history),
                        trigger(event, device, MotionEvent.AXIS_BRAKE, history)),
                Math.max(trigger(event, device, MotionEvent.AXIS_RTRIGGER, history),
                        trigger(event, device, MotionEvent.AXIS_GAS, history)),
                value(event, MotionEvent.AXIS_HAT_X, history), value(event, MotionEvent.AXIS_HAT_Y, history));
    }

    private static float value(MotionEvent event, int axis, int history) {
        return history < 0 ? event.getAxisValue(axis) : event.getHistoricalAxisValue(axis, history);
    }

    private static float centered(MotionEvent event, InputDevice device, int axis, int history) {
        InputDevice.MotionRange range = device.getMotionRange(axis, event.getSource());
        if (range == null) return 0f;
        // PadState applies one radial dead zone after combining the two axes.
        return centerAxisValue(value(event, axis, history), range.getMin(), range.getMax());
    }

    private static float trigger(MotionEvent event, InputDevice device, int axis, int history) {
        InputDevice.MotionRange range = device.getMotionRange(axis, event.getSource());
        return range == null ? 0f : triggerValue(value(event, axis, history), range.getMin(), range.getMax());
    }

    static float triggerValue(float value, float minimum, float maximum) {
        if (!Float.isFinite(value) || maximum <= minimum) return 0f;
        return Math.max(0f, Math.min(1f, (value - minimum) / (maximum - minimum)));
    }

    static boolean triggerPressed(float value, boolean pressed, float activation, float release) {
        return pressed ? value > Math.min(release, activation - 0.02f) : value >= activation;
    }

    static float centerAxisValue(float value, float minimum, float maximum) {
        if (!Float.isFinite(value)) return 0f;
        float limit = value < 0f ? -minimum : maximum;
        if (limit <= 0f) return 0f;
        return Math.max(-1f, Math.min(1f, value / limit));
    }
}

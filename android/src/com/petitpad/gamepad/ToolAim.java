package com.petitpad.gamepad;

/** Selects the use of the right stick and moves the held tool contact. */
final class ToolAim {
    static final String ACTION = "use_tool";
    private static final float AIM_START = 0.15f;
    private enum Phase { IDLE, ARMED, AIMING, CAMERA }

    private Phase phase = Phase.IDLE;
    private boolean held;
    private boolean waitForRelease;
    private boolean waitForCenter;
    private boolean rightWasIntentional;

    void update(boolean held, float x, float y) {
        boolean centered = x == 0f && y == 0f;
        boolean intentional = Math.hypot(x, y) >= AIM_START;
        if (!held) {
            waitForRelease = false;
            if (active()) waitForCenter = true;
            phase = Phase.IDLE;
        } else if (!waitForRelease) {
            if (phase == Phase.IDLE) phase = rightWasIntentional && !waitForCenter ? Phase.CAMERA : Phase.ARMED;
            if (phase == Phase.ARMED && intentional) phase = Phase.AIMING;
        }
        if (centered) waitForCenter = false;
        rightWasIntentional = intentional || (rightWasIntentional && !centered);
        this.held = held;
    }

    void interrupt() {
        if (held) waitForRelease = true;
        if (active()) waitForCenter = true;
        phase = Phase.IDLE;
        rightWasIntentional = false;
    }

    boolean active() { return phase == Phase.AIMING; }

    boolean hasToolPriority() { return phase == Phase.ARMED || active(); }

    boolean blocksTool() { return waitForRelease; }

    boolean blocksCamera() { return hasToolPriority() || waitForCenter; }

    static final class Drag {
        private static final double QUIET_ZONE = 0.03;
        private static final double OUTER_RING = 0.60;
        private static final long MAX_STEP_MS = 48;

        private final int left, top, right, bottom, shortSide;
        private double x, y;
        private long lastMs;
        private boolean started;

        Drag(int x, int y, int left, int top, int right, int bottom, long nowMs) {
            this.x = x;
            this.y = y;
            this.left = left;
            this.top = top;
            this.right = right - 1;
            this.bottom = bottom - 1;
            shortSide = Math.min(right - left, bottom - top);
            lastMs = nowMs;
        }

        void advance(float axisX, float axisY, long nowMs) {
            long elapsed = Math.max(0, Math.min(MAX_STEP_MS, nowMs - lastMs));
            lastMs = nowMs;
            double magnitude = Math.hypot(axisX, axisY);
            if (!Double.isFinite(magnitude) || magnitude <= QUIET_ZONE) return;

            double strength = (Math.min(magnitude, 1.0) - QUIET_ZONE) / (1.0 - QUIET_ZONE);
            double outer = Math.max(0.0, (strength - OUTER_RING) / (1.0 - OUTER_RING));
            double distance = shortSide * (0.16 * strength + 0.32 * outer * outer) * elapsed / 1000.0;
            if (!started) {
                // Take up the game's touch drag threshold once, at the start of aiming.
                distance += shortSide * 0.04 * strength;
                started = true;
            }
            // Keep the fractional position, with no accumulated travel beyond an edge.
            x = Math.max(left, Math.min(right, x + distance * axisX / magnitude));
            y = Math.max(top, Math.min(bottom, y + distance * axisY / magnitude));
        }

        int x() { return (int) Math.round(x); }

        int y() { return (int) Math.round(y); }
    }

    static float[] axes(float x, float y, float deadzone) {
        if (!Float.isFinite(x) || !Float.isFinite(y)) return new float[2];
        float magnitude = (float) Math.hypot(x, y);
        if (magnitude <= deadzone) return new float[2];
        float scale = (Math.min(1f, magnitude) - deadzone) / ((1f - deadzone) * magnitude);
        return new float[]{x * scale, -y * scale};
    }
}

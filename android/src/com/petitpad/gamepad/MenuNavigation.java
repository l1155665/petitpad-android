package com.petitpad.gamepad;

/** Screen cursor and deliberate, one-shot menu swipes. Coordinates are screen pixels. */
final class MenuNavigation {
    private int left, top, right, bottom;
    private double x, y;
    private long lastMs;
    private boolean swipeArmed;

    static final class Swipe {
        final int x, y, endX, endY;
        Swipe(int x, int y, int endX, int endY) {
            this.x = x;
            this.y = y;
            this.endX = endX;
            this.endY = endY;
        }
    }

    void start(int left, int top, int right, int bottom, long now) {
        this.left = left;
        this.top = top;
        this.right = right - 1;
        this.bottom = bottom - 1;
        x = left + (right - left) * 0.5;
        y = top + (bottom - top) * 0.5;
        lastMs = now;
        swipeArmed = false;
    }

    void move(float dx, float dy, long now) {
        double elapsed = Math.max(0, Math.min(48, now - lastMs)) / 1000.0;
        lastMs = now;
        double magnitude = Math.min(1, Math.hypot(dx, dy));
        if (magnitude == 0) return;
        // Slow at light deflection, traverse the entire screen at full push.
        double speed = (bottom - top) * (0.16 + 1.05 * magnitude * magnitude);
        x = clamp(x + dx * speed * elapsed, left, right);
        y = clamp(y + dy * speed * elapsed, top, bottom);
    }

    void step(int dx, int dy) {
        double distance = (bottom - top) * 0.045;
        x = clamp(x + dx * distance, left, right);
        y = clamp(y + dy * distance, top, bottom);
    }

    Swipe swipe(float dx, float dy) {
        double magnitude = Math.hypot(dx, dy);
        if (magnitude < 0.20) {
            swipeArmed = true;
            return null;
        }
        if (!swipeArmed || magnitude < 0.55) return null;
        swipeArmed = false;
        // Pick a single dominant direction. A neutral sample is required before
        // the next swipe. Start exactly where the player positioned the cursor.
        int sx = x(), sy = y();
        int distance = (int) ((bottom - top) * 0.44);
        int ex = sx, ey = sy;
        if (Math.abs(dx) >= Math.abs(dy)) ex = (int) clamp(sx + Math.signum(dx) * distance, left + 8, right - 8);
        else ey = (int) clamp(sy + Math.signum(dy) * distance, top + 8, bottom - 8);
        if (Math.hypot(ex - sx, ey - sy) < 32) return null;
        return new Swipe(sx, sy, ex, ey);
    }

    int x() { return (int) Math.round(x); }
    int y() { return (int) Math.round(y); }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}

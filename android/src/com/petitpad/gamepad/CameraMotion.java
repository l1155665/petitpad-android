package com.petitpad.gamepad;

/** One planned drag at a time. Coordinates are relative to the game window. */
final class CameraMotion {
    static final int DEFAULT_SEGMENT = 16;
    static final int DEFAULT_GAP = 32;
    static final int DEFAULT_ANCHOR = 45;
    static final int RELEASE_MS = 2;
    private float carryX, carryY, prevX, prevY;
    private long previousEnd;
    int startX, startY, endX, endY;
    boolean lift;

    static int segment(int ms) {
        return ms == 24 || ms == 32 ? ms : DEFAULT_SEGMENT;
    }

    static int gap(int ms) {
        return ms >= 0 && ms <= 40 && ms % 8 == 0 ? ms : DEFAULT_GAP;
    }

    static int migrateGap(int savedGap, int timingVersion, int segment, int rightAnchor,
                          boolean leftCenter, int landing, boolean overlap) {
        if (timingVersion == 0 && savedGap == 8 && segment == DEFAULT_SEGMENT
                && rightAnchor == DEFAULT_ANCHOR && !leftCenter && landing == 0 && !overlap) {
            return DEFAULT_GAP;
        }
        return gap(savedGap);
    }

    static int rightAnchor(int percent) {
        return percent == 52 || percent == 60 ? percent : DEFAULT_ANCHOR;
    }

    static int landing(int ms) {
        return ms == 8 || ms == 16 || ms == 33 ? ms : 0;
    }

    void land(int width, int height, float x, float y, int right, boolean leftCenter,
              int duration, long now) {
        reset();
        startX = endX = Math.round(width * anchor(x, y, .60f, rightAnchor(right) / 100f, leftCenter ? .60f : .74f));
        startY = endY = Math.round(height * anchor(y, x, .52f, .28f, .69f));
        previousEnd = now + duration;
    }

    void reset() {
        carryX = carryY = 0;
        previousEnd = 0;
        lift = false;
    }

    void plan(int width, int height, float x, float y, boolean continuing, int px, int py,
              int duration, long now) {
        plan(width, height, x, y, continuing, px, py, duration, now, DEFAULT_ANCHOR, false);
    }

    void plan(int width, int height, float x, float y, boolean continuing, int px, int py,
              int duration, long now, int rightPercent, boolean leftCenter) {
        if (continuing) {
            startX = px;
            startY = py;
        } else {
            land(width, height, x, y, rightPercent, leftCenter, 0, now);
        }
        long overhead = continuing ? Math.max(0L, Math.min(4L, now - previousEnd)) : 0L;
        previousEnd = now + duration;
        // 0.3.9 moved 2.4% of the short side per 32 ms. Do not catch up large stalls.
        float scale = Math.min(width, height) * .024f * (duration + overhead) / 32f;
        float dx = x * scale, dy = y * scale;
        if (dx * prevX <= 0) carryX = 0;
        if (dy * prevY <= 0) carryY = 0;
        prevX = dx;
        prevY = dy;
        float sx = dx + carryX, sy = dy + carryY;
        int mx = Math.round(sx), my = Math.round(sy);
        carryX = sx - mx;
        carryY = sy - my;
        int left = Math.round(width * .42f), right = Math.round(width * .77f);
        int top = Math.round(height * .24f), bottom = Math.round(height * .73f);
        endX = Math.max(left, Math.min(right, startX + mx));
        endY = Math.max(top, Math.min(bottom, startY + my));
        // The controller chooses whether to release or overlap at this edge.
        lift = endX + dx >= right || endX + dx <= left || endY + dy >= bottom || endY + dy <= top;
    }

    private static float anchor(float axis, float other, float center, float low, float high) {
        if (Math.abs(axis) < .45f * Math.abs(other) || axis == 0) return center;
        return axis > 0 ? low : high;
    }
}

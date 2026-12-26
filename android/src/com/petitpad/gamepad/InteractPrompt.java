package com.petitpad.gamepad;

/** Finds the world interaction capsule independently of its translated label. */
final class InteractPrompt {
    private static final int BACK = 0x352e2a;
    private static final int LABEL = 0xfffad9;

    static VaultPrompt.Match find(int width, int height, VaultPrompt.Pixels pixels) {
        if (!GameHud.usesTabletLayout(width, height)) return null;
        float sx = width / 2560f, sy = height / 1600f;
        for (int y = 980; y <= 1020; y += 4) {
            for (int x = 1570; x <= 1626; x += 4) {
                if (capsule(pixels, sx, sy, x, y)) {
                    return new VaultPrompt.Match(x / 2560f, y / 1600f);
                }
            }
        }
        return null;
    }

    private static boolean capsule(VaultPrompt.Pixels pixels, float sx, float sy, int x, int y) {
        // Two rails, clean right half, and curved ends reject other dark UI panels.
        for (int dx = -180; dx <= 180; dx += 60) {
            if (!near(sample(pixels, sx, sy, x + dx, y - 49), BACK, 8)
                    || !near(sample(pixels, sx, sy, x + dx, y + 49), BACK, 8)) return false;
        }
        if (!near(sample(pixels, sx, sy, x - 222, y), BACK, 8)
                || !near(sample(pixels, sx, sy, x + 222, y), BACK, 8)
                || !near(sample(pixels, sx, sy, x + 130, y), BACK, 8)
                || near(sample(pixels, sx, sy, x - 240, y - 52), BACK, 8)
                || near(sample(pixels, sx, sy, x + 240, y + 52), BACK, 8)
                || near(sample(pixels, sx, sy, x, y - 65), BACK, 8)
                || near(sample(pixels, sx, sy, x, y + 65), BACK, 8)) return false;
        int labelPixels = 0;
        for (int dy = -24; dy <= 24; dy += 4) {
            for (int dx = -174; dx <= 100; dx += 4) {
                if (near(sample(pixels, sx, sy, x + dx, y + dy), LABEL, 26)) labelPixels++;
            }
        }
        return labelPixels >= 28;
    }

    private static int sample(VaultPrompt.Pixels pixels, float sx, float sy, int x, int y) {
        return pixels.rgbAt(Math.round(x * sx), Math.round(y * sy));
    }

    private static boolean near(int rgb, int color, int tolerance) {
        return Math.abs((rgb >> 16 & 255) - (color >> 16 & 255)) <= tolerance
                && Math.abs((rgb >> 8 & 255) - (color >> 8 & 255)) <= tolerance
                && Math.abs((rgb & 255) - (color & 255)) <= tolerance;
    }
}

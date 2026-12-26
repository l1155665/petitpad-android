package com.petitpad.gamepad;

/** Recognizes the vault circle measured on the 2560 × 1600 tablet HUD. */
final class VaultPrompt {
    interface Pixels { int rgbAt(int x, int y); }

    static class Match {
        /** Capture failed (system error, stale window, buffer mismatch, parse error): unreadable. */
        static final Match FAILED = new Match(-1f, -1f);
        /** System refused the screenshot because the previous one was too recent (error code 3). */
        static final Match RATE_LIMITED = new Match(-1f, -1f);

        final float x, y;
        Match(float x, float y) { this.x = x; this.y = y; }

        static boolean unreadable(Match match) {
            return match == FAILED || match == RATE_LIMITED;
        }
    }

    private static final int[][] RING = {
        {-104, 0}, {104, 0}, {0, -104}, {0, 104},
        {-74, -74}, {74, -74}, {-74, 74}, {74, 74}
    };
    private static final int[][] FILL = {
        {-66, 0}, {65, 0}, {0, -75}, {0, 76},
        {-61, -43}, {59, -49}, {-60, 45}, {58, 47}
    };
    private static final int[][] GLYPH = {
        {-11, -46}, {10, -44}, {14, -30}, {10, 0},
        {15, 9}, {-12, 38}, {-19, 45}, {37, 39}
    };

    static Match find(int width, int height, Pixels pixels) {
        if (!GameHud.usesTabletLayout(width, height)) return null;
        float scale = height / 1600f;
        int originX = Math.round(width * (1994f / 2560f));
        int originY = Math.round(height * (994f / 1600f));
        int best = 21, closest = Integer.MAX_VALUE;
        Match match = null;
        // Search the calibrated area for the ring, solid fill and glyph.
        for (int y = -48; y <= 48; y += 8) {
            for (int x = -64; x <= 64; x += 8) {
                int cx = originX + Math.round(x * scale), cy = originY + Math.round(y * scale);
                int ring = count(pixels, cx, cy, scale, RING, 0xe4c622, 29);
                if (ring < 7) continue;
                int fill = count(pixels, cx, cy, scale, FILL, 0xb89119, 28);
                if (fill < 7) continue;
                int glyph = count(pixels, cx, cy, scale, GLYPH, 0xebe7d7, 34);
                if (glyph < 7) continue;
                int score = ring + fill + glyph, distance = Math.abs(x) + Math.abs(y);
                if (score < best || (score == best && distance >= closest)) continue;
                best = score;
                closest = distance;
                match = new Match(cx / (float) width, cy / (float) height);
            }
        }
        return match;
    }

    private static int count(Pixels pixels, int cx, int cy, float scale,
                             int[][] points, int color, int tolerance) {
        int matches = 0;
        for (int[] point : points) {
            int rgb = pixels.rgbAt(cx + Math.round(point[0] * scale), cy + Math.round(point[1] * scale));
            if (Math.abs((rgb >> 16 & 255) - (color >> 16 & 255)) <= tolerance
                    && Math.abs((rgb >> 8 & 255) - (color >> 8 & 255)) <= tolerance
                    && Math.abs((rgb & 255) - (color & 255)) <= tolerance) matches++;
        }
        return matches;
    }
}

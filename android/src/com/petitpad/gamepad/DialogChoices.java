package com.petitpad.gamepad;

import java.util.ArrayList;
import java.util.List;

/**
 * Recognizes the tablet's NPC dialogue screen and its selectable choice rows.
 *
 * Measured on TB321FU (2560x1600): the dialogue is a cream paper bubble across
 * the lower middle with a small yellow continue marker at the bottom centre.
 * Choice rows, when the game shows them, are dark rounded capsules stacked in
 * the right-hand column, each with pale lettering (same geometry as the Windows
 * upstream dialogue detector). A plain dialogue without choices has only the
 * paper bubble and marker, which is how the controller tells "ordinary talk"
 * from "choose one".
 *
 * Coordinates are fractions of the game window, normalised the same way as
 * VaultPrompt / InteractPrompt / TabletMapScreen.
 */
final class DialogChoices {
    /** One selectable row: normalised centre plus its pixel band. */
    static final class Row {
        final float x, y;
        final int top, bottom, left, right;
        Row(float x, float y, int top, int bottom, int left, int right) {
            this.x = x; this.y = y; this.top = top; this.bottom = bottom;
            this.left = left; this.right = right;
        }
    }

    static final class Match extends VaultPrompt.Match {
        final List<Row> rows;
        final boolean continueMarker;
        final float markerX, markerY;
        Match(List<Row> rows, boolean continueMarker) {
            this(rows, continueMarker, 0.5f, 1573f / 1600f);
        }
        Match(List<Row> rows, boolean continueMarker, float markerX, float markerY) {
            super(rows.isEmpty() ? 0.5f : rows.get(0).x, rows.isEmpty() ? 0.5f : rows.get(0).y);
            this.rows = rows; this.continueMarker = continueMarker;
            this.markerX = markerX; this.markerY = markerY;
        }
        int size() { return rows.size(); }
    }

    private DialogChoices() { }

    /** Same paper test as the Windows upstream dialogue detector. */
    private static boolean paper(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        return r >= 222 && g >= 220 && b >= 183 && b <= 224 && r - b >= 12 && r - b <= 36;
    }

    private static boolean choiceBody(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        return r >= 30 && r <= 95 && r - g >= 2 && r - g <= 17 && g - b >= 1 && g - b <= 15;
    }

    private static boolean lettering(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        return r >= 150 && g >= 140 && b >= 110 && r - g >= -5 && r - g <= 32 && g - b >= 0;
    }

    /**
     * Yellow continue indicator under the dialogue text (bottom centre).
     * Returns its centre as {x, y} in 2560x1600 pixels, or null when absent.
     */
    private static float[] continueMarker(int width, int height, VaultPrompt.Pixels px) {
        float sx = width / 2560f, sy = height / 1600f;
        int count = 0, sumX = 0, sumY = 0;
        for (int y = 1545; y <= 1595; y += 2) {
            for (int x = 1240; x <= 1330; x += 2) {
                int rgb = px.rgbAt(Math.round(x * sx), Math.round(y * sy));
                int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
                if (r >= 205 && g >= 165 && g - b >= 45 && r - g >= 8 && r - g <= 44) {
                    count++; sumX += x; sumY += y;
                }
            }
        }
        if (count < 10) return null;
        return new float[]{(float) sumX / count, (float) sumY / count};
    }

    /** Paper bubble present (samples across the lower dialogue box). */
    private static boolean paperBubble(int width, int height, VaultPrompt.Pixels px) {
        int hits = 0;
        float[] xs = {0.32f, 0.43f, 0.54f, 0.65f, 0.70f};
        // y .81 sits on the speaker tab/text on the measured tablet layout.
        float[] ys = {0.84f, 0.89f, 0.93f};
        for (float fx : xs) {
            for (float fy : ys) {
                if (paper(px.rgbAt(Math.round(fx * width), Math.round(fy * height)))) hits++;
            }
        }
        return hits >= 10;
    }

    private static void addGroup(List<int[]> groups, int start, int end, int w) {
        if (end - start < 2) return;
        if (!groups.isEmpty()) {
            int[] last = groups.get(groups.size() - 1);
            if (start - last[1] <= Math.round(w * 0.095f)) {
                last[1] = end; last[2] += end - start; return;
            }
        }
        groups.add(new int[]{start, end, end - start});
    }

    /**
     * Returns null when the screen is not a dialogue. A dialogue match has rows
     * (>= 1) when choices are visible, or zero rows with continueMarker when the
     * screen is ordinary talk.
     */
    static Match find(int width, int height, VaultPrompt.Pixels px) {
        if (!GameHud.usesTabletLayout(width, height)) return null;
        if (!paperBubble(width, height, px)) return null;
        float[] markerPoint = continueMarker(width, height, px);
        boolean marker = markerPoint != null;
        float sx = width / 2560f, sy = height / 1600f;
        int w = 2560, h = 1600;
        int x0 = Math.round(0.60f * w), x1 = Math.round(0.89f * w);
        int y0 = Math.round(0.29f * h), y1 = Math.round(0.73f * h);

        // Per scan line: the widest candidate dark capsule run group in the column.
        boolean[] has = new boolean[(y1 - y0) / 2 + 1];
        int[] leftEdge = new int[has.length], rightEdge = new int[has.length];
        for (int y = y0; y <= y1; y += 2) {
            List<int[]> groups = new ArrayList<>();
            int runStart = -1, lastEnd = -1;
            for (int x = x0; x <= x1; x++) {
                if (choiceBody(px.rgbAt(Math.round(x * sx), Math.round(y * sy)))) {
                    if (runStart < 0) runStart = x;
                    lastEnd = x;
                } else if (runStart >= 0 && x - lastEnd > Math.round(w * 0.02f)) {
                    addGroup(groups, runStart, lastEnd, w);
                    runStart = -1;
                }
            }
            if (runStart >= 0) addGroup(groups, runStart, lastEnd, w);
            int bestL = 0, bestR = 0, bestCount = 0;
            for (int[] gr : groups) {
                if (gr[1] - gr[0] >= w * 0.078f && gr[1] - gr[0] <= w * 0.24f
                        && gr[2] >= (gr[1] - gr[0]) * 0.28f && gr[2] > bestCount) {
                    bestCount = gr[2]; bestL = gr[0]; bestR = gr[1];
                }
            }
            if (bestCount > 0) {
                int idx = (y - y0) / 2;
                has[idx] = true; leftEdge[idx] = bestL; rightEdge[idx] = bestR;
            }
        }
        // Group consecutive candidate scan lines into bands.
        List<int[]> bands = new ArrayList<>();
        int bs = -1;
        for (int i = 0; i <= has.length; i++) {
            boolean on = i < has.length && has[i];
            if (on && bs < 0) bs = i;
            if (!on && bs >= 0) { bands.add(new int[]{bs, i - 1}); bs = -1; }
        }
        List<Row> rows = new ArrayList<>();
        List<Float> centers = new ArrayList<>();
        for (int[] band : bands) {
            int a = y0 + band[0] * 2, b = y0 + band[1] * 2;
            if (b - a < h * 0.026f || b - a > h * 0.075f) continue;
            long sumL = 0, sumR = 0; int n = 0;
            for (int i = band[0]; i <= band[1]; i++) {
                if (!has[i]) continue;
                sumL += leftEdge[i]; sumR += rightEdge[i]; n++;
            }
            if (n == 0) continue;
            int l = (int) (sumL / n), r = (int) (sumR / n);
            if (r - l < w * 0.078f || r - l > w * 0.24f) continue;
            int letters = 0;
            for (int y = a; y <= b; y += 2) {
                for (int x = l; x <= r; x += 2) {
                    if (lettering(px.rgbAt(Math.round(x * sx), Math.round(y * sy)))) letters++;
                }
            }
            if (letters < w * 0.012f) continue;
            float cx = (l + r) / 2f / w;
            centers.add(cx);
            rows.add(new Row(cx, (a + b) / 2f / h, a, b, l, r));
        }
        // All choices share one column.
        if (rows.size() >= 2) {
            float c0 = centers.get(0);
            for (float c : centers) if (Math.abs(c - c0) > 0.085f) return null;
        }
        if (rows.isEmpty() && !marker) return null;
        return marker
                ? new Match(rows, true, markerPoint[0] / 2560f, markerPoint[1] / 1600f)
                : new Match(rows, false);
    }
}

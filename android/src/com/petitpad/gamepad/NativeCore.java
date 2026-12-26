package com.petitpad.gamepad;

import android.graphics.Bitmap;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * JNI facade to `libpetitpad_core.so` (Rust 0.4.0 core & zero-allocation vision engine).
 *
 * Automatically falls back cleanly when running on a desktop JVM without the
 * ARM64 native library loaded (e.g. `PadRegression.java` / `AuditCases.java`).
 */
final class NativeCore {
    static final int QUERY_A_PRESS = 0;
    static final int QUERY_CLOSE_UI_SMART = 1;
    static final int QUERY_INTERACT = 2;
    static final int QUERY_VAULT = 3;
    static final int QUERY_DIALOG = 4;
    static final int QUERY_MAP = 5;
    static final int QUERY_MEMO = 6;
    static final int QUERY_GUIDEBOOK = 7;

    static final int RES_NONE = 0;
    static final int RES_FAILED = -1;
    static final int RES_RATE_LIMITED = -2;
    static final int RES_INTERACT = 1;
    static final int RES_VAULT = 2;
    static final int RES_DIALOG_CHOICES = 3;
    static final int RES_DIALOG_CONTINUE = 4;
    static final int RES_SKIP_WORLD = 5;
    static final int RES_CLOSE_PHONE = 6;
    static final int RES_CLOSE_MAP = 7;
    static final int RES_CLOSE_UI_DEFAULT = 8;
    static final int RES_MAP_WORLD = 9;
    static final int RES_MAP_PHONE_ICON = 10;
    static final int RES_MAP_PHONE_CLOSE = 11;
    static final int RES_MAP_OPEN = 12;

    static final int WATCHDOG_PRESENT = 0;
    static final int WATCHDOG_ABSENT = 1;
    static final int WATCHDOG_MOVED = 2;
    static final int WATCHDOG_UNREADABLE = 3;
    static final int WATCHDOG_RATE_LIMITED = 4;

    private static final float FP_SCALE = 1_000_000f;
    private static final boolean LOADED;
    private static final String VERSION;
    private static final AtomicLong LAST_ANALYSIS_US = new AtomicLong(0);
    private static final AtomicLong TOTAL_ANALYSES = new AtomicLong(0);

    // Reused on the single window worker thread; reallocated only when resolution changes.
    private static ByteBuffer sharedRgbaBuffer;
    private static int sharedBufferBytes;

    static {
        boolean ok = false;
        String ver = "0.4.0-java-fallback";
        try {
            System.loadLibrary("petitpad_core");
            String v = nativeGetVersion();
            if (v != null && !v.isEmpty()) {
                ver = v;
                ok = true;
            }
        } catch (Throwable ignored) {
            ok = false;
        }
        LOADED = ok;
        VERSION = ver;
    }

    private NativeCore() {}

    static boolean isLoaded() {
        return LOADED;
    }

    static String version() {
        return VERSION;
    }

    static long lastAnalysisUs() {
        return LAST_ANALYSIS_US.get();
    }

    static long totalAnalyses() {
        return TOTAL_ANALYSES.get();
    }

    static String runSelfTest() {
        if (!LOADED) {
            return "{\"version\":\"" + VERSION + "\",\"loaded\":false,\"passed\":0,\"total\":0}";
        }
        try {
            String res = nativeSelfTest();
            return res != null ? res : "{\"version\":\"" + VERSION + "\",\"error\":\"null\"}";
        } catch (Throwable t) {
            return "{\"version\":\"" + VERSION + "\",\"error\":\"exception\"}";
        }
    }

    static synchronized ByteBuffer copyBitmapToDirectRgba(Bitmap bitmap) {
        int needed = bitmap.getByteCount();
        if (sharedRgbaBuffer == null || sharedBufferBytes != needed) {
            sharedRgbaBuffer = ByteBuffer.allocateDirect(needed);
            sharedBufferBytes = needed;
        }
        sharedRgbaBuffer.clear();
        bitmap.copyPixelsToBuffer(sharedRgbaBuffer);
        sharedRgbaBuffer.flip();
        return sharedRgbaBuffer;
    }

    /**
     * Single-frame Rust analysis. Returns a `VaultPrompt.Match` subclass carrying
     * the exact result (Interact, DialogChoices, CloseTarget, MapTarget, etc.).
     */
    static VaultPrompt.Match analyzeBitmap(Bitmap bitmap, int queryMode) {
        if (!LOADED || bitmap == null) {
            return null;
        }
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        ByteBuffer buf = copyBitmapToDirectRgba(bitmap);
        int[] res = nativeAnalyzeFrame(buf, width, height, queryMode);
        if (res == null || res.length < 6) {
            return VaultPrompt.Match.FAILED;
        }
        LAST_ANALYSIS_US.set(Math.max(0, res[4]));
        TOTAL_ANALYSES.incrementAndGet();
        return decodeMatch(res);
    }

    static VaultPrompt.Match decodeMatch(int[] res) {
        int kind = res[0];
        float x = res[1] / FP_SCALE;
        float y = res[2] / FP_SCALE;
        boolean flag = res[3] != 0;
        switch (kind) {
            case RES_NONE:
                return null;
            case RES_FAILED:
                return VaultPrompt.Match.FAILED;
            case RES_RATE_LIMITED:
                return VaultPrompt.Match.RATE_LIMITED;
            case RES_INTERACT:
            case RES_VAULT:
                return new VaultPrompt.Match(x, y);
            case RES_DIALOG_CHOICES: {
                int count = Math.min(5, Math.max(0, res[5]));
                List<DialogChoices.Row> rows = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    int base = 6 + i * 6;
                    if (base + 5 < res.length) {
                        rows.add(new DialogChoices.Row(
                                res[base] / FP_SCALE,
                                res[base + 1] / FP_SCALE,
                                res[base + 2],
                                res[base + 3],
                                res[base + 4],
                                res[base + 5]
                        ));
                    }
                }
                return new DialogChoices.Match(rows, flag, x, y);
            }
            case RES_DIALOG_CONTINUE:
                return new DialogChoices.Match(new ArrayList<>(), true, x, y);
            case RES_SKIP_WORLD:
                return new TabletMapScreen.Target(TabletMapScreen.View.WORLD, 0, 0, false);
            case RES_CLOSE_PHONE:
                return new TabletMapScreen.Target(TabletMapScreen.View.PHONE,
                        Math.round(x * 2560f), Math.round(y * 1600f), false);
            case RES_CLOSE_MAP:
                return new TabletMapScreen.Target(TabletMapScreen.View.MAP,
                        Math.round(x * 2560f), Math.round(y * 1600f), false);
            case RES_CLOSE_UI_DEFAULT:
                return null;
            case RES_MAP_WORLD:
                return new TabletMapScreen.Target(TabletMapScreen.View.WORLD,
                        Math.round(x * 2560f), Math.round(y * 1600f), false);
            case RES_MAP_PHONE_ICON:
                return new TabletMapScreen.Target(TabletMapScreen.View.PHONE,
                        Math.round(x * 2560f), Math.round(y * 1600f), true);
            case RES_MAP_PHONE_CLOSE:
                return new TabletMapScreen.Target(TabletMapScreen.View.PHONE,
                        Math.round(x * 2560f), Math.round(y * 1600f), false);
            case RES_MAP_OPEN:
                return new TabletMapScreen.Target(TabletMapScreen.View.MAP,
                        Math.round(x * 2560f), Math.round(y * 1600f), false);
            default:
                return null;
        }
    }

    static int queryModeForAction(String action) {
        if (action == null) return QUERY_VAULT;
        switch (action) {
            case "a_press": return QUERY_A_PRESS;
            case "close_ui_smart": return QUERY_CLOSE_UI_SMART;
            case "interact": return QUERY_INTERACT;
            case "dialog": return QUERY_DIALOG;
            case "map": return QUERY_MAP;
            case "memo": return QUERY_MEMO;
            case "guidebook": return QUERY_GUIDEBOOK;
            default: return QUERY_VAULT;
        }
    }

    static int[] planCamera(int width, int height, float x, float y, boolean continuing,
                            int px, int py, int duration, long nowMs, int rightPercent, boolean leftCenter) {
        if (!LOADED) return null;
        return nativePlanCamera(width, height, x, y, continuing, px, py, duration, nowMs, rightPercent, leftCenter);
    }

    static int[] toolAimStep(boolean held, float x, float y, int dragX, int dragY,
                             int left, int top, int right, int bottom, long lastMs, long nowMs) {
        if (!LOADED) return null;
        return nativeToolAimStep(held, x, y, dragX, dragY, left, top, right, bottom, lastMs, nowMs);
    }

    static int[] menuMove(int left, int top, int right, int bottom, float dx, float dy, long nowMs) {
        if (!LOADED) return null;
        return nativeMenuMove(left, top, right, bottom, dx, dy, nowMs);
    }

    static long[] watchdogEval(boolean active, float holdX, float holdY, int misses,
                               long firstMissAt, long unreadableSince, long intervalMs,
                               int outcomeCode, long nowMs) {
        if (!LOADED) return null;
        return nativeWatchdogEval(active, holdX, holdY, misses, firstMissAt, unreadableSince,
                intervalMs, outcomeCode, nowMs);
    }

    private static native String nativeGetVersion();
    private static native String nativeSelfTest();
    private static native int[] nativeAnalyzeFrame(ByteBuffer rgbaDirect, int width, int height, int queryMode);
    private static native int[] nativePlanCamera(int width, int height, float x, float y, boolean continuing,
                                                 int px, int py, int duration, long nowMs,
                                                 int rightPercent, boolean leftCenter);
    private static native int[] nativeToolAimStep(boolean held, float x, float y, int dragX, int dragY,
                                                  int left, int top, int right, int bottom,
                                                  long lastMs, long nowMs);
    private static native int[] nativeMenuMove(int left, int top, int right, int bottom,
                                               float dx, float dy, long nowMs);
    private static native long[] nativeWatchdogEval(boolean active, float holdX, float holdY, int misses,
                                                    long firstMissAt, long unreadableSince, long intervalMs,
                                                    int outcomeCode, long nowMs);
}

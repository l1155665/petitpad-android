"""Run the original Android planner/resolver against deterministic Java test doubles."""

import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile


HERE = Path(__file__).resolve().parent
SOURCE = HERE.parent / "src/com/petitpad/gamepad"
PACKAGE = "com/petitpad/gamepad"
STUBS = {
    "android/graphics/PointF.java": """
        package android.graphics;
        public class PointF {
            public final float x, y;
            public PointF(float x, float y) { this.x = x; this.y = y; }
            public boolean equals(Object other) { return other instanceof PointF p && p.x == x && p.y == y; }
            public String toString() { return x + "," + y; }
        }
    """,
    "android/graphics/Rect.java": """
        package android.graphics;
        public class Rect {
            public int left, top, right, bottom;
            public Rect() {}
            public Rect(int l, int t, int r, int b) { left=l; top=t; right=r; bottom=b; }
            public void set(Rect r) { left=r.left; top=r.top; right=r.right; bottom=r.bottom; }
            public int width() { return right-left; }
            public int height() { return bottom-top; }
            public boolean isEmpty() { return width() <= 0 || height() <= 0; }
        }
    """,
    "android/graphics/Path.java": """
        package android.graphics;
        import java.util.*;
        public class Path {
            public final List<PointF> points = new ArrayList<>();
            public void moveTo(float x, float y) { points.add(new PointF(x, y)); }
            public void lineTo(float x, float y) { points.add(new PointF(x, y)); }
        }
    """,
    "android/os/Handler.java": """
        package android.os;
        public class Handler {
            private final java.util.Map<Runnable, Long> pending = new java.util.LinkedHashMap<>();
            public void removeCallbacks(Runnable r) { pending.remove(r); }
            public boolean postDelayed(Runnable r, long delay) {
                pending.put(r, SystemClock.uptimeMillis() + delay);
                return true;
            }
            public void runDue() {
                for (var entry : new java.util.ArrayList<>(pending.entrySet())) {
                    if (entry.getValue() <= SystemClock.uptimeMillis() && pending.remove(entry.getKey()) != null) {
                        entry.getKey().run();
                    }
                }
            }
        }
    """,
    "android/os/SystemClock.java": """
        package android.os;
        public class SystemClock {
            public static long time;
            public static long uptimeMillis() { return time; }
        }
    """,
    "android/util/Log.java": """
        package android.util;
        public class Log { public static int d(String tag, String text) { return 0; } }
    """,
    "android/accessibilityservice/GestureDescription.java": """
        package android.accessibilityservice;
        import android.graphics.Path;
        import java.util.*;
        public class GestureDescription {
            public final List<StrokeDescription> strokes;
            GestureDescription(List<StrokeDescription> strokes) { this.strokes = List.copyOf(strokes); }
            public static int getMaxStrokeCount() { return 20; }
            public static class Builder {
                private final List<StrokeDescription> strokes = new ArrayList<>();
                public Builder addStroke(StrokeDescription stroke) { strokes.add(stroke); return this; }
                public GestureDescription build() { return new GestureDescription(strokes); }
            }
            public static class StrokeDescription {
                public final Path path;
                public final boolean keep;
                public final StrokeDescription previous;
                public StrokeDescription(Path p, long start, long duration) { this(p, start, duration, false); }
                public StrokeDescription(Path p, long start, long duration, boolean keep) { this(p, keep, null); }
                private StrokeDescription(Path p, boolean keep, StrokeDescription previous) {
                    path=p; this.keep=keep; this.previous=previous;
                }
                public StrokeDescription continueStroke(Path p, long start, long duration, boolean keep) {
                    return new StrokeDescription(p, keep, this);
                }
            }
        }
    """,
    "android/accessibilityservice/AccessibilityService.java": """
        package android.accessibilityservice;
        import android.os.Handler;
        import java.util.*;
        public class AccessibilityService {
            public final List<GestureDescription> dispatched = new ArrayList<>();
            private GestureResultCallback pending;
            public static class GestureResultCallback {
                public void onCompleted(GestureDescription g) {}
                public void onCancelled(GestureDescription g) {}
            }
            public boolean dispatchGesture(GestureDescription g, GestureResultCallback cb, Handler h) {
                if (pending != null) throw new IllegalStateException("more than one pending gesture");
                dispatched.add(g); pending=cb; return true;
            }
            public void complete() {
                var callback = Objects.requireNonNull(pending);
                pending=null;
                callback.onCompleted(dispatched.get(dispatched.size()-1));
            }
            public boolean pendingGesture() { return pending != null; }
        }
    """,
    f"{PACKAGE}/MenuNavigation.java": """
        package com.petitpad.gamepad;
        final class MenuNavigation {
            static final class Swipe { int x,y,endX,endY; }
            void start(int l,int t,int r,int b,long now) {}
            void move(float x,float y,long now) {}
            void step(int x,int y) {}
            Swipe swipe(float x,float y) { return null; }
            int x() { return 0; }
            int y() { return 0; }
        }
    """,
    f"{PACKAGE}/MenuOverlay.java": """
        package com.petitpad.gamepad;
        import android.accessibilityservice.AccessibilityService;
        import android.graphics.Rect;
        final class MenuOverlay {
            static boolean visible;
            static int cursorX, cursorY;
            static String mode = "";
            static int dialogLeft, dialogTop, dialogRight, dialogBottom;
            MenuOverlay(AccessibilityService s) { visible = false; }
            boolean pointer(Rect b,int x,int y,boolean ready) {
                visible=true; cursorX=x; cursorY=y; mode="pointer"; return true;
            }
            boolean tools(Rect b,int x,int y,boolean selected) {
                visible=true; cursorX=x; cursorY=y; mode="tools"; return true;
            }
            boolean dialog(Rect b,int l,int t,int r,int d) {
                visible=true; mode="dialog";
                dialogLeft=l; dialogTop=t; dialogRight=r; dialogBottom=d;
                cursorX=(l+r)/2; cursorY=(t+d)/2; return true;
            }
            void hide() { visible=false; }
        }
    """,
    f"{PACKAGE}/PetitPadAccessibilityService.java": """
        package com.petitpad.gamepad;
        final class PetitPadAccessibilityService {
            static void refreshRoutingIfRunning() {}
        }
    """,
    f"{PACKAGE}/NativeCore.java": """
        package com.petitpad.gamepad;
        final class NativeCore {
            static final int WATCHDOG_PRESENT = 0;
            static final int WATCHDOG_ABSENT = 1;
            static final int WATCHDOG_MOVED = 2;
            static final int WATCHDOG_UNREADABLE = 3;
            static final int WATCHDOG_RATE_LIMITED = 4;
            static boolean isLoaded() { return false; }
            static long[] watchdogEval(boolean active, float hx, float hy, int misses,
                                       long firstMiss, long unreadableSince, long interval,
                                       int outcome, long now) { return null; }
        }
    """,
}


def between(source, start, end):
    first = source.index(start)
    return source[first:source.index(end, first + len(start))]


def state_shim(source):
    original = (source / "PadState.java").read_text(encoding="utf-8")
    buttons = re.search(r"private static final Set<String> VALID_BUTTONS =.*?;", original, re.S)[0]
    catalog = re.search(r"public static final List<ActionSpec> ACTION_CATALOG =.*?\)\);", original, re.S)[0]
    return """
        package com.petitpad.gamepad;
        import java.util.*;
        import android.os.SystemClock;
        final class PadState {
    """ + buttons + catalog + """
        static final Map<String, ActionSpec> ACTIONS_BY_ID = new LinkedHashMap<>();
        static { for (var action : ACTION_CATALOG) ACTIONS_BY_ID.put(action.id, action); }
        final Map<String, String> bindings = new LinkedHashMap<>();
        final PadChordResolver chordResolver = new PadChordResolver();
        final Set<String> pressedButtons = new HashSet<>(), axisButtons = new HashSet<>();
        final Set<String> activeActions = new HashSet<>(), activeModifiers = new HashSet<>();
        private float lx, ly, rx, ry, lt, rt;
        private float triggerThreshold = 0.35f, triggerRelease = 0.20f;
        boolean allowed = true;
        PadState() { for (var action : ACTION_CATALOG) bindings.put(action.id, action.defaultChord); }
        static final class ActionSpec {
            final String id, name, mode, defaultChord;
            final float touchX, touchY;
            ActionSpec(String id, String name, String group, String output, String keyLabel,
                       String mode, String chord, float x, float y) {
                this.id=id; this.name=name; this.mode=mode; defaultChord=chord; touchX=x; touchY=y;
            }
        }
        boolean canDispatchGestures() { return allowed; }
        float[] menuAxes() {
            float[] left = ToolAim.axes(lx, ly, 0.10f);
            float[] right = ToolAim.axes(rx, ry, 0.09f);
            return new float[]{left[0], left[1], right[0], right[1]};
        }
        boolean buttonsNeutral() { return pressedButtons.isEmpty() && axisButtons.isEmpty(); }
        void clearInputState() {
            pressedButtons.clear(); axisButtons.clear(); chordResolver.reset();
            lx=ly=rx=ry=lt=rt=0;
        }
        static final java.util.List<String> traces = new java.util.ArrayList<>();
        void traceInput(String message, long time) { traces.add(message); }
        void requestButtonFeedback() {}
        int segmentMs() { return 16; }
        int gapMs() { return 32; }
        int landingMs() { return 0; }
        int rightPercent() { return 45; }
        boolean overlap() { return false; }
        boolean leftCenter() { return false; }
        float[] toolAimAxes() { return ToolAim.axes(rx, ry, 0.09f); }
        float[] movementAxes() { return movementAxes(lx, ly, rx, ry, 0.10f, 0.09f, 1f, 1f, false); }
    """ + "\n".join([
        between(original, "    public static final class ActionFrame", "    public static final class TouchpadEvent"),
        between(original, "    public static String normalizeChord", "    public static List<String> sanitize"),
        between(original, "    static float[] movementAxes", "    public synchronized boolean isNintendoConfirmEast"),
        between(original, "    public ActionSpec getActionSpec", "    public synchronized DeviceInfo getActiveDevice"),
        between(original, "    public synchronized void setButtonPressed", "    public synchronized void updateTouchpad"),
        between(original, "    public synchronized ActionFrame stepResolver", "    public synchronized TouchpadEvent stepTouchpad"),
        between(original, "    private static float clamp", "    private static double round3"),
    ]) + "\n}"


def main():
    args = sys.argv[1:]
    source = SOURCE
    if args[:1] == ["--source"]:
        if len(args) < 2:
            raise SystemExit("Usage: gesture_regression.py [--source SOURCE_ROOT] [--trajectory | CASE ...]")
        source = Path(args[1]).resolve() / "android/src/com/petitpad/gamepad"
        args = args[2:]
    jdk_bin = Path(os.environ["AUDIT_JDK_BIN"]) if "AUDIT_JDK_BIN" in os.environ else None
    javac = str(jdk_bin / "javac.exe") if jdk_bin else shutil.which("javac")
    java = str(jdk_bin / "java.exe") if jdk_bin else shutil.which("java")
    ecj = os.environ.get("AUDIT_ECJ_JAR")
    if not java or (not javac and not ecj):
        raise SystemExit("JDK 17+ required. Set AUDIT_JDK_BIN or put java and javac on PATH.")
    compiler = [java, "-jar", ecj] if ecj else [javac]
    with tempfile.TemporaryDirectory(dir=HERE, prefix="java-test-") as directory:
        scratch = Path(directory)
        sources = dict(STUBS)
        navigation = source / "MenuNavigation.java"
        if navigation.exists():
            sources.pop(f"{PACKAGE}/MenuNavigation.java")
        sources[f"{PACKAGE}/PadState.java"] = state_shim(source)
        motion = (source / "PadMotion.java").read_text(encoding="utf-8")
        sources[f"{PACKAGE}/PadMotion.java"] = (
            "package com.petitpad.gamepad; final class PadMotion {\n"
            + between(motion, "    static boolean triggerPressed", "    static float centerAxisValue")
            + "}"
        )
        files = []
        for name, content in sources.items():
            path = scratch / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding="utf-8")
            files.append(path)
        files.extend(source / f"{name}.java" for name in
                     ("PadChordResolver", "GameTouchController", "GameHud", "CameraMotion", "ToolAim"))
        if (source / "VaultPrompt.java").is_file():
            files.append(source / "VaultPrompt.java")
        if (source / "TabletMapScreen.java").is_file():
            files.append(source / "TabletMapScreen.java")
        if (source / "InteractPrompt.java").is_file():
            files.append(source / "InteractPrompt.java")
        if (source / "DialogChoices.java").is_file():
            files.append(source / "DialogChoices.java")
        if navigation.exists():
            files.append(navigation)
        files.append(HERE / "AuditCases.java")
        subprocess.run([*compiler, "-source", "17", "-target", "17", "-encoding", "UTF-8",
                        "-d", scratch, *files], check=True)
        # Optional real-capture fixtures for the dialogue detector test. When
        # the folder is absent the case reports SKIP instead of failing.
        fixtures_env = os.environ.get("DIALOG_FIXTURES")
        if fixtures_env:
            fixtures = Path(fixtures_env).resolve()
        else:
            candidate = (HERE.parents[2] / "evidence").resolve()
            fixtures = candidate if candidate.is_dir() else Path("")
        return subprocess.run([java, f"-Ddialog.fixtures={fixtures}", "-cp", scratch,
                               "com.petitpad.gamepad.AuditCases", *args]).returncode


if __name__ == "__main__":
    sys.exit(main())

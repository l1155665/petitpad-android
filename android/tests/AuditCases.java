package com.petitpad.gamepad;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription.StrokeDescription;
import android.graphics.PointF;
import android.graphics.Rect;
import android.os.Handler;
import android.os.SystemClock;
import java.util.*;

public final class AuditCases {
    private static final PointF TOOL = new PointF(2260, 1203);

    private static final class Rig {
        final PadState state = new PadState();
        final AccessibilityService sink = new AccessibilityService();
        final Handler handler = new Handler();
        final GameTouchController touch = new GameTouchController(sink, handler, state);
        Rig() { touch.setBounds(new Rect(0, 0, 2560, 1600)); }
        PadState.ActionFrame sample(long time, float lx, float rx, float rt, boolean latest) {
            return sample(time, lx, rx, 0, rt, latest);
        }
        PadState.ActionFrame sample(long time, float lx, float rx, float ry, float rt, boolean latest) {
            SystemClock.time = time;
            state.updateAxes(lx, 0, rx, ry, 0, rt, 0, 0);
            var frame = state.stepResolver();
            touch.update(frame, latest);
            return frame;
        }
        List<StrokeDescription> last() { return sink.dispatched.get(sink.dispatched.size()-1).strokes; }
    }

    public static void main(String[] args) {
        if (Arrays.equals(args, new String[]{"--trajectory"})) {
            printTrajectories();
            return;
        }
        Map<String, Runnable> cases = new LinkedHashMap<>();
        cases.put("ordinary-tool-tap-and-drift", AuditCases::ordinaryToolTapAndDrift);
        cases.put("camera-first-and-rebound-tool", AuditCases::cameraFirstAndReboundTool);
        cases.put("held-release-repress", AuditCases::heldReleaseRepress);
        cases.put("short-before-long", AuditCases::shortBeforeLong);
        cases.put("focus-resume-with-rt-held", AuditCases::focusResumeWithRtHeld);
        cases.put("reverse-chord-collision", AuditCases::reverseChordCollision);
        cases.put("trigger-neutral-and-hysteresis", AuditCases::triggerNeutralAndHysteresis);
        cases.put("focus-release-control", AuditCases::focusReleaseControl);
        cases.put("aim-single-contact", AuditCases::aimSingleContact);
        cases.put("aim-interruption-and-reconnect", AuditCases::aimInterruptionAndReconnect);
        cases.put("aim-range-timing-and-edges", AuditCases::aimRangeTimingAndEdges);
        cases.put("tablet-tool-list", AuditCases::tabletToolList);
        cases.put("tablet-menu-reset", AuditCases::tabletMenuReset);
        cases.put("tablet-menu-close-and-chords", AuditCases::tabletMenuCloseAndChords);
        cases.put("tablet-hud-coordinates", AuditCases::tabletHudCoordinates);
        cases.put("menu-cursor-scroll-and-reset", AuditCases::menuCursorScrollAndReset);
        cases.put("tool-guide-and-stick-selection", AuditCases::toolGuideAndStickSelection);
        int failures = 0;
        for (var entry : cases.entrySet()) {
            if (args.length != 0 && !Arrays.asList(args).contains(entry.getKey())) continue;
            try {
                entry.getValue().run();
                System.out.println("PASS " + entry.getKey());
            } catch (AssertionError error) {
                failures++;
                System.out.println("FAIL " + entry.getKey() + ": " + error.getMessage());
            }
        }
        if (failures > 0) System.exit(1);
    }

    private static void ordinaryToolTapAndDrift() {
        var rig = new Rig();
        rig.sample(0, 0, 0, .8f, true);
        var tool = rig.last().get(0);
        expect(tool.path.points.equals(List.of(TOOL)), "unexpected HUD point " + tool.path.points);
        rig.sample(10, 0, .16f, .8f, true);
        rig.sink.complete();
        var next = rig.last();
        expect(next.size() == 1 && next.get(0).previous == tool && next.get(0).keep
                && next.get(0).path.points.get(next.get(0).path.points.size() - 1).equals(TOOL),
                "slight stick drift moved the tool or began camera movement: " + paths(next));
        rig.sample(20, 0, 0, 0, true);
        rig.sink.complete();
        var lift = rig.last().get(0);
        expect(lift.previous == next.get(0) && !lift.keep && lift.path.points.equals(List.of(TOOL)),
                "ordinary tool press did not lift at the original point");
    }

    private static void heldReleaseRepress() {
        var rig = new Rig();
        rig.sample(0, 0, 0, .8f, true);
        var first = rig.last().get(0);
        rig.sample(6, 0, 0, 0, true);
        rig.sample(11, 0, 0, .8f, true);
        rig.sink.complete();
        expect(rig.last().stream().noneMatch(stroke -> stroke.previous == first && stroke.keep),
                "RT re-press continued the original stroke; no up between holds");
        expect(rig.last().size() == 1 && rig.last().get(0).previous == first && !rig.last().get(0).keep,
                "expected one UP for the original hold");
        rig.sink.complete();
        expect(rig.last().size() == 1 && rig.last().get(0).previous == null && rig.last().get(0).keep,
                "re-press did not start a new hold after UP");
    }

    private static void cameraFirstAndReboundTool() {
        var rig = new Rig();
        rig.state.bindings.put("use_tool", "back");
        rig.sample(0, 0, -.6f, 0, true);
        var look = rig.last().get(0);
        rig.state.setButtonPressed("back", true);
        rig.sample(8, 0, -.6f, 0, true);
        rig.sink.complete();
        var next = rig.last();
        expect(next.size() == 2 && next.get(0).previous == look && next.get(1).previous == null
                && next.get(1).path.points.equals(List.of(TOOL)),
                "camera-first and rebound button did not reproduce separate strokes: " + paths(next));
    }

    private static void shortBeforeLong() {
        var rig = new Rig();
        rig.sample(0, .8f, 0, 0, true);
        rig.sample(3, .8f, 0, .8f, false);
        rig.sample(6, .8f, 0, 0, false);
        rig.sample(11, .8f, 0, .8f, true);
        rig.sink.complete();
        long overlapping = rig.last().stream().filter(stroke -> stroke.path.points.get(0).equals(TOOL)).count();
        expect(overlapping == 1 && rig.last().stream().anyMatch(stroke ->
                stroke.path.points.get(0).equals(TOOL) && !stroke.keep), "short tap was not isolated");
        rig.sink.complete();
        expect(rig.last().stream().anyMatch(stroke ->
                stroke.path.points.get(0).equals(TOOL) && stroke.keep && stroke.previous == null),
                "new hold did not start after the buffered tap");
    }

    private static void focusResumeWithRtHeld() {
        var rig = new Rig();
        rig.sample(0, 0, 0, .8f, true);
        rig.state.allowed = false;
        rig.state.clearInputState();
        rig.touch.release();
        rig.sink.complete();
        rig.sink.complete();
        rig.state.allowed = true;
        rig.sample(60, 0, .3f, .8f, true);
        expect(rig.last().stream().noneMatch(AuditCases::newTool), "return fired held RT without a neutral sample");
        rig.sample(80, 0, 0, 0, true);
        rig.sample(100, 0, 0, .8f, true);
        rig.sink.complete();
        expect(rig.last().stream().noneMatch(AuditCases::newTool), "tool went down before camera lifted");
        rig.sink.complete();
        expect(rig.last().stream().anyMatch(AuditCases::newTool), "released RT did not rearm");
    }

    private static void reverseChordCollision() {
        var state = new PadState();
        state.bindings.put("use_tool", "dpad_left+l1");
        expect(PadChordResolver.bindingIdentity("dpad_left+l1").equals(PadChordResolver.bindingIdentity("l1+dpad_left")),
                "reversed pair has a different binding identity");
        var frame = state.chordResolver.step(Set.of("l1", "dpad_left"), state.bindings, PadState.ACTIONS_BY_ID, 10);
        expect(!frame.heldActions.contains("use_tool") && frame.tappedActions.equals(Set.of("lomi_trace")),
                "accepted reverse binding activated both held=" + frame.heldActions + " and tap=" + frame.tappedActions);
    }

    private static void triggerNeutralAndHysteresis() {
        var rig = new Rig();
        expect(!rig.sample(0, 0, 0, .34f, true).heldActions.contains("use_tool"), "activated below threshold");
        expect(rig.sample(1, 0, 0, .35f, true).heldActions.contains("use_tool"), "failed activation");
        expect(rig.sample(2, 0, 0, .21f, true).heldActions.contains("use_tool"), "hysteresis not applied");
        expect(!rig.sample(3, 0, 0, .20f, true).heldActions.contains("use_tool"), "failed release");
    }

    private static void focusReleaseControl() {
        var rig = new Rig();
        rig.sample(0, 0, 0, .8f, true);
        var first = rig.last().get(0);
        rig.state.allowed = false;
        rig.state.clearInputState();
        rig.touch.release();
        rig.sink.complete();
        var released = rig.last().get(0);
        expect(released.previous == first && !released.keep, "open pointer did not terminate");
        rig.sink.complete();
        expect(!rig.touch.hasPendingGesture(), "pending gesture after release");
    }

    private static void aimSingleContact() {
        var rig = new Rig();
        rig.state.bindings.put("use_tool", "back");
        rig.state.setButtonPressed("back", true);
        rig.sample(0, 0, 0, 0, true);
        var start = rig.last().get(0);
        expect(newTool(start) && start.path.points.equals(List.of(TOOL)), "tool did not land at HUD center");
        rig.sample(40, .6f, 1f, 0, true);
        rig.sink.complete();
        var right = rig.last().get(0);
        expect(right.previous == start && right.keep && endpoint(right).x > TOOL.x && endpoint(right).y == TOOL.y,
                "tool did not drag to the right on the same pointer");
        var movement = rig.last().get(1);
        rig.state.setButtonPressed("l2", true);
        rig.state.setButtonPressed("l1", true);
        rig.sample(60, .6f, -1f, 0, true);
        rig.sink.complete();
        var left = rig.last().get(0);
        expect(left.previous == right && left.keep && endpoint(left).x < endpoint(right).x,
                "reversal did not continue the same pointer");
        expect(rig.last().size() == 2 && rig.last().get(1).previous == movement,
                "tool ring interrupted aiming or movement, or opened during tool use");
        rig.state.setButtonPressed("l2", false);
        rig.state.setButtonPressed("l1", false);
        rig.state.setButtonPressed("back", false);
        rig.sample(80, 0, -1f, 0, true);
        rig.sink.complete();
        expect(rig.last().get(0).previous == left && !rig.last().get(0).keep &&
                rig.last().get(0).path.points.equals(List.of(endpoint(left))), "expected one UP at current aim");
        rig.sink.complete();
        expect(!rig.touch.hasPendingGesture(), "camera restarted before neutral");
        rig.sample(120, 0, 0, 0, true);
        rig.state.setButtonPressed("back", true);
        rig.sample(130, 0, 0, 0, true);
        expect(newTool(rig.last().get(0)), "second tool use did not start at the center");
        rig.state.setButtonPressed("back", false);
        rig.sample(140, 0, 0, 0, true);
        rig.sink.complete();
        rig.sink.complete();
        rig.sample(150, 0, .6f, 0, true);
        expect(rig.touch.hasPendingGesture() && !newTool(rig.last().get(0)), "camera did not resume after neutral");
    }

    private static void aimInterruptionAndReconnect() {
        var rig = new Rig();
        var start = beginTool(rig, -.8f, 0);
        for (int ms = 16; ms <= 1008; ms += 16) start = aimStep(rig, start, ms, -.8f, 0);
        rig.state.allowed = false;
        rig.state.clearInputState();
        rig.touch.release();
        rig.sink.complete();
        expect(rig.last().size() == 1 && rig.last().get(0).previous == start && !rig.last().get(0).keep
                        && endpoint(rig.last().get(0)).equals(endpoint(start)),
                "interruption did not terminate the aiming pointer");
        rig.sink.complete();
        int count = rig.sink.dispatched.size();
        rig.state.allowed = true;
        rig.sample(1060, 0, .5f, .9f, true);
        expect(rig.sink.dispatched.size() == count, "reconnect replayed a high trigger");
        rig.sample(1080, 0, 0, 0, true);
        rig.sample(1100, 0, 0, .9f, true);
        expect(rig.last().size() == 1 && newTool(rig.last().get(0)), "neutral failed to rearm the tool");
    }

    private static StrokeDescription beginTool(Rig rig, float rx, float ry) {
        rig.sample(0, 0, 0, .8f, true);
        var down = rig.last().get(0);
        expect(newTool(down) && down.keep, "expected one tool down at the button center");
        return aimStep(rig, down, 0, rx, ry);
    }

    private static StrokeDescription aimStep(Rig rig, StrokeDescription previous, int ms, float rx, float ry) {
        rig.sample(ms, 0, rx, ry, .8f, true);
        rig.sink.complete();
        var strokes = rig.last();
        expect(strokes.size() == 1 && strokes.get(0).previous == previous && strokes.get(0).keep,
                "changed fingers during aim at " + ms + " ms");
        var next = strokes.get(0);
        expect(next.path.points.get(0).equals(endpoint(previous)), "did not continue from last coordinate");
        return next;
    }

    private static PointF endpoint(StrokeDescription stroke) {
        return stroke.path.points.get(stroke.path.points.size() - 1);
    }

    private static void aimRangeTimingAndEdges() {
        PointF reference = null;
        for (int step : new int[]{8, 16, 33}) {
            var rig = new Rig();
            var tool = beginTool(rig, -1f, 0);
            for (int ms = step; ms < 1000; ms += step) tool = aimStep(rig, tool, ms, -1f, 0);
            tool = aimStep(rig, tool, 1000, -1f, 0);
            if (reference == null) reference = endpoint(tool);
            expect(reference.equals(endpoint(tool)) && endpoint(tool).x < TOOL.x - 700,
                    "constant elapsed time gave different endpoints");
        }

        var rig = new Rig();
        var tool = beginTool(rig, 1f, 0);
        for (int ms = 16; ms <= 1600; ms += 16) tool = aimStep(rig, tool, ms, 1f, 0);
        expect(endpoint(tool).equals(new PointF(2559, 1203)), "did not stop at the right edge");
        tool = aimStep(rig, tool, 1616, 1f, 1f);
        expect(endpoint(tool).x == 2559 && endpoint(tool).y < 1203, "did not slide along the edge");
        tool = aimStep(rig, tool, 1632, -1f, 0);
        PointF reversed = endpoint(tool);
        expect(reversed.x == 2547, "edge stored extra travel or failed to reverse");
        tool = aimStep(rig, tool, 1648, 0, 0);
        tool = aimStep(rig, tool, 1680, 0, 0);
        expect(endpoint(tool).equals(reversed), "centering moved the held finger");
        rig.sample(1696, 0, 0, 0, true);
        rig.sink.complete();
        var lift = rig.last().get(0);
        expect(lift.previous == tool && !lift.keep && endpoint(lift).equals(reversed), "lift jumped from aim point");
        rig.sink.complete();
        expect(!rig.touch.hasPendingGesture(), "gesture pending after lift");
    }

    private static void tabletToolList() {
        // All eight explicit selections, including custom logical rebinding.
        String[] buttons = {"dpad_up", "dpad_right", "dpad_down", "dpad_left", "north", "west", "south", "r1"};
        int[] rows = {200, 355, 510, 666, 819, 974, 1130, 1285};
        for (int index = 0; index < buttons.length; index++) {
            var rig = new Rig();
            rig.state.setButtonPressed("l2", true);
            rig.sample(0, 0, 0, 0, true);
            expect(rig.last().size() == 1 && !rig.last().get(0).keep
                    && endpoint(rig.last().get(0)).equals(new PointF(2322, 875)), "LT did not tap open");
            rig.sink.complete();
            int count = rig.sink.dispatched.size();
            rig.sample(350, .8f, .8f, 0, true);
            expect(rig.sink.dispatched.size() == count, "menu leaked a stick");
            rig.state.setButtonPressed(buttons[index], true);
            rig.sample(360, 0, 0, 0, true);
            rig.sample(440, 0, 0, 0, true);
            expect(rig.sink.dispatched.size() == count + 1 && rig.last().size() == 1
                    && !rig.last().get(0).keep
                    && endpoint(rig.last().get(0)).equals(new PointF(2061, rows[index])),
                    "row " + (index + 1) + " did not select exactly once: " + paths(rig.last()));
            rig.state.setButtonPressed("l2", false);
            rig.sample(450, 0, 0, 0, true);
            rig.sink.complete();
            expect(rig.sink.dispatched.size() == count + 1, "selector leaked on LT release");
            rig.state.setButtonPressed(buttons[index], false);
            rig.sample(460, 0, 0, 0, true);
        }
        var rig = new Rig();
        rig.state.bindings.put("tool_wheel", "back");
        rig.state.bindings.put("stow_tool", "l1");
        rig.state.setButtonPressed("back", true);
        rig.sample(0, 0, 0, 0, true);
        rig.sink.complete();
        rig.state.setButtonPressed("l1", true);
        rig.sample(350, 0, 0, 0, true);
        rig.state.setButtonPressed("l1", false);
        rig.sample(440, 0, 0, 0, true);
        expect(endpoint(rig.last().get(0)).equals(new PointF(2401, 773)), "hand selection not mapped");
        rig.sink.complete();
        rig.state.setButtonPressed("back", false);
        rig.sample(450, 0, 0, 0, true);
        expect(!rig.touch.hasPendingGesture(), "stow left pending gestures");
    }

    private static void tabletMenuReset() {
        var rig = new Rig();
        rig.state.setButtonPressed("l2", true);
        rig.sample(0, 0, 0, 0, true);
        rig.sink.complete();
        rig.state.allowed = false;
        rig.state.clearInputState();
        rig.touch.release();
        int count = rig.sink.dispatched.size();
        rig.state.allowed = true;
        rig.state.setButtonPressed("l2", true);
        rig.sample(400, 0, .8f, .8f, true);
        expect(rig.sink.dispatched.size() == count, "menu reopened or RT leaked after focus loss");
        rig.state.setButtonPressed("l2", false);
        rig.sample(420, 0, 0, 0, true);
        rig.sample(440, 0, 0, .8f, true);
        expect(rig.sink.dispatched.size() == count + 1 && newTool(rig.last().get(0)), "normal RT failed to rearm");
    }

    private static void tabletMenuCloseAndChords() {
        var rig = new Rig();
        rig.state.setButtonPressed("l2", true);
        rig.sample(0, 0, 0, 0, true);
        rig.sink.complete();
        rig.state.setButtonPressed("south", true);
        rig.sample(50, 0, 0, 0, true);
        rig.state.setButtonPressed("south", false);
        rig.sample(70, 0, 0, 0, true);
        expect(rig.sink.dispatched.size() == 1, "premature choice selected a row");
        rig.state.setButtonPressed("l2", false);
        rig.sample(80, 0, 0, 0, true);
        SystemClock.time = 319;
        rig.handler.runDue();
        expect(rig.sink.dispatched.size() == 1, "closed before the list settled");
        SystemClock.time = 320;
        rig.handler.runDue();
        expect(rig.sink.dispatched.size() == 2 && endpoint(rig.last().get(0)).equals(new PointF(1280, 700)),
                "short LT release did not close menu using the tested outside point");
        rig.sink.complete();
        rig.state.setButtonPressed("l1", true);
        rig.sample(340, 0, 0, 0, true);
        rig.state.setButtonPressed("dpad_up", true);
        rig.sample(360, 0, 0, 0, true);
        expect(endpoint(rig.last().get(0)).equals(new PointF(1948, 90)), "LB+up lost its original chord");
        rig.sink.complete();
        rig.state.setButtonPressed("dpad_up", false);
        rig.state.setButtonPressed("l1", false);
        rig.sample(380, 0, 0, 0, true);
        expect(rig.sink.dispatched.size() == 3, "LB chord release leaked stow");

        var lost = new Rig();
        lost.state.setButtonPressed("l2", true);
        lost.sample(0, 0, 0, 0, true);
        lost.sink.complete();
        lost.state.setButtonPressed("l2", false);
        lost.sample(80, 0, 0, 0, true);
        lost.state.allowed = false;
        lost.touch.release();
        SystemClock.time = 400;
        lost.handler.runDue();
        expect(lost.sink.dispatched.size() == 1, "delayed menu tap survived focus loss");
    }

    private static void menuCursorScrollAndReset() {
        var rig = new Rig();
        rig.state.setButtonPressed("r3", true);
        rig.sample(0, 0, 0, 0, true);
        rig.state.setButtonPressed("r3", false);
        rig.sample(20, 0, 0, 0, true);
        expect(MenuOverlay.visible && MenuOverlay.cursorX == 1280, "cursor toggle failed");
        rig.sample(40, 1, 0, 0, true);
        expect(MenuOverlay.cursorX > 1280 && rig.sink.dispatched.isEmpty(), "pointer leaked movement to gameplay");
        rig.sample(60, 0, 0, 0, true);
        rig.sample(80, 0, 0, 1, 0, true);
        expect(rig.last().size() == 1 && !rig.last().get(0).keep && endpoint(rig.last().get(0)).y < 800,
                "right stick did not dispatch one upward swipe: " + paths(rig.last()));
        rig.sink.complete();
        rig.sample(600, 0, 0, 1, 0, true);
        expect(rig.sink.dispatched.size() == 1, "held stick repeated swipe");
        rig.sample(620, 0, 0, 0, true);
        rig.sample(640, 0, 0, -1, 0, true);
        expect(rig.sink.dispatched.size() == 2 && endpoint(rig.last().get(0)).y > 800,
                "neutral did not rearm reverse swipe");
        rig.sink.complete();
        rig.sample(660, 0, 0, 0, true);
        rig.state.setButtonPressed("south", true);
        rig.sample(680, 0, 0, 0, true);
        expect(rig.sink.dispatched.size() == 3 && endpoint(rig.last().get(0)).x == MenuOverlay.cursorX,
                "A did not tap at the cursor");
        rig.sink.complete();
        rig.state.setButtonPressed("south", false);
        rig.sample(700, 0, 0, 0, true);
        rig.state.allowed = false;
        rig.state.clearInputState();
        rig.touch.release();
        expect(!MenuOverlay.visible, "cursor survived focus loss/disconnect");
        rig.state.allowed = true;
        rig.state.setButtonPressed("r3", true);
        rig.sample(720, 0, 0, 0, true);
        expect(MenuOverlay.visible && rig.sink.dispatched.size() == 3,
                "fresh R3 after reconnect required an extra neutral event");
        rig.state.setButtonPressed("r3", false);
        rig.sample(730, 0, 0, 0, true);
        rig.state.setButtonPressed("r3", true);
        rig.sample(740, 0, 0, 0, true);
        rig.state.setButtonPressed("r3", false);
        rig.sample(750, 0, 0, 0, true);
        rig.state.setButtonPressed("west", true);
        rig.sample(760, 0, 0, 0, true);
        expect(rig.sink.dispatched.size() == 4 && endpoint(rig.last().get(0)).equals(new PointF(2450, 86)),
                "ordinary X did not resume after menu state reset");
    }

    private static void toolGuideAndStickSelection() {
        var rig = new Rig();
        rig.state.setButtonPressed("l2", true);
        rig.sample(0, 0, 0, 0, true);
        rig.sink.complete();
        SystemClock.time = 320;
        rig.handler.runDue();
        expect(MenuOverlay.visible, "tool guide waited for a second input");
        for (int i = 0; i < 2; i++) {
            SystemClock.time = 340 + i * 40;
            rig.state.updateAxes(0, -1, 0, 0, 0, 0, 0, 0);
            rig.touch.update(rig.state.stepResolver(), true);
            rig.sample(360 + i * 40, 0, 0, 0, true);
        }
        expect(MenuOverlay.cursorY == 355 && rig.sink.dispatched.size() == 1,
                "left stick did not select second row without tapping: " + MenuOverlay.cursorY + " touches " + rig.sink.dispatched.size());
        rig.state.setButtonPressed("south", true);
        rig.sample(440, 0, 0, 0, true);
        expect(rig.sink.dispatched.size() == 2 && endpoint(rig.last().get(0)).equals(new PointF(2061, 355)),
                "A failed to confirm the highlighted tool row");
        expect(!MenuOverlay.visible, "tool guide stayed after selection");
    }

    private static void tabletHudCoordinates() {
        var rig = new Rig();
        var meal = rig.state.getActionSpec("meal");
        expect(Math.round(GameHud.actionX(meal, true) * 2560) == 2322
                && Math.round(GameHud.actionY(meal, true) * 1600) == 677, "meal not at measured icon");
        rig.state.setButtonPressed("north", true);
        rig.sample(0, 0, 0, 0, true);
        rig.sample(80, 0, 0, 0, true);
        rig.state.setButtonPressed("north", false);
        rig.sample(100, 0, 0, 0, true);
        expect(rig.sink.dispatched.isEmpty(), "uncalibrated Y clicked the tool list");
        rig.state.setButtonPressed("l1", true);
        rig.sample(120, 0, 0, 0, true);
        rig.state.setButtonPressed("l1", false);
        rig.sample(160, 0, 0, 0, true);
        expect(endpoint(rig.last().get(0)).equals(new PointF(2322, 875)), "LB did not hit tool list");
        rig.sink.complete();
    }

    private static void printTrajectories() {
        System.out.println("direction,interval_ms,phase,elapsed_ms,x,y");
        printTrajectory("fine-left", 16, -.23f, 0);
        printTrajectory("half-left", 16, -.5f, 0);
        printTrajectory("left", 8, -1f, 0);
        printTrajectory("left", 16, -1f, 0);
        printTrajectory("left", 33, -1f, 0);
        printTrajectory("right", 16, 1f, 0);
        printTrajectory("up", 16, 0, 1f);
        printTrajectory("down", 16, 0, -1f);
        printTrajectory("up-left", 16, -1f, 1f);
        printTrajectory("down-right", 16, 1f, -1f);
    }

    private static void printTrajectory(String direction, int step, float rx, float ry) {
        var rig = new Rig();
        var tool = beginTool(rig, rx, ry);
        printSample(direction, step, "start", 0, endpoint(tool));
        int last = 0;
        for (int stop : new int[]{100, 250, 1000, 3000}) {
            for (int ms = last + step; ms < stop; ms += step) tool = aimStep(rig, tool, ms, rx, ry);
            tool = aimStep(rig, tool, stop, rx, ry);
            printSample(direction, step, "hold", stop, endpoint(tool));
            last = stop;
        }
        tool = aimStep(rig, tool, 3000 + step, 0, 0);
        printSample(direction, step, "neutral", 3000 + step, endpoint(tool));
        tool = aimStep(rig, tool, 3000 + 2 * step, -rx, -ry);
        printSample(direction, step, "reverse", 3000 + 2 * step, endpoint(tool));
        rig.sample(3000 + 3 * step, 0, 0, 0, true);
        rig.sink.complete();
        var lift = rig.last().get(0);
        expect(!lift.keep && lift.previous == tool, "missing one final lift");
        printSample(direction, step, "lift", 3000 + 3 * step, endpoint(lift));
    }

    private static void printSample(String direction, int step, String phase, int ms, PointF p) {
        System.out.printf(Locale.ROOT, "%s,%d,%s,%d,%.0f,%.0f%n", direction, step, phase, ms, p.x, p.y);
    }

    private static boolean newTool(StrokeDescription stroke) {
        return stroke.previous == null && stroke.path.points.get(0).equals(TOOL);
    }

    private static List<String> paths(List<StrokeDescription> strokes) {
        return strokes.stream().map(stroke -> stroke.path.points.toString()).toList();
    }

    private static void expect(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

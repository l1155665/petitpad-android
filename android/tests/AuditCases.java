package com.petitpad.gamepad;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription.StrokeDescription;
import android.graphics.PointF;
import android.graphics.Rect;
import android.os.Handler;
import android.os.SystemClock;
import java.util.*;
import java.util.function.Consumer;

public final class AuditCases {
    private static final PointF TOOL = new PointF(2260, 1203);

    private static final class Rig {
        final PadState state = new PadState();
        final AccessibilityService sink = new AccessibilityService();
        final Handler handler = new Handler();
        final GameTouchController touch;
        Rig() { this((action, result) -> result.accept(null)); }
        Rig(GameTouchController.PromptCapture capture) { this(capture, false); }
        Rig(GameTouchController.PromptCapture capture, boolean dialogAware) {
            // By default the dialogue probe never finds a choice list (tests
            // that already existed do not look for one); dialogAware rigs see
            // every probe the controller makes.
            touch = new GameTouchController(sink, handler, state, dialogAware ? capture
                    : (action, result) -> {
                        if ("dialog".equals(action)) result.accept(null);
                        else if ("a_press".equals(action)) capture.capture("interact", result);
                        else if ("close_ui_smart".equals(action)) capture.capture("map", result);
                        else capture.capture(action, result);
                    });
            touch.setBounds(new Rect(0, 0, 2560, 1600));
        }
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
        cases.put("vault-fresh-prompt-with-movement", AuditCases::vaultWithMovement);
        cases.put("vault-ignores-stale-and-unfocused-results", AuditCases::vaultStale);
        cases.put("interact-world-one-tap-per-press", AuditCases::interactWorld);
        cases.put("map-shortcut-opens-scrolls-and-closes", AuditCases::mapShortcut);
        cases.put("phone-app-honors-held-chord-modifier", AuditCases::phoneAppChord);
        cases.put("dialog-choices:detect-real-captures", AuditCases::dialogDetectRealCaptures);
        cases.put("dialog-choices:open-move-confirm", AuditCases::dialogChoicesOpenMoveConfirm);
        cases.put("dialog-choices:plain-dialogue-falls-through", AuditCases::dialogPlainFallsThrough);
        cases.put("dialog-choices:escape-and-timeout-release", AuditCases::dialogEscapeAndTimeout);
        cases.put("dialog-choices:reverify-after-confirm", AuditCases::dialogReverifyAfterConfirm);
        cases.put("tablet-interact-long-press", AuditCases::tabletInteractLongPress);
        cases.put("tablet-interact-hold-watchdog", AuditCases::tabletInteractHoldWatchdog);
        cases.put("tablet-interact-hold-unreadable", AuditCases::tabletInteractHoldUnreadable);
        cases.put("tablet-map-detects-festival-hud", AuditCases::tabletMapDetectsFestivalHud);
        cases.put("tablet-close-ui-world-no-tap", AuditCases::tabletCloseUiWorldNoTap);
        cases.put("a-press-single-capture-no-error3", AuditCases::aPressSingleCaptureNoError3);
        cases.put("tablet-close-ui-phone-and-map", AuditCases::tabletCloseUiPhoneAndMap);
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

    private static void vaultWithMovement() {
        List<Consumer<VaultPrompt.Match>> requests = new ArrayList<>();
        var rig = new Rig((action, result) -> requests.add(result));
        rig.sample(0, .8f, 0, 0, true);
        var movement = rig.last().get(0);
        rig.state.setButtonPressed("north", true);
        rig.sample(10, .8f, 0, 0, true);
        rig.sample(85, .8f, 0, 0, true);
        rig.sample(110, .8f, 0, 0, true);
        expect(requests.size() == 1, "held Y asked for another capture");
        requests.get(0).accept(new VaultPrompt.Match(1994f / 2560, 994f / 1600));
        rig.sink.complete();
        expect(rig.last().size() == 2 && rig.last().get(0).previous == movement && rig.last().get(0).keep,
                "vault stopped the movement finger");
        expect(endpoint(rig.last().get(1)).equals(new PointF(1994, 994)) && !rig.last().get(1).keep,
                "vault did not send one short tap");
        rig.state.setButtonPressed("north", false);
        rig.sample(130, 0, 0, 0, true);
        rig.sink.complete();
        expect(rig.last().size() == 1 && !rig.last().get(0).keep, "vault repeated on release");
    }

    private static void vaultStale() {
        List<Consumer<VaultPrompt.Match>> requests = new ArrayList<>();
        var rig = new Rig((action, result) -> requests.add(result));
        rig.state.setButtonPressed("north", true);
        rig.sample(0, 0, 0, 0, true);
        rig.state.setButtonPressed("north", false);
        rig.sample(30, 0, 0, 0, true);
        expect(requests.size() == 1, "short press lost on release");
        SystemClock.time = 270;
        requests.get(0).accept(new VaultPrompt.Match(.78f, .62f));
        expect(rig.sink.dispatched.isEmpty(), "stale vault screenshot clicked");
        rig.state.setButtonPressed("north", true);
        rig.sample(300, 0, 0, 0, true);
        rig.sample(390, 0, 0, 0, true);
        rig.touch.release();
        requests.get(1).accept(new VaultPrompt.Match(.78f, .62f));
        expect(rig.sink.dispatched.isEmpty(), "old vault clicked after focus or controller loss");
    }

    private static void interactWorld() {
        List<Consumer<VaultPrompt.Match>> requests = new ArrayList<>();
        var rig = new Rig((action, result) -> {
            expect(action.equals("interact"), "A asked to locate a different action");
            requests.add(result);
        });
        rig.state.setButtonPressed("south", true);
        rig.sample(0, 0, 0, 0, true);
        rig.sample(85, 0, 0, 0, true);
        expect(requests.size() == 1 && rig.sink.dispatched.isEmpty(), "unverified A generated a touch");
        requests.get(0).accept(null);
        rig.state.setButtonPressed("south", false);
        rig.sample(105, 0, 0, 0, true);
        expect(rig.sink.dispatched.isEmpty(), "blank scene received A-up tap");
        rig.state.setButtonPressed("south", true);
        rig.sample(400, 0, 0, 0, true);
        requests.get(1).accept(new VaultPrompt.Match(1598f / 2560, 1000f / 1600));
        // A is still down: the capsule stays pressed until A is released.
        expect(rig.sink.dispatched.size() == 1 && endpoint(rig.last().get(0)).equals(new PointF(1598, 1000))
                && rig.last().get(0).keep, "held A did not press the interaction capsule");
        rig.state.setButtonPressed("south", false);
        rig.sample(460, 0, 0, 0, true);
        rig.sink.complete();
        if (rig.sink.dispatched.size() > 1 && rig.last().get(0).keep) rig.sink.complete();
        expect(!rig.last().get(0).keep && endpoint(rig.last().get(0)).equals(new PointF(1598, 1000)),
                "A release did not lift the interaction touch");
    }

    private static void mapShortcut() {
        Queue<TabletMapScreen.Target> frames = new ArrayDeque<>();
        frames.add(new TabletMapScreen.Target(TabletMapScreen.View.WORLD, 125, 93, false));
        frames.add(new TabletMapScreen.Target(TabletMapScreen.View.PHONE, 157, 220, false));
        frames.add(new TabletMapScreen.Target(TabletMapScreen.View.PHONE, 398, 863, true));
        frames.add(new TabletMapScreen.Target(TabletMapScreen.View.MAP, 2427, 91, false));
        frames.add(new TabletMapScreen.Target(TabletMapScreen.View.MAP, 2427, 91, false));
        frames.add(new TabletMapScreen.Target(TabletMapScreen.View.PHONE, 157, 220, false));
        var rig = new Rig((action, result) -> {
            expect(action.equals("map"), "wrong screenshot action for map");
            result.accept(frames.poll());
        });
        rig.state.setButtonPressed("dpad_up", true);
        rig.sample(0, 0, 0, 0, true);
        expect(rig.sink.dispatched.isEmpty(), "Up did not wait for its chord");
        rig.state.setButtonPressed("dpad_up", false);
        rig.sample(40, 0, 0, 0, true);
        expect(endpoint(rig.last().get(0)).equals(new PointF(125, 93)), "Up failed to tap the verified phone");
        rig.sink.complete();
        SystemClock.time = 540;
        rig.handler.runDue();
        expect(rig.last().get(0).path.points.size() == 2, "phone without map did not scroll");
        rig.sink.complete();
        SystemClock.time = 1040;
        rig.handler.runDue();
        expect(endpoint(rig.last().get(0)).equals(new PointF(398, 863)), "map app was not tapped");
        rig.sink.complete();
        SystemClock.time = 1540;
        rig.handler.runDue();
        rig.state.setButtonPressed("east", true);
        rig.sample(1600, 0, 0, 0, true);
        expect(endpoint(rig.last().get(0)).equals(new PointF(2427, 91)), "B failed to close the map");
        rig.sink.complete();
        SystemClock.time = 2100;
        rig.handler.runDue();
        expect(endpoint(rig.last().get(0)).equals(new PointF(157, 220)), "B failed to return to the world");
    }

    private static void phoneAppChord() {
        var rig = new Rig((action, result) -> {
            expect(action.equals("memo"), "LB+Right used the wrong app");
            result.accept(new TabletMapScreen.Target(TabletMapScreen.View.PHONE, 826, 970, true));
        });
        rig.state.setButtonPressed("l1", true);
        rig.sample(0, 0, 0, 0, true);
        rig.state.setButtonPressed("dpad_right", true);
        rig.sample(100, 0, 0, 0, true);
        expect(endpoint(rig.last().get(0)).equals(new PointF(826, 970)), "LB+Right did not open the verified memo app");
        rig.state.setButtonPressed("dpad_right", false);
        rig.state.setButtonPressed("l1", false);
        rig.sample(140, 0, 0, 0, true);
        rig.sink.complete();
        expect(rig.sink.dispatched.size() == 1, "releasing the chord leaked a camera or stow tap");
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


    // ------------------------------------------------------------------
    // Dialogue choice regression (tablet).
    // ------------------------------------------------------------------

    /** Pixel feed over a real 2560x1600 screenshot for the detector tests. */
    private static final class Shot implements VaultPrompt.Pixels {
        final int w, h;
        final int[] rgb;
        Shot(String path) throws Exception {
            var file = new java.io.File(path);
            var image = javax.imageio.ImageIO.read(file);
            if (image == null) throw new IllegalStateException("missing fixture " + path);
            w = image.getWidth(); h = image.getHeight();
            rgb = new int[w * h];
            image.getRGB(0, 0, w, h, rgb, 0, w);
        }
        public int rgbAt(int x, int y) {
            if (x < 0 || y < 0 || x >= w || y >= h) return 0;
            return rgb[y * w + x] & 0xffffff;
        }
    }

    private static void dialogDetectRealCaptures() {
        String fixtures = System.getProperty("dialog.fixtures", "evidence");
        if (!new java.io.File(fixtures, "31-dlg-a-2.png").isFile()) {
            System.out.println("SKIP dialog-choices:detect-real-captures (no capture fixtures in " + fixtures + ")");
            return;
        }
        try {
            // Plain dialogue captured on 0.3.27 (paper bubble, no choice
            // capsules): must never be reported as a choice list. Frames with
            // the yellow continue marker are recognized as a dialogue with
            // zero rows; the mid-animation frame with the cream marker is
            // simply not a dialogue, which sends A down the ordinary path.
            for (String plain : new String[]{"31-dlg-a-2.png", "32-dlg-next.png"}) {
                Shot shot = new Shot(fixtures + "/" + plain);
                DialogChoices.Match match = DialogChoices.find(shot.w, shot.h, shot);
                expect(match != null && match.size() == 0,
                        plain + " was not a plain dialogue with zero rows");
                expect(match.continueMarker, plain + " lost its continue marker");
                expect(match.markerX > 0.47f && match.markerX < 0.53f
                        && match.markerY > 0.94f && match.markerY < 0.99f,
                        plain + " continue marker point wrong: " + match.markerX + "," + match.markerY);
            }
            Shot mid = new Shot(fixtures + "/31-dlg-a-1.png");
            DialogChoices.Match midMatch = DialogChoices.find(mid.w, mid.h, mid);
            expect(midMatch == null || midMatch.size() == 0,
                    "mid-animation plain dialogue invented choice rows");
            expect(midMatch == null || !midMatch.continueMarker,
                    "mid-animation frame claimed a yellow marker it does not have");
            // Real choice list captured on 0.3.27 (NPC 云果, 2 dark capsules):
            // both rows found with their measured centres.
            Shot choices = new Shot(fixtures + "/59-loaded.png");
            DialogChoices.Match found = DialogChoices.find(choices.w, choices.h, choices);
            expect(found != null && found.size() == 2, "real choice list did not yield 2 rows");
            DialogChoices.Row r0 = found.rows.get(0), r1 = found.rows.get(1);
            expect(Math.abs(r0.x - 0.7723f) < 0.012f && Math.abs(r0.y - 0.5056f) < 0.012f,
                    "row 0 centre off the measured capsule: " + r0.x + "," + r0.y);
            expect(Math.abs(r1.x - 0.7639f) < 0.012f && Math.abs(r1.y - 0.5875f) < 0.012f,
                    "row 1 centre off the measured capsule: " + r1.x + "," + r1.y);
            expect(found.rows.get(0).bottom < found.rows.get(1).top, "choice rows overlap or are out of order");
            // Ordinary gameplay screens are not dialogues.
            for (String world : new String[]{"35-after-walk.png"}) {
                Shot shot = new Shot(fixtures + "/" + world);
                DialogChoices.Match match = DialogChoices.find(shot.w, shot.h, shot);
                expect(match == null || match.size() == 0, world + " was taken for a choice list");
            }
            // A non 16:10 frame is out of scope, never guessed.
            expect(DialogChoices.find(1920, 1080, new Shot(fixtures + "/31-dlg-a-1.png")) == null,
                    "dialog detector accepted a non-tablet layout");
        } catch (AssertionError e) {
            throw e;
        } catch (Exception e) {
            throw new AssertionError("cannot read fixture: " + e);
        }
    }

    private static DialogChoices.Match choiceList(int rows) {
        List<DialogChoices.Row> list = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            float cy = 0.36f + 0.155f * i;
            int top = Math.round((cy - 0.04f) * 1600), bottom = Math.round((cy + 0.04f) * 1600);
            list.add(new DialogChoices.Row(0.745f, cy, top, bottom,
                    (int) (0.70f * 2560), (int) (0.79f * 2560)));
        }
        return new DialogChoices.Match(list, false);
    }

    /** A rig whose dialogue probe can be answered by the test. */
    private static final class DialogRig {
        final List<Consumer<VaultPrompt.Match>> probes = new ArrayList<>();
        final Rig rig;
        DialogRig() {
            rig = new Rig();
        }
    }

    private static void dialogChoicesOpenMoveConfirm() {
        List<Consumer<VaultPrompt.Match>> probes = new ArrayList<>();
        List<String> others = new ArrayList<>();
        var rig = new Rig((action, result) -> {
            if ("dialog".equals(action) || "a_press".equals(action)) probes.add(result);
            else { others.add(action); result.accept(null); }
        }, true);
        // A press in a dialogue with choices: the probe answers with 3 rows.
        rig.state.setButtonPressed("south", true);
        rig.sample(0, 0, 0, 0, true);
        rig.state.setButtonPressed("south", false);
        rig.sample(90, 0, 0, 0, true);
        expect(probes.size() == 1 && rig.sink.dispatched.isEmpty(), "A did not ask the dialogue detector");
        probes.get(0).accept(choiceList(3));
        expect(MenuOverlay.visible && MenuOverlay.cursorX == Math.round(0.745f * 2560), "selection ring not shown on row 0");
        int rowY0 = Math.round(0.36f * 1600);
        expect(MenuOverlay.cursorY == rowY0, "ring not on room row 0: " + MenuOverlay.cursorY);
        // The marker is a full-row outline (plus left arrow in the view), not a
        // circle at the centre: the overlay receives the whole row rectangle.
        expect("dialog".equals(MenuOverlay.mode)
                        && MenuOverlay.dialogLeft == (int) (0.70f * 2560)
                        && MenuOverlay.dialogRight == (int) (0.79f * 2560)
                        && MenuOverlay.dialogTop == Math.round((0.36f - 0.04f) * 1600)
                        && MenuOverlay.dialogBottom == Math.round((0.36f + 0.04f) * 1600),
                "dialog marker does not outline the whole row");

        // Left stick down (Android stick Y grows down, menuAxes flips it):
        // ring moves to row 1, no touch is sent for moving.
        rig.sample(150, 0, 0, 0, true); // neutral
        SystemClock.time = 160;
        rig.state.updateAxes(0, -.8f, 0, 0, 0, 0, 0, 0);
        rig.touch.update(rig.state.stepResolver(), true);
        expect(rig.sink.dispatched.isEmpty(), "moving the selection sent a touch");
        expect(MenuOverlay.cursorY == Math.round((0.36f + 0.155f) * 1600),
                "left stick did not move the ring down one row: " + MenuOverlay.cursorY);
        expect(MenuOverlay.dialogTop == Math.round((0.36f + 0.155f - 0.04f) * 1600)
                        && MenuOverlay.dialogBottom == Math.round((0.36f + 0.155f + 0.04f) * 1600),
                "row outline did not follow the selection to row 1");
        // Left stick up: back to row 0; push past the top clamps.
        rig.sample(180, 0, 0, 0, true);
        SystemClock.time = 200;
        rig.state.updateAxes(0, .8f, 0, 0, 0, 0, 0, 0);
        rig.touch.update(rig.state.stepResolver(), true);
        expect(MenuOverlay.cursorY == rowY0, "left stick did not move the ring back up");
        rig.sample(215, 0, 0, 0, true);
        SystemClock.time = 230;
        rig.state.updateAxes(0, .8f, 0, 0, 0, 0, 0, 0);
        rig.touch.update(rig.state.stepResolver(), true);
        expect(MenuOverlay.cursorY == rowY0, "ring wrapped past the first row");
        rig.sample(245, 0, 0, 0, true);

        // D-pad down (default binding: meal) moves one row per press.
        int rowY1 = Math.round((0.36f + 0.155f) * 1600);
        int rowY2 = Math.round((0.36f + 0.31f) * 1600);
        rig.state.setButtonPressed("dpad_down", true);
        rig.sample(300, 0, 0, 0, true);
        rig.state.setButtonPressed("dpad_down", false);
        rig.sample(340, 0, 0, 0, true);
        expect(MenuOverlay.cursorY == rowY1, "d-pad down did not move to row 1: " + MenuOverlay.cursorY);
        rig.state.setButtonPressed("dpad_down", true);
        rig.sample(360, 0, 0, 0, true);
        rig.state.setButtonPressed("dpad_down", false);
        rig.sample(400, 0, 0, 0, true);
        expect(MenuOverlay.cursorY == rowY2, "d-pad down did not move to row 2: " + MenuOverlay.cursorY);
        // One more press clamps at the last row instead of wrapping.
        rig.state.setButtonPressed("dpad_down", true);
        rig.sample(410, 0, 0, 0, true);
        rig.state.setButtonPressed("dpad_down", false);
        rig.sample(430, 0, 0, 0, true);
        expect(MenuOverlay.cursorY == rowY2, "ring wrapped past the last row");
        // D-pad up (default binding: map) goes back one row.
        rig.state.setButtonPressed("dpad_up", true);
        rig.sample(440, 0, 0, 0, true);
        rig.state.setButtonPressed("dpad_up", false);
        rig.sample(460, 0, 0, 0, true);
        expect(MenuOverlay.cursorY == rowY1, "d-pad up did not move back to row 1: " + MenuOverlay.cursorY);
        expect(rig.sink.dispatched.isEmpty(), "choosing a row sent a touch");

        // A confirms the highlighted row: exactly one short tap on row 1.
        rig.state.setButtonPressed("south", true);
        rig.sample(480, 0, 0, 0, true);
        expect(rig.sink.dispatched.size() == 1, "A did not confirm the row");
        var stroke = rig.last().get(0);
        expect(!stroke.keep && endpoint(stroke).equals(new PointF(Math.round(0.745f * 2560), rowY1)),
                "confirm tapped the wrong point: " + endpoint(stroke));
        rig.state.setButtonPressed("south", false);
        rig.sample(510, 0, 0, 0, true);
        rig.sink.complete();
        SystemClock.time = 560;
        rig.handler.runDue();
        expect(rig.sink.dispatched.size() == 1, "A repeat after confirm sent a second tap");
        expect(others.isEmpty(), "world actions fired during the choice list: " + others);

        // B leaves the chooser; the ring hides and keys go back to normal.
        rig.state.setButtonPressed("east", true);
        rig.sample(600, 0, 0, 0, true);
        rig.state.setButtonPressed("east", false);
        rig.sample(620, 0, 0, 0, true);
        expect(!MenuOverlay.visible, "ring stayed after B left the dialogue");
        expect(rig.sink.dispatched.size() == 1, "leaving the chooser sent a touch");
        rig.state.setButtonPressed("west", true);
        rig.sample(660, 0, 0, 0, true);
        expect(rig.sink.dispatched.size() == 2 && endpoint(rig.last().get(0)).equals(new PointF(2450, 86)),
                "X bag did not come back after leaving the dialogue");
    }

    private static void dialogPlainFallsThrough() {
        List<Consumer<VaultPrompt.Match>> probes = new ArrayList<>();
        List<String> others = new ArrayList<>();
        var rig = new Rig((action, result) -> {
            if ("a_press".equals(action) || "dialog".equals(action)) probes.add(result);
            else { others.add(action); result.accept(result == null ? null : new VaultPrompt.Match(1598f / 2560, 1000f / 1600)); }
        }, true);
        // Plain dialogue: detector sees the bubble and the yellow continue marker.
        rig.state.setButtonPressed("south", true);
        rig.sample(0, 0, 0, 0, true);
        rig.state.setButtonPressed("south", false);
        rig.sample(90, 0, 0, 0, true);
        expect(probes.size() == 1, "plain dialogue was not probed");
        probes.get(0).accept(new DialogChoices.Match(new ArrayList<>(), true, 0.5f, 1570f / 1600f));
        expect(!MenuOverlay.visible, "choice ring shown on a plain dialogue");
        expect(others.isEmpty(), "plain dialogue A ran a world action: " + others);
        rig.sink.complete();
        expect(rig.sink.dispatched.size() == 1
                        && endpoint(rig.last().get(0)).equals(new PointF(1280, 1570))
                        && !rig.last().get(0).keep,
                "plain dialogue A did not tap the continue marker");
        // A second press while the marker shows advances again; one tap each.
        rig.state.setButtonPressed("south", true);
        rig.sample(200, 0, 0, 0, true);
        rig.state.setButtonPressed("south", false);
        rig.sample(230, 0, 0, 0, true);
        expect(probes.size() == 2, "second plain-dialogue A was not probed");
        probes.get(1).accept(new DialogChoices.Match(new ArrayList<>(), true, 0.5f, 1570f / 1600f));
        rig.sink.complete();
        expect(rig.sink.dispatched.size() == 2 && endpoint(rig.last().get(0)).equals(new PointF(1280, 1570)),
                "second plain-dialogue A did not advance");
        // In 0.4.0 single-capture mode, a world A press resolves in ONE `a_press`
        // capture — returning the Interact capsule directly without issuing a second screenshot.
        rig.state.setButtonPressed("south", true);
        rig.sample(320, 0, 0, 0, true);
        expect(probes.size() == 3 && others.isEmpty(), "world A did not use single a_press capture");
        probes.get(2).accept(new VaultPrompt.Match(1598f / 2560f, 1000f / 1600f));
        expect(rig.sink.dispatched.size() == 3 && endpoint(rig.last().get(0)).equals(new PointF(1598, 1000))
                        && rig.last().get(0).keep,
                "world A did not press the interaction capsule from single a_press capture");
        rig.state.setButtonPressed("south", false);
        rig.sample(360, 0, 0, 0, true);
        rig.sink.complete();
        if (rig.last().get(0).keep) rig.sink.complete();
        expect(!rig.last().get(0).keep && endpoint(rig.last().get(0)).equals(new PointF(1598, 1000)),
                "world A hold did not lift after release");
    }

    private static void dialogEscapeAndTimeout() {
        List<Consumer<VaultPrompt.Match>> probes = new ArrayList<>();
        var rig = new Rig((action, result) -> {
            if ("dialog".equals(action) || "a_press".equals(action)) probes.add(result);
            else result.accept(null);
        }, true);
        rig.state.setButtonPressed("south", true);
        rig.sample(0, 0, 0, 0, true);
        rig.state.setButtonPressed("south", false);
        rig.sample(90, 0, 0, 0, true);
        probes.get(0).accept(choiceList(2));
        expect(MenuOverlay.visible, "ring missing");
        // Disconnect/focus loss clears the chooser and the ring.
        rig.state.allowed = false;
        rig.state.clearInputState();
        rig.touch.release();
        expect(!MenuOverlay.visible, "ring survived focus loss");
        expect(probes.size() == 1, "focus loss fired another probe");
    }


    private static void dialogReverifyAfterConfirm() {
        List<Consumer<VaultPrompt.Match>> probes = new ArrayList<>();
        var rig = new Rig((action, result) -> {
            if ("dialog".equals(action) || "a_press".equals(action)) probes.add(result);
            else result.accept(null);
        }, true);
        rig.state.setButtonPressed("south", true);
        rig.sample(0, 0, 0, 0, true);
        rig.state.setButtonPressed("south", false);
        rig.sample(30, 0, 0, 0, true);
        expect(probes.size() == 1, "A did not probe for choices");
        probes.get(0).accept(choiceList(2));
        expect(MenuOverlay.visible, "ring missing after a choice list opened");
        // Confirm row 0.
        rig.state.setButtonPressed("south", true);
        rig.sample(60, 0, 0, 0, true);
        expect(rig.sink.dispatched.size() == 1, "A did not tap the row");
        rig.state.setButtonPressed("south", false);
        rig.sample(80, 0, 0, 0, true);
        rig.sink.complete();
        // The quick re-read fires 400 ms later (>= system screenshot gap) and
        // finds a plain dialogue now.
        SystemClock.time = 460;
        rig.handler.runDue();
        expect(probes.size() == 2, "confirm did not trigger a screen re-read");
        probes.get(1).accept(new DialogChoices.Match(new ArrayList<>(), true, 0.5f, 1570f / 1600f));
        expect(!MenuOverlay.visible, "ring stayed after the choice list was gone");
        // The next A press advances the plain dialogue instead of clicking a row.
        rig.state.setButtonPressed("south", true);
        rig.sample(500, 0, 0, 0, true);
        rig.state.setButtonPressed("south", false);
        rig.sample(530, 0, 0, 0, true);
        expect(probes.size() == 3, "plain-dialogue A was not probed after the list ended");
        probes.get(2).accept(new DialogChoices.Match(new ArrayList<>(), true, 0.5f, 1570f / 1600f));
        rig.sink.complete();
        expect(rig.sink.dispatched.size() == 2 && endpoint(rig.last().get(0)).equals(new PointF(1280, 1570)),
                "dialogue keys did not return to normal after the list ended");
    }


    private static void tabletInteractLongPress() {
        List<Consumer<VaultPrompt.Match>> interactProbes = new ArrayList<>();
        var rig = new Rig((action, result) -> {
            if ("a_press".equals(action) || "interact".equals(action)) interactProbes.add(result);
            else result.accept(null);
        }, true);
        // A pressed: dialogue probe answers "no dialogue", then the world
        // capsule probe answers with the measured capsule point while A is
        // still held, so the finger goes down and stays down.
        rig.state.setButtonPressed("south", true);
        rig.sample(0, 0, 0, 0, true);
        rig.sample(20, 0, 0, 0, true);
        expect(interactProbes.size() == 1, "world A did not probe the interaction capsule");
        interactProbes.get(0).accept(new VaultPrompt.Match(1598f / 2560f, 1000f / 1600f));
        expect(rig.sink.dispatched.size() == 1, "held A did not press the capsule");
        var down = rig.last().get(0);
        expect(down.keep && down.previous == null && endpoint(down).equals(new PointF(1598, 1000)),
                "A hold did not land on the capsule: " + paths(rig.last()));
        rig.sink.complete();
        expect(rig.sink.dispatched.size() == 2, "held contact was not continued");
        var cont = rig.last().get(0);
        expect(cont.keep && cont.previous == down && endpoint(cont).equals(new PointF(1598, 1000)),
                "held contact did not stay stationary at the capsule: " + paths(rig.last()));
        // Keep holding for a while: still one contact, no extra taps.
        for (int i = 0; i < 5; i++) {
            rig.sample(60 + i * 16, 0, 0, 0, true);
            rig.sink.complete();
            expect(rig.last().size() == 1, "extra finger appeared during long press");
            expect(rig.last().get(0).keep && rig.last().get(0).previous != null,
                    "long press dropped the contact early");
        }
        // Release A: the finger lifts at the same point.
        rig.state.setButtonPressed("south", false);
        rig.sample(200, 0, 0, 0, true);
        rig.sink.complete();
        if (rig.sink.dispatched.size() >= 4 && rig.last().get(0).keep) rig.sink.complete();
        var lift = rig.last().get(0);
        expect(!lift.keep && endpoint(lift).equals(new PointF(1598, 1000)),
                "A release did not lift the capsule touch: " + paths(rig.last()));
        rig.sink.complete();
        expect(!rig.touch.hasPendingGesture(), "contact left open after release");

        // Short press: A released before the capsule answers -> one short tap.
        List<Consumer<VaultPrompt.Match>> second = new ArrayList<>();
        var shortRig = new Rig((action, result) -> {
            if ("a_press".equals(action) || "interact".equals(action)) second.add(result);
            else result.accept(null);
        }, true);
        shortRig.state.setButtonPressed("south", true);
        shortRig.sample(0, 0, 0, 0, true);
        shortRig.state.setButtonPressed("south", false);
        shortRig.sample(90, 0, 0, 0, true);
        expect(second.size() == 1, "short A did not probe the capsule");
        second.get(0).accept(new VaultPrompt.Match(1598f / 2560f, 1000f / 1600f));
        shortRig.sink.complete();
        expect(shortRig.sink.dispatched.size() == 1
                        && !shortRig.last().get(0).keep
                        && endpoint(shortRig.last().get(0)).equals(new PointF(1598, 1000)),
                "short A did not stay a single short tap");
    }


    /** Builds a rig whose interaction probes are recorded and answered by the test. */
    private static Rig holdRig(List<Consumer<VaultPrompt.Match>> interact) {
        var rig = new Rig((action, result) -> {
            if ("a_press".equals(action) || "interact".equals(action)) interact.add(result);
            else result.accept(null);
        }, true);
        rig.state.setButtonPressed("south", true);
        rig.sample(0, 0, 0, 0, true);
        interact.get(0).accept(new VaultPrompt.Match(1598f / 2560f, 1000f / 1600f));
        return rig;
    }

    private static void expectHeld(Rig rig, String what) {
        expect(rig.sink.pendingGesture() || rig.touch.hasPendingGesture(), what + ": hold disappeared");
        expect(rig.last().get(0).keep, what + ": finger lifted too early");
    }

    private static void finishLift(Rig rig) {
        for (int i = 0; i < 5 && rig.sink.pendingGesture(); i++) {
            if (!rig.last().get(0).keep) { rig.sink.complete(); break; }
            rig.sink.complete();
        }
        expect(!rig.sink.pendingGesture(), "lift not settled");
        expect(!rig.touch.hasPendingGesture(), "contact left open");
    }

    private static void tabletInteractHoldWatchdog() {
        // Readable-but-absent results: one or two do NOT lift; a present frame
        // resets the streak; three misses spanning >= 1 s lift with a reason.
        PadState.traces.clear();
        List<Consumer<VaultPrompt.Match>> interact = new ArrayList<>();
        var rig = holdRig(interact);
        expect(rig.sink.dispatched.size() == 1 && rig.last().get(0).keep, "hold not started");
        rig.sink.complete();
        expect(rig.last().get(0).keep && rig.last().get(0).previous != null, "hold not continued");
        expect(interact.size() == 1, "watchdog not armed");

        SystemClock.time = 500;
        rig.handler.runDue();
        expect(interact.size() == 2, "watchdog did not probe at 500 ms");
        interact.get(1).accept(null);                  // miss 1 at t=500
        expectHeld(rig, "after 1 readable miss");

        SystemClock.time = 1000;
        rig.handler.runDue();
        expect(interact.size() == 3, "watchdog did not probe at 1000 ms");
        interact.get(2).accept(null);                  // miss 2 at t=1000 (span 500 < 1000)
        expectHeld(rig, "after 2 readable misses");

        SystemClock.time = 1500;
        rig.handler.runDue();
        expect(interact.size() == 4, "watchdog did not probe at 1500 ms");
        interact.get(3).accept(new VaultPrompt.Match(1598f / 2560f, 1000f / 1600f)); // present
        expectHeld(rig, "after a present frame");

        SystemClock.time = 2000;
        rig.handler.runDue();
        interact.get(4).accept(null);                  // streak restarts at t=2000
        expectHeld(rig, "after restarted miss 1");
        SystemClock.time = 2500;
        rig.handler.runDue();
        interact.get(5).accept(null);                  // miss 2 at 2500
        expectHeld(rig, "after restarted miss 2");
        SystemClock.time = 3000;
        rig.handler.runDue();
        expect(interact.size() == 7, "watchdog did not probe at 3000 ms");
        interact.get(6).accept(null);                  // miss 3 at 3000, span 1000 -> lift
        finishLift(rig);
        expect(!rig.last().get(0).keep && endpoint(rig.last().get(0)).equals(new PointF(1598, 1000)),
                "three misses did not lift the finger");
        expect(PadState.traces.contains("interact-hold-release capsule-gone"),
                "capsule-gone reason missing from trace: " + PadState.traces);
        // A still held: no self-restart.
        SystemClock.time = 4000;
        rig.handler.runDue();
        expect(interact.size() == 7, "watchdog kept probing after lift");
        rig.state.setButtonPressed("south", false);
        rig.sample(4020, 0, 0, 0, true);

        // Moved capsule counts the same way; reason is capsule-moved.
        PadState.traces.clear();
        List<Consumer<VaultPrompt.Match>> moved = new ArrayList<>();
        var movedRig = holdRig(moved);
        movedRig.sink.complete();
        SystemClock.time = 500;
        movedRig.handler.runDue();
        moved.get(1).accept(null);
        SystemClock.time = 1000;
        movedRig.handler.runDue();
        moved.get(2).accept(null);
        SystemClock.time = 1500;
        movedRig.handler.runDue();
        moved.get(3).accept(new VaultPrompt.Match(1500f / 2560f, 900f / 1600f));
        finishLift(movedRig);
        expect(PadState.traces.contains("interact-hold-release capsule-moved"),
                "capsule-moved reason missing: " + PadState.traces);

        // Player lets go of A: lifts immediately, reason player.
        PadState.traces.clear();
        List<Consumer<VaultPrompt.Match>> player = new ArrayList<>();
        var playerRig = holdRig(player);
        playerRig.state.setButtonPressed("south", false);
        playerRig.sample(30, 0, 0, 0, true);
        finishLift(playerRig);
        expect(PadState.traces.contains("interact-hold-release player"),
                "player release reason missing: " + PadState.traces);

        // Focus loss / controller disconnect while holding: release() lifts.
        PadState.traces.clear();
        List<Consumer<VaultPrompt.Match>> lostProbes = new ArrayList<>();
        var lost = holdRig(lostProbes);
        lost.sink.complete();
        lost.state.allowed = false;
        lost.state.clearInputState();
        lost.touch.release();
        finishLift(lost);
        expect(PadState.traces.contains("interact-hold-release focus-release"),
                "focus-release reason missing: " + PadState.traces);
        lost.state.allowed = true;
        SystemClock.time = 1200;
        lost.handler.runDue();
        expect(lostProbes.size() == 1, "watchdog kept running after release");
    }

    private static void tabletInteractHoldUnreadable() {
        PadState.traces.clear();
        List<Consumer<VaultPrompt.Match>> interact = new ArrayList<>();
        var rig = holdRig(interact);
        rig.sink.complete();
        // Single unreadable capture: no miss counted, still held, next probe 500 ms later.
        SystemClock.time = 500;
        rig.handler.runDue();
        expect(interact.size() == 2, "watchdog did not probe at 500 ms");
        interact.get(1).accept(VaultPrompt.Match.FAILED);
        expectHeld(rig, "after one unreadable capture");
        SystemClock.time = 1000;
        rig.handler.runDue();
        expect(interact.size() == 3, "single unreadable did not re-arm at 500 ms");
        // A readable present frame clears the unreadable clock and resets the interval.
        interact.get(2).accept(new VaultPrompt.Match(1598f / 2560f, 1000f / 1600f));
        expectHeld(rig, "after readable frame");
        SystemClock.time = 1500;
        rig.handler.runDue();
        expect(interact.size() == 4, "probe missing at 1500 ms");
        // Consecutive error-code-3 results: never treated as absence, interval backs off.
        interact.get(3).accept(VaultPrompt.Match.RATE_LIMITED);  // 1500: 500 -> 1000 ms
        expectHeld(rig, "after error 3 #1");
        SystemClock.time = 2000;
        rig.handler.runDue();
        expect(interact.size() == 4, "error 3 backoff did not extend the interval");
        SystemClock.time = 2500;
        rig.handler.runDue();
        expect(interact.size() == 5, "probe missing after 1000 ms backoff");
        interact.get(4).accept(VaultPrompt.Match.RATE_LIMITED);  // 2500: 1000 -> 2000 ms
        expectHeld(rig, "after error 3 #2");
        SystemClock.time = 3000;
        rig.handler.runDue();
        expect(interact.size() == 5, "second backoff did not extend the interval");
        SystemClock.time = 4500;
        rig.handler.runDue();
        expect(interact.size() == 6, "probe missing after 2000 ms backoff");
        interact.get(5).accept(VaultPrompt.Match.RATE_LIMITED);  // 4500: 2000 -> 3000 ms
        expectHeld(rig, "after error 3 #3");
        SystemClock.time = 7500;
        rig.handler.runDue();
        expect(interact.size() == 7, "probe missing after 3000 ms backoff");
        interact.get(6).accept(VaultPrompt.Match.RATE_LIMITED);
        // 7500 - 1500 >= 5000 ms with no readable capture: give up and lift.
        finishLift(rig);
        expect(!rig.last().get(0).keep && endpoint(rig.last().get(0)).equals(new PointF(1598, 1000)),
                "unreadable timeout did not lift the finger");
        expect(PadState.traces.contains("interact-hold-release unreadable-timeout"),
                "unreadable-timeout reason missing: " + PadState.traces);
    }

    private static void tabletMapDetectsFestivalHud() {
        // Synthetic frames: the original (non-festival) HUD pattern must keep
        // working, and the festival-frame pattern must work on its own.
        int w = 2560, h = 1600;
        int[] oldHud = new int[w * h], festival = new int[w * h];
        int[][] oldPoints = {
            {-34,-45,0xfff2ca}, {-24,-38,0xecac55}, {0,-44,0xab7342}, {-33,0,0xfbeec7},
            {-22,-13,0xab7947}, {0,-16,0xaf7b51}, {-12,9,0xeece80}, {15,11,0xf9df8d},
            {-28,23,0xb17e4b}, {0,30,0x95c8b1}, {-18,34,0xb27d4f}, {24,41,0xab7443},
            {-32,45,0xfff2ca}, {0,47,0xb68856}, {28,45,0xfff2cb}
        };
        int[][] newPoints = {
            {-34,-45,0xfff2ca}, {-34,-30,0xfff1ca}, {-34,-15,0xfff3cd}, {-34,0,0xfff3cd},
            {-34,15,0xfff3cd}, {-34,30,0xfff1ca}, {-34,45,0xfff2ca},
            {-20,-49,0xfff2cb}, {25,-49,0xfff2cb}, {-20,48,0xfff2cb}, {20,48,0xfff2cb},
            {36,45,0xfff1ca}, {36,-30,0xc59d70}, {36,0,0xc59d70}, {36,30,0xc49e70},
            {36,15,0xc59d70}
        };
        for (int[] p : oldPoints) oldHud[(93 + p[1]) * w + (125 + p[0])] = p[2];
        for (int[] p : newPoints) festival[(93 + p[1]) * w + (125 + p[0])] = p[2];
        TabletMapScreen.Target oldTarget = TabletMapScreen.find("map", w, h, (x, y) -> oldHud[y * w + x]);
        expect(oldTarget != null && oldTarget.view == TabletMapScreen.View.WORLD,
                "original HUD pattern no longer recognised");
        TabletMapScreen.Target newTarget = TabletMapScreen.find("map", w, h, (x, y) -> festival[y * w + x]);
        expect(newTarget != null && newTarget.view == TabletMapScreen.View.WORLD,
                "festival HUD pattern not recognised");
        int[] blank = new int[w * h];
        expect(TabletMapScreen.find("map", w, h, (x, y) -> blank[y * w + x]) == null,
                "blank screen taken for the world HUD");
        // Real captures: festival-season world screens must be WORLD; bag,
        // dialogue and title screens must not.
        String fixtures = System.getProperty("dialog.fixtures", "evidence");
        if (!new java.io.File(fixtures, "96-map-open.png").isFile()) {
            System.out.println("SKIP tablet-map real captures (no fixtures)");
            return;
        }
        try {
            for (String world : new String[]{"96-map-open.png", "82-seg2-ready.png", "35-after-walk.png"}) {
                Shot shot = new Shot(fixtures + "/" + world);
                TabletMapScreen.Target target = TabletMapScreen.find("map", shot.w, shot.h, shot);
                expect(target != null && target.view == TabletMapScreen.View.WORLD,
                        world + " (festival HUD) was not recognised as world");
            }
            for (String other : new String[]{"90-bag-open.png", "106-after-b.png", "59-loaded.png",
                    "31-dlg-a-2.png", "20-title.png"}) {
                Shot shot = new Shot(fixtures + "/" + other);
                TabletMapScreen.Target target = TabletMapScreen.find("map", shot.w, shot.h, shot);
                expect(target == null || target.view != TabletMapScreen.View.WORLD,
                        other + " was mistaken for the world HUD");
            }
        } catch (AssertionError e) {
            throw e;
        } catch (Exception e) {
            throw new AssertionError("cannot read fixture: " + e);
        }
    }

    private static void tabletCloseUiWorldNoTap() {
        List<Consumer<VaultPrompt.Match>> checks = new ArrayList<>();
        var rig = new Rig((action, result) -> {
            if ("close_ui_smart".equals(action) || "map".equals(action)) checks.add(result);
            else result.accept(null);
        }, true);
        // B pressed in the plain world: the controller asks first, no touch yet.
        rig.state.setButtonPressed("east", true);
        rig.sample(0, 0, 0, 0, true);
        rig.state.setButtonPressed("east", false);
        rig.sample(60, 0, 0, 0, true);
        expect(checks.size() == 1 && rig.sink.dispatched.isEmpty(),
                "B in world tapped before checking the screen");
        checks.get(0).accept(new TabletMapScreen.Target(TabletMapScreen.View.WORLD, 125, 93, false));
        expect(rig.sink.dispatched.isEmpty(), "B in world still clicked the bag area");
        // Second B only 120 ms after the last capture: wait for the 400 ms gap.
        rig.state.setButtonPressed("east", true);
        rig.sample(120, 0, 0, 0, true);
        rig.state.setButtonPressed("east", false);
        rig.sample(160, 0, 0, 0, true);
        expect(checks.size() == 1, "checkCloseUi captured again inside the system gap");
        SystemClock.time = 400;
        rig.handler.runDue();
        expect(checks.size() == 2, "delayed close-UI check did not fire after the gap");
        // Bag open: screen is not world -> the verified close spot is tapped.
        checks.get(1).accept(null);
        rig.sink.complete();
        expect(rig.sink.dispatched.size() == 1
                        && endpoint(rig.last().get(0)).equals(new PointF(2429, 70)),
                "B with a screen open did not tap the close spot");
        // Release while the check is in flight: no late tap.
        rig.state.setButtonPressed("east", true);
        rig.sample(850, 0, 0, 0, true);
        rig.state.setButtonPressed("east", false);
        rig.sample(880, 0, 0, 0, true);
        expect(checks.size() == 3, "third check missing");
        rig.touch.release();
        checks.get(2).accept(null);
        expect(rig.sink.dispatched.size() == 1, "stale close tap fired after release");
        // Unreadable screen (failed / error 3): documented fallback taps the close spot.
        rig.state.setButtonPressed("east", true);
        rig.sample(1300, 0, 0, 0, true);
        rig.state.setButtonPressed("east", false);
        rig.sample(1330, 0, 0, 0, true);
        expect(checks.size() == 4, "fourth check missing");
        checks.get(3).accept(VaultPrompt.Match.RATE_LIMITED);
        rig.sink.complete();
        expect(rig.sink.dispatched.size() == 2
                        && endpoint(rig.last().get(0)).equals(new PointF(2429, 70)),
                "unreadable close-UI check did not keep the old close tap");
        expect(PadState.traces.contains("close-ui-unreadable-tap"),
                "unreadable close-UI fallback not traced");
    }

    private static void aPressSingleCaptureNoError3() {
        List<String> issued = new ArrayList<>();
        List<Consumer<VaultPrompt.Match>> callbacks = new ArrayList<>();
        var rig = new Rig((action, result) -> {
            issued.add(action);
            callbacks.add(result);
        }, true);
        rig.state.setButtonPressed("south", true);
        rig.sample(0, 0, 0, 0, true);
        rig.state.setButtonPressed("south", false);
        rig.sample(40, 0, 0, 0, true);
        expect(issued.size() == 1 && "a_press".equals(issued.get(0)),
                "0.4.0 A press must issue exactly ONE a_press capture, got: " + issued);
        // Simulate single-frame Interact hit: no second screenshot issued!
        callbacks.get(0).accept(new VaultPrompt.Match(1598f / 2560f, 1000f / 1600f));
        expect(issued.size() == 1, "second screenshot issued after a_press hit: " + issued);
        rig.sink.complete();
        expect(rig.sink.dispatched.size() == 1
                        && endpoint(rig.last().get(0)).equals(new PointF(1598, 1000)),
                "single-frame a_press did not tap the interact capsule");
    }

    private static void tabletCloseUiPhoneAndMap() {
        List<String> issued = new ArrayList<>();
        List<Consumer<VaultPrompt.Match>> callbacks = new ArrayList<>();
        var rig = new Rig((action, result) -> {
            issued.add(action);
            callbacks.add(result);
        }, true);
        // Phone screen -> B taps (157, 220)
        rig.state.setButtonPressed("east", true);
        rig.sample(0, 0, 0, 0, true);
        rig.state.setButtonPressed("east", false);
        rig.sample(50, 0, 0, 0, true);
        expect(issued.size() == 1 && "close_ui_smart".equals(issued.get(0)),
                "B did not request close_ui_smart: " + issued);
        callbacks.get(0).accept(new TabletMapScreen.Target(TabletMapScreen.View.PHONE, 157, 220, false));
        rig.sink.complete();
        expect(rig.sink.dispatched.size() == 1
                        && endpoint(rig.last().get(0)).equals(new PointF(157, 220)),
                "B on Phone did not tap close button (157, 220): " + paths(rig.last()));
        // Map screen -> B taps (2427, 91)
        rig.state.setButtonPressed("east", true);
        rig.sample(500, 0, 0, 0, true);
        rig.state.setButtonPressed("east", false);
        rig.sample(540, 0, 0, 0, true);
        expect(issued.size() == 2 && "close_ui_smart".equals(issued.get(1)),
                "second B did not request close_ui_smart");
        callbacks.get(1).accept(new TabletMapScreen.Target(TabletMapScreen.View.MAP, 2427, 91, false));
        rig.sink.complete();
        expect(rig.sink.dispatched.size() == 2
                        && endpoint(rig.last().get(0)).equals(new PointF(2427, 91)),
                "B on Map did not tap close button (2427, 91): " + paths(rig.last()));
    }

    private static void expect(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

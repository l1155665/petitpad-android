package com.petitpad.gamepad;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class PadRegression {
    public static void main(String[] args) {
        checkAxisResponse();
        checkButtonsAndChords();
        checkTabletHud();
        checkCamera();
        checkFeedback();
        checkToolAim();
        checkToolDrag();
        checkMenuNavigation();
        System.out.println("PetitPad axis, button, camera and tool-aim regressions passed");
    }

    private static void checkToolAim() {
        ToolAim aim = new ToolAim();
        aim.update(false, 1f, 0f);
        check(!aim.active() && !aim.blocksTool() && !aim.blocksCamera());
        aim.update(true, 1f, 0f);
        check(!aim.active() && !aim.blocksCamera());
        aim.update(false, 0f, 0f);
        aim.update(true, 0.06f, 0f);
        check(!aim.active() && aim.hasToolPriority());
        aim.update(true, 1f, 0f);
        check(aim.active() && !aim.blocksTool() && aim.blocksCamera());
        aim.update(true, -1f, 0f);
        check(aim.active() && !aim.blocksTool());
        aim.update(false, -1f, 0f);
        check(!aim.active() && aim.blocksCamera());
        aim.update(false, 0f, 0f);
        check(!aim.blocksCamera());

        aim.update(true, 0f, 0.4f);
        aim.interrupt();
        aim.update(true, 0.4f, 0f);
        check(!aim.active() && aim.blocksTool() && aim.blocksCamera());
        aim.update(false, 0.4f, 0f);
        check(!aim.active() && !aim.blocksTool() && aim.blocksCamera());
        aim.update(false, 0f, 0f);
        check(!aim.blocksCamera());
        aim.update(true, 0.4f, 0f);
        check(aim.active());

        float[] atRest = ToolAim.axes(0.04f, 0.04f, 0.09f);
        near(0f, atRest[0]);
        near(0f, atRest[1]);
        near(0f, ToolAim.axes(Float.NaN, 1f, 0.09f)[1]);
        float last = 0f;
        for (float input : new float[]{0.2f, 0.35f, 0.5f, 0.8f, 0.95f, 1f}) {
            float offset = ToolAim.axes(input, 0f, 0.09f)[0];
            check(offset > last);
            last = offset;
        }
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                if (x == 0 && y == 0) continue;
                float[] result = ToolAim.axes(x, y, 0.09f);
                near(1f, (float) Math.hypot(result[0], result[1]));
                check(Integer.signum(x) == (int) Math.signum(result[0]));
                check(Integer.signum(-y) == (int) Math.signum(result[1]));
            }
        }
    }

    private static void checkToolDrag() {
        ToolAim.Drag drag = new ToolAim.Drag(2260, 1203, 100, 50, 2560, 1600, 0);
        drag.advance(Float.NaN, 0f, 10);
        drag.advance(0.02f, 0f, 26);
        check(drag.x() == 2260 && drag.y() == 1203);
        drag.advance(1f, 0f, 42);
        check(drag.x() > 2260 && drag.y() == 1203);
        int beforeStall = drag.x();
        drag.advance(1f, 0f, 1000);
        check(drag.x() - beforeStall <= 36);
        // A long hold at an edge must not store invisible displacement.
        for (int ms = 1016; ms <= 1816; ms += 16) drag.advance(1f, 0f, ms);
        check(drag.x() == 2559 && drag.y() == 1203);
        drag.advance(-1f, 0f, 1832);
        int reversed = drag.x();
        check(reversed == 2547);
        drag.advance(0f, 0f, 1848);
        drag.advance(0f, 0f, 3848);
        check(drag.x() == reversed && drag.y() == 1203);

        int time = 3864;
        for (; time <= 9000; time += 16) drag.advance(-1f, -1f, time);
        check(drag.x() == 100 && drag.y() == 50);
        drag.advance(0f, 1f, time);
        check(drag.x() == 100 && drag.y() > 50);
    }
    private static void checkMenuNavigation() {
        MenuNavigation nav = new MenuNavigation();
        nav.start(0, 0, 2560, 1600, 0);
        check(nav.x() == 1280 && nav.y() == 800);
        nav.move(0.5f, -0.5f, 16);
        check(nav.x() > 1280 && nav.y() < 800);
        nav.step(1, 1);
        check(nav.x() > 1280 && nav.y() >= 0 && nav.y() < 1600);
        MenuNavigation.Swipe swipe = nav.swipe(0f, 0f);
        check(swipe == null);
        swipe = nav.swipe(1f, 0f);
        check(swipe != null && swipe.endX > swipe.x && swipe.endY == swipe.y);
        check(nav.swipe(1f, 0f) == null);
        check(nav.swipe(0f, 0f) == null);
        swipe = nav.swipe(-1f, 0f);
        check(swipe != null && swipe.endX < swipe.x);
        nav.start(0, 0, 100, 100, 0);
        for (int ms = 16; ms <= 1600; ms += 16) nav.move(1f, 1f, ms);
        check(nav.x() == 99 && nav.y() == 99);
        nav.move(-1f, -1f, 1616);
        check(nav.x() >= 0 && nav.y() >= 0);
    }


    private static void checkAxisResponse() {
        near(0.03f, PadMotion.centerAxisValue(0.03f, -1f, 1f));
        near(0f, PadMotion.centerAxisValue(Float.NaN, -1f, 1f));
        near(-0.5f, PadMotion.centerAxisValue(-16f, -32f, 128f));
        near(1f, PadMotion.centerAxisValue(255f, -32f, 128f));
        near(0.5f, PadMotion.triggerValue(511.5f, 0f, 1023f));
        near(0f, PadMotion.triggerValue(-1f, -1f, 1f));
        check(PadMotion.triggerPressed(0.36f, false, 0.35f, 0.20f));
        check(PadMotion.triggerPressed(0.23f, true, 0.35f, 0.20f));
        check(!PadMotion.triggerPressed(0.20f, true, 0.35f, 0.20f));
        check(!PadMotion.triggerPressed(0.23f, false, 0.35f, 0.20f));

        float[] idle = PadState.movementAxes(0.05f, -0.05f, 0.04f, 0.03f, 0.10f, 0.09f, 1f, 1f, false);
        for (float axis : idle) near(0f, axis);
        float[] moving = PadState.movementAxes(1f, 1f, 0f, 1f, 0.10f, 0.09f, 1f, 1.5f, false);
        near(1f, (float) Math.hypot(moving[0], moving[1]));
        near(-moving[0], moving[1]);
        near(-1.5f, moving[3]);
        float[] inverted = PadState.movementAxes(0f, 0f, 0f, 1f, 0.10f, 0.09f, 1f, 1.5f, true);
        near(1.5f, inverted[3]);
        float previous = 0f;
        for (float input : new float[]{0.2f, 0.35f, 0.5f, 0.8f, 0.95f, 1f}) {
            float[] response = PadState.movementAxes(input, 0f, -input, 0f, 0.10f, 0.09f, 1f, 1f, false);
            check(response[0] > previous && response[2] < 0f);
            previous = response[0];
        }
        float[] slight = PadState.movementAxes(0.2f, 0.08f, 0.2f, -0.08f, 0.10f, 0.09f, 1f, 1f, false);
        check(slight[0] > 0.33f && slight[1] < 0f && slight[3] > 0f);
        float[] sensitive = PadState.movementAxes(0.2f, 0.08f, 0.2f, -0.08f, 0.10f, 0.09f, 1.3f, 1.25f, false);
        check(sensitive[0] > slight[0] && sensitive[2] > slight[2]);
        near(0.10f, PadState.migrateDeadzone(0.18f, 0.18f, 0.10f));
        near(0.24f, PadState.migrateDeadzone(0.24f, 0.18f, 0.10f));
    }

    private static void checkCamera() {
        check(CameraMotion.segment(0) == 16 && CameraMotion.gap(5) == 32);
        for (int ms = 0; ms <= 40; ms += 8) check(CameraMotion.gap(ms) == ms);
        check(CameraMotion.gap(-8) == 32 && CameraMotion.gap(48) == 32);
        check(CameraMotion.migrateGap(8, 0, 16, 45, false, 0, false) == 32);
        check(CameraMotion.migrateGap(8, 1, 16, 45, false, 0, false) == 8);
        check(CameraMotion.migrateGap(8, 0, 16, 52, false, 0, false) == 8);
        check(CameraMotion.migrateGap(24, 0, 16, 45, false, 0, false) == 24);
        check(CameraMotion.rightAnchor(-1) == 45 && CameraMotion.landing(100) == 0);
        for (int right : new int[]{60, 52, 45}) {
            for (boolean centered : new boolean[]{false, true}) {
                for (int wait : new int[]{0, 8, 16, 33}) {
                    check(CameraMotion.landing(wait) == wait);
                    CameraMotion c = new CameraMotion();
                    c.land(2560, 1600, 1, 0, right, centered, wait, 0);
                    check(c.startX == Math.round(25.6f * right) && c.startX == c.endX && !c.lift);
                    c.plan(2560, 1600, 1, 0, true, c.endX, c.endY, 16, wait, right, centered);
                    check(c.endX - c.startX == 19);
                    c.plan(2560, 1600, -1, 0, false, 0, 0, 16, 80, right, centered);
                    check(c.startX == Math.round(2560 * (centered ? .60f : .74f)) && c.endX < c.startX);
                }
            }
        }
        for (int ms : new int[]{16, 24, 32}) {
            CameraMotion c = new CameraMotion();
            int travel = 0;
            for (int t = 0; t < 384; t += ms) {
                c.plan(2560, 1600, 1, 0, t > 0, c.endX, c.endY, ms, t);
                check(!c.lift && c.endX > c.startX && c.endY == c.startY);
                travel += c.endX - c.startX;
            }
            check(travel == 461); // Same rate with fractional error carried between segments.
            c.plan(2560, 1600, -1, 0, true, c.endX, c.endY, ms, 5000);
            check(c.endX < c.startX && c.startX - c.endX <= 44);
            for (float[] axes : new float[][]{{1,0},{-1,0},{0,1},{0,-1},{2,-2},{-2,2}}) {
                boolean continuing = false;
                int lifts = 0;
                for (int t = 0; t < 9100; t += ms) {
                    int x = c.endX, y = c.endY;
                    c.plan(2560,1600,axes[0],axes[1],continuing,x,y,ms,t);
                    if (continuing) check(c.startX == x && c.startY == y);
                    check(c.endX >= 1075 && c.endX <= 1971 && c.endY >= 384 && c.endY <= 1168);
                    if (c.lift) lifts++;
                    continuing = !c.lift;
                }
                check(lifts > 0);
                if (axes[0] == 1 && axes[1] == 0) check(lifts < 16);
            }
            c.reset();
            check(!c.lift);
        }
    }

    private static void checkFeedback() {
        ButtonFeedback.Output absent = level -> ButtonFeedback.Result.UNAVAILABLE;
        ButtonFeedback.Output pad = level -> ButtonFeedback.Result.CONTROLLER;
        ButtonFeedback.Output tablet = level -> ButtonFeedback.Result.TABLET;
        ButtonFeedback.Output never = level -> { throw new AssertionError(); };
        check(ButtonFeedback.route(0, never, never) == ButtonFeedback.Result.OFF);
        check(ButtonFeedback.route(1, pad, never) == ButtonFeedback.Result.CONTROLLER);
        check(ButtonFeedback.route(2, absent, tablet) == ButtonFeedback.Result.TABLET);
        check(ButtonFeedback.route(1, level -> ButtonFeedback.Result.FAILED, tablet).sent());
        check(ButtonFeedback.route(1, absent, level -> ButtonFeedback.Result.BLOCKED) == ButtonFeedback.Result.BLOCKED);
        check(!ButtonFeedback.route(1, absent, absent).sent());
    }

    private static void checkTabletHud() {
        check(GameHud.usesTabletLayout(2560, 1600));
        check(!GameHud.usesTabletLayout(2560, 1440));
        check(!GameHud.usesTabletLayout(1600, 2560));
        near(0.206f, GameHud.movementX(true));
        float light = PadState.movementAxes(0.2f, 0f, 0f, 0f, 0.10f, 0.09f, 1f, 1f, false)[0];
        check(light * GameHud.movementRadius(true) * 1600 > 60f);
        for (PadState.ActionSpec action : PadState.ACTION_CATALOG) {
            if (action.id.equals("bag")) {
                near(0.957f, GameHud.actionX(action, true));
                near(0.054f, GameHud.actionY(action, true));
                near(action.touchX, GameHud.actionX(action, false));
            }
        }
    }

    private static void checkButtonsAndChords() {
        Map<String, PadState.ActionSpec> actions = new LinkedHashMap<>();
        Map<String, String> bindings = new LinkedHashMap<>();
        for (PadState.ActionSpec action : PadState.ACTION_CATALOG) {
            actions.put(action.id, action);
            bindings.put(action.id, action.defaultChord);
        }
        PadChordResolver resolver = new PadChordResolver();
        PadState.ActionFrame pressed = resolver.step(Set.of("west", "r2"), bindings, actions, 0);
        check(pressed.tappedActions.equals(Set.of("bag")) && pressed.heldActions.equals(Set.of("use_tool")));
        PadState.ActionFrame repeated = resolver.step(Set.of("west", "r2"), bindings, actions, 1);
        check(repeated.tappedActions.isEmpty() && repeated.heldActions.equals(Set.of("use_tool")));
        check(repeated == resolver.step(Set.of("r2", "west"), bindings, actions, 2));
        PadState.ActionFrame released = resolver.step(Set.of(), bindings, actions, 3);
        check(released.tappedActions.isEmpty() && released.heldActions.isEmpty());

        String[][] combos = {{"dpad_up", "starbay"}, {"dpad_down", "guidebook"},
                {"dpad_left", "lomi_trace"}, {"dpad_right", "memo"}, {"north", "chat"}};
        for (String[] combo : combos) {
            for (boolean reverse : new boolean[]{false, true}) {
                resolver.reset();
                String first = reverse ? combo[0] : "l1";
                String second = reverse ? "l1" : combo[0];
                PadState.ActionFrame pending = resolver.step(Set.of(first), bindings, actions, 10);
                check(pending.tappedActions.isEmpty() && pending.heldActions.isEmpty());
                PadState.ActionFrame chord = resolver.step(Set.of("l1", combo[0]), bindings, actions, 35);
                check(chord.tappedActions.equals(Set.of(combo[1])) && chord.heldActions.isEmpty());
                check(resolver.step(Set.of("l1", combo[0]), bindings, actions, 40).tappedActions.isEmpty());
                check(resolver.step(Set.of(second), bindings, actions, 45).tappedActions.isEmpty());
                check(resolver.step(Set.of(), bindings, actions, 50).tappedActions.isEmpty());
            }
        }
        resolver.reset();
        check(resolver.step(Set.of("dpad_up"), bindings, actions, 100).tappedActions.isEmpty());
        check(resolver.nextDeadline() == 170);
        check(resolver.step(Set.of("dpad_up"), bindings, actions, 170).tappedActions.equals(Set.of("map")));
        check(resolver.step(Set.of("l1", "dpad_up"), bindings, actions, 180).tappedActions.isEmpty());
        check(resolver.step(Set.of(), bindings, actions, 190).tappedActions.isEmpty());
        resolver.step(Set.of("dpad_up"), bindings, actions, 200);
        check(resolver.step(Set.of(), bindings, actions, 220).tappedActions.equals(Set.of("map")));
        resolver.step(Set.of("north"), bindings, actions, 230);
        check(resolver.step(Set.of(), bindings, actions, 250).tappedActions.equals(Set.of("vault")));
        resolver.step(Set.of("north"), bindings, actions, 260);
        resolver.reset();
        check(resolver.nextDeadline() == Long.MAX_VALUE);
        check(resolver.step(Set.of(), bindings, actions, 400).tappedActions.isEmpty());

        for (PadState.ActionSpec action : actions.values()) {
            String key = action.defaultChord;
            if (key.contains("+")) continue;
            resolver.reset();
            PadState.ActionFrame down = resolver.step(Set.of(key), bindings, actions, 0);
            PadState.ActionFrame held = resolver.step(Set.of(key), bindings, actions, 100);
            PadState.ActionFrame up = resolver.step(Set.of(), bindings, actions, 200);
            if ("hold".equals(action.mode)) {
                check(held.heldActions.equals(Set.of(action.id)) && up.heldActions.isEmpty());
                check(down.tappedActions.isEmpty() && held.tappedActions.isEmpty() && up.tappedActions.isEmpty());
            } else {
                long count = java.util.stream.Stream.of(down, held, up)
                        .filter(frame -> frame.tappedActions.contains(action.id)).count();
                check(count == 1);
            }
        }

        bindings.put(ToolAim.ACTION, "r1");
        bindings.put("sprint", "r2");
        resolver.reset();
        PadState.ActionFrame rebound = resolver.step(Set.of("r1"), bindings, actions, 0);
        check(rebound.heldActions.equals(Set.of(ToolAim.ACTION)));
        check(!resolver.step(Set.of("r2"), bindings, actions, 20).heldActions.contains(ToolAim.ACTION));
    }

    private static void near(float expected, float actual) {
        check(Math.abs(expected - actual) < 0.0001f);
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}

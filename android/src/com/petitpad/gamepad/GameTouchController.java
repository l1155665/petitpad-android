package com.petitpad.gamepad;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.Rect;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/** Runs one Android gesture stream for movement, camera, taps and held buttons. */
final class GameTouchController {
    private static final int TAP_SEGMENT_MS = 32;
    private final CameraMotion camera = new CameraMotion();
    private final ToolAim toolAim = new ToolAim();
    private ToolAim.Drag toolDrag;
    private boolean endingLook;
    private boolean waitingForLook;
    private final Runnable restartLook = () -> {
        waitingForLook = false;
        dispatchNext();
    };
    private static final String MOVE = "left_stick";
    private static final String LOOK = "right_stick";
    private static final String MENU_OPEN = "tablet_tool_open";
    private static final long MENU_READY_MS = 320;
    private boolean menuHeld, menuActive, menuChosen, menuClosing, menuDrain, menuLastNeutral;
    private long menuReadyAt;
    private Set<String> menuPreviousHeld = java.util.Collections.emptySet();
    private final Runnable closeToolMenu = this::closeToolMenuNow;
    private final Runnable toolGuide = this::showToolGuide;
    private int menuRow = -1;
    private boolean menuStickLatched;
    private final MenuNavigation navigation = new MenuNavigation();
    private final MenuOverlay overlay;
    private boolean pointerActive, pointerReady, pointerDrain, pointerToggleHeld, pointerClickHeld;
    private float[] pointerAxes = new float[4];
    private MenuNavigation.Swipe pointerSwipe;
    private PointF pointerTap;
    private final Runnable pointerTick = this::tickPointer;

    private void closeToolMenuNow() {
        if (!menuClosing) return;
        menuClosing = false;
        if (state.canDispatchGestures()) {
            enqueueTap(menuTap("tablet_tool_close", 0.5f, 0.4375f));
            dispatchNext();
        }
        if (menuLastNeutral) menuDrain = false;
    }

    private static final class Contact {
        final PointF point;
        final GestureDescription.StrokeDescription stroke;

        Contact(PointF point, GestureDescription.StrokeDescription stroke) {
            this.point = point;
            this.stroke = stroke;
        }
    }

    private final AccessibilityService service;
    private final Handler handler;
    private final PadState state;
    private final Rect bounds = new Rect();
    private final Queue<PadState.ActionSpec> taps = new ArrayDeque<>();
    private final Map<String, PointF> held = new LinkedHashMap<>();
    private final Set<String> endingHolds = new HashSet<>();
    private Map<String, Contact> open = new LinkedHashMap<>();
    private boolean inFlight;
    private boolean tabletLayout;
    private boolean slowWalk;
    private java.util.Set<String> previousHeld = java.util.Collections.emptySet();
    private boolean feedback;
    private float[] axes = new float[4];
    private float[] aimAxes = new float[2];
    private final float[] pendingPulse = new float[4];

    GameTouchController(AccessibilityService service, Handler handler, PadState state) {
        this.service = service;
        this.handler = handler;
        this.state = state;
        overlay = new MenuOverlay(service);
    }

    void setBounds(Rect newBounds) {
        bounds.set(newBounds);
        tabletLayout = GameHud.usesTabletLayout(bounds.width(), bounds.height());
    }

    void update(PadState.ActionFrame frame, boolean latest) {
        float[] currentAxes = state.movementAxes();
        if (updatePointer(frame, latest)) return;
        boolean menuCapture = updateToolMenu(frame, currentAxes);
        if (menuCapture) {
            frame = new PadState.ActionFrame(java.util.Collections.emptySet(),
                    java.util.Collections.emptySet(), java.util.Collections.emptySet());
            cancelRestart();
            Arrays.fill(pendingPulse, 0f);
        }
        boolean wasAiming = toolAim.active();
        boolean toolWasBlocked = toolAim.blocksTool();
        aimAxes = state.toolAimAxes();
        toolAim.update(frame.heldActions.contains(ToolAim.ACTION), aimAxes[0], aimAxes[1]);
        if (toolAim.blocksCamera()) {
            cancelRestart();
            pendingPulse[2] = pendingPulse[3] = 0f;
        }
        feedback |= !frame.tappedActions.isEmpty() || !previousHeld.containsAll(frame.heldActions);
        previousHeld = frame.heldActions;
        // Preserve a short button press that began and ended during the previous segment.
        for (String action : held.keySet()) {
            if (frame.heldActions.contains(action)) continue;
            boolean currentContact = open.containsKey(action) && endingHolds.add(action);
            if (ToolAim.ACTION.equals(action) && (wasAiming || toolWasBlocked || toolAim.blocksTool())) continue;
            if (!currentContact) enqueueTap(state.getActionSpec(action));
        }
        held.clear();
        slowWalk = frame.heldActions.contains("slow_walk");
        for (String action : frame.heldActions) {
            if ("slow_walk".equals(action) || "show_mouse".equals(action)) continue;
            if (!GameHud.supportsAction(action, tabletLayout)
                    || (tabletLayout && "tool_wheel".equals(action))) continue;
            if (ToolAim.ACTION.equals(action) && toolAim.blocksTool()) continue;
            PadState.ActionSpec spec = state.getActionSpec(action);
            if (spec != null) held.put(action, actionPoint(spec));
        }
        for (String action : frame.tappedActions) {
            if (ToolAim.ACTION.equals(action) && (wasAiming || toolWasBlocked || toolAim.blocksTool())) continue;
            if (tabletLayout && "stow_tool".equals(action)
                    && (wasAiming || open.containsKey(ToolAim.ACTION) || frame.heldActions.contains(ToolAim.ACTION))) continue;
            enqueueTap(state.getActionSpec(action));
        }
        axes = menuCapture ? new float[4] : currentAxes;
        rememberPulse(MOVE, 0);
        if (!toolAim.blocksCamera() && !endingLook && !waitingForLook) rememberPulse(LOOK, 2);
        if (latest) {
            dispatchNext();
            if (feedback) state.requestButtonFeedback();
            feedback = false;
        }
    }

    private boolean updatePointer(PadState.ActionFrame frame, boolean latest) {
        boolean toggle = frame.heldActions.contains("show_mouse");
        boolean toggleEdge = (toggle && !pointerToggleHeld) || frame.tappedActions.contains("show_mouse");
        pointerToggleHeld = toggle;
        boolean click = frame.heldActions.contains("interact");
        boolean clickEdge = (click && !pointerClickHeld) || frame.tappedActions.contains("interact");
        pointerClickHeld = click;
        if (pointerActive && (toggleEdge || frame.tappedActions.contains("close_ui"))) {
            endPointer();
        } else if (toggleEdge && !pointerActive && !menuActive && !menuClosing
                && !menuDrain && state.canDispatchGestures() && !bounds.isEmpty()
                && !frame.heldActions.contains(ToolAim.ACTION) && !frame.tappedActions.contains(ToolAim.ACTION)
                && !open.containsKey(ToolAim.ACTION) && !held.containsKey(ToolAim.ACTION)) {
            navigation.start(bounds.left, bounds.top, bounds.right, bounds.bottom, SystemClock.uptimeMillis());
            if (overlay.pointer(bounds, navigation.x(), navigation.y(), false)) {
                pointerActive = true;
                pointerReady = false;
                // A fresh toggle after disconnect can safely show the guide even
                // before an unchanged neutral axis has produced a motion event.
                // No touch is possible until all inputs have returned to neutral.
                pointerDrain = false;
                cancelRestart();
                toolAim.interrupt();
                taps.clear();
                held.clear();
                previousHeld = java.util.Collections.emptySet();
                axes = new float[4];
                Arrays.fill(pendingPulse, 0f);
            }
        }
        if (!pointerActive && !pointerDrain) return false;

        pointerAxes = state.menuAxes();
        boolean neutral = state.buttonsNeutral() && centered(pointerAxes);
        if (!pointerActive) {
            if (neutral) {
                pointerDrain = false;
                toolAim.update(false, 0f, 0f);
            }
        } else if (!pointerReady) {
            if (neutral) {
                pointerReady = true;
                navigation.swipe(0f, 0f);
                overlay.pointer(bounds, navigation.x(), navigation.y(), true);
            }
        } else {
            navigation.move(pointerAxes[0], pointerAxes[1], SystemClock.uptimeMillis());
            MenuNavigation.Swipe swipe = navigation.swipe(pointerAxes[2], pointerAxes[3]);
            // One explicit fresh click or swipe, never buffer input for a later screen.
            if (!inFlight && pointerTap == null && pointerSwipe == null && open.isEmpty()) {
                if (clickEdge && swipe == null && centered(pointerAxes)) {
                    pointerTap = new PointF(navigation.x(), navigation.y());
                } else if (swipe != null && !click && !clickEdge) {
                    pointerSwipe = swipe;
                } else if (frame.tappedActions.size() == 1) {
                    switch (frame.tappedActions.iterator().next()) {
                        case "map": navigation.step(0, -1); break;
                        case "camera": navigation.step(1, 0); break;
                        case "meal": navigation.step(0, 1); break;
                        case "emote": navigation.step(-1, 0); break;
                        default: break;
                    }
                }
            }
            overlay.pointer(bounds, navigation.x(), navigation.y(), true);
            handler.removeCallbacks(pointerTick);
            if (pointerAxes[0] != 0 || pointerAxes[1] != 0) handler.postDelayed(pointerTick, 16);
        }
        if (latest) dispatchNext();
        return true;
    }

    private static boolean centered(float[] values) {
        for (float value : values) if (value != 0f) return false;
        return true;
    }

    private void tickPointer() {
        if (!pointerActive || !pointerReady || !state.canDispatchGestures()) return;
        navigation.move(pointerAxes[0], pointerAxes[1], SystemClock.uptimeMillis());
        overlay.pointer(bounds, navigation.x(), navigation.y(), true);
        if (pointerAxes[0] != 0 || pointerAxes[1] != 0) handler.postDelayed(pointerTick, 16);
    }

    private void endPointer() {
        pointerDrain |= pointerActive;
        pointerActive = pointerReady = false;
        pointerSwipe = null;
        pointerTap = null;
        handler.removeCallbacks(pointerTick);
        overlay.hide();
        pointerAxes = new float[4];
    }

    /** LT opens the tablet's vertical tool list. Only a fresh, deliberate key
     * after it opens selects a row. Outside this temporary menu normal chords
     * and custom logical bindings remain in the resolver. */
    private boolean updateToolMenu(PadState.ActionFrame frame, float[] currentAxes) {
        if (!tabletLayout) return false;
        long now = SystemClock.uptimeMillis();
        boolean wheel = frame.heldActions.contains("tool_wheel");
        if (wheel && !menuHeld && !menuDrain && !menuClosing
                && frame.heldActions.size() == 1 && frame.tappedActions.isEmpty()
                && !open.containsKey(ToolAim.ACTION) && !held.containsKey(ToolAim.ACTION)) {
            menuActive = true;
            menuChosen = false;
            menuRow = -1;
            menuStickLatched = false;
            menuReadyAt = Long.MAX_VALUE;
            enqueueTap(menuTap(MENU_OPEN, 0.907f, 0.547f));
        }
        menuHeld = wheel;
        if (menuActive && !wheel) {
            handler.removeCallbacks(toolGuide);
            overlay.hide();
            menuActive = false;
            menuDrain = true;
            if (!menuChosen && !taps.removeIf(tap -> MENU_OPEN.equals(tap.id))
                    && menuReadyAt != Long.MAX_VALUE) {
                menuClosing = true;
                long delay = Math.max(0, menuReadyAt - now);
                if (delay == 0) closeToolMenu.run();
                else handler.postDelayed(closeToolMenu, delay);
            }
        }
        if (menuActive && !menuChosen && now >= menuReadyAt) {
            float[] menuAxes = state.menuAxes();
            if (Math.abs(menuAxes[1]) < 0.20f) menuStickLatched = false;
            if (!menuStickLatched && Math.abs(menuAxes[1]) >= 0.55f
                    && Math.abs(menuAxes[1]) >= Math.abs(menuAxes[0])) {
                menuRow = menuRow < 0 ? 0 : Math.max(0, Math.min(7, menuRow + (menuAxes[1] > 0 ? 1 : -1)));
                menuStickLatched = true;
            }
            Set<String> choices = new HashSet<>(frame.heldActions);
            choices.removeAll(menuPreviousHeld);
            choices.remove("tool_wheel");
            choices.addAll(frame.tappedActions);
            if (choices.size() == 1) {
                String choice = choices.iterator().next();
                PadState.ActionSpec selection = menuRow >= 0 && "interact".equals(choice)
                        ? menuRow(menuRow) : menuSelection(choice);
                if (selection != null) {
                    menuChosen = true;
                    overlay.hide();
                    enqueueTap(selection);
                }
            }
            showToolGuide();
        }
        menuPreviousHeld = frame.heldActions;
        boolean capturing = menuActive || menuClosing || menuDrain;
        menuLastNeutral = frame.heldActions.isEmpty()
                && frame.activeModifiers.isEmpty() && frame.tappedActions.isEmpty()
                && currentAxes[0] == 0f && currentAxes[1] == 0f
                && currentAxes[2] == 0f && currentAxes[3] == 0f;
        if (menuDrain && !menuClosing && menuLastNeutral) menuDrain = false;
        return capturing;
    }

    private static PadState.ActionSpec menuTap(String id, float x, float y) {
        return new PadState.ActionSpec(id, id, "menu", "", "", "tap", "", x, y);
    }

    private static PadState.ActionSpec menuSelection(String action) {
        switch (action) {
            case "map": return menuTap("tablet_tool_slot_1", 0.805f, 0.125f);
            case "camera": return menuTap("tablet_tool_slot_2", 0.805f, 0.222f);
            case "meal": return menuTap("tablet_tool_slot_3", 0.805f, 0.319f);
            case "emote": return menuTap("tablet_tool_slot_4", 0.805f, 0.416f);
            case "vault": return menuTap("tablet_tool_slot_5", 0.805f, 0.512f);
            case "bag": return menuTap("tablet_tool_slot_6", 0.805f, 0.609f);
            case "interact": return menuTap("tablet_tool_slot_7", 0.805f, 0.706f);
            case "sprint": return menuTap("tablet_tool_slot_8", 0.805f, 0.803f);
            case "stow_tool": return menuTap("tablet_tool_stow", 0.938f, 0.483f);
            case "close_ui": return menuTap("tablet_tool_close", 0.5f, 0.4375f);
            default: return null;
        }
    }

    private static PadState.ActionSpec menuRow(int row) {
        return menuTap("tablet_tool_slot_" + (row + 1), 0.805f, 0.125f + 0.097f * row);
    }

    private void showToolGuide() {
        if (!menuActive || menuChosen || !state.canDispatchGestures() || bounds.isEmpty()
                || SystemClock.uptimeMillis() < menuReadyAt) return;
        PointF marker = menuRow < 0 ? new PointF(-1000, -1000) : actionPoint(menuRow(menuRow));
        overlay.tools(bounds, (int) marker.x, (int) marker.y, menuRow >= 0);
    }

    private void resetToolMenu() {
        handler.removeCallbacks(closeToolMenu);
        handler.removeCallbacks(toolGuide);
        menuDrain |= menuActive || menuClosing;
        menuActive = menuChosen = menuClosing = false;
        menuPreviousHeld = java.util.Collections.emptySet();
        menuRow = -1;
        overlay.hide();
    }

    private void rememberPulse(String contact, int axis) {
        if (!open.containsKey(contact) && (axes[axis] != 0f || axes[axis + 1] != 0f)) {
            pendingPulse[axis] = axes[axis];
            pendingPulse[axis + 1] = axes[axis + 1];
        }
    }

    private void cancelRestart() {
        handler.removeCallbacks(restartLook);
        waitingForLook = false;
        endingLook = false;
        camera.reset();
    }

    void release() {
        cancelRestart();
        endPointer();
        resetToolMenu();
        toolAim.interrupt();
        toolDrag = null;
        for (String contact : open.keySet()) {
            if (!MOVE.equals(contact) && !LOOK.equals(contact)) endingHolds.add(contact);
        }
        previousHeld = java.util.Collections.emptySet();
        feedback = false;
        held.clear();
        taps.clear();
        axes = new float[4];
        Arrays.fill(pendingPulse, 0f);
        slowWalk = false;
        dispatchNext();
    }

    boolean hasPendingGesture() {
        return inFlight || waitingForLook || !open.isEmpty();
    }

    private void enqueueTap(PadState.ActionSpec spec) {
        if (spec != null && !"slow_walk".equals(spec.id) && !"show_mouse".equals(spec.id)
                && GameHud.supportsAction(spec.id, tabletLayout)
                && !(tabletLayout && "tool_wheel".equals(spec.id))
                && taps.size() < GestureDescription.getMaxStrokeCount()) taps.add(spec);
    }

    private void dispatchNext() {
        if (inFlight) return;

        boolean allowed = state.canDispatchGestures() && !bounds.isEmpty();
        if (allowed && pointerActive && open.isEmpty() && (pointerSwipe != null || pointerTap != null)) {
            dispatchPointer();
            return;
        }
        if (waitingForLook && (!allowed || (axes[2] == 0 && axes[3] == 0))) {
            cancelRestart();
        }
        Map<String, PointF> wanted = new LinkedHashMap<>();
        int duration = taps.isEmpty() ? state.segmentMs() : TAP_SEGMENT_MS;
        // Only delay a live stick. A pulse already released in the history still gets its short drag.
        boolean landing = allowed && !waitingForLook && !open.containsKey(LOOK) && !state.overlap()
                && !toolAim.blocksCamera() && state.landingMs() > 0 && (axes[2] != 0 || axes[3] != 0);
        if (landing) duration = Math.max(taps.isEmpty() ? 0 : TAP_SEGMENT_MS,
                state.landingMs() + (open.isEmpty() ? 0 : 1));
        if (allowed && !pointerActive && !pointerDrain) {
            addSticks(wanted, duration, landing);
            wanted.putAll(held);
            // A new press waits for the preceding lift or the short tap already queued for it.
            wanted.keySet().removeAll(endingHolds);
            for (PadState.ActionSpec tap : taps) wanted.remove(tap.id);
            if (toolAim.hasToolPriority()) {
                if (open.containsKey(LOOK)) {
                    // Lift the camera before putting a finger on the tool button.
                    wanted.remove(ToolAim.ACTION);
                } else if (toolAim.active() && wanted.containsKey(ToolAim.ACTION)) {
                    Contact current = open.get(ToolAim.ACTION);
                    if (current != null) wanted.put(ToolAim.ACTION, aimPoint(current.point));
                }
            }
        }
        final boolean liftLook = wanted.containsKey(LOOK) && camera.lift;
        int max = GestureDescription.getMaxStrokeCount();
        boolean handoff = liftLook && state.overlap() && open.containsKey(LOOK)
                && open.size() < max && (axes[2] != 0 || axes[3] != 0);
        endingLook = liftLook && !handoff;
        Arrays.fill(pendingPulse, 0f);
        if (open.isEmpty() && wanted.isEmpty() && (!allowed || taps.isEmpty())) return;

        GestureDescription.Builder builder = new GestureDescription.Builder();
        Map<String, Contact> next = new LinkedHashMap<>();
        int strokes = 0;
        boolean stationaryContinuation = !open.isEmpty() && !liftLook && taps.isEmpty()
                && open.size() == wanted.size();
        for (Map.Entry<String, Contact> entry : open.entrySet()) {
            if (!entry.getValue().point.equals(wanted.get(entry.getKey()))) {
                stationaryContinuation = false;
                break;
            }
        }
        // Preserve the tested keep-alive waveform even on 60 Hz displays. A 16 ms
        // round trip could be sampled only at its endpoints and get rejected.
        int segmentDuration = stationaryContinuation ? 32 : duration;
        for (Map.Entry<String, Contact> entry : open.entrySet()) {
            String id = entry.getKey();
            Contact old = entry.getValue();
            PointF end = wanted.remove(id);
            boolean finishDrag = liftLook && LOOK.equals(id);
            boolean continuing = end != null && !finishDrag;
            if (end == null) end = old.point;
            if (ToolAim.ACTION.equals(id) && toolAim.blocksCamera()) {
                if (!continuing) state.traceInput("tool-aim-up", 0);
                else if (!old.point.equals(end)) state.traceInput("tool-aim-move " + end.x + "," + end.y, 0);
            }
            // Android rejects a continuation that produces zero MotionEvents and cancels
            // the open stream. Two pixels of travel keep the contact at its held endpoint.
            Path continuation = path(old.point, end);
            if (stationaryContinuation) {
                continuation.lineTo(end.x + (end.x + 2 < bounds.right ? 2 : -2), end.y);
                continuation.lineTo(end.x, end.y);
                stationaryContinuation = false;
            }
            GestureDescription.StrokeDescription stroke = old.stroke.continueStroke(
                    continuation, 0, continuing || finishDrag ? segmentDuration : CameraMotion.RELEASE_MS, continuing);
            builder.addStroke(stroke);
            strokes++;
            if (continuing) next.put(id, new Contact(end, stroke));
        }

        // Experimental transfer: add the new stationary finger during the last 8 ms
        // of the outgoing drag. Keep only the new stroke as the next continuation.
        if (handoff) {
            camera.land(bounds.width(), bounds.height(), axes[2], axes[3], state.rightPercent(),
                    state.leftCenter(), segmentDuration, SystemClock.uptimeMillis());
            PointF anchor = lookAnchor();
            int start = Math.max(1, segmentDuration - 8);
            GestureDescription.StrokeDescription incoming = new GestureDescription.StrokeDescription(
                    path(anchor, anchor), start, segmentDuration - start, true);
            builder.addStroke(incoming);
            next.put(LOOK, new Contact(anchor, incoming));
            strokes++;
        }
        // Android requires the first sample of a continuation to have only existing fingers.
        long startTime = open.isEmpty() ? 0 : 1;
        for (Map.Entry<String, PointF> entry : wanted.entrySet()) {
            if (strokes == max) break;
            String id = entry.getKey();
            PointF end = entry.getValue();
            if (!MOVE.equals(id) && !LOOK.equals(id)) state.traceInput("touch-hold " + id, 0);
            if (ToolAim.ACTION.equals(id) && toolAim.hasToolPriority()) {
                state.traceInput("tool-aim-down " + end.x + "," + end.y, 0);
            }
            PointF start = MOVE.equals(id) ? movementCenter() : LOOK.equals(id) ? lookAnchor() : end;
            boolean keep = !(LOOK.equals(id) && liftLook);
            GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(
                    path(start, end), startTime, segmentDuration - startTime, keep);
            builder.addStroke(stroke);
            if (keep) next.put(id, new Contact(end, stroke));
            strokes++;
        }
        Set<String> tappedThisSegment = new HashSet<>();
        while (allowed && strokes < max && !taps.isEmpty()) {
            if (open.containsKey(taps.peek().id) || !tappedThisSegment.add(taps.peek().id)) break;
            PadState.ActionSpec tap = taps.remove();
            if (MENU_OPEN.equals(tap.id)) {
                menuReadyAt = SystemClock.uptimeMillis() + MENU_READY_MS;
                handler.removeCallbacks(toolGuide);
                handler.postDelayed(toolGuide, MENU_READY_MS);
            }
            PointF point = actionPoint(tap);
            state.traceInput("touch-tap " + tap.id, 0);
            // A tap fits inside the same segment, so it never cancels a held finger.
            builder.addStroke(new GestureDescription.StrokeDescription(path(point, point), 1, TAP_SEGMENT_MS - 2));
            strokes++;
        }

        inFlight = true;
        state.traceInput(handoff ? "dispatch-overlap" : landing ? "dispatch-land"
                : liftLook ? "dispatch-edge" : "dispatch", 0);
        if (service.dispatchGesture(builder.build(), new AccessibilityService.GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gesture) {
                inFlight = false;
                state.traceInput("complete", 0);
                boolean restart = endingLook && !toolAim.blocksCamera() && state.canDispatchGestures()
                        && (axes[2] != 0 || axes[3] != 0);
                endingLook = false;
                if (restart && state.gapMs() > 0) {
                    waitingForLook = true;
                    handler.postDelayed(restartLook, state.gapMs());
                }
                dispatchNext();
                if (!hasPendingGesture()) PetitPadAccessibilityService.refreshRoutingIfRunning();
            }

            @Override
            public void onCancelled(GestureDescription gesture) {
                Log.d("PetitPadTablet", "gesture cancelled");
                abort();
            }
        }, handler)) {
            open = next;
            if (!open.containsKey(ToolAim.ACTION)) toolDrag = null;
            endingHolds.retainAll(open.keySet());
        } else {
            abort();
        }
    }

    private void dispatchPointer() {
        Path path;
        int duration;
        if (pointerSwipe != null) {
            MenuNavigation.Swipe swipe = pointerSwipe;
            path = path(new PointF(swipe.x, swipe.y), new PointF(swipe.endX, swipe.endY));
            duration = 250;
        } else {
            path = path(pointerTap, pointerTap);
            duration = TAP_SEGMENT_MS;
        }
        pointerSwipe = null;
        pointerTap = null;
        inFlight = true;
        GestureDescription gesture = new GestureDescription.Builder().addStroke(
                new GestureDescription.StrokeDescription(path, 0, duration)).build();
        if (!service.dispatchGesture(gesture, new AccessibilityService.GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gesture) {
                inFlight = false;
                dispatchNext();
                if (!hasPendingGesture()) PetitPadAccessibilityService.refreshRoutingIfRunning();
            }
            @Override public void onCancelled(GestureDescription gesture) { abort(); }
        }, handler)) abort();
    }

    private void abort() {
        cancelRestart();
        endPointer();
        resetToolMenu();
        toolAim.interrupt();
        toolDrag = null;
        endingHolds.clear();
        held.clear();
        taps.clear();
        open.clear();
        inFlight = false;
        Arrays.fill(axes, 0f);
        Arrays.fill(pendingPulse, 0f);
        state.clearInputState();
    }

    private void addSticks(Map<String, PointF> wanted, int duration, boolean landing) {
        float span = Math.min(bounds.width(), bounds.height());
        float x = stickAxis(0), y = stickAxis(1);
        if (x != 0 || y != 0) {
            PointF center = movementCenter();
            float radius = GameHud.movementRadius(tabletLayout) * span;
            if (slowWalk) radius *= 0.55f;
            wanted.put(MOVE, rounded(center.x + x * radius, center.y + y * radius));
        }
        float rx = stickAxis(2), ry = stickAxis(3);
        if (!toolAim.blocksCamera() && !waitingForLook && (rx != 0 || ry != 0)) {
            Contact current = open.get(LOOK);
            if (landing) {
                camera.land(bounds.width(), bounds.height(), rx, ry, state.rightPercent(),
                        state.leftCenter(), duration, SystemClock.uptimeMillis());
            } else {
                camera.plan(bounds.width(), bounds.height(), rx, ry, current != null,
                        current == null ? 0 : (int) current.point.x - bounds.left,
                        current == null ? 0 : (int) current.point.y - bounds.top,
                        duration, SystemClock.uptimeMillis(), state.rightPercent(), state.leftCenter());
            }
            wanted.put(LOOK, new PointF(bounds.left + camera.endX, bounds.top + camera.endY));
        } else {
            camera.reset();
        }
    }

    private float stickAxis(int axis) {
        int horizontal = axis & ~1;
        return axes[horizontal] == 0 && axes[horizontal + 1] == 0 ? pendingPulse[axis] : axes[axis];
    }

    private PointF lookAnchor() {
        return new PointF(bounds.left + camera.startX, bounds.top + camera.startY);
    }

    private PointF point(float nx, float ny) {
        return rounded(bounds.left + nx * bounds.width(), bounds.top + ny * bounds.height());
    }

    private static PointF rounded(float x, float y) {
        // GestureDescription rounds its samples to whole pixels before injection.
        return new PointF(Math.round(x), Math.round(y));
    }

    private PointF movementCenter() {
        return point(GameHud.movementX(tabletLayout), GameHud.movementY(tabletLayout));
    }

    private PointF actionPoint(PadState.ActionSpec action) {
        return point(GameHud.actionX(action, tabletLayout), GameHud.actionY(action, tabletLayout));
    }

    private PointF aimPoint(PointF current) {
        long now = SystemClock.uptimeMillis();
        if (toolDrag == null) {
            toolDrag = new ToolAim.Drag((int) current.x, (int) current.y,
                    bounds.left, bounds.top, bounds.right, bounds.bottom, now);
        }
        toolDrag.advance(aimAxes[0], aimAxes[1], now);
        return new PointF(toolDrag.x(), toolDrag.y());
    }

    private static Path path(PointF start, PointF end) {
        Path path = new Path();
        path.moveTo(start.x, start.y);
        if (!start.equals(end)) path.lineTo(end.x, end.y);
        return path;
    }
}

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
import java.util.function.Consumer;

/** Runs one Android gesture stream for movement, camera, taps and held buttons. */
final class GameTouchController {
    private static final int TAP_SEGMENT_MS = 32;
    private static final String VAULT = "vault";
    private static final String INTERACT = "interact";
    private static final String MAP = "map";
    private static final String VERIFIED_PREFIX = "tablet_hud_";
    private static final int PROMPT_MAX_AGE_MS = 220;
    interface PromptCapture { void capture(String action, Consumer<VaultPrompt.Match> result); }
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
    private final PromptCapture promptCapture;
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
    private boolean vaultHeld, interactHeld, promptChecking;
    private boolean contextHoldActive;
    private PointF contextHoldPoint;
    private int promptRequest;
    private long promptExpires;
    private static final long MAP_SETTLE_MS = 490, MAP_TIMEOUT_MS = 3600;
    private final Runnable mapPoll = this::inspectMap;
    private int mapRequest, mapScrolls;
    private long mapDeadline;
    private String phoneApp;
    private boolean mapClosing, mapTappedPhone, mapTappedIcon, mapTappedClose, shortcutMapOpen;

    // NPC dialogue choice list (tablet). While active, the left stick / D-pad pick
    // a row, A confirms it, up/down also move the visible selection ring. The
    // first A press on a plain dialogue only asks whether choices are on screen:
    // if not, the normal context prompt (interact / map) runs untouched.
    private static final String DIALOG_ACTION = "dialog";
    private static final String DIALOG_TAP_PREFIX = "dialog_row_";
    private static final int DIALOG_TIMEOUT_MS = 3600, DIALOG_POLL_MS = 450, DIALOG_REVERIFY_MS = 400;
    private static final int DIALOG_MAX_ROWS = 5, DIALOG_STICK_MS = 34;
    private boolean dialogActive, dialogPending, dialogDrain, dialogStickHeld;
    private boolean dialogConfirmHeld, replayPending, dialogCheckInFlight, dialogInspecting;
    private boolean contextHoldChecking, closeUiChecking;
    private int dialogSelected = -1, dialogRows, dialogRequest, contextHoldRequest, closeUiRequest;
    // AOSP AccessibilityService.ACCESSIBILITY_TAKE_SCREENSHOT_REQUEST_INTERVAL_TIMES_MS
    // is 333 ms (frameworks/base master); keep a margin so two captures never
    // land closer than 400 ms. System error code 3 backs the interval off.
    private static final long CAPTURE_MIN_GAP_MS = 400;
    // Long-press watchdog: read the screen every 500 ms. A readable-but-absent
    // result (or a moved capsule) must repeat 3 times and span >= 1 s before the
    // finger lifts. Unreadable captures never count as absence; error 3 doubles
    // the interval (500 -> 1000 -> 2000 -> 3000 max). 5 s without a single
    // readable capture ends the hold so a broken capture path cannot hold A forever.
    private static final long CONTEXT_HOLD_POLL_MS = 500, CONTEXT_HOLD_MAX_INTERVAL_MS = 3000;
    private static final int CONTEXT_HOLD_MISS_NEEDED = 3;
    private static final long CONTEXT_HOLD_MISS_SPAN_MS = 1000, CONTEXT_HOLD_UNREADABLE_LIMIT_MS = 5000;
    private static final float CONTEXT_HOLD_TOLERANCE = 0.035f;
    private int contextHoldMisses;
    private long contextHoldFirstMissAt, contextHoldUnreadableSince;
    private long contextHoldIntervalMs = CONTEXT_HOLD_POLL_MS;
    private long lastCaptureAtMs = Long.MIN_VALUE / 4;
    private final Runnable contextHoldWatch = this::inspectContextHold;
    private final Runnable closeUiDelay = this::fireCloseUiCheckWhenDue;
    private long dialogDeadline, dialogMoveAt;
    private final DialogChoices.Row[] dialogRowData = new DialogChoices.Row[DIALOG_MAX_ROWS];
    private PadState.ActionFrame replayFrame;
    private final Runnable dialogPoll = this::inspectDialog;

    GameTouchController(AccessibilityService service, Handler handler, PadState state) {
        this(service, handler, state, (action, result) -> result.accept(null));
    }

    GameTouchController(AccessibilityService service, Handler handler, PadState state,
                        PromptCapture promptCapture) {
        this.service = service;
        this.handler = handler;
        this.state = state;
        this.promptCapture = promptCapture;
        overlay = new MenuOverlay(service);
    }

    void setBounds(Rect newBounds) {
        bounds.set(newBounds);
        tabletLayout = GameHud.usesTabletLayout(bounds.width(), bounds.height());
    }

    void update(PadState.ActionFrame frame, boolean latest) {
        if (replayPending) {
            // The A press that asked "dialogue or world?" turned out to be a
            // world press: run it now, through the ordinary prompt path.
            replayPending = false;
            PadState.ActionFrame replay = replayFrame;
            replayFrame = null;
            if (replay != null) frame = replay;
        }
        float[] currentAxes = state.movementAxes();
        boolean vaultDown = frame.heldActions.contains(VAULT);
        boolean vaultEdge = (vaultDown && !vaultHeld) || frame.tappedActions.contains(VAULT);
        vaultHeld = vaultDown;
        boolean interactDown = frame.heldActions.contains(INTERACT);
        boolean interactEdge = (interactDown && !interactHeld) || frame.tappedActions.contains(INTERACT);
        interactHeld = interactDown;
        if (tabletLayout && updateDialog(frame, latest)) {
            cancelPrompt();
            cancelMap();
            return;
        }
        if (updatePointer(frame, latest)) {
            cancelPrompt();
            cancelMap();
            return;
        }
        boolean menuCapture = updateToolMenu(frame, currentAxes);
        if (tabletLayout && updateMap(frame, currentAxes, menuCapture)) return;
        if (menuCapture || frame.heldActions.contains("tool_wheel")
                || frame.heldActions.contains(ToolAim.ACTION)
                || (vaultDown || vaultEdge) && (interactDown || interactEdge)
                || frame.tappedActions.stream().anyMatch(action -> !VAULT.equals(action) && !INTERACT.equals(action))) {
            cancelPrompt();
        } else if (tabletLayout && !open.containsKey(ToolAim.ACTION)) {
            if (interactEdge) {
                // A first asks whether a dialogue choice list is on screen; the
                // ordinary interaction prompt only runs if there is none.
                if (!checkDialogStart(SystemClock.uptimeMillis(), INTERACT)) checkPrompt(INTERACT);
            } else if (vaultEdge) {
                checkPrompt(VAULT);
            }
        }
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
        // A verified tablet capsule stays pressed for as long as A is held, so
        // buttons with a long-press action (e.g. hold-harvest) work; release
        // lifts the finger at the same point.
        if (contextHoldActive && contextHoldPoint != null && frame.heldActions.contains(INTERACT)) {
            held.put(INTERACT, contextHoldPoint);
        } else if (contextHoldActive) {
            cancelContextHold("player");
        }
        for (String action : frame.tappedActions) {
            if (ToolAim.ACTION.equals(action) && (wasAiming || toolWasBlocked || toolAim.blocksTool())) continue;
            if (tabletLayout && "stow_tool".equals(action)
                    && (wasAiming || open.containsKey(ToolAim.ACTION) || frame.heldActions.contains(ToolAim.ACTION))) continue;
            if (tabletLayout && "close_ui".equals(action)) {
                // B on the tablet: only tap the close spot when something is
                // open. In the plain world that spot lands on the bag button.
                checkCloseUi();
                continue;
            }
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

    /** Single entry point for screenshots: records when the last capture was issued. */
    private void issueCapture(String action, java.util.function.Consumer<VaultPrompt.Match> result) {
        lastCaptureAtMs = SystemClock.uptimeMillis();
        promptCapture.capture(action, result);
    }

    private void checkPrompt(String action) {
        if (promptChecking || promptExpires != 0 || !state.canDispatchGestures() || bounds.isEmpty()) return;
        promptChecking = true;
        int request = ++promptRequest;
        long started = SystemClock.uptimeMillis();
        state.traceInput(action + "-check", 0);
        issueCapture(action, match -> {
            if (request != promptRequest) return;
            promptChecking = false;
            long elapsed = SystemClock.uptimeMillis() - started;
            String label = VaultPrompt.Match.unreadable(match) ? "unreadable"
                    : match == null ? "absent" : "matched";
            state.traceInput(action + "-check-" + label + " " + elapsed + "ms", 0);
            if (match == null || VaultPrompt.Match.unreadable(match) || elapsed > PROMPT_MAX_AGE_MS
                    || !state.canDispatchGestures()
                    || taps.size() >= GestureDescription.getMaxStrokeCount()) return;
            promptExpires = started + PROMPT_MAX_AGE_MS;
            if (INTERACT.equals(action) && interactHeld) {
                // A is still held on the verified capsule: hold the touch down
                // at that point until A is released (long-press buttons work).
                PointF point = rounded(bounds.left + match.x * bounds.width(),
                        bounds.top + match.y * bounds.height());
                promptExpires = 0;
                contextHoldActive = true;
                contextHoldPoint = point;
                contextHoldChecking = false;
                contextHoldMisses = 0;
                contextHoldFirstMissAt = 0;
                contextHoldUnreadableSince = 0;
                contextHoldIntervalMs = CONTEXT_HOLD_POLL_MS;
                held.put(INTERACT, point);
                state.traceInput("interact-hold " + Math.round(point.x) + "," + Math.round(point.y), 0);
                dispatchNext();
                scheduleContextHoldCheck();
                return;
            }
            enqueueTap(menuTap(VERIFIED_PREFIX + action, match.x, match.y));
            dispatchNext();
        });
    }

    /**
     * Tablet A press (0.4.0 single-capture upgrade):
     * Issues ONE `"a_press"` screenshot that runs DialogChoices and
     * InteractPrompt back-to-back on the same in-memory frame buffer,
     * eliminating the 0.3.29 double-capture error-code-3 bug.
     */
    private boolean checkDialogStart(long started, String replayAction) {
        if (dialogCheckInFlight || dialogDrain || !state.canDispatchGestures() || bounds.isEmpty()) return false;
        if (promptChecking || promptExpires != 0) return false;
        dialogCheckInFlight = true;
        dialogDeadline = started + DIALOG_TIMEOUT_MS;
        int request = ++dialogRequest;
        state.traceInput("a-press-check", 0);
        issueCapture("a_press", match -> {
            if (request != dialogRequest) return;
            dialogCheckInFlight = false;
            if (!state.canDispatchGestures()) return;
            if (VaultPrompt.Match.unreadable(match)) {
                state.traceInput(match == VaultPrompt.Match.RATE_LIMITED
                        ? "a-press-rate-limited" : "a-press-unreadable", 0);
                return;
            }
            if (match instanceof DialogChoices.Match) {
                DialogChoices.Match dialog = (DialogChoices.Match) match;
                if (dialog.size() > 0) {
                    openDialog(dialog);
                    return;
                }
                if (SystemClock.uptimeMillis() - started > PROMPT_MAX_AGE_MS) return;
                if (dialog.continueMarker) {
                    state.traceInput("dialog-continue", 0);
                    promptExpires = SystemClock.uptimeMillis() + PROMPT_MAX_AGE_MS;
                    enqueueTap(menuTap(VERIFIED_PREFIX + "dialog_continue", dialog.markerX, dialog.markerY));
                    dispatchNext();
                    return;
                }
            }
            long elapsed = SystemClock.uptimeMillis() - started;
            if (match == null || elapsed > PROMPT_MAX_AGE_MS
                    || taps.size() >= GestureDescription.getMaxStrokeCount()) {
                state.traceInput("interact-check-absent " + elapsed + "ms", 0);
                return;
            }
            state.traceInput("interact-check-matched " + elapsed + "ms", 0);
            if (INTERACT.equals(replayAction) && interactHeld) {
                PointF point = rounded(bounds.left + match.x * bounds.width(),
                        bounds.top + match.y * bounds.height());
                promptExpires = 0;
                contextHoldActive = true;
                contextHoldPoint = point;
                contextHoldChecking = false;
                contextHoldMisses = 0;
                contextHoldFirstMissAt = 0;
                contextHoldUnreadableSince = 0;
                contextHoldIntervalMs = CONTEXT_HOLD_POLL_MS;
                held.put(INTERACT, point);
                state.traceInput("interact-hold " + Math.round(point.x) + "," + Math.round(point.y), 0);
                dispatchNext();
                scheduleContextHoldCheck();
                return;
            }
            promptExpires = started + PROMPT_MAX_AGE_MS;
            enqueueTap(menuTap(VERIFIED_PREFIX + replayAction, match.x, match.y));
            dispatchNext();
        });
        return true;
    }

    private void cancelPrompt() {
        if (promptChecking) {
            promptRequest++;
            promptChecking = false;
        }
        if (promptExpires != 0) {
            promptExpires = 0;
            taps.removeIf(tap -> tap.id.startsWith(VERIFIED_PREFIX));
        }
    }

    private boolean updateMap(PadState.ActionFrame frame, float[] currentAxes, boolean menuCapture) {
        String requested = frame.tappedActions.size() == 1 ? frame.tappedActions.iterator().next() : "";
        boolean phoneKey = TabletMapScreen.supports(requested);
        boolean back = frame.tappedActions.contains("close_ui");
        boolean idle = !menuCapture && centered(currentAxes) && frame.heldActions.isEmpty();
        if (mapDeadline != 0) {
            if (idle && back && MAP.equals(phoneApp)) {
                if (!mapClosing) {
                    mapClosing = true;
                    mapDeadline = SystemClock.uptimeMillis() + MAP_TIMEOUT_MS;
                }
                return true;
            }
            if (idle && (frame.tappedActions.isEmpty() || requested.equals(phoneApp))) return true;
            cancelMap();
        }
        if (!idle || (!phoneKey && !frame.activeModifiers.isEmpty())
                || frame.tappedActions.size() != 1 || hasPendingGesture() || !taps.isEmpty()
                || !state.canDispatchGestures()) return false;
        if (!phoneKey && !(back && shortcutMapOpen)) return false;
        cancelPrompt();
        mapClosing = back;
        phoneApp = back ? MAP : requested;
        mapTappedPhone = mapTappedIcon = mapTappedClose = false;
        mapScrolls = 0;
        mapDeadline = SystemClock.uptimeMillis() + MAP_TIMEOUT_MS;
        inspectMap();
        return true;
    }

    private void inspectMap() {
        if (mapDeadline == 0 || SystemClock.uptimeMillis() >= mapDeadline
                || !state.canDispatchGestures()) {
            cancelMap();
            return;
        }
        int request = ++mapRequest;
        issueCapture(phoneApp, match -> {
            if (request != mapRequest) return;
            if (SystemClock.uptimeMillis() >= mapDeadline || !state.canDispatchGestures()) {
                cancelMap();
                return;
            }
            if (match instanceof TabletMapScreen.Target) applyMap((TabletMapScreen.Target) match);
            else if (mapTappedPhone || mapTappedIcon || mapClosing) handler.postDelayed(mapPoll, MAP_SETTLE_MS);
            else cancelMap();
        });
    }

    private void applyMap(TabletMapScreen.Target target) {
        if (mapClosing) {
            if (target.view == TabletMapScreen.View.MAP && !mapTappedClose) {
                mapTappedClose = true;
                mapGesture(point(target.x, target.y), null);
            } else if (target.view == TabletMapScreen.View.PHONE && (!mapTappedIcon || mapTappedClose)) {
                shortcutMapOpen = false;
                mapGesture(point(.06133f, .1375f), null);
                cancelMap();
            } else if (target.view == TabletMapScreen.View.WORLD) {
                shortcutMapOpen = false;
                cancelMap();
            } else handler.postDelayed(mapPoll, MAP_SETTLE_MS);
        } else if (target.view == TabletMapScreen.View.MAP) {
            shortcutMapOpen = MAP.equals(phoneApp);
            cancelMap();
        } else if (target.view == TabletMapScreen.View.WORLD && !mapTappedPhone && !mapTappedIcon) {
            mapTappedPhone = true;
            mapGesture(point(target.x, target.y), null);
        } else if (target.view == TabletMapScreen.View.PHONE && !mapTappedIcon) {
            if (target.appIcon) {
                mapTappedIcon = true;
                mapGesture(point(target.x, target.y), null);
                if (!MAP.equals(phoneApp)) cancelMap();
            } else if (mapScrolls++ < 2) {
                PointF lower = point(.256f, .68125f), upper = point(.256f, .25625f);
                if ("memo".equals(phoneApp)) mapGesture(point(.256f, .34f), lower);
                else mapGesture(lower, upper);
            } else cancelMap();
        } else handler.postDelayed(mapPoll, MAP_SETTLE_MS);
    }

    private void mapGesture(PointF from, PointF to) {
        state.traceInput(phoneApp + (to == null ? "-shortcut-tap" : "-shortcut-scroll"), 0);
        int request = mapRequest;
        dispatchSingleTouch(from, to == null ? from : to, to == null ? TAP_SEGMENT_MS : 280, () -> {
            if (request == mapRequest) handler.postDelayed(mapPoll, MAP_SETTLE_MS);
        });
    }

    private void cancelMap() {
        mapRequest++;
        mapDeadline = 0;
        handler.removeCallbacks(mapPoll);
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
        cancelMap();
        shortcutMapOpen = false;
        cancelPrompt();
        resetDialog(false);
        replayPending = false;
        replayFrame = null;
        cancelContextHold("focus-release");
        cancelCloseUiCheck();
        vaultHeld = interactHeld = false;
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
        if (promptExpires != 0 && (!allowed || SystemClock.uptimeMillis() > promptExpires)) cancelPrompt();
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
            if (tap.id.startsWith(VERIFIED_PREFIX)) promptExpires = 0;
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
        PointF start, end;
        int duration;
        if (pointerSwipe != null) {
            MenuNavigation.Swipe swipe = pointerSwipe;
            start = new PointF(swipe.x, swipe.y);
            end = new PointF(swipe.endX, swipe.endY);
            duration = 250;
        } else {
            start = end = pointerTap;
            duration = TAP_SEGMENT_MS;
        }
        pointerSwipe = null;
        pointerTap = null;
        dispatchSingleTouch(start, end, duration, () -> {});
    }

    private void dispatchSingleTouch(PointF start, PointF end, int duration, Runnable done) {
        inFlight = true;
        GestureDescription gesture = new GestureDescription.Builder().addStroke(
                new GestureDescription.StrokeDescription(path(start, end), 0, duration)).build();
        if (!service.dispatchGesture(gesture, new AccessibilityService.GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gesture) {
                inFlight = false;
                done.run();
                dispatchNext();
                if (!hasPendingGesture()) PetitPadAccessibilityService.refreshRoutingIfRunning();
            }
            @Override public void onCancelled(GestureDescription gesture) { abort(); }
        }, handler)) abort();
    }

    private void abort() {
        cancelMap();
        cancelRestart();
        resetDialog(false);
        replayPending = false;
        replayFrame = null;
        cancelContextHold("focus-release");
        cancelCloseUiCheck();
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

    // ---------------------------------------------------------------------
    // NPC dialogue choices (tablet).
    // ---------------------------------------------------------------------

    /**
     * Owns the controller while a dialogue choice list is visible. Returns true
     * when the frame was consumed here (the caller must not also run the
     * pointer, tool-list, map shortcut or ordinary prompt paths).
     */
    private boolean updateDialog(PadState.ActionFrame frame, boolean latest) {
        if (!tabletLayout || bounds.isEmpty() || !state.canDispatchGestures()) {
            if (dialogActive || dialogPending || dialogDrain) resetDialog(false);
            return false;
        }
        // A is a hold-mode action: it reports in heldActions, so its press
        // edge has to be told apart from a still-held press.
        boolean confirmHeld = frame.heldActions.contains(INTERACT);
        if (contextHoldActive && !confirmHeld) {
            // The key was let go while the dialogue path owned the frame.
            cancelContextHold("player");
        }
        boolean confirmEdge = frame.tappedActions.contains(INTERACT)
                || (confirmHeld && !dialogConfirmHeld);
        dialogConfirmHeld = confirmHeld;
        boolean escape = frame.tappedActions.contains("close_ui");
        long now = SystemClock.uptimeMillis();

        if (dialogActive) {
            // A choice list is on screen. Swallow everything except moving,
            // confirming and leaving; world keys must not fire here.
            if (escape || now > dialogDeadline) {
                resetDialog(escape);
                return true;
            }
            if (dialogSelected < 0) dialogSelected = 0;
            float[] menu = state.menuAxes();
            float ly = menu[1];
            // D-pad up/down resolve to their bound actions (map / meal by
            // default; custom bindings follow the user's own keys). Raw button
            // names are also accepted for frames built directly.
            boolean up = frame.tappedActions.contains("map") || frame.heldActions.contains("map")
                    || frame.tappedActions.contains("dpad_up") || frame.heldActions.contains("dpad_up");
            boolean down = frame.tappedActions.contains("meal") || frame.heldActions.contains("meal")
                    || frame.tappedActions.contains("dpad_down") || frame.heldActions.contains("dpad_down");
            int move = 0;
            if (Math.abs(ly) < 0.20f) {
                dialogStickHeld = false;
                dialogMoveAt = 0;
            }
            if (Math.abs(ly) >= 0.55f && Math.abs(ly) >= Math.abs(menu[0])) {
                if (!dialogStickHeld && now >= dialogMoveAt) {
                    move = ly > 0 ? 1 : -1;
                    dialogStickHeld = true;
                    dialogMoveAt = now + DIALOG_STICK_MS;
                }
            }
            if (up && !down) move = -1;
            else if (down && !up) move = 1;
            if (move != 0) {
                dialogSelected = Math.max(0, Math.min(dialogRows - 1, dialogSelected + move));
                showDialogRing();
                state.traceInput("dialog-move " + dialogSelected, 0);
            }
            if (confirmEdge) {
                state.traceInput("dialog-confirm " + dialogSelected, 0);
                dialogConfirm(latest);
            }
            return true;
        }

        if (dialogPending) {
            // The A press that started the screenshot check: hold the frame
            // here until the answer arrives, then either open the chooser or
            // let the ordinary prompt path handle that same press.
            return true;
        }
        if (dialogDrain) {
            if (frame.heldActions.isEmpty() && frame.tappedActions.isEmpty()
                    && frame.activeModifiers.isEmpty()) {
                dialogDrain = false;
            }
            return false;
        }
        return false;
    }

    private void dialogConfirm(boolean latest) {
        int row = Math.max(0, Math.min(dialogRows - 1, dialogSelected));
        DialogChoices.Row data = dialogRowData[row];
        if (data == null) return;
        PointF point = rounded(bounds.left + data.x * bounds.width(), bounds.top + data.y * bounds.height());
        state.traceInput("dialog-tap " + row + " " + Math.round(point.x) + "," + Math.round(point.y), 0);
        enqueueTap(new PadState.ActionSpec(DIALOG_TAP_PREFIX + row, DIALOG_TAP_PREFIX + row,
                "menu", "", "", "tap", "", point.x / bounds.width(), point.y / bounds.height()));
        dialogDeadline = SystemClock.uptimeMillis() + DIALOG_TIMEOUT_MS;
        // Quick re-read after a confirm: the list may shrink or go away.
        handler.removeCallbacks(dialogPoll);
        handler.postDelayed(dialogPoll, DIALOG_REVERIFY_MS);
        // Move the selection ring down to where the next choice will appear.
        if (dialogRows > 1 && dialogSelected < dialogRows - 1) {
            dialogSelected++;
            showDialogRing();
        }
        if (latest) dispatchNext();
    }

    private void openDialog(DialogChoices.Match match) {
        // A held capsule touch from the world must not linger into the list.
        cancelContextHold("dialog-open");
        dialogRows = Math.min(DIALOG_MAX_ROWS, match.size());
        for (int i = 0; i < dialogRows; i++) {
            DialogChoices.Row row = match.rows.get(i);
            dialogRowData[i] = row;
        }
        dialogActive = true;
        dialogSelected = 0;
        dialogStickHeld = false;
        // The press that opened the list must not confirm it: if A is still
        // down, wait for its release; if it was already let go, arm at once.
        dialogConfirmHeld = !state.buttonsNeutral();
        dialogMoveAt = 0;
        dialogDeadline = SystemClock.uptimeMillis() + DIALOG_TIMEOUT_MS;
        showDialogRing();
        state.traceInput("dialog-open rows=" + dialogRows, 0);
        handler.removeCallbacks(dialogPoll);
        handler.postDelayed(dialogPoll, DIALOG_POLL_MS);
    }

    /**
     * Re-reads the screen while the chooser is up. If the choice list is still
     * there the ring is realigned to the current rows; if the game has moved
     * on (plain dialogue or back to the world), the chooser lets go at once so
     * every key works normally again.
     */
    private void inspectDialog() {
        if (!dialogActive || dialogInspecting || !state.canDispatchGestures()) return;
        dialogInspecting = true;
        int request = ++dialogRequest;
        issueCapture(DIALOG_ACTION, match -> {
            if (request != dialogRequest) return;
            dialogInspecting = false;
            if (!dialogActive || !state.canDispatchGestures()) return;
            DialogChoices.Match dialog = match instanceof DialogChoices.Match
                    ? (DialogChoices.Match) match : null;
            if (dialog != null && dialog.size() > 0) {
                dialogRows = Math.min(DIALOG_MAX_ROWS, dialog.size());
                for (int i = 0; i < dialogRows; i++) {
                    DialogChoices.Row row = dialog.rows.get(i);
                    dialogRowData[i] = row;
                }
                if (dialogSelected < 0) dialogSelected = 0;
                if (dialogSelected >= dialogRows) dialogSelected = dialogRows - 1;
                showDialogRing();
                dialogDeadline = SystemClock.uptimeMillis() + DIALOG_TIMEOUT_MS;
                handler.removeCallbacks(dialogPoll);
                handler.postDelayed(dialogPoll, DIALOG_POLL_MS);
                return;
            }
            // Choice list is gone: release right away.
            resetDialog(false);
        });
    }

    private void showDialogRing() {
        DialogChoices.Row row = dialogSelected >= 0 && dialogSelected < dialogRows
                ? dialogRowData[dialogSelected] : null;
        if (!dialogActive || row == null) {
            overlay.hide();
            return;
        }
        float sx = bounds.width() / 2560f, sy = bounds.height() / 1600f;
        int left = bounds.left + Math.round(row.left * sx);
        int right = bounds.left + Math.round(row.right * sx);
        int top = bounds.top + Math.round(row.top * sy);
        int bottom = bounds.top + Math.round(row.bottom * sy);
        overlay.dialog(bounds, left, top, right, bottom);
    }

    private void resetDialog(boolean userClosed) {
        dialogActive = dialogPending = false;
        dialogInspecting = false;
        dialogStickHeld = false;
        dialogSelected = -1;
        dialogRows = 0;
        dialogDeadline = 0;
        dialogDrain = userClosed;
        dialogConfirmHeld = false;
        dialogRequest++;
        handler.removeCallbacks(dialogPoll);
        overlay.hide();
    }

    private void cancelDialogCheck() {
        dialogPending = false;
        dialogRequest++;
    }

    // ---------------------------------------------------------------------
    // Tablet interaction long-press watchdog and world close-UI guard.
    // ---------------------------------------------------------------------

    private void scheduleContextHoldCheck() {
        handler.removeCallbacks(contextHoldWatch);
        handler.postDelayed(contextHoldWatch, contextHoldIntervalMs);
    }

    private void cancelContextHold(String reason) {
        boolean wasActive = contextHoldActive;
        contextHoldActive = false;
        contextHoldPoint = null;
        contextHoldChecking = false;
        contextHoldRequest++;
        contextHoldMisses = 0;
        contextHoldFirstMissAt = 0;
        contextHoldUnreadableSince = 0;
        contextHoldIntervalMs = CONTEXT_HOLD_POLL_MS;
        handler.removeCallbacks(contextHoldWatch);
        held.remove(INTERACT);
        if (wasActive) state.traceInput("interact-hold-release " + reason, 0);
    }

    /**
     * While A keeps a verified capsule pressed, re-read the screen every 500 ms
     * (never closer than 400 ms since the last capture):
     *   - capture failed / rate limited: NOT "capsule gone"; just re-arm, with
     *     a longer interval on error 3 and a 5 s cap of unreadable results;
     *   - readable with the capsule still there (within tolerance): reset streak;
     *   - readable without the capsule (or at another spot): count one miss;
     *     lift only after 3 such misses spanning at least 1 s.
     */
    private void inspectContextHold() {
        if (!contextHoldActive || contextHoldPoint == null || bounds.isEmpty()) return;
        if (!state.canDispatchGestures()) {
            endContextHold("focus-release");
            return;
        }
        if (contextHoldChecking) return;
        long now = SystemClock.uptimeMillis();
        long wait = lastCaptureAtMs + CAPTURE_MIN_GAP_MS - now;
        if (wait > 0) {
            handler.removeCallbacks(contextHoldWatch);
            handler.postDelayed(contextHoldWatch, wait);
            return;
        }
        contextHoldChecking = true;
        int request = ++contextHoldRequest;
        issueCapture(INTERACT, match -> {
            if (request != contextHoldRequest) return;
            contextHoldChecking = false;
            if (!contextHoldActive || contextHoldPoint == null) return;
            long at = SystemClock.uptimeMillis();
            if (!state.canDispatchGestures()) {
                endContextHold("focus-release");
                return;
            }
            int outcome;
            if (match == VaultPrompt.Match.RATE_LIMITED) {
                outcome = NativeCore.WATCHDOG_RATE_LIMITED;
            } else if (VaultPrompt.Match.unreadable(match)) {
                outcome = NativeCore.WATCHDOG_UNREADABLE;
            } else if (match == null) {
                outcome = NativeCore.WATCHDOG_ABSENT;
            } else {
                float onX = (contextHoldPoint.x - bounds.left) / bounds.width();
                float onY = (contextHoldPoint.y - bounds.top) / bounds.height();
                boolean near = Math.abs(match.x - onX) <= CONTEXT_HOLD_TOLERANCE
                        && Math.abs(match.y - onY) <= CONTEXT_HOLD_TOLERANCE;
                outcome = near ? NativeCore.WATCHDOG_PRESENT : NativeCore.WATCHDOG_MOVED;
            }
            if (NativeCore.isLoaded()) {
                float onX = (contextHoldPoint.x - bounds.left) / bounds.width();
                float onY = (contextHoldPoint.y - bounds.top) / bounds.height();
                long[] d = NativeCore.watchdogEval(true, onX, onY, contextHoldMisses,
                        contextHoldFirstMissAt, contextHoldUnreadableSince, contextHoldIntervalMs,
                        outcome, at);
                if (d != null && d.length >= 6) {
                    contextHoldIntervalMs = d[1];
                    contextHoldMisses = (int) d[2];
                    contextHoldFirstMissAt = d[4];
                    contextHoldUnreadableSince = d[5];
                    if (outcome == NativeCore.WATCHDOG_RATE_LIMITED) {
                        state.traceInput("interact-hold-rate-limited interval=" + contextHoldIntervalMs, 0);
                    }
                    if (d[0] != 0) {
                        String reason = d[0] == 4 ? "capsule-moved"
                                : d[0] == 3 ? "capsule-gone" : "unreadable-timeout";
                        endContextHold(reason);
                        return;
                    }
                    scheduleContextHoldCheck();
                    return;
                }
            }
            if (VaultPrompt.Match.unreadable(match)) {
                if (match == VaultPrompt.Match.RATE_LIMITED) {
                    contextHoldIntervalMs = Math.min(CONTEXT_HOLD_MAX_INTERVAL_MS,
                            Math.max(800, contextHoldIntervalMs * 2));
                    state.traceInput("interact-hold-rate-limited interval=" + contextHoldIntervalMs, 0);
                }
                if (contextHoldUnreadableSince == 0) contextHoldUnreadableSince = at;
                if (at - contextHoldUnreadableSince >= CONTEXT_HOLD_UNREADABLE_LIMIT_MS) {
                    endContextHold("unreadable-timeout");
                    return;
                }
                scheduleContextHoldCheck();
                return;
            }
            contextHoldUnreadableSince = 0;
            contextHoldIntervalMs = CONTEXT_HOLD_POLL_MS;
            float onX = (contextHoldPoint.x - bounds.left) / bounds.width();
            float onY = (contextHoldPoint.y - bounds.top) / bounds.height();
            boolean present = match != null
                    && Math.abs(match.x - onX) <= CONTEXT_HOLD_TOLERANCE
                    && Math.abs(match.y - onY) <= CONTEXT_HOLD_TOLERANCE;
            if (present) {
                contextHoldMisses = 0;
                contextHoldFirstMissAt = 0;
                scheduleContextHoldCheck();
                return;
            }
            boolean moved = match != null;
            if (contextHoldMisses == 0) contextHoldFirstMissAt = at;
            contextHoldMisses++;
            if (contextHoldMisses >= CONTEXT_HOLD_MISS_NEEDED
                    && at - contextHoldFirstMissAt >= CONTEXT_HOLD_MISS_SPAN_MS) {
                endContextHold(moved ? "capsule-moved" : "capsule-gone");
                return;
            }
            scheduleContextHoldCheck();
        });
    }

    private void endContextHold(String reason) {
        cancelContextHold(reason);
        dispatchNext();
    }

    private void cancelCloseUiCheck() {
        closeUiChecking = false;
        closeUiRequest++;
        handler.removeCallbacks(closeUiDelay);
    }

    private void fireCloseUiCheckWhenDue() {
        if (!closeUiChecking) return;
        fireCloseUiCheck(closeUiRequest);
    }

    /**
     * B / close_ui on the tablet: take a screenshot first and drop the tap
     * when the game is showing the plain world HUD (nothing to close). The
     * old blind tap at the close spot hit the bag icon there.
     *
     * If the screen cannot be read (capture failure, error 3, exception, size
     * mismatch) the old behaviour is kept: the close spot is tapped, because
     * assuming "world" on a failed read could swallow a real close. To avoid
     * hitting the system screenshot interval the capture waits until at least
     * CAPTURE_MIN_GAP_MS has passed since the previous capture.
     */
    private void checkCloseUi() {
        if (closeUiChecking || !state.canDispatchGestures() || bounds.isEmpty()) return;
        closeUiChecking = true;
        int request = ++closeUiRequest;
        long wait = lastCaptureAtMs + CAPTURE_MIN_GAP_MS - SystemClock.uptimeMillis();
        if (wait > 0) {
            handler.removeCallbacks(closeUiDelay);
            handler.postDelayed(closeUiDelay, wait);
        } else {
            fireCloseUiCheck(request);
        }
    }

    private void fireCloseUiCheck(int request) {
        if (request != closeUiRequest || !closeUiChecking) return;
        if (!state.canDispatchGestures()) {
            closeUiChecking = false;
            closeUiRequest++;
            return;
        }
        state.traceInput("close-ui-check", 0);
        issueCapture("close_ui_smart", match -> {
            if (request != closeUiRequest) return;
            closeUiChecking = false;
            if (!state.canDispatchGestures()) return;
            if (match instanceof TabletMapScreen.Target) {
                TabletMapScreen.Target target = (TabletMapScreen.Target) match;
                if (target.view == TabletMapScreen.View.WORLD) {
                    state.traceInput("close-ui-world-skip", 0);
                    return;
                }
                if (target.view == TabletMapScreen.View.PHONE) {
                    state.traceInput("close-ui-phone-tap", 0);
                    enqueueTap(menuTap(VERIFIED_PREFIX + "phone_close", 157f / 2560f, 220f / 1600f));
                    dispatchNext();
                    return;
                }
                if (target.view == TabletMapScreen.View.MAP) {
                    state.traceInput("close-ui-map-tap", 0);
                    enqueueTap(menuTap(VERIFIED_PREFIX + "map_close", 2427f / 2560f, 91f / 1600f));
                    dispatchNext();
                    return;
                }
            }
            if (VaultPrompt.Match.unreadable(match)) state.traceInput("close-ui-unreadable-tap", 0);
            enqueueTap(state.getActionSpec("close_ui"));
            dispatchNext();
        });
    }
}

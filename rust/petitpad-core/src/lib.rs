#![forbid(unsafe_code)]

//! Pure-Rust core for PetitPad 0.4.0 tablet gamepad bridge.
//!
//! Zero external dependencies and zero Android dependencies so every module can
//! be unit-tested on the host in under a second and linked safely into the
//! `libpetitpad_core.so` JNI cdylib for ARM64 Android.

pub mod camera;
pub mod chord;
pub mod hud;
pub mod menu;
pub mod motion;
pub mod tool_aim;
pub mod vision;
pub mod watchdog;

pub const CORE_VERSION: &str = "0.4.0-rust";

/// Run a deterministic in-process self-test of all core subsystems.
/// Returns `(passed_count, total_count)`.
pub fn self_test() -> (u32, u32) {
    let mut passed = 0u32;
    let mut total = 0u32;

    let mut check = |ok: bool| {
        total += 1;
        if ok {
            passed += 1;
        }
    };

    // 1. HUD tablet detection
    check(hud::uses_tablet_layout(2560, 1600));
    check(!hud::uses_tablet_layout(1920, 1080));
    check((hud::movement_x(true) - 0.206).abs() < 1e-5);

    // 2. Motion normalization & trigger hysteresis
    let axes = motion::movement_axes(1.0, 1.0, 0.0, 1.0, 0.10, 0.09, 1.0, 1.5, false);
    check((axes[0].hypot(axes[1]) - 1.0).abs() < 1e-4);
    check(motion::trigger_pressed(0.36, false, 0.35, 0.20));
    check(!motion::trigger_pressed(0.20, true, 0.35, 0.20));

    // 3. Camera motion planning
    let mut cam = camera::CameraMotion::new();
    let step = cam.plan(2560, 1600, 1.0, 0.0, false, 0, 0, 16, 0, 45, false);
    check(step.end_x > step.start_x && !step.lift);

    // 4. ToolAim state machine
    let mut aim = tool_aim::ToolAim::new();
    aim.update(true, 0.05, 0.0);
    check(!aim.active() && aim.has_tool_priority());
    aim.update(true, 0.5, 0.0);
    check(aim.active() && aim.blocks_camera());

    // 5. Chord resolver
    let mut resolver = chord::PadChordResolver::new();
    let bindings = [("map", "dpad_up"), ("starbay", "l1+dpad_up")];
    let specs = [
        chord::ActionSpecRef {
            id: "map",
            mode: chord::ActionMode::Tap,
            default_chord: "dpad_up",
        },
        chord::ActionSpecRef {
            id: "starbay",
            mode: chord::ActionMode::Tap,
            default_chord: "l1+dpad_up",
        },
    ];
    let frame = resolver.step(&["l1", "dpad_up"], &bindings, &specs, 10);
    check(frame.tapped.contains("starbay") && !frame.tapped.contains("map"));

    // 6. Menu navigation
    let mut nav = menu::MenuNavigation::new();
    nav.start(0, 0, 2560, 1600, 0);
    nav.move_cursor(0.5, -0.5, 16);
    check(nav.x() > 1280 && nav.y() < 800);

    // 7. Watchdog rate-limit backoff & absence threshold
    let mut wd = watchdog::HoldWatchdog::new();
    wd.start(0.6, 0.6);
    let r1 = wd.on_result(watchdog::CaptureOutcome::RateLimited, 500);
    check(r1.release == watchdog::ReleaseReason::None && r1.next_interval_ms == 1000);

    // 8. Vision blank frame returns None/Absent cleanly without panic
    let blank = vec![0u8; 2560 * 1600 * 4];
    let frame = vision::Frame::from_rgba(&blank, 2560, 1600);
    let res = frame
        .map(|f| vision::analyze_frame(&f, vision::QueryMode::APress))
        .unwrap_or_else(vision::AnalysisResult::failed);
    check(res.kind == vision::ResultKind::None);

    (passed, total)
}

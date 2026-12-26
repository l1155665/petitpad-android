//! Integration tests against real 2560x1600 TB321FU tablet screenshots.
//!
//! Uses Python PIL once per screenshot to unpack PNG -> raw RGBA into a temp
//! directory so `petitpad-core` remains zero-dependency. If the live capture
//! directory is absent the test reports a skip and returns cleanly.

use std::fs;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::Instant;

use petitpad_core::vision::{analyze_frame, Frame, QueryMode, ResultKind};

fn live_dir() -> Option<PathBuf> {
    let dir = std::env::var_os("PETITPAD_FIXTURES_DIR")?;
    let path = PathBuf::from(dir);
    path.is_dir().then_some(path)
}

fn load_rgba(png_path: &Path) -> Option<(Vec<u8>, i32, i32)> {
    let stem = png_path.file_stem()?.to_string_lossy();
    let cache_dir = std::env::temp_dir().join("petitpad_rust_fixtures");
    let _ = fs::create_dir_all(&cache_dir);
    let bin_path = cache_dir.join(format!("{stem}.rgba"));
    let meta_path = cache_dir.join(format!("{stem}.meta"));

    if !bin_path.exists() || !meta_path.exists() {
        let script = format!(
            "from PIL import Image; im=Image.open(r'{}').convert('RGBA'); open(r'{}','wb').write(im.tobytes()); open(r'{}','w').write(f'{{im.width}} {{im.height}}')",
            png_path.display(),
            bin_path.display(),
            meta_path.display()
        );
        let status = Command::new("python").args(["-c", &script]).status().ok()?;
        if !status.success() {
            return None;
        }
    }

    let meta = fs::read_to_string(&meta_path).ok()?;
    let mut parts = meta.split_whitespace();
    let w: i32 = parts.next()?.parse().ok()?;
    let h: i32 = parts.next()?.parse().ok()?;
    let bytes = fs::read(&bin_path).ok()?;
    Some((bytes, w, h))
}

#[test]
fn real_2560x1600_live_fixtures_and_benchmark() {
    let Some(dir) = live_dir() else {
        eprintln!("SKIP live_fixtures: set PETITPAD_FIXTURES_DIR to a directory with captured frames");
        return;
    };

    // 1. Mailbox interaction capsule via single-frame APress
    let mailbox_path = dir.join("30_near_mailbox.png");
    let (bytes, w, h) = load_rgba(&mailbox_path).expect("decode 30_near_mailbox.png");
    let frame = Frame::from_rgba(&bytes, w, h).expect("valid frame");
    let res = analyze_frame(&frame, QueryMode::APress);
    assert_eq!(res.kind, ResultKind::Interact, "30_near_mailbox must match Interact in single APress");
    assert!((res.x - 0.62).abs() < 0.05 && (res.y - 0.62).abs() < 0.05);

    // 2. Benchmark APress over 50 iterations on 2560x1600 RGBA buffer
    let bench_start = Instant::now();
    for _ in 0..50 {
        let r = analyze_frame(&frame, QueryMode::APress);
        assert_eq!(r.kind, ResultKind::Interact);
    }
    let avg_us = bench_start.elapsed().as_micros() / 50;
    println!("BENCH 2560x1600 analyze_frame(APress) avg = {avg_us} us ({:.3} ms)", avg_us as f64 / 1000.0);

    // 3. Plain beige dialogue continue marker via single-frame APress
    let (bytes, w, h) = load_rgba(&dir.join("03_beige_before_a.png")).expect("decode 03_beige_before_a.png");
    let frame = Frame::from_rgba(&bytes, w, h).expect("valid frame");
    let res = analyze_frame(&frame, QueryMode::APress);
    assert_eq!(res.kind, ResultKind::DialogContinue, "03_beige_before_a must match DialogContinue");

    // 4. World screens must return SkipWorld for CloseUiSmart
    for name in ["10_world_before_b.png", "22_world_settled.png"] {
        let (bytes, w, h) = load_rgba(&dir.join(name)).expect(name);
        let frame = Frame::from_rgba(&bytes, w, h).expect("valid frame");
        let res = analyze_frame(&frame, QueryMode::CloseUiSmart);
        assert_eq!(res.kind, ResultKind::SkipWorld, "{name} must return SkipWorld");
    }

    // 5. Festival phone screen (12_after_up_festival_map.png actually shows the Phone screen!)
    let (bytes, w, h) = load_rgba(&dir.join("12_after_up_festival_map.png")).expect("decode phone png");
    let frame = Frame::from_rgba(&bytes, w, h).expect("valid frame");
    let close_res = analyze_frame(&frame, QueryMode::CloseUiSmart);
    assert_eq!(close_res.kind, ResultKind::ClosePhone, "12_after_up_festival_map.png must detect Phone close");
    assert!((close_res.x - (157.0 / 2560.0)).abs() < 1e-4);
    assert!((close_res.y - (220.0 / 1600.0)).abs() < 1e-4);
    let map_res = analyze_frame(&frame, QueryMode::Map);
    assert!(matches!(map_res.kind, ResultKind::MapPhoneIcon | ResultKind::MapPhoneClose));

    // 6. Map screen (14_after_up_wait.png actually shows the Map screen!)
    let (bytes, w, h) = load_rgba(&dir.join("14_after_up_wait.png")).expect("decode map png");
    let frame = Frame::from_rgba(&bytes, w, h).expect("valid frame");
    let close_map = analyze_frame(&frame, QueryMode::CloseUiSmart);
    assert_eq!(close_map.kind, ResultKind::CloseMap, "14_after_up_wait.png must detect Map close");
    assert!((close_map.x - (2427.0 / 2560.0)).abs() < 1e-4);
    assert!((close_map.y - (91.0 / 1600.0)).abs() < 1e-4);

    // 7. 14_after_up_from_phone.png is a black transition frame -> CloseUiDefault (never SkipWorld)
    let (bytes, w, h) = load_rgba(&dir.join("14_after_up_from_phone.png")).expect("decode transition png");
    let frame = Frame::from_rgba(&bytes, w, h).expect("valid frame");
    let res = analyze_frame(&frame, QueryMode::CloseUiSmart);
    assert_eq!(res.kind, ResultKind::CloseUiDefault, "black transition frame falls back to CloseUiDefault");

    // 8. 03_dlg_before_a.png is a dark broadcast bubble with cream-white continue marker.
    // Verified: not misclassified as SkipWorld or Interact.
    let (bytes, w, h) = load_rgba(&dir.join("03_dlg_before_a.png")).expect("decode dark dlg png");
    let frame = Frame::from_rgba(&bytes, w, h).expect("valid frame");
    let res = analyze_frame(&frame, QueryMode::APress);
    assert_eq!(res.kind, ResultKind::None, "dark broadcast bubble kept strict until dedicated calibration");
}

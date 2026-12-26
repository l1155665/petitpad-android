//! World interaction capsule detector (label-independent).
//! Aligned 1:1 with `InteractPrompt.java`.

use crate::hud;
use crate::vision::frame::{near_rgb, Frame};

const BACK: u32 = 0x352e2a;
const LABEL: u32 = 0xfffad9;

#[inline]
fn sample(frame: &Frame<'_>, sx: f32, sy: f32, x: i32, y: i32) -> u32 {
    frame.rgb_at((x as f32 * sx).round() as i32, (y as f32 * sy).round() as i32)
}

fn capsule(frame: &Frame<'_>, sx: f32, sy: f32, x: i32, y: i32) -> bool {
    for dx in (-180..=180).step_by(60) {
        if !near_rgb(sample(frame, sx, sy, x + dx, y - 49), BACK, 8)
            || !near_rgb(sample(frame, sx, sy, x + dx, y + 49), BACK, 8)
        {
            return false;
        }
    }
    if !near_rgb(sample(frame, sx, sy, x - 222, y), BACK, 8)
        || !near_rgb(sample(frame, sx, sy, x + 222, y), BACK, 8)
        || !near_rgb(sample(frame, sx, sy, x + 130, y), BACK, 8)
        || near_rgb(sample(frame, sx, sy, x - 240, y - 52), BACK, 8)
        || near_rgb(sample(frame, sx, sy, x + 240, y + 52), BACK, 8)
        || near_rgb(sample(frame, sx, sy, x, y - 65), BACK, 8)
        || near_rgb(sample(frame, sx, sy, x, y + 65), BACK, 8)
    {
        return false;
    }
    let mut label_pixels = 0i32;
    for dy in (-24..=24).step_by(4) {
        for dx in (-174..=100).step_by(4) {
            if near_rgb(sample(frame, sx, sy, x + dx, y + dy), LABEL, 26) {
                label_pixels += 1;
            }
        }
    }
    label_pixels >= 28
}

pub fn find(frame: &Frame<'_>) -> Option<(f32, f32)> {
    if !hud::uses_tablet_layout(frame.width, frame.height) {
        return None;
    }
    let sx = frame.width as f32 / 2560.0;
    let sy = frame.height as f32 / 1600.0;
    for y in (980..=1020).step_by(4) {
        for x in (1570..=1626).step_by(4) {
            if capsule(frame, sx, sy, x, y) {
                return Some((x as f32 / 2560.0, y as f32 / 1600.0));
            }
        }
    }
    None
}

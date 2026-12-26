//! Vault circle detector measured on the 2560x1600 tablet HUD.
//! Aligned 1:1 with `VaultPrompt.java`.

use crate::hud;
use crate::vision::frame::{near_rgb, Frame};

const RING: &[(i32, i32)] = &[
    (-104, 0), (104, 0), (0, -104), (0, 104),
    (-74, -74), (74, -74), (-74, 74), (74, 74),
];
const FILL: &[(i32, i32)] = &[
    (-66, 0), (65, 0), (0, -75), (0, 76),
    (-61, -43), (59, -49), (-60, 45), (58, 47),
];
const GLYPH: &[(i32, i32)] = &[
    (-11, -46), (10, -44), (14, -30), (10, 0),
    (15, 9), (-12, 38), (-19, 45), (37, 39),
];

fn count(frame: &Frame<'_>, cx: i32, cy: i32, scale: f32, points: &[(i32, i32)], color: u32, tol: i32) -> i32 {
    let mut matches = 0;
    for &(dx, dy) in points {
        let px = cx + (dx as f32 * scale).round() as i32;
        let py = cy + (dy as f32 * scale).round() as i32;
        if near_rgb(frame.rgb_at(px, py), color, tol) {
            matches += 1;
        }
    }
    matches
}

pub fn find(frame: &Frame<'_>) -> Option<(f32, f32)> {
    if !hud::uses_tablet_layout(frame.width, frame.height) {
        return None;
    }
    let scale = frame.height as f32 / 1600.0;
    let origin_x = (frame.width as f32 * (1994.0 / 2560.0)).round() as i32;
    let origin_y = (frame.height as f32 * (994.0 / 1600.0)).round() as i32;
    let mut best = 21i32;
    let mut closest = i32::MAX;
    let mut result = None;

    for y in (-48i32..=48).step_by(8) {
        for x in (-64i32..=64).step_by(8) {
            let cx = origin_x + (x as f32 * scale).round() as i32;
            let cy = origin_y + (y as f32 * scale).round() as i32;
            let ring = count(frame, cx, cy, scale, RING, 0xe4c622, 29);
            if ring < 7 {
                continue;
            }
            let fill = count(frame, cx, cy, scale, FILL, 0xb89119, 28);
            if fill < 7 {
                continue;
            }
            let glyph = count(frame, cx, cy, scale, GLYPH, 0xebe7d7, 34);
            if glyph < 7 {
                continue;
            }
            let score = ring + fill + glyph;
            let dist = x.abs() + y.abs();
            if score < best || (score == best && dist >= closest) {
                continue;
            }
            best = score;
            closest = dist;
            result = Some((cx as f32 / frame.width as f32, cy as f32 / frame.height as f32));
        }
    }
    result
}

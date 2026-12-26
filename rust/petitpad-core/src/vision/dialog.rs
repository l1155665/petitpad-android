//! NPC dialogue bubble, yellow continue marker, and dark capsule choice row detector.
//! Aligned with `DialogChoices.java`, with zero heap churn on hot scan lines.

use crate::hud;
use crate::vision::frame::Frame;

pub const MAX_ROWS: usize = 5;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct DialogRow {
    pub x: f32,
    pub y: f32,
    pub top: i32,
    pub bottom: i32,
    pub left: i32,
    pub right: i32,
}

#[derive(Debug, Clone)]
pub struct DialogMatch {
    pub rows: Vec<DialogRow>,
    pub continue_marker: bool,
    pub marker_x: f32,
    pub marker_y: f32,
}

#[inline]
fn paper(rgb: u32) -> bool {
    let r = ((rgb >> 16) & 255) as i32;
    let g = ((rgb >> 8) & 255) as i32;
    let b = (rgb & 255) as i32;
    r >= 222 && g >= 220 && (183..=224).contains(&b) && (12..=36).contains(&(r - b))
}

#[inline]
fn choice_body(rgb: u32) -> bool {
    let r = ((rgb >> 16) & 255) as i32;
    let g = ((rgb >> 8) & 255) as i32;
    let b = (rgb & 255) as i32;
    (30..=95).contains(&r) && (2..=17).contains(&(r - g)) && (1..=15).contains(&(g - b))
}

#[inline]
fn lettering(rgb: u32) -> bool {
    let r = ((rgb >> 16) & 255) as i32;
    let g = ((rgb >> 8) & 255) as i32;
    let b = (rgb & 255) as i32;
    r >= 150 && g >= 140 && b >= 110 && (-5..=32).contains(&(r - g)) && g - b >= 0
}

fn continue_marker(frame: &Frame<'_>) -> Option<(f32, f32)> {
    let sx = frame.width as f32 / 2560.0;
    let sy = frame.height as f32 / 1600.0;
    let mut count = 0i32;
    let mut sum_x = 0i64;
    let mut sum_y = 0i64;
    for y in (1545..=1595).step_by(2) {
        let py = (y as f32 * sy).round() as i32;
        for x in (1240..=1330).step_by(2) {
            let px = (x as f32 * sx).round() as i32;
            let rgb = frame.rgb_at(px, py);
            let r = ((rgb >> 16) & 255) as i32;
            let g = ((rgb >> 8) & 255) as i32;
            let b = (rgb & 255) as i32;
            if r >= 205 && g >= 165 && g - b >= 45 && (8..=44).contains(&(r - g)) {
                count += 1;
                sum_x += x as i64;
                sum_y += y as i64;
            }
        }
    }
    if count < 10 {
        None
    } else {
        Some((sum_x as f32 / count as f32, sum_y as f32 / count as f32))
    }
}

fn paper_bubble(frame: &Frame<'_>) -> bool {
    let xs = [0.32f32, 0.43, 0.54, 0.65, 0.70];
    let ys = [0.84f32, 0.89, 0.93];
    let mut hits = 0;
    for &fx in &xs {
        let x = (fx * frame.width as f32).round() as i32;
        for &fy in &ys {
            let y = (fy * frame.height as f32).round() as i32;
            if paper(frame.rgb_at(x, y)) {
                hits += 1;
            }
        }
    }
    hits >= 10
}

fn add_group(groups: &mut Vec<(i32, i32, i32)>, start: i32, end: i32, w: i32) {
    if end - start < 2 {
        return;
    }
    let gap_limit = (w as f32 * 0.095).round() as i32;
    if let Some(last) = groups.last_mut() {
        if start - last.1 <= gap_limit {
            last.1 = end;
            last.2 += end - start;
            return;
        }
    }
    groups.push((start, end, end - start));
}

pub fn find(frame: &Frame<'_>) -> Option<DialogMatch> {
    if !hud::uses_tablet_layout(frame.width, frame.height) {
        return None;
    }
    if !paper_bubble(frame) {
        return None;
    }
    let marker_point = continue_marker(frame);
    let sx = frame.width as f32 / 2560.0;
    let sy = frame.height as f32 / 1600.0;
    let w = 2560i32;
    let h = 1600i32;
    let x0 = (0.60 * w as f32).round() as i32;
    let x1 = (0.89 * w as f32).round() as i32;
    let y0 = (0.29 * h as f32).round() as i32;
    let y1 = (0.73 * h as f32).round() as i32;
    let scan_len = ((y1 - y0) / 2 + 1) as usize;
    let gap_run = (w as f32 * 0.02).round() as i32;

    let mut has = vec![false; scan_len];
    let mut left_edge = vec![0i32; scan_len];
    let mut right_edge = vec![0i32; scan_len];
    let mut groups: Vec<(i32, i32, i32)> = Vec::with_capacity(8);

    for y in (y0..=y1).step_by(2) {
        groups.clear();
        let py = (y as f32 * sy).round() as i32;
        let mut run_start = -1i32;
        let mut last_end = -1i32;
        for x in x0..=x1 {
            let px = (x as f32 * sx).round() as i32;
            if choice_body(frame.rgb_at(px, py)) {
                if run_start < 0 {
                    run_start = x;
                }
                last_end = x;
            } else if run_start >= 0 && x - last_end > gap_run {
                add_group(&mut groups, run_start, last_end, w);
                run_start = -1;
            }
        }
        if run_start >= 0 {
            add_group(&mut groups, run_start, last_end, w);
        }
        let mut best_l = 0;
        let mut best_r = 0;
        let mut best_count = 0;
        for &(gl, gr, gc) in &groups {
            let span = (gr - gl) as f32;
            if span >= w as f32 * 0.078
                && span <= w as f32 * 0.24
                && gc as f32 >= span * 0.28
                && gc > best_count
            {
                best_count = gc;
                best_l = gl;
                best_r = gr;
            }
        }
        if best_count > 0 {
            let idx = ((y - y0) / 2) as usize;
            has[idx] = true;
            left_edge[idx] = best_l;
            right_edge[idx] = best_r;
        }
    }

    let mut bands: Vec<(usize, usize)> = Vec::new();
    let mut bs: Option<usize> = None;
    for i in 0..=has.len() {
        let on = i < has.len() && has[i];
        if on && bs.is_none() {
            bs = Some(i);
        } else if !on {
            if let Some(start) = bs.take() {
                bands.push((start, i - 1));
            }
        }
    }

    let mut rows = Vec::new();
    for (b0, b1) in bands {
        let a = y0 + (b0 as i32) * 2;
        let b = y0 + (b1 as i32) * 2;
        let bh = (b - a) as f32;
        if bh < h as f32 * 0.026 || bh > h as f32 * 0.075 {
            continue;
        }
        let mut sum_l = 0i64;
        let mut sum_r = 0i64;
        let mut n = 0i64;
        for i in b0..=b1 {
            if !has[i] {
                continue;
            }
            sum_l += left_edge[i] as i64;
            sum_r += right_edge[i] as i64;
            n += 1;
        }
        if n == 0 {
            continue;
        }
        let l = (sum_l / n) as i32;
        let r = (sum_r / n) as i32;
        let rw = (r - l) as f32;
        if rw < w as f32 * 0.078 || rw > w as f32 * 0.24 {
            continue;
        }
        let mut letters = 0i32;
        for y in (a..=b).step_by(2) {
            let py = (y as f32 * sy).round() as i32;
            for x in (l..=r).step_by(2) {
                let px = (x as f32 * sx).round() as i32;
                if lettering(frame.rgb_at(px, py)) {
                    letters += 1;
                }
            }
        }
        if (letters as f32) < w as f32 * 0.012 {
            continue;
        }
        let cx = (l + r) as f32 / 2.0 / w as f32;
        rows.push(DialogRow {
            x: cx,
            y: (a + b) as f32 / 2.0 / h as f32,
            top: a,
            bottom: b,
            left: l,
            right: r,
        });
    }

    if rows.len() >= 2 {
        let c0 = rows[0].x;
        if rows.iter().any(|r| (r.x - c0).abs() > 0.085) {
            return None;
        }
    }

    if rows.is_empty() && marker_point.is_none() {
        return None;
    }

    let (continue_marker, marker_x, marker_y) = match marker_point {
        Some((mx, my)) => (true, mx / 2560.0, my / 1600.0),
        None => (false, 0.5, 1573.0 / 1600.0),
    };
    Some(DialogMatch {
        rows,
        continue_marker,
        marker_x,
        marker_y,
    })
}

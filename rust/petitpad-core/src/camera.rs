//! Segmented camera drag planner with edge lift/re-land and fractional carry.
//! Aligned 1:1 with `CameraMotion.java`.

pub const DEFAULT_SEGMENT: i32 = 16;
pub const DEFAULT_GAP: i32 = 32;
pub const DEFAULT_ANCHOR: i32 = 45;
pub const RELEASE_MS: i32 = 2;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct CameraPlan {
    pub start_x: i32,
    pub start_y: i32,
    pub end_x: i32,
    pub end_y: i32,
    pub lift: bool,
}

#[derive(Debug, Clone)]
pub struct CameraMotion {
    carry_x: f32,
    carry_y: f32,
    prev_x: f32,
    prev_y: f32,
    previous_end: i64,
    pub start_x: i32,
    pub start_y: i32,
    pub end_x: i32,
    pub end_y: i32,
    pub lift: bool,
}

impl Default for CameraMotion {
    fn default() -> Self {
        Self::new()
    }
}

impl CameraMotion {
    pub fn new() -> Self {
        Self {
            carry_x: 0.0,
            carry_y: 0.0,
            prev_x: 0.0,
            prev_y: 0.0,
            previous_end: 0,
            start_x: 0,
            start_y: 0,
            end_x: 0,
            end_y: 0,
            lift: false,
        }
    }

    #[inline]
    pub fn segment(ms: i32) -> i32 {
        if ms == 24 || ms == 32 {
            ms
        } else {
            DEFAULT_SEGMENT
        }
    }

    #[inline]
    pub fn gap(ms: i32) -> i32 {
        if (0..=40).contains(&ms) && ms % 8 == 0 {
            ms
        } else {
            DEFAULT_GAP
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn migrate_gap(
        saved_gap: i32,
        timing_version: i32,
        segment: i32,
        right_anchor: i32,
        left_center: bool,
        landing: i32,
        overlap: bool,
    ) -> i32 {
        if timing_version == 0
            && saved_gap == 8
            && segment == DEFAULT_SEGMENT
            && right_anchor == DEFAULT_ANCHOR
            && !left_center
            && landing == 0
            && !overlap
        {
            return DEFAULT_GAP;
        }
        Self::gap(saved_gap)
    }

    #[inline]
    pub fn right_anchor(percent: i32) -> i32 {
        if percent == 52 || percent == 60 {
            percent
        } else {
            DEFAULT_ANCHOR
        }
    }

    #[inline]
    pub fn landing(ms: i32) -> i32 {
        if ms == 8 || ms == 16 || ms == 33 {
            ms
        } else {
            0
        }
    }

    #[inline]
    fn anchor(axis: f32, other: f32, center: f32, low: f32, high: f32) -> f32 {
        if axis.abs() < 0.45 * other.abs() || axis == 0.0 {
            center
        } else if axis > 0.0 {
            low
        } else {
            high
        }
    }

    pub fn reset(&mut self) {
        self.carry_x = 0.0;
        self.carry_y = 0.0;
        self.previous_end = 0;
        self.lift = false;
    }

    #[allow(clippy::too_many_arguments)]
    pub fn land(
        &mut self,
        width: i32,
        height: i32,
        x: f32,
        y: f32,
        right_percent: i32,
        left_center: bool,
        duration: i32,
        now: i64,
    ) -> CameraPlan {
        self.reset();
        let low_x = Self::right_anchor(right_percent) as f32 / 100.0;
        let high_x = if left_center { 0.60 } else { 0.74 };
        let sx = (width as f32 * Self::anchor(x, y, 0.60, low_x, high_x)).round() as i32;
        let sy = (height as f32 * Self::anchor(y, x, 0.52, 0.28, 0.69)).round() as i32;
        self.start_x = sx;
        self.end_x = sx;
        self.start_y = sy;
        self.end_y = sy;
        self.previous_end = now + duration as i64;
        CameraPlan {
            start_x: sx,
            start_y: sy,
            end_x: sx,
            end_y: sy,
            lift: false,
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn plan(
        &mut self,
        width: i32,
        height: i32,
        x: f32,
        y: f32,
        continuing: bool,
        px: i32,
        py: i32,
        duration: i32,
        now: i64,
        right_percent: i32,
        left_center: bool,
    ) -> CameraPlan {
        if continuing {
            self.start_x = px;
            self.start_y = py;
        } else {
            self.land(width, height, x, y, right_percent, left_center, 0, now);
        }
        let overhead = if continuing {
            (now - self.previous_end).clamp(0, 4)
        } else {
            0
        };
        self.previous_end = now + duration as i64;
        let scale = width.min(height) as f32 * 0.024 * (duration as i64 + overhead) as f32 / 32.0;
        let dx = x * scale;
        let dy = y * scale;
        if dx * self.prev_x <= 0.0 {
            self.carry_x = 0.0;
        }
        if dy * self.prev_y <= 0.0 {
            self.carry_y = 0.0;
        }
        self.prev_x = dx;
        self.prev_y = dy;
        let sx = dx + self.carry_x;
        let sy = dy + self.carry_y;
        let mx = sx.round() as i32;
        let my = sy.round() as i32;
        self.carry_x = sx - mx as f32;
        self.carry_y = sy - my as f32;
        let left = (width as f32 * 0.42).round() as i32;
        let right = (width as f32 * 0.77).round() as i32;
        let top = (height as f32 * 0.24).round() as i32;
        let bottom = (height as f32 * 0.73).round() as i32;
        self.end_x = (self.start_x + mx).clamp(left, right);
        self.end_y = (self.start_y + my).clamp(top, bottom);
        let ex_f = self.end_x as f32 + dx;
        let ey_f = self.end_y as f32 + dy;
        self.lift = ex_f >= right as f32
            || ex_f <= left as f32
            || ey_f >= bottom as f32
            || ey_f <= top as f32;
        CameraPlan {
            start_x: self.start_x,
            start_y: self.start_y,
            end_x: self.end_x,
            end_y: self.end_y,
            lift: self.lift,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn camera_constants_and_migration() {
        assert_eq!(CameraMotion::segment(0), 16);
        assert_eq!(CameraMotion::gap(5), 32);
        for ms in (0..=40).step_by(8) {
            assert_eq!(CameraMotion::gap(ms), ms);
        }
        assert_eq!(CameraMotion::migrate_gap(8, 0, 16, 45, false, 0, false), 32);
        assert_eq!(CameraMotion::migrate_gap(8, 1, 16, 45, false, 0, false), 8);
        assert_eq!(CameraMotion::migrate_gap(8, 0, 16, 52, false, 0, false), 8);
        assert_eq!(CameraMotion::migrate_gap(24, 0, 16, 45, false, 0, false), 24);
    }

    #[test]
    fn camera_drag_matches_java_travel_and_bounds() {
        for ms in [16, 24, 32] {
            let mut c = CameraMotion::new();
            let mut travel = 0;
            let mut t = 0;
            while t < 384 {
                let p = c.plan(2560, 1600, 1.0, 0.0, t > 0, c.end_x, c.end_y, ms, t as i64, 45, false);
                assert!(!p.lift && p.end_x > p.start_x && p.end_y == p.start_y);
                travel += p.end_x - p.start_x;
                t += ms;
            }
            assert_eq!(travel, 461);
        }
        let mut c = CameraMotion::new();
        for &(ax, ay) in &[(1.0, 0.0), (-1.0, 0.0), (0.0, 1.0), (0.0, -1.0), (2.0, -2.0)] {
            let mut continuing = false;
            let mut lifts = 0;
            let mut t = 0;
            while t < 9100 {
                let p = c.plan(2560, 1600, ax, ay, continuing, c.end_x, c.end_y, 16, t as i64, 45, false);
                assert!((1075..=1971).contains(&p.end_x));
                assert!((384..=1168).contains(&p.end_y));
                if p.lift {
                    lifts += 1;
                }
                continuing = !p.lift;
                t += 16;
            }
            assert!(lifts > 0);
        }
    }
}

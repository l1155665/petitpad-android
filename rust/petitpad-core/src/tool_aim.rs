//! Right-stick mode arbiter (`ToolAim`) and subpixel-accumulating drag (`ToolDrag`).
//! Aligned 1:1 with `ToolAim.java`.

pub const ACTION: &str = "use_tool";
const AIM_START: f32 = 0.15;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum Phase {
    Idle = 0,
    Armed = 1,
    Aiming = 2,
    Camera = 3,
}

#[derive(Debug, Clone)]
pub struct ToolAim {
    phase: Phase,
    held: bool,
    wait_for_release: bool,
    wait_for_center: bool,
    right_was_intentional: bool,
}

impl Default for ToolAim {
    fn default() -> Self {
        Self::new()
    }
}

impl ToolAim {
    pub fn new() -> Self {
        Self {
            phase: Phase::Idle,
            held: false,
            wait_for_release: false,
            wait_for_center: false,
            right_was_intentional: false,
        }
    }

    pub fn update(&mut self, held: bool, x: f32, y: f32) {
        let centered = x == 0.0 && y == 0.0;
        let intentional = (x as f64).hypot(y as f64) >= AIM_START as f64;
        if !held {
            self.wait_for_release = false;
            if self.active() {
                self.wait_for_center = true;
            }
            self.phase = Phase::Idle;
        } else if !self.wait_for_release {
            if self.phase == Phase::Idle {
                self.phase = if self.right_was_intentional && !self.wait_for_center {
                    Phase::Camera
                } else {
                    Phase::Armed
                };
            }
            if self.phase == Phase::Armed && intentional {
                self.phase = Phase::Aiming;
            }
        }
        if centered {
            self.wait_for_center = false;
        }
        self.right_was_intentional = intentional || (self.right_was_intentional && !centered);
        self.held = held;
    }

    pub fn interrupt(&mut self) {
        if self.held {
            self.wait_for_release = true;
        }
        if self.active() {
            self.wait_for_center = true;
        }
        self.phase = Phase::Idle;
        self.right_was_intentional = false;
    }

    #[inline]
    pub fn phase(&self) -> Phase {
        self.phase
    }

    #[inline]
    pub fn active(&self) -> bool {
        self.phase == Phase::Aiming
    }

    #[inline]
    pub fn has_tool_priority(&self) -> bool {
        self.phase == Phase::Armed || self.active()
    }

    #[inline]
    pub fn blocks_tool(&self) -> bool {
        self.wait_for_release
    }

    #[inline]
    pub fn blocks_camera(&self) -> bool {
        self.has_tool_priority() || self.wait_for_center
    }

    pub fn axes(x: f32, y: f32, deadzone: f32) -> [f32; 2] {
        if !x.is_finite() || !y.is_finite() {
            return [0.0, 0.0];
        }
        let mag = (x as f64).hypot(y as f64) as f32;
        if mag <= deadzone {
            return [0.0, 0.0];
        }
        let scale = (mag.min(1.0) - deadzone) / ((1.0 - deadzone) * mag);
        [x * scale, -y * scale]
    }
}

#[derive(Debug, Clone)]
pub struct ToolDrag {
    left: f64,
    top: f64,
    right: f64,
    bottom: f64,
    short_side: f64,
    x: f64,
    y: f64,
    last_ms: i64,
    started: bool,
}

impl ToolDrag {
    const QUIET_ZONE: f64 = 0.03;
    const OUTER_RING: f64 = 0.60;
    const MAX_STEP_MS: i64 = 48;

    pub fn new(x: i32, y: i32, left: i32, top: i32, right: i32, bottom: i32, now_ms: i64) -> Self {
        Self {
            x: x as f64,
            y: y as f64,
            left: left as f64,
            top: top as f64,
            right: (right - 1) as f64,
            bottom: (bottom - 1) as f64,
            short_side: (right - left).min(bottom - top) as f64,
            last_ms: now_ms,
            started: false,
        }
    }

    pub fn advance(&mut self, axis_x: f32, axis_y: f32, now_ms: i64) {
        let elapsed = (now_ms - self.last_ms).clamp(0, Self::MAX_STEP_MS);
        self.last_ms = now_ms;
        let mag = (axis_x as f64).hypot(axis_y as f64);
        if !mag.is_finite() || mag <= Self::QUIET_ZONE {
            return;
        }
        let strength = (mag.min(1.0) - Self::QUIET_ZONE) / (1.0 - Self::QUIET_ZONE);
        let outer = ((strength - Self::OUTER_RING) / (1.0 - Self::OUTER_RING)).max(0.0);
        let mut distance =
            self.short_side * (0.16 * strength + 0.32 * outer * outer) * elapsed as f64 / 1000.0;
        if !self.started {
            distance += self.short_side * 0.04 * strength;
            self.started = true;
        }
        self.x = (self.x + distance * axis_x as f64 / mag).clamp(self.left, self.right);
        self.y = (self.y + distance * axis_y as f64 / mag).clamp(self.top, self.bottom);
    }

    #[inline]
    pub fn x(&self) -> i32 {
        self.x.round() as i32
    }

    #[inline]
    pub fn y(&self) -> i32 {
        self.y.round() as i32
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tool_aim_transitions() {
        let mut aim = ToolAim::new();
        aim.update(false, 1.0, 0.0);
        assert!(!aim.active() && !aim.blocks_tool() && !aim.blocks_camera());
        aim.update(true, 1.0, 0.0);
        assert!(!aim.active() && !aim.blocks_camera());
        aim.update(false, 0.0, 0.0);
        aim.update(true, 0.06, 0.0);
        assert!(!aim.active() && aim.has_tool_priority());
        aim.update(true, 1.0, 0.0);
        assert!(aim.active() && !aim.blocks_tool() && aim.blocks_camera());
        aim.update(false, -1.0, 0.0);
        assert!(!aim.active() && aim.blocks_camera());
        aim.update(false, 0.0, 0.0);
        assert!(!aim.blocks_camera());
        aim.update(true, 0.0, 0.4);
        aim.interrupt();
        aim.update(true, 0.4, 0.0);
        assert!(!aim.active() && aim.blocks_tool() && aim.blocks_camera());
    }

    #[test]
    fn tool_drag_matches_java() {
        let mut drag = ToolDrag::new(2260, 1203, 100, 50, 2560, 1600, 0);
        drag.advance(f32::NAN, 0.0, 10);
        drag.advance(0.02, 0.0, 26);
        assert_eq!((drag.x(), drag.y()), (2260, 1203));
        drag.advance(1.0, 0.0, 42);
        assert!(drag.x() > 2260 && drag.y() == 1203);
        let before = drag.x();
        drag.advance(1.0, 0.0, 1000);
        assert!(drag.x() - before <= 36);
        let mut ms = 1016;
        while ms <= 1816 {
            drag.advance(1.0, 0.0, ms);
            ms += 16;
        }
        assert_eq!((drag.x(), drag.y()), (2559, 1203));
        drag.advance(-1.0, 0.0, 1832);
        assert_eq!(drag.x(), 2547);
    }
}

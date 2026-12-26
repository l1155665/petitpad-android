//! Screen cursor speed curve and deliberate one-shot menu swipe state machine.
//! Aligned 1:1 with `MenuNavigation.java`.

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Swipe {
    pub x: i32,
    pub y: i32,
    pub end_x: i32,
    pub end_y: i32,
}

#[derive(Debug, Clone, Default)]
pub struct MenuNavigation {
    left: i32,
    top: i32,
    right: i32,
    bottom: i32,
    x: f64,
    y: f64,
    last_ms: i64,
    swipe_armed: bool,
}

impl MenuNavigation {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn start(&mut self, left: i32, top: i32, right: i32, bottom: i32, now: i64) {
        self.left = left;
        self.top = top;
        self.right = right - 1;
        self.bottom = bottom - 1;
        self.x = left as f64 + (right - left) as f64 * 0.5;
        self.y = top as f64 + (bottom - top) as f64 * 0.5;
        self.last_ms = now;
        self.swipe_armed = false;
    }

    pub fn move_cursor(&mut self, dx: f32, dy: f32, now: i64) {
        let elapsed = (now - self.last_ms).clamp(0, 48) as f64 / 1000.0;
        self.last_ms = now;
        let mag = (dx as f64).hypot(dy as f64).min(1.0);
        if mag == 0.0 || !mag.is_finite() {
            return;
        }
        let speed = (self.bottom - self.top) as f64 * (0.16 + 1.05 * mag * mag);
        self.x = (self.x + dx as f64 * speed * elapsed).clamp(self.left as f64, self.right as f64);
        self.y = (self.y + dy as f64 * speed * elapsed).clamp(self.top as f64, self.bottom as f64);
    }

    pub fn step(&mut self, dx: i32, dy: i32) {
        let dist = (self.bottom - self.top) as f64 * 0.045;
        self.x = (self.x + dx as f64 * dist).clamp(self.left as f64, self.right as f64);
        self.y = (self.y + dy as f64 * dist).clamp(self.top as f64, self.bottom as f64);
    }

    pub fn swipe(&mut self, dx: f32, dy: f32) -> Option<Swipe> {
        let mag = (dx as f64).hypot(dy as f64);
        if mag < 0.20 {
            self.swipe_armed = true;
            return None;
        }
        if !self.swipe_armed || mag < 0.55 {
            return None;
        }
        self.swipe_armed = false;
        let sx = self.x();
        let sy = self.y();
        let dist = ((self.bottom - self.top) as f64 * 0.44) as i32;
        let (mut ex, mut ey) = (sx, sy);
        if dx.abs() >= dy.abs() {
            let dir = if dx >= 0.0 { 1 } else { -1 };
            ex = (sx + dir * dist).clamp(self.left + 8, self.right - 8);
        } else {
            let dir = if dy >= 0.0 { 1 } else { -1 };
            ey = (sy + dir * dist).clamp(self.top + 8, self.bottom - 8);
        }
        if ((ex - sx) as f64).hypot((ey - sy) as f64) < 32.0 {
            return None;
        }
        Some(Swipe {
            x: sx,
            y: sy,
            end_x: ex,
            end_y: ey,
        })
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
    fn menu_cursor_and_one_shot_swipe() {
        let mut nav = MenuNavigation::new();
        nav.start(0, 0, 2560, 1600, 0);
        assert_eq!((nav.x(), nav.y()), (1280, 800));
        nav.move_cursor(0.5, -0.5, 16);
        assert!(nav.x() > 1280 && nav.y() < 800);
        nav.step(1, 1);
        assert!(nav.swipe(0.0, 0.0).is_none());
        let s = nav.swipe(1.0, 0.0).expect("swipe right");
        assert!(s.end_x > s.x && s.end_y == s.y);
        assert!(nav.swipe(1.0, 0.0).is_none());
        assert!(nav.swipe(0.0, 0.0).is_none());
        let s2 = nav.swipe(-1.0, 0.0).expect("swipe left");
        assert!(s2.end_x < s2.x);
    }
}

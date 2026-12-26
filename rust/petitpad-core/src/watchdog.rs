//! Long-press A (`interact`) watchdog state machine.
//!
//! Strictly distinguishes `Unreadable`, `RateLimited` (Android error code 3),
//! `Absent`, `Moved`, and `Present`:
//! - Readable absence/movement must repeat 3 times AND span >= 1000 ms to lift.
//! - Rate-limited (error code 3) backs off: 500 -> 800 -> 1600 -> 3000 ms max.
//! - Unreadable never counts as absence, but 5000 ms continuous unreadable lifts
//!   with `ReleaseReason::UnreadableTimeout`.

pub const POLL_MS: i64 = 500;
pub const MAX_INTERVAL_MS: i64 = 3000;
pub const MISS_NEEDED: i32 = 3;
pub const MISS_SPAN_MS: i64 = 1000;
pub const UNREADABLE_LIMIT_MS: i64 = 5000;
pub const TOLERANCE: f32 = 0.035;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum CaptureOutcome {
    Present = 0,
    Absent = 1,
    Moved = 2,
    Unreadable = 3,
    RateLimited = 4,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum ReleaseReason {
    None = 0,
    Player = 1,
    FocusRelease = 2,
    CapsuleGone = 3,
    CapsuleMoved = 4,
    UnreadableTimeout = 5,
    DialogOpen = 6,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct WatchdogDecision {
    pub release: ReleaseReason,
    pub next_interval_ms: i64,
    pub misses: i32,
}

#[derive(Debug, Clone)]
pub struct HoldWatchdog {
    pub active: bool,
    pub hold_x: f32,
    pub hold_y: f32,
    pub misses: i32,
    pub first_miss_at: i64,
    pub unreadable_since: i64,
    pub interval_ms: i64,
}

impl Default for HoldWatchdog {
    fn default() -> Self {
        Self::new()
    }
}

impl HoldWatchdog {
    pub fn new() -> Self {
        Self {
            active: false,
            hold_x: 0.0,
            hold_y: 0.0,
            misses: 0,
            first_miss_at: 0,
            unreadable_since: 0,
            interval_ms: POLL_MS,
        }
    }

    pub fn start(&mut self, hold_x: f32, hold_y: f32) {
        self.active = true;
        self.hold_x = hold_x;
        self.hold_y = hold_y;
        self.misses = 0;
        self.first_miss_at = 0;
        self.unreadable_since = 0;
        self.interval_ms = POLL_MS;
    }

    pub fn cancel(&mut self) {
        self.active = false;
        self.misses = 0;
        self.first_miss_at = 0;
        self.unreadable_since = 0;
        self.interval_ms = POLL_MS;
    }

    pub fn classify_match(&self, match_xy: Option<(f32, f32)>, unreadable: bool, rate_limited: bool) -> CaptureOutcome {
        if rate_limited {
            return CaptureOutcome::RateLimited;
        }
        if unreadable {
            return CaptureOutcome::Unreadable;
        }
        match match_xy {
            None => CaptureOutcome::Absent,
            Some((mx, my)) => {
                if (mx - self.hold_x).abs() <= TOLERANCE && (my - self.hold_y).abs() <= TOLERANCE {
                    CaptureOutcome::Present
                } else {
                    CaptureOutcome::Moved
                }
            }
        }
    }

    pub fn on_result(&mut self, outcome: CaptureOutcome, now_ms: i64) -> WatchdogDecision {
        if !self.active {
            return WatchdogDecision {
                release: ReleaseReason::None,
                next_interval_ms: self.interval_ms,
                misses: 0,
            };
        }
        match outcome {
            CaptureOutcome::RateLimited | CaptureOutcome::Unreadable => {
                if outcome == CaptureOutcome::RateLimited {
                    self.interval_ms = (self.interval_ms * 2).clamp(800, MAX_INTERVAL_MS);
                }
                if self.unreadable_since == 0 {
                    self.unreadable_since = now_ms;
                }
                if now_ms - self.unreadable_since >= UNREADABLE_LIMIT_MS {
                    self.cancel();
                    return WatchdogDecision {
                        release: ReleaseReason::UnreadableTimeout,
                        next_interval_ms: POLL_MS,
                        misses: 0,
                    };
                }
                WatchdogDecision {
                    release: ReleaseReason::None,
                    next_interval_ms: self.interval_ms,
                    misses: self.misses,
                }
            }
            CaptureOutcome::Present => {
                self.unreadable_since = 0;
                self.interval_ms = POLL_MS;
                self.misses = 0;
                self.first_miss_at = 0;
                WatchdogDecision {
                    release: ReleaseReason::None,
                    next_interval_ms: self.interval_ms,
                    misses: 0,
                }
            }
            CaptureOutcome::Absent | CaptureOutcome::Moved => {
                self.unreadable_since = 0;
                self.interval_ms = POLL_MS;
                if self.misses == 0 {
                    self.first_miss_at = now_ms;
                }
                self.misses += 1;
                if self.misses >= MISS_NEEDED && now_ms - self.first_miss_at >= MISS_SPAN_MS {
                    let reason = if outcome == CaptureOutcome::Moved {
                        ReleaseReason::CapsuleMoved
                    } else {
                        ReleaseReason::CapsuleGone
                    };
                    self.cancel();
                    return WatchdogDecision {
                        release: reason,
                        next_interval_ms: POLL_MS,
                        misses: 0,
                    };
                }
                WatchdogDecision {
                    release: ReleaseReason::None,
                    next_interval_ms: self.interval_ms,
                    misses: self.misses,
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rate_limit_backoff_and_5s_cap() {
        let mut wd = HoldWatchdog::new();
        wd.start(0.62, 0.62);
        let d1 = wd.on_result(CaptureOutcome::RateLimited, 1000);
        assert_eq!(d1.release, ReleaseReason::None);
        assert_eq!(d1.next_interval_ms, 1000);
        let d2 = wd.on_result(CaptureOutcome::RateLimited, 2000);
        assert_eq!(d2.release, ReleaseReason::None);
        assert_eq!(d2.next_interval_ms, 2000);
        let d3 = wd.on_result(CaptureOutcome::RateLimited, 4000);
        assert_eq!(d3.release, ReleaseReason::None);
        assert_eq!(d3.next_interval_ms, 3000);
        let d4 = wd.on_result(CaptureOutcome::RateLimited, 6000);
        assert_eq!(d4.release, ReleaseReason::UnreadableTimeout);
        assert!(!wd.active);
    }

    #[test]
    fn absent_needs_3_misses_and_1s_span() {
        let mut wd = HoldWatchdog::new();
        wd.start(0.62, 0.62);
        assert_eq!(wd.on_result(CaptureOutcome::Absent, 1000).release, ReleaseReason::None);
        assert_eq!(wd.on_result(CaptureOutcome::Absent, 1400).release, ReleaseReason::None);
        // 3rd miss at 1800ms (< 1000ms span) does NOT release yet
        assert_eq!(wd.on_result(CaptureOutcome::Absent, 1800).release, ReleaseReason::None);
        // 4th miss at 2100ms (>= 1000ms span) releases
        assert_eq!(wd.on_result(CaptureOutcome::Absent, 2100).release, ReleaseReason::CapsuleGone);
    }

    #[test]
    fn moved_releases_with_capsule_moved() {
        let mut wd = HoldWatchdog::new();
        wd.start(0.62, 0.62);
        assert_eq!(wd.on_result(CaptureOutcome::Moved, 1000).release, ReleaseReason::None);
        assert_eq!(wd.on_result(CaptureOutcome::Moved, 1500).release, ReleaseReason::None);
        assert_eq!(wd.on_result(CaptureOutcome::Moved, 2050).release, ReleaseReason::CapsuleMoved);
    }

    #[test]
    fn present_resets_unreadable_and_misses() {
        let mut wd = HoldWatchdog::new();
        wd.start(0.62, 0.62);
        wd.on_result(CaptureOutcome::RateLimited, 1000);
        wd.on_result(CaptureOutcome::Absent, 1500);
        let d = wd.on_result(CaptureOutcome::Present, 2000);
        assert_eq!(d.release, ReleaseReason::None);
        assert_eq!(d.misses, 0);
        assert_eq!(d.next_interval_ms, POLL_MS);
    }
}

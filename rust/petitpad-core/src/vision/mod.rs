//! Unified single-frame vision engine.
//!
//! `QueryMode::APress` eliminates the 0.3.29 double-screenshot bug by running
//! `DialogChoices` and `InteractPrompt` back-to-back on the **same** frame
//! buffer in memory (zero extra `takeScreenshot` calls, zero Android error 3).
//!
//! `QueryMode::CloseUiSmart` fixes the 0.3.29 phone-page B-button bug by
//! returning exact close coordinates for Phone and Map while skipping World.

pub mod dialog;
pub mod frame;
pub mod interact;
pub mod map;
pub mod vault;

use std::time::Instant;

pub use dialog::{DialogMatch, DialogRow, MAX_ROWS};
pub use frame::Frame;
pub use map::{MapTarget, ScreenView};

use crate::hud;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum QueryMode {
    APress = 0,
    CloseUiSmart = 1,
    Interact = 2,
    Vault = 3,
    Dialog = 4,
    Map = 5,
    Memo = 6,
    Guidebook = 7,
}

impl QueryMode {
    pub fn from_i32(value: i32) -> Option<Self> {
        match value {
            0 => Some(Self::APress),
            1 => Some(Self::CloseUiSmart),
            2 => Some(Self::Interact),
            3 => Some(Self::Vault),
            4 => Some(Self::Dialog),
            5 => Some(Self::Map),
            6 => Some(Self::Memo),
            7 => Some(Self::Guidebook),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum ResultKind {
    None = 0,
    Failed = -1,
    RateLimited = -2,
    Interact = 1,
    Vault = 2,
    DialogChoices = 3,
    DialogContinue = 4,
    SkipWorld = 5,
    ClosePhone = 6,
    CloseMap = 7,
    CloseUiDefault = 8,
    MapWorld = 9,
    MapPhoneIcon = 10,
    MapPhoneClose = 11,
    MapOpen = 12,
}

#[derive(Debug, Clone)]
pub struct AnalysisResult {
    pub kind: ResultKind,
    pub x: f32,
    pub y: f32,
    pub flag: bool,
    pub rows: Vec<DialogRow>,
    pub elapsed_us: u32,
}

impl AnalysisResult {
    pub fn none(elapsed_us: u32) -> Self {
        Self {
            kind: ResultKind::None,
            x: 0.0,
            y: 0.0,
            flag: false,
            rows: Vec::new(),
            elapsed_us,
        }
    }

    pub fn failed() -> Self {
        Self {
            kind: ResultKind::Failed,
            x: -1.0,
            y: -1.0,
            flag: false,
            rows: Vec::new(),
            elapsed_us: 0,
        }
    }

    fn map_target(target: MapTarget, elapsed_us: u32) -> Self {
        let kind = match target.view {
            ScreenView::World => ResultKind::MapWorld,
            ScreenView::Map => ResultKind::MapOpen,
            ScreenView::Phone if target.app_icon => ResultKind::MapPhoneIcon,
            ScreenView::Phone => ResultKind::MapPhoneClose,
        };
        Self {
            kind,
            x: target.x,
            y: target.y,
            flag: target.app_icon,
            rows: Vec::new(),
            elapsed_us,
        }
    }
}

pub fn analyze_frame(frame: &Frame<'_>, mode: QueryMode) -> AnalysisResult {
    let start = Instant::now();
    let elapsed_us = |s: Instant| s.elapsed().as_micros().min(u32::MAX as u128) as u32;

    match mode {
        QueryMode::APress => {
            if let Some(d) = dialog::find(frame) {
                if !d.rows.is_empty() {
                    return AnalysisResult {
                        kind: ResultKind::DialogChoices,
                        x: d.rows[0].x,
                        y: d.rows[0].y,
                        flag: d.continue_marker,
                        rows: d.rows.into_iter().take(MAX_ROWS).collect(),
                        elapsed_us: elapsed_us(start),
                    };
                }
                if d.continue_marker {
                    return AnalysisResult {
                        kind: ResultKind::DialogContinue,
                        x: d.marker_x,
                        y: d.marker_y,
                        flag: true,
                        rows: Vec::new(),
                        elapsed_us: elapsed_us(start),
                    };
                }
            }
            if let Some((ix, iy)) = interact::find(frame) {
                return AnalysisResult {
                    kind: ResultKind::Interact,
                    x: ix,
                    y: iy,
                    flag: false,
                    rows: Vec::new(),
                    elapsed_us: elapsed_us(start),
                };
            }
            AnalysisResult::none(elapsed_us(start))
        }
        QueryMode::CloseUiSmart => match map::detect_view(frame) {
            Some(ScreenView::World) => AnalysisResult {
                kind: ResultKind::SkipWorld,
                x: 0.0,
                y: 0.0,
                flag: false,
                rows: Vec::new(),
                elapsed_us: elapsed_us(start),
            },
            Some(ScreenView::Phone) => AnalysisResult {
                kind: ResultKind::ClosePhone,
                x: hud::PHONE_CLOSE_X,
                y: hud::PHONE_CLOSE_Y,
                flag: false,
                rows: Vec::new(),
                elapsed_us: elapsed_us(start),
            },
            Some(ScreenView::Map) => AnalysisResult {
                kind: ResultKind::CloseMap,
                x: hud::MAP_CLOSE_X,
                y: hud::MAP_CLOSE_Y,
                flag: false,
                rows: Vec::new(),
                elapsed_us: elapsed_us(start),
            },
            None => AnalysisResult {
                kind: ResultKind::CloseUiDefault,
                x: 0.949,
                y: 0.044,
                flag: false,
                rows: Vec::new(),
                elapsed_us: elapsed_us(start),
            },
        },
        QueryMode::Interact => match interact::find(frame) {
            Some((x, y)) => AnalysisResult {
                kind: ResultKind::Interact,
                x,
                y,
                flag: false,
                rows: Vec::new(),
                elapsed_us: elapsed_us(start),
            },
            None => AnalysisResult::none(elapsed_us(start)),
        },
        QueryMode::Vault => match vault::find(frame) {
            Some((x, y)) => AnalysisResult {
                kind: ResultKind::Vault,
                x,
                y,
                flag: false,
                rows: Vec::new(),
                elapsed_us: elapsed_us(start),
            },
            None => AnalysisResult::none(elapsed_us(start)),
        },
        QueryMode::Dialog => match dialog::find(frame) {
            Some(d) if !d.rows.is_empty() => AnalysisResult {
                kind: ResultKind::DialogChoices,
                x: d.rows[0].x,
                y: d.rows[0].y,
                flag: d.continue_marker,
                rows: d.rows.into_iter().take(MAX_ROWS).collect(),
                elapsed_us: elapsed_us(start),
            },
            Some(d) if d.continue_marker => AnalysisResult {
                kind: ResultKind::DialogContinue,
                x: d.marker_x,
                y: d.marker_y,
                flag: true,
                rows: Vec::new(),
                elapsed_us: elapsed_us(start),
            },
            _ => AnalysisResult::none(elapsed_us(start)),
        },
        QueryMode::Map => map::find("map", frame)
            .map(|t| AnalysisResult::map_target(t, elapsed_us(start)))
            .unwrap_or_else(|| AnalysisResult::none(elapsed_us(start))),
        QueryMode::Memo => map::find("memo", frame)
            .map(|t| AnalysisResult::map_target(t, elapsed_us(start)))
            .unwrap_or_else(|| AnalysisResult::none(elapsed_us(start))),
        QueryMode::Guidebook => map::find("guidebook", frame)
            .map(|t| AnalysisResult::map_target(t, elapsed_us(start)))
            .unwrap_or_else(|| AnalysisResult::none(elapsed_us(start))),
    }
}

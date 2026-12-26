//! Tablet phone/map/memo/guidebook screen recognizer (including festival HUD top bar).
//! Aligned 1:1 with `TabletMapScreen.java`.

use crate::hud;
use crate::vision::frame::{near_rgb, Frame};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum ScreenView {
    World = 0,
    Phone = 1,
    Map = 2,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct MapTarget {
    pub view: ScreenView,
    pub x: f32,
    pub y: f32,
    pub app_icon: bool,
}

const HUD_PHONE: &[(i32, i32, u32)] = &[
    (-34,-45,0xfff2ca), (-24,-38,0xecac55), (0,-44,0xab7342), (-33,0,0xfbeec7),
    (-22,-13,0xab7947), (0,-16,0xaf7b51), (-12,9,0xeece80), (15,11,0xf9df8d),
    (-28,23,0xb17e4b), (0,30,0x95c8b1), (-18,34,0xb27d4f), (24,41,0xab7443),
    (-32,45,0xfff2ca), (0,47,0xb68856), (28,45,0xfff2cb),
];

const HUD_PHONE_FESTIVAL: &[(i32, i32, u32)] = &[
    (-34,-45,0xfff2ca), (-34,-30,0xfff1ca), (-34,-15,0xfff3cd), (-34,0,0xfff3cd),
    (-34,15,0xfff3cd), (-34,30,0xfff1ca), (-34,45,0xfff2ca),
    (-20,-49,0xfff2cb), (25,-49,0xfff2cb), (-20,48,0xfff2cb), (20,48,0xfff2cb),
    (36,45,0xfff1ca), (36,-30,0xc59d70), (36,0,0xc59d70), (36,30,0xc49e70),
    (36,15,0xc59d70),
];

const PHONE_CLOSE: &[(i32, i32, u32)] = &[
    (-20,-20,0xfffad8), (20,-19,0xfffad8), (0,-2,0xfffad8), (-7,15,0xfffad8),
    (19,12,0xfffad8), (-30,28,0x42403d), (0,29,0x42403d), (37,25,0x42403d),
];

const PHONE_FOOTER: &[(i32, i32, u32)] = &[
    (340,1405,0x42403d), (447,1440,0x42403d), (650,1415,0x42403d),
    (979,1410,0x42403d), (1108,1400,0x43413e), (284,1190,0xecead4),
];

const MAP_ICON: &[(i32, i32, u32)] = &[
    (-63,-39,0xbbb370), (-45,-62,0xbbb371), (0,-67,0xbbb371), (48,-48,0xbbb371),
    (64,-17,0xbab270), (66,18,0xbbb371), (-64,28,0xb7af6c), (7,65,0xbbb371),
    (-48,-25,0xf2f2be), (-42,10,0xe5cf56), (-9,-40,0xbdbb5c), (-10,-17,0xa59e4e),
    (2,0,0xe4d75e), (32,-24,0xf3f3be), (34,17,0xefedb5), (4,34,0xe7d254),
    (-16,6,0xe5d255), (20,23,0xf1f1c0),
];

const MAP_CONTROLS: &[(i32, i32, u32)] = &[
    (2427,91,0xfffad8), (2438,84,0xfffad8), (2414,81,0xfffad8), (2418,101,0xfffad8),
    (2439,106,0xfffad8), (2395,120,0x352e2a), (2452,130,0x352e2a),
    (130,970,0x352e2a), (115,980,0xfffad9), (110,949,0x352e2a),
];

const MEMO_ICON: &[(i32, i32, u32)] = &[
    (-64,-23,0xdfb575), (-9,-67,0xdfb575), (-62,20,0xdfb575), (67,19,0xdfb575),
    (-21,65,0xdfb575), (0,61,0xd8b075), (-26,-34,0xede25c), (-12,-18,0xf2ecc2),
    (-24,6,0xf2e9be), (13,22,0xe3b771), (26,31,0xaa8e4b), (-23,45,0xc08857),
    (4,40,0xfaf4c2), (39,-10,0xaa774a), (15,-19,0xf2ecc2), (-10,0,0xeddb9f),
];

const GUIDE_ICON: &[(i32, i32, u32)] = &[
    (-64,-23,0xcdbb74), (-9,-67,0xcdbb74), (-62,20,0xcdbb74), (67,19,0xcdbb74),
    (-21,65,0xcdbc74), (0,61,0xac8a31), (-26,-34,0xeec432), (-12,-18,0xfee565),
    (-24,6,0xecc231), (13,22,0xc5900c), (26,31,0xecc232), (-23,45,0xecc230),
    (4,40,0xcf9c14), (39,-10,0xfed75e), (15,-19,0x94781b), (-10,0,0xc59d24),
];

fn score(frame: &Frame<'_>, sx: f32, sy: f32, x: i32, y: i32, points: &[(i32, i32, u32)], tol: i32) -> i32 {
    let mut count = 0;
    for &(dx, dy, color) in points {
        let px = ((x + dx) as f32 * sx).round() as i32;
        let py = ((y + dy) as f32 * sy).round() as i32;
        if near_rgb(frame.rgb_at(px, py), color, tol) {
            count += 1;
        }
    }
    count
}

/// Fast screen classifier without searching app icons (used by `CloseUiSmart`).
pub fn detect_view(frame: &Frame<'_>) -> Option<ScreenView> {
    if !hud::uses_tablet_layout(frame.width, frame.height) {
        return None;
    }
    let sx = frame.width as f32 / 2560.0;
    let sy = frame.height as f32 / 1600.0;
    if score(frame, sx, sy, 0, 0, MAP_CONTROLS, 23) >= 9 {
        return Some(ScreenView::Map);
    }
    if score(frame, sx, sy, 157, 220, PHONE_CLOSE, 24) >= 7
        && score(frame, sx, sy, 0, 0, PHONE_FOOTER, 26) >= 5
    {
        return Some(ScreenView::Phone);
    }
    if score(frame, sx, sy, 125, 93, HUD_PHONE, 26) >= 12
        || score(frame, sx, sy, 125, 93, HUD_PHONE_FESTIVAL, 26) >= 12
    {
        return Some(ScreenView::World);
    }
    None
}

pub fn find(action: &str, frame: &Frame<'_>) -> Option<MapTarget> {
    if !hud::uses_tablet_layout(frame.width, frame.height) {
        return None;
    }
    let sx = frame.width as f32 / 2560.0;
    let sy = frame.height as f32 / 1600.0;
    if score(frame, sx, sy, 0, 0, MAP_CONTROLS, 23) >= 9 {
        return Some(MapTarget {
            view: ScreenView::Map,
            x: hud::MAP_CLOSE_X,
            y: hud::MAP_CLOSE_Y,
            app_icon: false,
        });
    }
    if score(frame, sx, sy, 157, 220, PHONE_CLOSE, 24) >= 7
        && score(frame, sx, sy, 0, 0, PHONE_FOOTER, 26) >= 5
    {
        let (icon, column) = match action {
            "memo" => (MEMO_ICON, 826),
            "guidebook" => (GUIDE_ICON, 612),
            _ => (MAP_ICON, 399),
        };
        let mut best = icon.len() as i32 - 3;
        let mut app_x = 0;
        let mut app_y = 0;
        for y in (430..=1190).step_by(3) {
            for x in ((column - 12)..=(column + 12)).step_by(3) {
                let s = score(frame, sx, sy, x, y, icon, 21);
                if s > best {
                    best = s;
                    app_x = x;
                    app_y = y;
                }
            }
        }
        return if app_y == 0 {
            Some(MapTarget {
                view: ScreenView::Phone,
                x: hud::PHONE_CLOSE_X,
                y: hud::PHONE_CLOSE_Y,
                app_icon: false,
            })
        } else {
            Some(MapTarget {
                view: ScreenView::Phone,
                x: app_x as f32 / 2560.0,
                y: app_y as f32 / 1600.0,
                app_icon: true,
            })
        };
    }
    if score(frame, sx, sy, 125, 93, HUD_PHONE, 26) >= 12
        || score(frame, sx, sy, 125, 93, HUD_PHONE_FESTIVAL, 26) >= 12
    {
        return Some(MapTarget {
            view: ScreenView::World,
            x: hud::PHONE_ICON_X,
            y: hud::PHONE_ICON_Y,
            app_icon: false,
        });
    }
    None
}

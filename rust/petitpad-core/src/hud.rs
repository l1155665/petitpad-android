//! 16:10 tablet HUD layout detection and normalized coordinates.
//! Aligned 1:1 with `GameHud.java`.

pub const PHONE_CLOSE_X: f32 = 157.0 / 2560.0;
pub const PHONE_CLOSE_Y: f32 = 220.0 / 1600.0;
pub const MAP_CLOSE_X: f32 = 2427.0 / 2560.0;
pub const MAP_CLOSE_Y: f32 = 91.0 / 1600.0;
pub const PHONE_ICON_X: f32 = 125.0 / 2560.0;
pub const PHONE_ICON_Y: f32 = 93.0 / 1600.0;

#[inline]
pub fn uses_tablet_layout(width: i32, height: i32) -> bool {
    if height <= 0 || width <= 0 {
        return false;
    }
    let w = width as f32;
    let h = height as f32;
    w >= h * 1.55 && w <= h * 1.65
}

#[inline]
pub fn movement_x(tablet: bool) -> f32 {
    if tablet { 0.206 } else { 0.145 }
}

#[inline]
pub fn movement_y(tablet: bool) -> f32 {
    if tablet { 0.749 } else { 0.78 }
}

#[inline]
pub fn movement_radius(tablet: bool) -> f32 {
    if tablet { 0.080 } else { 0.065 }
}

#[inline]
pub fn is_map_shortcut_action(id: &str) -> bool {
    matches!(id, "map" | "memo" | "guidebook")
}

#[inline]
pub fn supports_action(id: &str, tablet: bool) -> bool {
    !tablet || (!matches!(id, "vault" | "interact") && !is_map_shortcut_action(id))
}

#[inline]
pub fn dialog_navigation_action(id: &str) -> bool {
    matches!(id, "interact" | "meal" | "map")
}

pub fn action_point(id: &str, default_x: f32, default_y: f32, tablet: bool) -> (f32, f32) {
    if !tablet {
        return (default_x, default_y);
    }
    match id {
        "bag" => (0.957, 0.054),
        "close_ui" => (0.949, 0.044),
        "use_tool" => (0.883, 0.752),
        "sprint" => (0.755, 0.835),
        "starbay" => (0.761, 0.056),
        "lomi_trace" => (0.831, 0.056),
        "camera" => (0.090, 0.920),
        "emote" => (0.038, 0.920),
        "chat" => (0.142, 0.920),
        "phone" => (0.049, 0.058),
        "tool_wheel" | "stow_tool" => (0.907, 0.547),
        "meal" => (0.907, 0.423),
        _ => (default_x, default_y),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tablet_aspect_ratio() {
        assert!(uses_tablet_layout(2560, 1600));
        assert!(uses_tablet_layout(1280, 800));
        assert!(!uses_tablet_layout(1920, 1080));
        assert!(!uses_tablet_layout(2560, 0));
        assert!(!uses_tablet_layout(-1, 1600));
    }

    #[test]
    fn hud_coordinates_match_java() {
        assert!((movement_x(true) - 0.206).abs() < 1e-6);
        assert!((movement_y(true) - 0.749).abs() < 1e-6);
        assert!((movement_radius(true) - 0.080).abs() < 1e-6);
        assert_eq!(action_point("bag", 0.92, 0.12, true), (0.957, 0.054));
        assert_eq!(action_point("bag", 0.92, 0.12, false), (0.92, 0.12));
        assert!(!supports_action("interact", true));
        assert!(!supports_action("map", true));
        assert!(supports_action("bag", true));
    }
}

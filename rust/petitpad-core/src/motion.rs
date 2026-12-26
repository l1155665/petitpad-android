//! Analog stick normalization, radial deadzone, response curve, and trigger hysteresis.
//! Aligned 1:1 with `PadMotion.java` and `PadState.movementAxes`.

#[inline]
pub fn trigger_value(value: f32, minimum: f32, maximum: f32) -> f32 {
    if !value.is_finite() || maximum <= minimum {
        return 0.0;
    }
    ((value - minimum) / (maximum - minimum)).clamp(0.0, 1.0)
}

#[inline]
pub fn trigger_pressed(value: f32, pressed: bool, activation: f32, release: f32) -> bool {
    if pressed {
        value > release.min(activation - 0.02)
    } else {
        value >= activation
    }
}

#[inline]
pub fn center_axis_value(value: f32, minimum: f32, maximum: f32) -> f32 {
    if !value.is_finite() {
        return 0.0;
    }
    let limit = if value < 0.0 { -minimum } else { maximum };
    if limit <= 0.0 {
        return 0.0;
    }
    (value / limit).clamp(-1.0, 1.0)
}

#[inline]
fn axis_scale(magnitude: f32, deadzone: f32, initial_response: f32, exponent: f32) -> f32 {
    if magnitude <= deadzone || !magnitude.is_finite() {
        return 0.0;
    }
    let denom = (1.0 - deadzone).max(1e-6);
    let travel = (magnitude.min(1.0) - deadzone) / denom;
    (initial_response + (1.0 - initial_response) * travel.powf(exponent)) / magnitude
}

#[allow(clippy::too_many_arguments)]
pub fn movement_axes(
    lx: f32,
    ly: f32,
    rx: f32,
    ry: f32,
    deadzone_left: f32,
    deadzone_right: f32,
    move_sensitivity: f32,
    look_sensitivity: f32,
    invert_y: bool,
) -> [f32; 4] {
    let left = lx.hypot(ly);
    let right = rx.hypot(ry);
    let move_exp = if move_sensitivity > 0.0 && move_sensitivity.is_finite() {
        0.70 / move_sensitivity
    } else {
        0.70
    };
    let mv = axis_scale(left, deadzone_left, 0.34, move_exp);
    let lk = axis_scale(right, deadzone_right, 0.08, 1.10) * look_sensitivity;
    [
        lx * mv,
        -ly * mv,
        rx * lk,
        (if invert_y { ry } else { -ry }) * lk,
    ]
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn center_and_trigger_math() {
        assert!((center_axis_value(0.03, -1.0, 1.0) - 0.03).abs() < 1e-6);
        assert_eq!(center_axis_value(f32::NAN, -1.0, 1.0), 0.0);
        assert!((center_axis_value(-16.0, -32.0, 128.0) - (-0.5)).abs() < 1e-6);
        assert!((center_axis_value(255.0, -32.0, 128.0) - 1.0).abs() < 1e-6);
        assert!((trigger_value(511.5, 0.0, 1023.0) - 0.5).abs() < 1e-5);
        assert_eq!(trigger_value(-1.0, -1.0, 1.0), 0.0);
        assert!(trigger_pressed(0.36, false, 0.35, 0.20));
        assert!(trigger_pressed(0.23, true, 0.35, 0.20));
        assert!(!trigger_pressed(0.20, true, 0.35, 0.20));
        assert!(!trigger_pressed(0.23, false, 0.35, 0.20));
    }

    #[test]
    fn movement_curve() {
        let idle = movement_axes(0.05, -0.05, 0.04, 0.03, 0.10, 0.09, 1.0, 1.0, false);
        assert!(idle.iter().all(|v| v.abs() < 1e-6));
        let moving = movement_axes(1.0, 1.0, 0.0, 1.0, 0.10, 0.09, 1.0, 1.5, false);
        assert!((moving[0].hypot(moving[1]) - 1.0).abs() < 1e-4);
        assert!((moving[0] + moving[1]).abs() < 1e-4);
        assert!((moving[3] + 1.5).abs() < 1e-4);
        let inv = movement_axes(0.0, 0.0, 0.0, 1.0, 0.10, 0.09, 1.0, 1.5, true);
        assert!((inv[3] - 1.5).abs() < 1e-4);
    }
}

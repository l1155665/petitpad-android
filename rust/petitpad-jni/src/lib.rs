//! Zero-dependency, panic-safe JNI bridge exposing `petitpad-core` to
//! `com.petitpad.gamepad.NativeCore`.
//!
//! Every exported `extern "system"` function wraps its body in
//! `std::panic::catch_unwind` so a Rust panic can never abort the Android JVM.

use std::ffi::{c_char, c_void, CString};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::slice;
use std::time::Instant;

use petitpad_core::camera::CameraMotion;
use petitpad_core::menu::MenuNavigation;
use petitpad_core::tool_aim::{ToolAim, ToolDrag};
use petitpad_core::vision::{analyze_frame, Frame, QueryMode, ResultKind, MAX_ROWS};
use petitpad_core::watchdog::{CaptureOutcome, HoldWatchdog};
use petitpad_core::CORE_VERSION;

// ---------------------------------------------------------------------------
// Minimal JNI 1.6 ABI definitions (matches Android NDK jni.h layout exactly)
// ---------------------------------------------------------------------------

type JSize = i32;
type JInt = i32;
type JLong = i64;
type JFloat = f32;
type JBoolean = u8;
type JObject = *mut c_void;
type JClass = JObject;
type JString = JObject;
type JIntArray = JObject;
type JLongArray = JObject;

#[repr(C)]
struct JNINativeInterface {
    reserved0: *mut c_void,
    reserved1: *mut c_void,
    reserved2: *mut c_void,
    reserved3: *mut c_void,
    _padding_4_to_166: [*mut c_void; 163],
    // index 167: NewStringUTF
    new_string_utf: Option<unsafe extern "system" fn(*mut JNIEnv, *const c_char) -> JString>,
    _padding_168_to_178: [*mut c_void; 11],
    // index 179: NewIntArray
    new_int_array: Option<unsafe extern "system" fn(*mut JNIEnv, JSize) -> JIntArray>,
    // index 180: NewLongArray
    new_long_array: Option<unsafe extern "system" fn(*mut JNIEnv, JSize) -> JLongArray>,
    _padding_181_to_210: [*mut c_void; 30],
    // index 211: SetIntArrayRegion
    set_int_array_region: Option<
        unsafe extern "system" fn(*mut JNIEnv, JIntArray, JSize, JSize, *const JInt),
    >,
    // index 212: SetLongArrayRegion
    set_long_array_region: Option<
        unsafe extern "system" fn(*mut JNIEnv, JLongArray, JSize, JSize, *const JLong),
    >,
    _padding_213_to_229: [*mut c_void; 17],
    // index 230: GetDirectBufferAddress
    get_direct_buffer_address: Option<unsafe extern "system" fn(*mut JNIEnv, JObject) -> *mut c_void>,
    // index 231: GetDirectBufferCapacity
    get_direct_buffer_capacity: Option<unsafe extern "system" fn(*mut JNIEnv, JObject) -> JLong>,
}

#[repr(C)]
pub struct JNIEnv {
    functions: *const JNINativeInterface,
}

#[inline]
fn to_fixed(v: f32) -> JInt {
    if v.is_finite() {
        (v * 1_000_000.0).round() as JInt
    } else {
        0
    }
}

/// SAFETY: Caller must provide a valid JNIEnv pointer and UTF-8 string without interior NUL.
unsafe fn new_jstring(env: *mut JNIEnv, text: &str) -> JString {
    if env.is_null() {
        return std::ptr::null_mut();
    }
    let funcs = (*env).functions;
    if funcs.is_null() {
        return std::ptr::null_mut();
    }
    let Some(f) = (*funcs).new_string_utf else {
        return std::ptr::null_mut();
    };
    let Ok(cstr) = CString::new(text) else {
        return std::ptr::null_mut();
    };
    f(env, cstr.as_ptr())
}

/// SAFETY: Caller must provide a valid JNIEnv pointer.
unsafe fn new_int_array(env: *mut JNIEnv, data: &[JInt]) -> JIntArray {
    if env.is_null() {
        return std::ptr::null_mut();
    }
    let funcs = (*env).functions;
    if funcs.is_null() {
        return std::ptr::null_mut();
    }
    let (Some(alloc), Some(set)) = ((*funcs).new_int_array, (*funcs).set_int_array_region) else {
        return std::ptr::null_mut();
    };
    let len = data.len() as JSize;
    let arr = alloc(env, len);
    if arr.is_null() {
        return std::ptr::null_mut();
    }
    if len > 0 {
        set(env, arr, 0, len, data.as_ptr());
    }
    arr
}

/// SAFETY: Caller must provide a valid JNIEnv pointer.
unsafe fn new_long_array(env: *mut JNIEnv, data: &[JLong]) -> JLongArray {
    if env.is_null() {
        return std::ptr::null_mut();
    }
    let funcs = (*env).functions;
    if funcs.is_null() {
        return std::ptr::null_mut();
    }
    let (Some(alloc), Some(set)) = ((*funcs).new_long_array, (*funcs).set_long_array_region) else {
        return std::ptr::null_mut();
    };
    let len = data.len() as JSize;
    let arr = alloc(env, len);
    if arr.is_null() {
        return std::ptr::null_mut();
    }
    if len > 0 {
        set(env, arr, 0, len, data.as_ptr());
    }
    arr
}

/// Returns `(kind, x_fp, y_fp, flag, elapsed_us, row_count, rows[5 * 6])` = 36 ints.
const RESULT_LEN: usize = 6 + MAX_ROWS * 6;

// ---------------------------------------------------------------------------
// Exported JNI entry points for com.petitpad.gamepad.NativeCore
// ---------------------------------------------------------------------------

/// # Safety
/// Must be invoked by the Android JVM following the JNI calling convention.
#[no_mangle]
pub unsafe extern "system" fn Java_com_petitpad_gamepad_NativeCore_nativeGetVersion(
    env: *mut JNIEnv,
    _class: JClass,
) -> JString {
    catch_unwind(AssertUnwindSafe(|| {
        // SAFETY: env is provided by the Android JVM for this JNI call.
        unsafe { new_jstring(env, CORE_VERSION) }
    }))
    .unwrap_or(std::ptr::null_mut())
}

/// # Safety
/// Must be invoked by the Android JVM following the JNI calling convention.
#[no_mangle]
pub unsafe extern "system" fn Java_com_petitpad_gamepad_NativeCore_nativeSelfTest(
    env: *mut JNIEnv,
    _class: JClass,
) -> JString {
    catch_unwind(AssertUnwindSafe(|| {
        let start = Instant::now();
        let (passed, total) = petitpad_core::self_test();
        let elapsed_us = start.elapsed().as_micros();
        let json = format!(
            "{{\"version\":\"{CORE_VERSION}\",\"passed\":{passed},\"total\":{total},\"elapsed_us\":{elapsed_us}}}"
        );
        // SAFETY: env is provided by the Android JVM for this JNI call.
        unsafe { new_jstring(env, &json) }
    }))
    .unwrap_or(std::ptr::null_mut())
}

/// # Safety
/// Must be invoked by the Android JVM following the JNI calling convention.
#[no_mangle]
pub unsafe extern "system" fn Java_com_petitpad_gamepad_NativeCore_nativeAnalyzeFrame(
    env: *mut JNIEnv,
    _class: JClass,
    rgba_direct: JObject,
    width: JInt,
    height: JInt,
    query_mode: JInt,
) -> JIntArray {
    catch_unwind(AssertUnwindSafe(|| {
        let mut out = [0 as JInt; RESULT_LEN];
        out[0] = ResultKind::Failed as JInt;

        if env.is_null() || rgba_direct.is_null() || width <= 0 || height <= 0 {
            // SAFETY: env null check above; returns null safely if still invalid.
            return unsafe { new_int_array(env, &out) };
        }
        let Some(mode) = QueryMode::from_i32(query_mode) else {
            return unsafe { new_int_array(env, &out) };
        };

        // SAFETY: env and rgba_direct are valid references for this JNI call.
        let (addr, cap) = unsafe {
            let funcs = (*env).functions;
            if funcs.is_null() {
                return std::ptr::null_mut();
            }
            let (Some(get_addr), Some(get_cap)) = (
                (*funcs).get_direct_buffer_address,
                (*funcs).get_direct_buffer_capacity,
            ) else {
                return new_int_array(env, &out);
            };
            (get_addr(env, rgba_direct), get_cap(env, rgba_direct))
        };

        let needed = (width as i64).saturating_mul(height as i64).saturating_mul(4);
        if addr.is_null() || cap < needed || needed <= 0 {
            // SAFETY: env is valid for this JNI call.
            return unsafe { new_int_array(env, &out) };
        }

        // SAFETY: addr is non-null and JVM guarantees cap >= needed bytes are readable
        // for the duration of this synchronous JNI call.
        let bytes = unsafe { slice::from_raw_parts(addr as *const u8, needed as usize) };
        let Some(frame) = Frame::from_rgba(bytes, width, height) else {
            return unsafe { new_int_array(env, &out) };
        };

        let res = analyze_frame(&frame, mode);
        out[0] = res.kind as JInt;
        out[1] = to_fixed(res.x);
        out[2] = to_fixed(res.y);
        out[3] = if res.flag { 1 } else { 0 };
        out[4] = res.elapsed_us as JInt;
        let count = res.rows.len().min(MAX_ROWS);
        out[5] = count as JInt;
        for (i, row) in res.rows.iter().take(count).enumerate() {
            let base = 6 + i * 6;
            out[base] = to_fixed(row.x);
            out[base + 1] = to_fixed(row.y);
            out[base + 2] = row.top;
            out[base + 3] = row.bottom;
            out[base + 4] = row.left;
            out[base + 5] = row.right;
        }
        // SAFETY: env is valid for this JNI call.
        unsafe { new_int_array(env, &out) }
    }))
    .unwrap_or(std::ptr::null_mut())
}

/// # Safety
/// Must be invoked by the Android JVM following the JNI calling convention.
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_petitpad_gamepad_NativeCore_nativePlanCamera(
    env: *mut JNIEnv,
    _class: JClass,
    width: JInt,
    height: JInt,
    x: JFloat,
    y: JFloat,
    continuing: JBoolean,
    px: JInt,
    py: JInt,
    duration: JInt,
    now_ms: JLong,
    right_percent: JInt,
    left_center: JBoolean,
) -> JIntArray {
    catch_unwind(AssertUnwindSafe(|| {
        let mut cam = CameraMotion::new();
        let plan = cam.plan(
            width,
            height,
            x,
            y,
            continuing != 0,
            px,
            py,
            duration,
            now_ms,
            right_percent,
            left_center != 0,
        );
        let out = [
            plan.start_x,
            plan.start_y,
            plan.end_x,
            plan.end_y,
            if plan.lift { 1 } else { 0 },
        ];
        // SAFETY: env is valid for this JNI call.
        unsafe { new_int_array(env, &out) }
    }))
    .unwrap_or(std::ptr::null_mut())
}

/// # Safety
/// Must be invoked by the Android JVM following the JNI calling convention.
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_petitpad_gamepad_NativeCore_nativeToolAimStep(
    env: *mut JNIEnv,
    _class: JClass,
    held: JBoolean,
    x: JFloat,
    y: JFloat,
    drag_x: JInt,
    drag_y: JInt,
    left: JInt,
    top: JInt,
    right: JInt,
    bottom: JInt,
    last_ms: JLong,
    now_ms: JLong,
) -> JIntArray {
    catch_unwind(AssertUnwindSafe(|| {
        let mut aim = ToolAim::new();
        aim.update(held != 0, x, y);
        let mut drag = ToolDrag::new(drag_x, drag_y, left, top, right, bottom, last_ms);
        drag.advance(x, y, now_ms);
        let out = [
            aim.phase() as JInt,
            if aim.blocks_tool() { 1 } else { 0 },
            if aim.blocks_camera() { 1 } else { 0 },
            drag.x(),
            drag.y(),
        ];
        // SAFETY: env is valid for this JNI call.
        unsafe { new_int_array(env, &out) }
    }))
    .unwrap_or(std::ptr::null_mut())
}

/// # Safety
/// Must be invoked by the Android JVM following the JNI calling convention.
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_petitpad_gamepad_NativeCore_nativeMenuMove(
    env: *mut JNIEnv,
    _class: JClass,
    left: JInt,
    top: JInt,
    right: JInt,
    bottom: JInt,
    dx: JFloat,
    dy: JFloat,
    now_ms: JLong,
) -> JIntArray {
    catch_unwind(AssertUnwindSafe(|| {
        let mut nav = MenuNavigation::new();
        nav.start(left, top, right, bottom, now_ms.saturating_sub(16));
        nav.move_cursor(dx, dy, now_ms);
        let out = [nav.x(), nav.y()];
        // SAFETY: env is valid for this JNI call.
        unsafe { new_int_array(env, &out) }
    }))
    .unwrap_or(std::ptr::null_mut())
}

/// # Safety
/// Must be invoked by the Android JVM following the JNI calling convention.
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "system" fn Java_com_petitpad_gamepad_NativeCore_nativeWatchdogEval(
    env: *mut JNIEnv,
    _class: JClass,
    active: JBoolean,
    hold_x: JFloat,
    hold_y: JFloat,
    misses: JInt,
    first_miss_at: JLong,
    unreadable_since: JLong,
    interval_ms: JLong,
    outcome_code: JInt,
    now_ms: JLong,
) -> JLongArray {
    catch_unwind(AssertUnwindSafe(|| {
        let mut wd = HoldWatchdog {
            active: active != 0,
            hold_x,
            hold_y,
            misses,
            first_miss_at,
            unreadable_since,
            interval_ms,
        };
        let outcome = match outcome_code {
            0 => CaptureOutcome::Present,
            1 => CaptureOutcome::Absent,
            2 => CaptureOutcome::Moved,
            4 => CaptureOutcome::RateLimited,
            _ => CaptureOutcome::Unreadable,
        };
        let d = wd.on_result(outcome, now_ms);
        let out: [JLong; 6] = [
            d.release as JLong,
            d.next_interval_ms,
            d.misses as JLong,
            if wd.active { 1 } else { 0 },
            wd.first_miss_at,
            wd.unreadable_since,
        ];
        // SAFETY: env is valid for this JNI call.
        unsafe { new_long_array(env, &out) }
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::mem::{offset_of, size_of};

    #[test]
    fn jni_vtable_slots_match_ndk_r27d() {
        let ptr = size_of::<*mut c_void>();
        assert_eq!(offset_of!(JNINativeInterface, new_string_utf) / ptr, 167);
        assert_eq!(offset_of!(JNINativeInterface, new_int_array) / ptr, 179);
        assert_eq!(offset_of!(JNINativeInterface, new_long_array) / ptr, 180);
        assert_eq!(offset_of!(JNINativeInterface, set_int_array_region) / ptr, 211);
        assert_eq!(offset_of!(JNINativeInterface, set_long_array_region) / ptr, 212);
        assert_eq!(offset_of!(JNINativeInterface, get_direct_buffer_address) / ptr, 230);
        assert_eq!(offset_of!(JNINativeInterface, get_direct_buffer_capacity) / ptr, 231);
    }

    #[test]
    fn watchdog_preserves_64bit_timestamps() {
        let large_ts: i64 = (i32::MAX as i64) + 123_456_789;
        let mut wd = HoldWatchdog {
            active: true,
            hold_x: 0.62,
            hold_y: 0.62,
            misses: 0,
            first_miss_at: 0,
            unreadable_since: 0,
            interval_ms: 500,
        };
        let d = wd.on_result(CaptureOutcome::Absent, large_ts);
        assert_eq!(d.misses, 1);
        assert_eq!(wd.first_miss_at, large_ts);
        assert!(wd.first_miss_at > i32::MAX as i64);
    }
}

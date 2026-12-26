//! Zero-allocation pixel view over RGBA_8888 byte slices (Android `Bitmap.copyPixelsToBuffer`)
//! or ARGB u32 slices (convenient for desktop unit tests).

#[derive(Clone, Copy)]
enum Backing<'a> {
    Rgba(&'a [u8]),
    Argb(&'a [u32]),
}

/// Read-only view of a screen frame. Never copies pixel data.
#[derive(Clone, Copy)]
pub struct Frame<'a> {
    backing: Backing<'a>,
    pub width: i32,
    pub height: i32,
}

impl<'a> Frame<'a> {
    pub fn from_rgba(bytes: &'a [u8], width: i32, height: i32) -> Option<Self> {
        if width <= 0 || height <= 0 {
            return None;
        }
        let needed = (width as usize).checked_mul(height as usize)?.checked_mul(4)?;
        if bytes.len() < needed {
            return None;
        }
        Some(Self {
            backing: Backing::Rgba(bytes),
            width,
            height,
        })
    }

    pub fn from_argb(pixels: &'a [u32], width: i32, height: i32) -> Option<Self> {
        if width <= 0 || height <= 0 {
            return None;
        }
        let needed = (width as usize).checked_mul(height as usize)?;
        if pixels.len() < needed {
            return None;
        }
        Some(Self {
            backing: Backing::Argb(pixels),
            width,
            height,
        })
    }

    /// Returns packed 0x00RRGGBB, returning 0 for out-of-bounds coordinates.
    #[inline]
    pub fn rgb_at(&self, x: i32, y: i32) -> u32 {
        if x < 0 || y < 0 || x >= self.width || y >= self.height {
            return 0;
        }
        let idx = (y as usize) * (self.width as usize) + (x as usize);
        match self.backing {
            Backing::Rgba(bytes) => {
                let off = idx * 4;
                if off + 2 < bytes.len() {
                    ((bytes[off] as u32) << 16)
                        | ((bytes[off + 1] as u32) << 8)
                        | (bytes[off + 2] as u32)
                } else {
                    0
                }
            }
            Backing::Argb(pixels) => pixels.get(idx).copied().unwrap_or(0) & 0x00FF_FFFF,
        }
    }
}

#[inline]
pub fn near_rgb(rgb: u32, color: u32, tolerance: i32) -> bool {
    let dr = ((rgb >> 16) & 255) as i32 - ((color >> 16) & 255) as i32;
    let dg = ((rgb >> 8) & 255) as i32 - ((color >> 8) & 255) as i32;
    let db = (rgb & 255) as i32 - (color & 255) as i32;
    dr.abs() <= tolerance && dg.abs() <= tolerance && db.abs() <= tolerance
}

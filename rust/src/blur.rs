//! Three-pass separable box blur, preserving Q8 channel precision until final output.

// Exact unsigned division using a precomputed reciprocal and one correction.
// ARMv7 devices without hardware division otherwise call a helper per channel.
#[inline(always)]
fn average(sum: u32, divisor: u32, reciprocal: u32) -> u32 {
    let quotient = ((sum as u64 * reciprocal as u64) >> 32) as u32;
    quotient + u32::from(sum - quotient * divisor >= divisor)
}

// For Q8 RGB sums and diameter <= 255, the upward-rounded reciprocal is
// exact: sum * (diameter - 1) < 2^32. No per-channel correction is needed.
#[inline(always)]
fn divide<const BOUNDED: bool>(sum: u32, divisor: u32, reciprocal: u32) -> u32 {
    if BOUNDED {
        ((sum as u64 * reciprocal as u64) >> 32) as u32
    } else {
        average(sum, divisor, reciprocal)
    }
}

pub fn apply(
    pixels: &mut [i32],
    scratch: &mut [[u16; 3]],
    width: usize,
    height: usize,
    radius: usize,
) {
    let total = width.saturating_mul(height);
    if width == 0 || height == 0 || pixels.len() < total || scratch.len() < total.saturating_mul(2)
    {
        return;
    }
    let Some(diameter) = radius.checked_mul(2).and_then(|v| v.checked_add(1)) else {
        return;
    };
    if diameter > 65535 {
        return;
    }
    if radius == 0 {
        for pixel in &mut pixels[..total] {
            *pixel = (*pixel as u32 | 0xff000000) as i32;
        }
        return;
    }
    if diameter <= 255 {
        apply_kernel::<true>(pixels, scratch, width, height, radius, diameter as u32);
    } else {
        apply_kernel::<false>(pixels, scratch, width, height, radius, diameter as u32);
    }
}

fn apply_kernel<const BOUNDED: bool>(
    pixels: &mut [i32],
    scratch: &mut [[u16; 3]],
    width: usize,
    height: usize,
    radius: usize,
    divisor: u32,
) {
    let total = width * height;
    let reciprocal = if BOUNDED {
        (((1u64 << 32) + divisor as u64 - 1) / divisor as u64) as u32
    } else {
        ((1u64 << 32) / divisor as u64) as u32
    };
    let (working, horizontal) = scratch[..total * 2].split_at_mut(total);
    // Each Q8 RGB triplet occupies six bytes. Keep all fractional light through
    // six passes, then quantize once; both reusable buffers cost 12 bytes/pixel.
    for (out, &pixel) in working.iter_mut().zip(&pixels[..total]) {
        let p = pixel as u32;
        *out = [
            ((p >> 8) & 0xff00) as u16,
            (p & 0xff00) as u16,
            ((p & 255) << 8) as u16,
        ];
    }
    let mut columns = vec![[0u32; 3]; width];
    for _ in 0..3 {
        for y in 0..height {
            let row = y * width;
            let mut sums = [0u32; 3];
            for i in -(radius as isize)..=radius as isize {
                let p = working[row + i.clamp(0, width as isize - 1) as usize];
                for c in 0..3 {
                    sums[c] += p[c] as u32;
                }
            }
            for x in 0..width {
                horizontal[row + x] =
                    sums.map(|v| divide::<BOUNDED>(v, divisor, reciprocal) as u16);
                let before = working[row + x.saturating_sub(radius)];
                let next = working[row + (x + radius + 1).min(width - 1)];
                for c in 0..3 {
                    sums[c] = sums[c] - before[c] as u32 + next[c] as u32;
                }
            }
        }
        columns.fill([0; 3]);
        for i in -(radius as isize)..=radius as isize {
            let row = i.clamp(0, height as isize - 1) as usize * width;
            for (sum, &p) in columns.iter_mut().zip(&horizontal[row..row + width]) {
                for c in 0..3 {
                    sum[c] += p[c] as u32;
                }
            }
        }
        for y in 0..height {
            let row = y * width;
            let before = y.saturating_sub(radius) * width;
            let next = (y + radius + 1).min(height - 1) * width;
            for x in 0..width {
                let sum = &mut columns[x];
                working[row + x] = (*sum).map(|v| divide::<BOUNDED>(v, divisor, reciprocal) as u16);
                let remove = horizontal[before + x];
                let add = horizontal[next + x];
                for c in 0..3 {
                    sum[c] = sum[c] - remove[c] as u32 + add[c] as u32;
                }
            }
        }
    }
    for (out, &p) in pixels[..total].iter_mut().zip(working.iter()) {
        let r = (p[0] as u32 + 128) >> 8;
        let g = (p[1] as u32 + 128) >> 8;
        let b = (p[2] as u32 + 128) >> 8;
        *out = (0xff00_0000 | (r << 16) | (g << 8) | b) as i32;
    }
}

/// Linearly interpolates between two opaque `ARGB_8888` pixel buffers (`low` and `high`)
/// using `alpha` in `0..=255` (`0` = `low`, `255` = `high`), writing opaque `ARGB_8888` pixels to `out`.
pub fn blend_opaque(low: &[i32], high: &[i32], out: &mut [i32], alpha: i32) {
    let n = low.len().min(high.len()).min(out.len());
    if n == 0 {
        return;
    }
    let a = alpha.clamp(0, 255) as u32;
    if a == 0 {
        out[..n].copy_from_slice(&low[..n]);
        return;
    }
    if a == 255 {
        out[..n].copy_from_slice(&high[..n]);
        return;
    }
    let inv = 255 - a;
    for i in 0..n {
        let l = low[i] as u32;
        let h = high[i] as u32;
        let r = (((l >> 16) & 255) * inv + ((h >> 16) & 255) * a + 127) / 255;
        let g = (((l >> 8) & 255) * inv + ((h >> 8) & 255) * a + 127) / 255;
        let b = ((l & 255) * inv + (h & 255) * a + 127) / 255;
        out[i] = (0xff00_0000u32 | (r << 16) | (g << 8) | b) as i32;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn reference(source: &[i32], w: usize, h: usize, r: usize) -> Vec<i32> {
        let mut a: Vec<[f64; 3]> = source
            .iter()
            .map(|&p| {
                let p = p as u32;
                [
                    ((p >> 16) & 255) as f64,
                    ((p >> 8) & 255) as f64,
                    (p & 255) as f64,
                ]
            })
            .collect();
        let mut b = vec![[0.; 3]; a.len()];
        let d = (2 * r + 1) as f64;
        for _ in 0..3 {
            for y in 0..h {
                for x in 0..w {
                    let mut sum = [0.; 3];
                    for i in -(r as isize)..=r as isize {
                        let p = a[y * w + (x as isize + i).clamp(0, w as isize - 1) as usize];
                        for c in 0..3 {
                            sum[c] += p[c];
                        }
                    }
                    b[y * w + x] = sum.map(|v| v / d);
                }
            }
            for y in 0..h {
                for x in 0..w {
                    let mut sum = [0.; 3];
                    for i in -(r as isize)..=r as isize {
                        let p = b[(y as isize + i).clamp(0, h as isize - 1) as usize * w + x];
                        for c in 0..3 {
                            sum[c] += p[c];
                        }
                    }
                    a[y * w + x] = sum.map(|v| v / d);
                }
            }
        }
        a.iter()
            .map(|p| {
                (0xff00_0000
                    | ((p[0].round() as u32) << 16)
                    | ((p[1].round() as u32) << 8)
                    | p[2].round() as u32) as i32
            })
            .collect()
    }

    #[test]
    fn bounded_division_matches_exact_quotients() {
        for divisor in [3, 7, 11, 13, 25] {
            let reciprocal = (((1u64 << 32) + divisor as u64 - 1) / divisor as u64) as u32;
            for sum in 0..=65280 * divisor {
                assert_eq!(divide::<true>(sum, divisor, reciprocal), sum / divisor);
            }
        }
        let mut state = 64u32;
        for divisor in 2..=255 {
            let reciprocal = (((1u64 << 32) + divisor as u64 - 1) / divisor as u64) as u32;
            let maximum = 65280 * divisor;
            for sum in [
                0,
                1,
                divisor - 1,
                divisor,
                divisor + 1,
                maximum - 1,
                maximum,
            ] {
                assert_eq!(divide::<true>(sum, divisor, reciprocal), sum / divisor);
            }
            for _ in 0..1000 {
                state = state.wrapping_mul(1664525).wrapping_add(1013904223);
                let sum = state % (maximum + 1);
                assert_eq!(divide::<true>(sum, divisor, reciprocal), sum / divisor);
            }
        }
    }

    #[test]
    fn optimized_kernel_is_pixel_identical() {
        let mut state = 64u32;
        for w in [1, 7, 32] {
            for h in [1, 3, 19] {
                for radius in [1, 3, 5, 6, 12, 31, 127, 128] {
                    let mut original = vec![0i32; w * h];
                    for pixel in &mut original {
                        state = state.wrapping_mul(1664525).wrapping_add(1013904223);
                        *pixel = state as i32;
                    }
                    let mut expected = original.clone();
                    apply_kernel::<false>(
                        &mut expected,
                        &mut vec![[0; 3]; w * h * 2],
                        w,
                        h,
                        radius,
                        (radius * 2 + 1) as u32,
                    );
                    apply(&mut original, &mut vec![[0; 3]; w * h * 2], w, h, radius);
                    assert_eq!(original, expected, "pixel drift at {w}x{h} radius {radius}");
                }
            }
        }
    }

    #[test]
    fn reciprocal_division_is_exact() {
        let mut state = 64u32;
        for divisor in [2, 3, 5, 7, 11, 13, 25, 255, 65535] {
            let reciprocal = ((1u64 << 32) / divisor as u64) as u32;
            for value in [
                0,
                1,
                divisor - 1,
                divisor,
                divisor + 1,
                u32::MAX - 1,
                u32::MAX,
            ] {
                assert_eq!(average(value, divisor, reciprocal), value / divisor);
            }
            for _ in 0..10000 {
                state = state.wrapping_mul(1664525).wrapping_add(1013904223);
                assert_eq!(average(state, divisor, reciprocal), state / divisor);
            }
        }
    }

    #[test]
    fn blur_matches_high_precision_reference() {
        let mut seed: u64 = 64;
        for w in [1, 2, 7, 32, 65] {
            for h in [1, 3, 19] {
                for r in [0, 1, 3, 6, 12] {
                    let mut pixels = vec![0i32; w * h];
                    for p in &mut pixels {
                        seed = seed.wrapping_mul(25214903917).wrapping_add(11) & ((1u64 << 48) - 1);
                        *p = (seed >> 16) as i32;
                    }
                    let expected = reference(&pixels, w, h, r);
                    apply(&mut pixels, &mut vec![[0; 3]; w * h * 2], w, h, r);
                    for (&a, &b) in pixels.iter().zip(&expected) {
                        assert_eq!((a as u32) >> 24, 255);
                        for shift in [0, 8, 16] {
                            let error = (((a as u32 >> shift) & 255) as i32
                                - ((b as u32 >> shift) & 255) as i32)
                                .abs();
                            assert!(error <= 1, "precision mismatch {w}x{h} r={r}: {error}");
                        }
                    }
                }
            }
        }
    }

    #[test]
    fn flat_colours_stay_exact() {
        for colour in [0xff000000u32, 0xff010203, 0xff7f8081, 0xffffffff] {
            let mut pixels = vec![colour as i32; 64 * 32];
            apply(&mut pixels, &mut vec![[0; 3]; 64 * 32 * 2], 64, 32, 6);
            assert!(pixels.iter().all(|&p| p == colour as i32));
        }
    }

    #[test]
    fn slow_ramp_does_not_accumulate_dark_bias() {
        let w = 512;
        let h = 16;
        let mut pixels: Vec<i32> = (0..w * h)
            .map(|i| {
                let c = 80 + (i % w) / 16;
                (0xff000000u32 | ((c as u32) << 16) | ((c as u32) << 8) | c as u32) as i32
            })
            .collect();
        let original = pixels.clone();
        apply(&mut pixels, &mut vec![[0; 3]; w * h * 2], w, h, 5);
        let mut bias = 0i64;
        let mut count = 0;
        for y in 0..h {
            for x in 64..448 {
                bias += ((pixels[y * w + x] as u32 & 255) as i64)
                    - ((original[y * w + x] as u32 & 255) as i64);
                count += 1;
            }
        }
        assert!((bias as f64 / count as f64).abs() < 0.05);
    }
}

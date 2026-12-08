use std::collections::HashSet;

use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use image::imageops::FilterType;
use image::{DynamicImage, GrayImage, Luma, RgbaImage};
use qrcode::render::svg;
use qrcode::QrCode;

pub fn render_qr_svg(content: &str) -> Result<String, String> {
    let code = QrCode::new(content.as_bytes()).map_err(|e| format!("QR encode error: {e}"))?;
    let svg_xml = code
        .render::<svg::Color>()
        .min_dimensions(220, 220)
        .dark_color(svg::Color("#13182B"))
        .light_color(svg::Color("#FFFFFF"))
        .build();
    Ok(svg_xml)
}

/// Composite RGBA onto a solid white background before converting to grayscale.
/// Prevents transparent-background QR PNGs from turning into solid black squares!
fn flatten_to_white_luma(img: &DynamicImage) -> GrayImage {
    let rgba: RgbaImage = img.to_rgba8();
    let (w, h) = rgba.dimensions();
    let mut out = GrayImage::new(w, h);
    for (x, y, px) in rgba.enumerate_pixels() {
        let a = f32::from(px[3]) / 255.0;
        let r = f32::from(px[0]) * a + 255.0 * (1.0 - a);
        let g = f32::from(px[1]) * a + 255.0 * (1.0 - a);
        let b = f32::from(px[2]) * a + 255.0 * (1.0 - a);
        let luma = (0.299 * r + 0.587 * g + 0.114 * b).round().clamp(0.0, 255.0) as u8;
        out.put_pixel(x, y, Luma([luma]));
    }
    out
}

/// Add a generous white quiet-zone border so tightly cropped screenshots still decode cleanly.
fn pad_white(img: &GrayImage, pad: u32) -> GrayImage {
    let (w, h) = img.dimensions();
    let mut out = GrayImage::from_pixel(w + pad * 2, h + pad * 2, Luma([255]));
    image::imageops::replace(&mut out, img, i64::from(pad), i64::from(pad));
    out
}

fn invert_luma(img: &GrayImage) -> GrayImage {
    let (w, h) = img.dimensions();
    let mut out = GrayImage::new(w, h);
    for (x, y, px) in img.enumerate_pixels() {
        out.put_pixel(x, y, Luma([255 - px[0]]));
    }
    out
}

/// Otsu threshold binarization to clean up colored/low-contrast/anti-aliased screenshots.
fn binarize_otsu(img: &GrayImage) -> GrayImage {
    let mut hist = [0u64; 256];
    for px in img.pixels() {
        hist[px[0] as usize] += 1;
    }
    let total = u64::from(img.width()) * u64::from(img.height());
    let mut sum_all = 0f64;
    for (i, &c) in hist.iter().enumerate() {
        sum_all += (i as f64) * (c as f64);
    }
    let mut sum_bg = 0f64;
    let mut w_bg = 0u64;
    let mut best_var = -1.0f64;
    let mut threshold = 128u8;
    for (t, &c) in hist.iter().enumerate() {
        w_bg += c;
        if w_bg == 0 {
            continue;
        }
        let w_fg = total - w_bg;
        if w_fg == 0 {
            break;
        }
        sum_bg += (t as f64) * (c as f64);
        let m_bg = sum_bg / (w_bg as f64);
        let m_fg = (sum_all - sum_bg) / (w_fg as f64);
        let diff = m_bg - m_fg;
        let between = (w_bg as f64) * (w_fg as f64) * diff * diff;
        if between > best_var {
            best_var = between;
            threshold = t as u8;
        }
    }
    let mut out = GrayImage::new(img.width(), img.height());
    for (x, y, px) in img.enumerate_pixels() {
        out.put_pixel(x, y, Luma([if px[0] > threshold { 255 } else { 0 }]));
    }
    out
}

fn try_rqrr(img: &GrayImage) -> Vec<String> {
    let mut prepared = rqrr::PreparedImage::prepare(img.clone());
    let grids = prepared.detect_grids();
    let mut out = Vec::new();
    for grid in grids {
        if let Ok((_, text)) = grid.decode() {
            if !text.trim().is_empty() {
                out.push(text);
            }
        }
    }
    out
}

fn try_rxing(img: &GrayImage) -> Vec<String> {
    let mut hints = rxing::DecodeHints::default();
    hints.TryHarder = Some(true);
    hints.AlsoInverted = Some(true);
    let mut formats = HashSet::new();
    formats.insert(rxing::BarcodeFormat::QR_CODE);
    hints.PossibleFormats = Some(formats);

    let w = img.width();
    let h = img.height();
    let raw = img.as_raw().clone();

    if let Ok(multi) = rxing::helpers::detect_multiple_in_luma_with_hints(raw.clone(), w, h, &mut hints) {
        let vals: Vec<String> = multi
            .into_iter()
            .map(|r| r.getText().to_string())
            .filter(|s| !s.trim().is_empty())
            .collect();
        if !vals.is_empty() {
            return vals;
        }
    }
    if let Ok(res) = rxing::helpers::detect_in_luma_with_hints(raw, w, h, Some(rxing::BarcodeFormat::QR_CODE), &mut hints) {
        let txt = res.getText().to_string();
        if !txt.trim().is_empty() {
            return vec![txt];
        }
    }
    Vec::new()
}

fn decode_luma_pipeline(base: GrayImage) -> Vec<String> {
    let (w, h) = base.dimensions();
    let pad = (w.min(h) / 10).clamp(24, 48);
    let padded = pad_white(&base, pad);

    // Build candidate variants from fastest/most common to hardest
    let mut candidates: Vec<GrayImage> = vec![padded.clone()];

    // Upscale tiny screenshots (e.g. small cropped QR codes)
    if w.max(h) < 420 {
        let up = image::imageops::resize(&base, w * 2, h * 2, FilterType::Nearest);
        candidates.push(pad_white(&up, pad));
    }

    // Downscale huge high-DPI / full-screen captures
    if w.max(h) > 1200 {
        let scale = 960.0 / f64::from(w.max(h));
        let nw = (f64::from(w) * scale).round().max(64.0) as u32;
        let nh = (f64::from(h) * scale).round().max(64.0) as u32;
        let down = image::imageops::resize(&base, nw, nh, FilterType::Triangle);
        candidates.push(pad_white(&down, 28));
    }

    // High-contrast Otsu binarized & dark-mode inverted variants
    candidates.push(pad_white(&binarize_otsu(&base), pad));
    candidates.push(pad_white(&invert_luma(&base), pad));

    // Pass 1: Fast rqrr pass across candidates
    for cand in &candidates {
        let found = try_rqrr(cand);
        if !found.is_empty() {
            return found;
        }
    }

    // Pass 2: ZXing (rxing) fallback with TryHarder + AlsoInverted (handles center logos, tilt, blur)
    for cand in &candidates {
        let found = try_rxing(cand);
        if !found.is_empty() {
            return found;
        }
    }

    Vec::new()
}

pub fn decode_qr_from_image_b64(data_b64: &str) -> Result<Vec<String>, String> {
    let raw_b64 = data_b64
        .split_once(',')
        .map(|(_, rhs)| rhs)
        .unwrap_or(data_b64);
    let bytes = STANDARD
        .decode(raw_b64.trim())
        .map_err(|e| format!("Invalid image base64: {e}"))?;
    let dyn_img = image::load_from_memory(&bytes)
        .map_err(|e| format!("Unsupported or corrupted image: {e}"))?;
    let (w, h) = (dyn_img.width(), dyn_img.height());
    let base = flatten_to_white_luma(&dyn_img);

    let results = decode_luma_pipeline(base);
    if results.is_empty() {
        return Err(format!(
            "未能从图片（{w}×{h}）中识别到有效二维码，请确认图片包含完整二维码"
        ));
    }
    Ok(results)
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::{ImageFormat, Rgba};
    use std::io::Cursor;

    fn make_qr_rgba(content: &str, module_px: u32, quiet: u32, fg: Rgba<u8>, bg: Rgba<u8>) -> RgbaImage {
        let qr = QrCode::with_error_correction_level(content.as_bytes(), qrcode::EcLevel::H).unwrap();
        let side = qr.width() as u32;
        let total = (side + quiet * 2) * module_px;
        let mut img = RgbaImage::from_pixel(total, total, bg);
        for y in 0..side {
            for x in 0..side {
                if qr[(x as usize, y as usize)] == qrcode::Color::Dark {
                    for dy in 0..module_px {
                        for dx in 0..module_px {
                            img.put_pixel((x + quiet) * module_px + dx, (y + quiet) * module_px + dy, fg);
                        }
                    }
                }
            }
        }
        img
    }

    fn encode_png_b64(img: &RgbaImage) -> String {
        let mut buf = Vec::new();
        DynamicImage::ImageRgba8(img.clone())
            .write_to(&mut Cursor::new(&mut buf), ImageFormat::Png)
            .unwrap();
        format!("data:image/png;base64,{}", STANDARD.encode(buf))
    }

    #[test]
    fn test_decode_transparent_zero_margin_inverted_and_logo_qrs() {
        let uri = "otpauth://totp/GitHub:toki@example.com?secret=JBSWY3DPEHPK3PXP&issuer=GitHub";

        // 1. Transparent PNG background + zero margin (super common website QR copy!)
        let transparent_qr = make_qr_rgba(uri, 5, 0, Rgba([0, 0, 0, 255]), Rgba([0, 0, 0, 0]));
        assert_eq!(decode_qr_from_image_b64(&encode_png_b64(&transparent_qr)).unwrap()[0], uri);

        // 2. Inverted dark-mode QR (white modules on charcoal background, 0 margin)
        let dark_qr = make_qr_rgba(uri, 5, 0, Rgba([245, 247, 255, 255]), Rgba([24, 26, 32, 255]));
        assert_eq!(decode_qr_from_image_b64(&encode_png_b64(&dark_qr)).unwrap()[0], uri);

        // 3. Center-logo occluded QR (simulating Discord / GitHub / Microsoft center logo)
        let mut logo_qr = make_qr_rgba(uri, 6, 1, Rgba([15, 20, 35, 255]), Rgba([255, 255, 255, 255]));
        let (w, h) = logo_qr.dimensions();
        for y in (h * 42 / 100)..(h * 58 / 100) {
            for x in (w * 42 / 100)..(w * 58 / 100) {
                logo_qr.put_pixel(x, y, Rgba([74, 158, 255, 255]));
            }
        }
        assert_eq!(decode_qr_from_image_b64(&encode_png_b64(&logo_qr)).unwrap()[0], uri);

        // 4. Small QR embedded inside a large 1600x900 desktop screenshot
        let small = make_qr_rgba(uri, 4, 2, Rgba([0, 0, 0, 255]), Rgba([255, 255, 255, 255]));
        let mut screen = RgbaImage::from_pixel(1600, 900, Rgba([28, 30, 38, 255]));
        image::imageops::replace(&mut screen, &small, 680, 320);
        assert_eq!(decode_qr_from_image_b64(&encode_png_b64(&screen)).unwrap()[0], uri);
    }
}

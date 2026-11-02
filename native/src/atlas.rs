//! Block texture atlas, built on the Rust side from the asset roots.
//!
//! Every `assets/<ns>/textures/blocks/**.png` is decoded (first frame of animated strips),
//! shelf-packed into one square RGBA8 image, and addressed by its texture name
//! (`ns:blocks/stone`, as models refer to it). Two built-in tiles come first: a checker for
//! missing textures and a white tile for flat-colour fallbacks.

use std::collections::HashMap;
use std::io::Cursor;

use crate::assets::Assets;

const MAX_SIZE: u32 = 8192;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Rect {
    pub u0: f32,
    pub v0: f32,
    pub u1: f32,
    pub v1: f32,
}

impl Rect {
    /// Maps a position inside the tile (`0..1` on both axes) to atlas coordinates.
    pub fn at(&self, u: f32, v: f32) -> [f32; 2] {
        [self.u0 + (self.u1 - self.u0) * u, self.v0 + (self.v1 - self.v0) * v]
    }
}

struct Image {
    width: u32,
    height: u32,
    rgba: Vec<u8>,
}

pub struct Atlas {
    pub size: u32,
    pub rgba: Vec<u8>,
    rects: Vec<Rect>,
    by_name: HashMap<String, usize>,
}

impl Atlas {
    pub const MISSING: usize = 0;
    pub const WHITE: usize = 1;

    /// Only the built-in tiles; used until the asset roots arrive.
    pub fn empty() -> Self {
        Self::pack(vec![String::new(), String::new()], &[missing_image(), solid_image(4, [255, 255, 255, 255])])
    }

    /// Loads every block texture from `assets` and packs them.
    pub fn build(assets: &mut Assets) -> Self {
        let mut names = vec![String::new(), String::new()];
        let mut images = vec![missing_image(), solid_image(4, [255, 255, 255, 255])];
        let mut failed = 0;
        for path in assets.list("assets/", ".png") {
            let Some(name) = texture_name(&path) else {
                continue;
            };
            match assets.read(&path).ok_or_else(|| "unreadable".to_string()).and_then(|b| decode_png(&b)) {
                Ok(image) => {
                    names.push(name);
                    images.push(first_frame(image));
                }
                Err(err) => {
                    failed += 1;
                    log::debug!(target: "rustvulkan", "texture {path}: {err}");
                }
            }
        }
        let atlas = Self::pack(names, &images);
        log::info!(
            target: "rustvulkan",
            "atlas: {} textures in {}x{} ({failed} unreadable)",
            atlas.by_name.len(),
            atlas.size,
            atlas.size
        );
        atlas
    }

    fn pack(names: Vec<String>, images: &[Image]) -> Self {
        let mut order: Vec<usize> = (0..images.len()).collect();
        order.sort_by_key(|&i| (std::cmp::Reverse(images[i].height), std::cmp::Reverse(images[i].width)));
        let mut size = 256;
        let positions = loop {
            if let Some(p) = shelf_pack(images, &order, size) {
                break p;
            }
            if size >= MAX_SIZE {
                log::warn!(target: "rustvulkan", "block textures don't fit in {MAX_SIZE}x{MAX_SIZE}; dropping the largest");
                break shelf_pack_partial(images, &order, size);
            }
            size *= 2;
        };
        let mut rgba = vec![0u8; (size * size * 4) as usize];
        let mut rects = vec![Rect { u0: 0.0, v0: 0.0, u1: 0.0, v1: 0.0 }; images.len()];
        let mut by_name = HashMap::new();
        let s = size as f32;
        for (i, (image, pos)) in images.iter().zip(&positions).enumerate() {
            let Some((x, y)) = *pos else {
                rects[i] = rects[Self::MISSING];
                continue;
            };
            for row in 0..image.height {
                let src = (row * image.width * 4) as usize;
                let dst = (((y + row) * size + x) * 4) as usize;
                let len = (image.width * 4) as usize;
                rgba[dst..dst + len].copy_from_slice(&image.rgba[src..src + len]);
            }
            rects[i] = Rect {
                u0: x as f32 / s,
                v0: y as f32 / s,
                u1: (x + image.width) as f32 / s,
                v1: (y + image.height) as f32 / s,
            };
            if !names[i].is_empty() {
                by_name.insert(names[i].clone(), i);
            }
        }
        Self { size, rgba, rects, by_name }
    }

    /// Tile index for a texture name (`ns:path`, namespace defaulting to `minecraft`).
    pub fn tile(&self, name: &str) -> Option<usize> {
        let key = if name.contains(':') { name.to_string() } else { format!("minecraft:{name}") };
        self.by_name.get(&key).copied()
    }

    pub fn rect(&self, tile: usize) -> Rect {
        self.rects[tile]
    }
}

/// `assets/<ns>/textures/<path>.png` → `<ns>:<path>`, block textures only.
fn texture_name(path: &str) -> Option<String> {
    let rest = path.strip_prefix("assets/")?;
    let (ns, rest) = rest.split_once('/')?;
    let tex = rest.strip_prefix("textures/")?.strip_suffix(".png")?;
    tex.starts_with("blocks/").then(|| format!("{ns}:{tex}"))
}

fn decode_png(bytes: &[u8]) -> Result<Image, String> {
    let mut decoder = png::Decoder::new(Cursor::new(bytes));
    decoder.set_transformations(png::Transformations::normalize_to_color8());
    let mut reader = decoder.read_info().map_err(|e| e.to_string())?;
    let mut buf = vec![0; reader.output_buffer_size().ok_or("image too large")?];
    let info = reader.next_frame(&mut buf).map_err(|e| e.to_string())?;
    let (w, h) = (info.width, info.height);
    if w == 0 || h == 0 || w > MAX_SIZE || h > MAX_SIZE * 64 {
        return Err(format!("unsupported size {w}x{h}"));
    }
    let px = (w * h) as usize;
    let data = &buf[..info.buffer_size()];
    let rgba = match info.color_type {
        png::ColorType::Rgba => data.to_vec(),
        png::ColorType::Rgb => data.as_chunks::<3>().0.iter().take(px).flat_map(|&[r, g, b]| [r, g, b, 255]).collect(),
        png::ColorType::GrayscaleAlpha => {
            data.as_chunks::<2>().0.iter().take(px).flat_map(|&[g, a]| [g, g, g, a]).collect()
        }
        png::ColorType::Grayscale => data.iter().take(px).flat_map(|&g| [g, g, g, 255]).collect(),
        other => return Err(format!("unexpected colour type {other:?}")),
    };
    if rgba.len() != px * 4 {
        return Err("short image data".into());
    }
    Ok(Image { width: w, height: h, rgba })
}

/// Animated textures are vertical strips of square frames; keep the first frame.
fn first_frame(image: Image) -> Image {
    if image.height > image.width && image.height.is_multiple_of(image.width) {
        let mut rgba = image.rgba;
        rgba.truncate((image.width * image.width * 4) as usize);
        Image { width: image.width, height: image.width, rgba }
    } else {
        image
    }
}

fn missing_image() -> Image {
    let rgba = (0..16 * 16)
        .flat_map(|i| if (i % 16 < 8) ^ (i / 16 < 8) { [248, 0, 248, 255] } else { [0, 0, 0, 255] })
        .collect();
    Image { width: 16, height: 16, rgba }
}

fn solid_image(size: u32, rgba: [u8; 4]) -> Image {
    Image { width: size, height: size, rgba: rgba.repeat((size * size) as usize) }
}

fn shelf_pack(images: &[Image], order: &[usize], size: u32) -> Option<Vec<Option<(u32, u32)>>> {
    let packed = shelf_pack_partial(images, order, size);
    packed.iter().all(Option::is_some).then_some(packed)
}

/// Rows of tiles, tallest first; tiles that don't fit get `None`.
fn shelf_pack_partial(images: &[Image], order: &[usize], size: u32) -> Vec<Option<(u32, u32)>> {
    let mut out = vec![None; images.len()];
    let (mut x, mut y, mut row) = (0u32, 0u32, 0u32);
    for &i in order {
        let (w, h) = (images[i].width, images[i].height);
        if w > size {
            continue;
        }
        if x + w > size {
            (x, y, row) = (0, y + row, 0);
        }
        if y + h > size {
            continue;
        }
        out[i] = Some((x, y));
        x += w;
        row = row.max(h);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn encode_png(w: u32, h: u32, color: png::ColorType, data: &[u8]) -> Vec<u8> {
        let mut out = Vec::new();
        let mut enc = png::Encoder::new(&mut out, w, h);
        enc.set_color(color);
        enc.set_depth(png::BitDepth::Eight);
        enc.write_header().unwrap().write_image_data(data).unwrap();
        out
    }

    #[test]
    fn decodes_rgb_gray_and_keeps_the_first_animation_frame() {
        let rgb = decode_png(&encode_png(2, 1, png::ColorType::Rgb, &[1, 2, 3, 4, 5, 6])).unwrap();
        assert_eq!(rgb.rgba, [1, 2, 3, 255, 4, 5, 6, 255]);
        let gray = decode_png(&encode_png(1, 1, png::ColorType::GrayscaleAlpha, &[9, 7])).unwrap();
        assert_eq!(gray.rgba, [9, 9, 9, 7]);
        let strip: Vec<u8> = (0..2 * 6).flat_map(|i| [i as u8, 0, 0, 255]).collect();
        let frame = first_frame(decode_png(&encode_png(2, 6, png::ColorType::Rgba, &strip)).unwrap());
        assert_eq!((frame.width, frame.height, frame.rgba.len()), (2, 2, 16));
    }

    #[test]
    fn only_block_textures_are_named() {
        assert_eq!(texture_name("assets/minecraft/textures/blocks/stone.png").as_deref(), Some("minecraft:blocks/stone"));
        assert_eq!(texture_name("assets/mymod/textures/blocks/ore/x.png").as_deref(), Some("mymod:blocks/ore/x"));
        assert_eq!(texture_name("assets/minecraft/textures/items/apple.png"), None);
    }

    #[test]
    fn packing_places_every_tile_without_overlap() {
        let mut names = vec![String::new(), String::new()];
        let mut images = vec![missing_image(), solid_image(4, [255; 4])];
        for i in 0..300 {
            names.push(format!("minecraft:blocks/t{i}"));
            images.push(solid_image(if i % 10 == 0 { 32 } else { 16 }, [i as u8, 0, 0, 255]));
        }
        let atlas = Atlas::pack(names, &images);
        let rects: Vec<Rect> = (0..images.len()).map(|i| atlas.rect(i)).collect();
        for (i, a) in rects.iter().enumerate() {
            assert!(a.u1 > a.u0 && a.v1 > a.v0 && a.u1 <= 1.0 && a.v1 <= 1.0);
            for b in &rects[i + 1..] {
                let overlap = a.u0 < b.u1 && b.u0 < a.u1 && a.v0 < b.v1 && b.v0 < a.v1;
                assert!(!overlap, "{a:?} overlaps {b:?}");
            }
        }
        assert_eq!(atlas.tile("blocks/t5"), Some(7));
        assert_eq!(atlas.tile("minecraft:blocks/nope"), None);
        // The pixel at tile 7's top-left corner carries its colour.
        let r = atlas.rect(7);
        let (x, y) = ((r.u0 * atlas.size as f32) as u32, (r.v0 * atlas.size as f32) as u32);
        assert_eq!(atlas.rgba[((y * atlas.size + x) * 4) as usize], 5);
    }
}

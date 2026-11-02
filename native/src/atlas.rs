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
/// Vanilla's default `mipmapLevels` (options.txt). Tile slots are aligned to `1 << MIP_LEVELS`
/// so every tile's mip chain lands on whole texels, like the vanilla stitcher.
pub const MIP_LEVELS: u32 = 4;
const ALIGN: u32 = 1 << MIP_LEVELS;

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

pub struct Image {
    pub width: u32,
    pub height: u32,
    pub rgba: Vec<u8>,
}

pub struct Atlas {
    pub size: u32,
    /// Level 0, then `MIP_LEVELS` smaller levels (`size >> level` squared each).
    pub levels: Vec<Vec<u8>>,
    rects: Vec<Rect>,
    by_name: HashMap<String, usize>,
    /// Top-left texel of each tile in level 0 (`None` when it didn't fit).
    pos: Vec<Option<(u32, u32)>>,
    pub animations: Vec<Animation>,
}

/// An animated tile (`.mcmeta` `animation`): every frame's mip chain and the frame order.
pub struct Animation {
    /// Level-0 texel position of the tile.
    pub x: u32,
    pub y: u32,
    /// Mip chain per frame (frame index as in the strip).
    pub frames: Vec<Vec<Image>>,
    /// (frame index, duration in ticks), in play order.
    pub order: Vec<(usize, u32)>,
    pub interpolate: bool,
}

impl Animation {
    /// `TextureAtlasSprite.updateAnimation` at a tick: the frame shown, the next frame and the
    /// position within the current frame (for `interpolate`).
    pub fn at(&self, tick: u64) -> (usize, usize, u32, u32) {
        let total: u64 = self.order.iter().map(|&(_, t)| u64::from(t)).sum::<u64>().max(1);
        let mut t = tick % total;
        for (i, &(frame, time)) in self.order.iter().enumerate() {
            if t < u64::from(time) {
                let next = self.order[(i + 1) % self.order.len()].0;
                return (frame, next, t as u32, time);
            }
            t -= u64::from(time);
        }
        (self.order[0].0, self.order[0].0, 0, 1)
    }
}

impl Atlas {
    pub const MISSING: usize = 0;
    pub const WHITE: usize = 1;

    /// Only the built-in tiles; used until the asset roots arrive.
    pub fn empty() -> Self {
        Self::pack(vec![String::new(), String::new()], &[missing_image(), solid_image(16, [255, 255, 255, 255])])
    }

    /// Loads every block texture from `assets` and packs them.
    pub fn build(assets: &mut Assets) -> Self {
        let mut names = vec![String::new(), String::new()];
        let mut images = vec![missing_image(), solid_image(16, [255, 255, 255, 255])];
        let mut failed = 0;
        let mut pending: Vec<(usize, AnimationParts)> = Vec::new();
        for path in assets.list("assets/", ".png") {
            let Some(name) = texture_name(&path) else {
                continue;
            };
            match assets.read(&path).ok_or_else(|| "unreadable".to_string()).and_then(|b| decode_png(&b)) {
                Ok(image) => {
                    let meta = assets.read(&format!("{path}.mcmeta")).and_then(|b| serde_json::from_slice::<serde_json::Value>(&b).ok());
                    if let Some(anim) = animation_frames(&image, meta.as_ref()) {
                        pending.push((images.len(), anim));
                    }
                    names.push(name);
                    images.push(first_frame(image));
                }
                Err(err) => {
                    failed += 1;
                    log::debug!(target: "rustvulkan", "texture {path}: {err}");
                }
            }
        }
        let mut atlas = Self::pack(names, &images);
        atlas.animations = pending
            .into_iter()
            .filter_map(|(tile, (frames, order, interpolate))| {
                let (x, y) = atlas.pos[tile]?;
                Some(Animation { x, y, frames: frames.iter().map(mip_chain).collect(), order, interpolate })
            })
            .collect();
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
        let slots: Vec<(u32, u32)> = images.iter().map(|i| (i.width.next_multiple_of(ALIGN), i.height.next_multiple_of(ALIGN))).collect();
        let mut order: Vec<usize> = (0..images.len()).collect();
        order.sort_by_key(|&i| (std::cmp::Reverse(slots[i].1), std::cmp::Reverse(slots[i].0)));
        let mut size = 256;
        let positions = loop {
            if let Some(p) = shelf_pack(&slots, &order, size) {
                break p;
            }
            if size >= MAX_SIZE {
                log::warn!(target: "rustvulkan", "block textures don't fit in {MAX_SIZE}x{MAX_SIZE}; dropping the largest");
                break shelf_pack_partial(&slots, &order, size);
            }
            size *= 2;
        };
        let mut levels: Vec<Vec<u8>> = (0..=MIP_LEVELS).map(|l| vec![0u8; ((size >> l) * (size >> l) * 4) as usize]).collect();
        let mut rects = vec![Rect { u0: 0.0, v0: 0.0, u1: 0.0, v1: 0.0 }; images.len()];
        let mut by_name = HashMap::new();
        let s = size as f32;
        for (i, (image, pos)) in images.iter().zip(&positions).enumerate() {
            let Some((x, y)) = *pos else {
                rects[i] = rects[Self::MISSING];
                continue;
            };
            for (level, mip) in mip_chain(image).iter().enumerate() {
                let (lx, ly, ls) = (x >> level, y >> level, size >> level);
                for row in 0..mip.height {
                    let src = (row * mip.width * 4) as usize;
                    let dst = (((ly + row) * ls + lx) * 4) as usize;
                    let len = (mip.width * 4) as usize;
                    levels[level][dst..dst + len].copy_from_slice(&mip.rgba[src..src + len]);
                }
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
        Self { size, levels, rects, by_name, pos: positions, animations: Vec::new() }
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

pub fn decode_png(bytes: &[u8]) -> Result<Image, String> {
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

/// Frames, play order (frame, ticks) and the interpolate flag of an animated texture.
type AnimationParts = (Vec<Image>, Vec<(usize, u32)>, bool);

/// Splits an animation strip into frames and reads its `.mcmeta` (`AnimationMetadataSection`):
/// `frametime` (default 1), `frames` (indices or `{index, time}`, default all in order) and
/// `interpolate`. `None` for still textures.
fn animation_frames(image: &Image, meta: Option<&serde_json::Value>) -> Option<AnimationParts> {
    let anim = meta?.get("animation")?;
    let w = image.width;
    if w == 0 || image.height <= w || !image.height.is_multiple_of(w) {
        return None;
    }
    let count = (image.height / w) as usize;
    let frame_bytes = (w * w * 4) as usize;
    let frames: Vec<Image> = (0..count)
        .map(|i| Image { width: w, height: w, rgba: image.rgba[i * frame_bytes..(i + 1) * frame_bytes].to_vec() })
        .collect();
    let frametime = anim.get("frametime").and_then(serde_json::Value::as_u64).unwrap_or(1).max(1) as u32;
    let order: Vec<(usize, u32)> = match anim.get("frames").and_then(serde_json::Value::as_array) {
        Some(list) => list
            .iter()
            .filter_map(|f| match f {
                serde_json::Value::Number(n) => Some((n.as_u64()? as usize, frametime)),
                obj => Some((obj.get("index")?.as_u64()? as usize, obj.get("time").and_then(serde_json::Value::as_u64).map_or(frametime, |t| t.max(1) as u32))),
            })
            .filter(|&(i, _)| i < count)
            .collect(),
        None => (0..count).map(|i| (i, frametime)).collect(),
    };
    let interpolate = anim.get("interpolate").and_then(serde_json::Value::as_bool).unwrap_or(false);
    (!order.is_empty()).then_some((frames, order, interpolate))
}

/// `updateAnimationInterpolated`: rgb blended `f * current + (1 - f) * next`, alpha from current.
pub fn interpolate(current: &Image, next: &Image, f: f64) -> Image {
    let rgba = current
        .rgba
        .as_chunks::<4>()
        .0
        .iter()
        .zip(next.rgba.as_chunks::<4>().0)
        .flat_map(|(a, b)| {
            let mix = |c: usize| (f * f64::from(a[c]) + (1.0 - f) * f64::from(b[c])) as u8;
            [mix(0), mix(1), mix(2), a[3]]
        })
        .collect();
    Image { width: current.width, height: current.height, rgba }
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

/// `pow(i / 255, 2.2)` for every byte, like `TextureUtil.MIPMAP_BUFFER`'s gamma table.
fn gamma_table() -> &'static [f32; 256] {
    static TABLE: std::sync::LazyLock<[f32; 256]> =
        std::sync::LazyLock::new(|| std::array::from_fn(|i| ((i as f32 / 255.0) as f64).powf(2.2) as f32));
    &TABLE
}

/// `TextureUtil.generateMipmapData` for one tile: level 0 plus up to `MIP_LEVELS` halvings.
fn mip_chain(base: &Image) -> Vec<Image> {
    let g = gamma_table();
    // Any fully transparent pixel switches the whole sprite to the alpha-aware blend.
    let alpha = base.rgba.as_chunks::<4>().0.iter().any(|p| p[3] == 0);
    let mut chain = vec![Image { width: base.width, height: base.height, rgba: base.rgba.clone() }];
    for _ in 0..MIP_LEVELS {
        let prev = chain.last().unwrap();
        let (w, h) = (prev.width / 2, prev.height / 2);
        if w == 0 || h == 0 {
            break;
        }
        let px = |x: u32, y: u32| {
            let i = ((y * prev.width + x) * 4) as usize;
            [prev.rgba[i], prev.rgba[i + 1], prev.rgba[i + 2], prev.rgba[i + 3]]
        };
        let encode = |f: f32| ((f as f64).powf(0.45454545454545453) * 255.0) as i32;
        let mut rgba = Vec::with_capacity((w * h * 4) as usize);
        for y in 0..h {
            for x in 0..w {
                let quad = [px(2 * x, 2 * y), px(2 * x + 1, 2 * y), px(2 * x, 2 * y + 1), px(2 * x + 1, 2 * y + 1)];
                let out = if alpha {
                    // blendColors(.., true): only non-transparent texels add, but always / 4.
                    let mut sum = [0.0f32; 4];
                    for p in quad.iter().filter(|p| p[3] != 0) {
                        for c in 0..4 {
                            sum[c] += g[p[c] as usize];
                        }
                    }
                    let mut v = sum.map(|s| encode(s / 4.0));
                    if v[3] < 96 {
                        v[3] = 0;
                    }
                    v
                } else {
                    // blendColorComponent per channel.
                    std::array::from_fn(|c| {
                        let s = quad.iter().map(|p| g[p[c] as usize]).sum::<f32>();
                        let f = ((s as f64 * 0.25).powf(0.45454545454545453)) as f32;
                        (f as f64 * 255.0) as i32
                    })
                };
                rgba.extend(out.map(|v| v.clamp(0, 255) as u8));
            }
        }
        chain.push(Image { width: w, height: h, rgba });
    }
    chain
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

fn shelf_pack(slots: &[(u32, u32)], order: &[usize], size: u32) -> Option<Vec<Option<(u32, u32)>>> {
    let packed = shelf_pack_partial(slots, order, size);
    packed.iter().all(Option::is_some).then_some(packed)
}

/// Rows of tiles, tallest first; tiles that don't fit get `None`.
fn shelf_pack_partial(slots: &[(u32, u32)], order: &[usize], size: u32) -> Vec<Option<(u32, u32)>> {
    let mut out = vec![None; slots.len()];
    let (mut x, mut y, mut row) = (0u32, 0u32, 0u32);
    for &i in order {
        let (w, h) = slots[i];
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
    fn mipmaps_blend_in_gamma_space_like_vanilla() {
        // Black and white texels average to pow(0.5, 1 / 2.2) * 255 = 186, not 127.
        let checker: Vec<u8> = (0..16 * 16).flat_map(|i| if (i % 16 + i / 16) % 2 == 0 { [0, 0, 0, 255] } else { [255; 4] }).collect();
        let chain = mip_chain(&Image { width: 16, height: 16, rgba: checker });
        assert_eq!(chain.len(), 1 + MIP_LEVELS as usize);
        assert_eq!((chain[1].width, chain[4].width), (8, 1));
        assert_eq!(&chain[1].rgba[..4], &[186, 186, 186, 255]);
        // A sprite with transparent texels: they don't add, but the sum is still / 4,
        // and alpha below 96 becomes 0.
        let one_of_four = |a: u8| {
            let mut holes = vec![a; 2 * 2 * 4];
            holes[3] = 0;
            holes[7] = 0;
            holes[11] = 0;
            mip_chain(&Image { width: 2, height: 2, rgba: holes })[1].rgba[3]
        };
        // (gamma(200) / 4)^(1/2.2) * 255 = 106 stays; (gamma(100) / 4)^(1/2.2) * 255 = 53 < 96 drops.
        assert_eq!((one_of_four(200), one_of_four(100)), (106, 0));
    }

    #[test]
    fn animations_follow_mcmeta_timing() {
        let strip = Image { width: 2, height: 6, rgba: (0..2 * 6).flat_map(|i| [i as u8 / 4, 0, 0, 255]).collect() };
        // Water-style: frametime 2, all frames in order.
        let meta: serde_json::Value = serde_json::from_str(r#"{ "animation": { "frametime": 2 } }"#).unwrap();
        let (frames, order, interpolate) = animation_frames(&strip, Some(&meta)).unwrap();
        assert_eq!((frames.len(), order.clone(), interpolate), (3, vec![(0, 2), (1, 2), (2, 2)], false));
        let anim = Animation { x: 0, y: 0, frames: frames.iter().map(mip_chain).collect(), order, interpolate };
        assert_eq!(anim.at(0).0, 0);
        assert_eq!(anim.at(3).0, 1);
        assert_eq!(anim.at(5).0, 2);
        assert_eq!(anim.at(6).0, 0, "loops");
        // Explicit frame list with per-frame times.
        let meta: serde_json::Value = serde_json::from_str(r#"{ "animation": { "frames": [2, { "index": 0, "time": 5 }] } }"#).unwrap();
        let (_, order, _) = animation_frames(&strip, Some(&meta)).unwrap();
        assert_eq!(order, vec![(2, 1), (0, 5)]);
        assert!(animation_frames(&strip, None).is_none(), "no mcmeta: not animated");
    }

    #[test]
    #[ignore = "needs the local Minecraft jar"]
    fn water_texture_keeps_its_alpha() {
        let jar = std::fs::File::open(r"C:\Users\Matthew\.cleanroom\relauncher\libraries\com\mojang\minecraft\1.12.2\minecraft-1.12.2.jar").unwrap();
        let mut zip = zip::ZipArchive::new(jar).unwrap();
        let mut bytes = Vec::new();
        std::io::Read::read_to_end(&mut zip.by_name("assets/minecraft/textures/blocks/water_still.png").unwrap(), &mut bytes).unwrap();
        let img = decode_png(&bytes).unwrap();
        let avg_a = img.rgba.as_chunks::<4>().0.iter().take(256).map(|p| u32::from(p[3])).sum::<u32>() / 256;
        eprintln!("DBG water {}x{} first-frame mean alpha {avg_a}", img.width, img.height);
        assert!((170..=190).contains(&avg_a), "alpha {avg_a}");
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
        assert_eq!(atlas.levels[0][((y * atlas.size + x) * 4) as usize], 5);
    }
}

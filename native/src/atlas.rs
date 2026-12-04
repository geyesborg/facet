//! Texture images and the composed blocks atlas.
//!
//! Terrain UVs are vanilla's: Java ships the stitcher's sprite layout
//! (`TAG_ATLAS_LAYOUT`) and Rust pastes the same PNGs into the same slots —
//! pixel-identical to what vanilla's `TextureMap` uploads. Terrain, entity and
//! TESR draws all sample this texture; nothing packs a second atlas.

use std::io::Cursor;

const MAX_SIZE: u32 = 8192;
/// Vanilla's default `mipmapLevels` (options.txt). Tile slots are aligned to `1 << MIP_LEVELS`
/// so every tile's mip chain lands on whole texels, like the vanilla stitcher.
pub const MIP_LEVELS: u32 = 4;
pub(crate) const ALIGN: u32 = 1 << MIP_LEVELS;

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

    /// Whether `(u, v)` sits inside the tile, a hair of epsilon for interpolated
    /// UVs that landed exactly on the sprite's boundary.
    pub fn contains(&self, u: f32, v: f32) -> bool {
        let eps = 1e-6;
        u >= self.u0 - eps && u <= self.u1 + eps && v >= self.v0 - eps && v <= self.v1 + eps
    }

    /// Distance from `(u, v)` to the tile (0 inside) — how far off a UV is
    /// when it escaped every sprite rect.
    pub fn distance(&self, u: f32, v: f32) -> f32 {
        let du = (self.u0 - u).max(u - self.u1).max(0.0);
        let dv = (self.v0 - v).max(v - self.v1).max(0.0);
        du + dv
    }
}

#[derive(Clone)]
pub struct Image {
    pub width: u32,
    pub height: u32,
    pub rgba: Vec<u8>,
}

impl Image {
    /// `self`'s dims shrunk so the longer side is at most `cap`, aspect
    /// preserved. Identity when already inside.
    pub fn fit_dims(&self, cap: u32) -> (u32, u32) {
        let (w, h) = (self.width, self.height);
        let long = w.max(h);
        if long <= cap {
            return (w, h);
        }
        ((w * cap / long).max(1), (h * cap / long).max(1))
    }

    /// `self` resampled (nearest) when `dims` differs, borrowed otherwise.
    pub fn fitted(&self, dims: (u32, u32)) -> std::borrow::Cow<'_, [u8]> {
        if dims == (self.width, self.height) {
            std::borrow::Cow::Borrowed(&self.rgba)
        } else {
            std::borrow::Cow::Owned(resample_nearest(self, dims.0, dims.1))
        }
    }
}

/// Nearest-neighbour resample to `width` x `height` (mismatched/oversized assets).
pub fn resample_nearest(image: &Image, width: u32, height: u32) -> Vec<u8> {
    let mut out = Vec::with_capacity(width as usize * height as usize * 4);
    for y in 0..height {
        let sy = (u64::from(y) * u64::from(image.height) / u64::from(height)) as usize;
        for x in 0..width {
            let sx = (u64::from(x) * u64::from(image.width) / u64::from(width)) as usize;
            let at = (sy * image.width as usize + sx) * 4;
            out.extend_from_slice(&image.rgba[at..at + 4]);
        }
    }
    out
}

pub fn decode_png(bytes: &[u8]) -> Result<Image, String> {
    let mut decoder = png::Decoder::new(Cursor::new(bytes));
    decoder.set_transformations(png::Transformations::normalize_to_color8());
    let mut reader = decoder.read_info().map_err(|e| e.to_string())?;
    // IHDR dims gate the decode buffer itself: output_buffer_size is sized from
    // them, so the limit must be applied before it is allocated, not after.
    if reader.info().width == 0 || reader.info().height == 0
        || reader.info().width > MAX_SIZE || reader.info().height > MAX_SIZE * 64
    {
        return Err(format!("unsupported size {}x{}", reader.info().width, reader.info().height));
    }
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
pub(crate) fn first_frame(image: Image) -> Image {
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

/// `TextureUtil.generateMipmapData` for one image: level 0 plus up to `max`
/// halvings. Entity textures reuse this so captured uploads get the same
/// gamma-space, alpha-aware downsample as the atlas stitcher.
pub(crate) fn mip_chain(base: &Image, max: u32) -> Vec<Image> {
    let g = gamma_table();
    // Any fully transparent pixel switches the whole sprite to the alpha-aware blend.
    let alpha = base.rgba.as_chunks::<4>().0.iter().any(|p| p[3] == 0);
    let mut chain = vec![Image { width: base.width, height: base.height, rgba: base.rgba.clone() }];
    for _ in 0..max {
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

/// The magenta/black checker at an arbitrary size (the quadrant pattern vanilla's
/// `MISSING_TEXTURE` paints), for sprites whose PNG can't be resolved.
fn missing_sprite(width: u32, height: u32) -> Image {
    let rgba = (0..width * height)
        .flat_map(|i| {
            let (x, y) = (i % width, i / width);
            if ((x * 2 / width.max(1)) ^ (y * 2 / height.max(1))) & 1 == 1 {
                [248, 0, 248, 255]
            } else {
                [0, 0, 0, 255]
            }
        })
        .collect();
    Image { width, height, rgba }
}

/// `ns:blocks/foo` → `assets/ns/textures/blocks/foo.png`; a bare `blocks/foo`
/// defaults to the minecraft namespace, like `ResourceLocation`.
fn sprite_path(name: &str) -> String {
    let (ns, path) = name.split_once(':').unwrap_or(("minecraft", name));
    format!("assets/{ns}/textures/{path}.png")
}

/// The `animation` section of a `foo.png.mcmeta` — vanilla's
/// `AnimationMetadataSection`: a schedule of `(strip index, ticks)` entries,
/// plus a default frame time and the interpolate flag.
struct AnimSpec {
    /// Position → `(frame index, ticks)`. Empty means `0..n` at `frame_time`.
    entries: Vec<(u32, u32)>,
    frame_time: u32,
    interpolate: bool,
}

fn parse_mcmeta(bytes: &[u8]) -> Option<AnimSpec> {
    let meta: serde_json::Value = serde_json::from_slice(bytes).ok()?;
    let anim = meta.get("animation")?;
    if !anim.is_object() {
        return None;
    }
    let ticks = |v: Option<&serde_json::Value>, default: u32| {
        v.and_then(|v| v.as_f64())
            .map_or(default, |t| t.clamp(1.0, u16::MAX as f64) as u32)
    };
    let frame_time = ticks(anim.get("frametime"), 1);
    let mut entries = Vec::new();
    if let Some(list) = anim.get("frames").and_then(serde_json::Value::as_array) {
        for entry in list {
            let (index, time) = match entry {
                serde_json::Value::Number(n) => (
                    u32::try_from(n.as_u64()?).ok()?,
                    frame_time,
                ),
                serde_json::Value::Object(o) => (
                    u32::try_from(o.get("index")?.as_u64()?).ok()?,
                    ticks(o.get("time"), frame_time),
                ),
                _ => return None,
            };
            entries.push((index, time));
        }
    }
    Some(AnimSpec {
        entries,
        frame_time,
        interpolate: anim.get("interpolate").and_then(serde_json::Value::as_bool).unwrap_or(false),
    })
}

/// One animated atlas sprite: the full strip plus the `foo.png.mcmeta`
/// schedule. Rust advances frames on a 50 ms wall-clock tick (vanilla's client
/// tick rate) and republishes the sprite rect through the same region path a
/// captured `glTexSubImage2D` used to take — Java no longer ships the pixels.
pub(crate) struct SpriteAnim {
    /// Slot origin in the level-0 atlas.
    pub x: u32,
    pub y: u32,
    /// One frame's dimensions — the slot size.
    pub width: u32,
    pub height: u32,
    /// `width × height*n` RGBA: the frames stacked vertically, uncropped.
    strip: Image,
    /// Position → strip index.
    order: Vec<u32>,
    /// Ticks each position holds; `times.len() == order.len()`.
    times: Vec<u32>,
    interpolate: bool,
    /// Ticks in one loop through `times`.
    period: u32,
    /// Last emitted (position, tick-in-position) — interpolated sprites
    /// rewrite every tick; others only on a position change.
    applied: Option<(u32, u32)>,
}

impl SpriteAnim {
    fn new(x: u32, y: u32, width: u32, height: u32, strip: Image, spec: AnimSpec) -> Option<Self> {
        if strip.width != width || strip.height < height || !strip.height.is_multiple_of(height) {
            return None;
        }
        let (order, times): (Vec<u32>, Vec<u32>) = if spec.entries.is_empty() {
            let n = strip.height / height;
            ((0..n).collect(), vec![spec.frame_time; n as usize])
        } else {
            spec.entries.into_iter().unzip()
        };
        // A one-position schedule can never change the displayed frame.
        if order.len() <= 1 {
            return None;
        }
        Some(Self {
            x, y, width, height, strip, order,
            period: times.iter().sum(),
            times,
            interpolate: spec.interpolate,
            applied: None,
        })
    }

    /// The frame `index` of the strip, or `None` when `index` is out of range
    /// (vanilla skips the upload for an invalid schedule entry, keeping the
    /// previously displayed frame).
    fn frame(&self, index: u32) -> Option<Image> {
        if index >= self.strip.height / self.height {
            return None;
        }
        let row = index.checked_mul(self.height)?;
        let (start, len) = ((row * self.width * 4) as usize, (self.width * self.height * 4) as usize);
        Some(Image {
            width: self.width,
            height: self.height,
            rgba: self.strip.rgba.get(start..start + len)?.to_vec(),
        })
    }

    /// The frame the sprite shows at absolute tick `tick`, or `None` when the
    /// emitted pixels haven't changed since the last call.
    pub(crate) fn update(&mut self, tick: u64) -> Option<Image> {
        let positions = self.order.len() as u32;
        let mut p = (tick % u64::from(self.period)) as u32;
        let mut pos = positions - 1;
        let mut tif = 0;
        for (i, &t) in self.times.iter().enumerate() {
            if p < t {
                pos = i as u32;
                tif = p;
                break;
            }
            p -= t;
        }
        let key = (pos, if self.interpolate { tif } else { 0 });
        if self.applied == Some(key) {
            return None;
        }
        self.applied = Some(key);
        let current = self.frame(self.order[pos as usize])?;
        let next = self.order[((pos + 1) % positions) as usize];
        if self.interpolate && tif > 0 && next != self.order[pos as usize]
            && let Some(next_frame) = self.frame(next)
        {
            // Vanilla's interpolateFrame: rgb lerp at d0 = 1 - tick/frameTime,
            // alpha kept from the current frame.
            let d0 = 1.0 - f64::from(tif) / f64::from(self.times[pos as usize]);
            let rgba = current
                .rgba
                .as_chunks::<4>()
                .0
                .iter()
                .zip(next_frame.rgba.as_chunks::<4>().0)
                .flat_map(|(a, b)| {
                    [
                        (a[0] as f64 * d0 + b[0] as f64 * (1.0 - d0)) as u8,
                        (a[1] as f64 * d0 + b[1] as f64 * (1.0 - d0)) as u8,
                        (a[2] as f64 * d0 + b[2] as f64 * (1.0 - d0)) as u8,
                        a[3],
                    ]
                })
                .collect();
            return Some(Image { rgba, ..current });
        }
        Some(current)
    }
}

/// Paste `src` at (`ox`, `oy`) of the `dw`×`dh` destination plane, clipped to
/// the plane (a sprite may legitimately overrun its stitched slot in 1.12.2,
/// where `rotated` only steers slot allocation — uploads always use the
/// unrotated `iconWidth × iconHeight` at the origin).
pub(crate) fn paste(dst: &mut [u8], dw: u32, dh: u32, src: &Image, ox: u32, oy: u32) {
    let w = src.width.min(dw.saturating_sub(ox));
    let h = src.height.min(dh.saturating_sub(oy));
    for row in 0..h {
        let s = ((row * src.width) * 4) as usize;
        let d = (((oy + row) * dw + ox) * 4) as usize;
        dst[d..d + w as usize * 4].copy_from_slice(&src.rgba[s..s + w as usize * 4]);
    }
}

/// TAG_ATLAS_SPRITE: the pixels of a sprite that has no loadable PNG (built in
/// code by a custom sprite class, or simply missing) — frames stacked top to
/// bottom, with the sprite's own animation schedule.
#[derive(Clone, Debug, PartialEq)]
pub struct SpriteOverride {
    pub width: u32,
    pub height: u32,
    pub frames: u32,
    pub frame_time: u32,
    pub interpolate: bool,
    /// Position to (frame index, ticks); empty means every frame in order at the frame time.
    pub entries: Vec<(u32, u32)>,
    pub rgba: Vec<u8>,
}

impl SpriteOverride {
    pub fn valid(&self) -> bool {
        self.width > 0 && self.height > 0 && self.width <= MAX_SIZE && self.height <= MAX_SIZE
            && (1..=1024).contains(&self.frames)
            && self.frame_time > 0
            && self.entries.iter().all(|&(index, ticks)| index < self.frames && ticks > 0)
            && self.rgba.len() as u64 == self.width as u64 * self.height as u64 * self.frames as u64 * 4
    }

    fn strip(&self) -> Image {
        Image { width: self.width, height: self.height * self.frames, rgba: self.rgba.clone() }
    }

    pub(crate) fn first_frame(&self) -> Image {
        let bytes = (self.width * self.height * 4) as usize;
        Image { width: self.width, height: self.height, rgba: self.rgba[..bytes].to_vec() }
    }
}

/// Rebuilds the game blocks atlas from a TAG_ATLAS_LAYOUT record: every sprite's
/// PNG pasted unrotated at its stitched origin — the same pixels vanilla's
/// `uploadTextureMipmap` writes — with the sprite's own gamma-space mip chain
/// pasted into each lower level plane. Unresolvable sprites get the missing
/// checker, matching `missingno`. Per-sprite chains avoid the cross-sprite
/// bleeding a whole-image downsample produces.
///
/// Sprites whose `foo.png.mcmeta` carries an `animation` section are collected
/// into `animated` with their full strips — the caller ticks those on a wall
/// clock instead of Java republishing `glTexSubImage2D` payloads.
pub(crate) fn compose_layout(
    layout: &crate::entity_textures::AtlasLayout,
    overrides: &rustc_hash::FxHashMap<String, SpriteOverride>,
    mut read: impl FnMut(&str) -> Option<Vec<u8>>,
    animated: &mut Vec<SpriteAnim>,
) -> Option<crate::entity_textures::Texture> {
    use crate::entity_textures::Texture;
    let levels = crate::entity_textures::levels(layout.flags);
    let mut tex = Texture::new(layout.width, layout.height, layout.flags).ok()?;
    tex.rgba = vec![0; tex.byte_len()];
    // Vanilla uploads in `Stitcher.getStichSlots` order — holder sort is
    // descending mip-rounded slot height, then width, then name
    // (`Stitcher.Holder.compareTo`). Order decides which sprite wins where a
    // rotated sprite's unrotated upload overflows its slot into a neighbour;
    // pasting in the map's iteration order would resolve contested texels
    // differently. `rotated` itself swaps the holder's slot dims only.
    let mip_shift = levels - 1;
    let mip_dim = |d: u32| d.div_ceil(1 << mip_shift) << mip_shift;
    let slot_dims = |s: &crate::entity_textures::AtlasSprite| {
        if s.rotated { (s.height, s.width) } else { (s.width, s.height) }
    };
    let mut order: Vec<usize> = (0..layout.sprites.len()).collect();
    order.sort_by_key(|&i| {
        let s = &layout.sprites[i];
        let (w, h) = slot_dims(s);
        (std::cmp::Reverse(mip_dim(h)), std::cmp::Reverse(mip_dim(w)), s.name.as_str())
    });
    let mut rotated_names = Vec::new();
    for &i in &order {
        let sprite = &layout.sprites[i];
        if sprite.rotated {
            rotated_names.push(sprite.name.as_str());
        }
        // Sent pixels win over a file of the same name: a custom sprite class
        // may build something else than its PNG.
        if let Some(sent) = overrides.get(&sprite.name)
            .filter(|sent| sent.width == sprite.width && sent.height == sprite.height)
        {
            if sent.frames > 1
                && let Some(anim) = SpriteAnim::new(sprite.x, sprite.y, sprite.width, sprite.height, sent.strip(),
                    AnimSpec { entries: sent.entries.clone(), frame_time: sent.frame_time, interpolate: sent.interpolate })
            {
                animated.push(anim);
            }
            for (l, mip) in mip_chain(&sent.first_frame(), levels - 1).iter().enumerate() {
                let Some((dw, dh, plane)) = tex.level_image_mut(l as u32) else { continue };
                paste(plane, dw, dh, mip, sprite.x >> l, sprite.y >> l);
            }
            continue;
        }
        let path = sprite_path(&sprite.name);
        let raw = read(&path).and_then(|bytes| decode_png(&bytes).ok());
        if let Some(anim) = read(&format!("{path}.mcmeta"))
            .and_then(|bytes| parse_mcmeta(&bytes))
            .and_then(|spec| {
                raw.as_ref().and_then(|strip| {
                    SpriteAnim::new(sprite.x, sprite.y, sprite.width, sprite.height, strip.clone(), spec)
                })
            })
        {
            animated.push(anim);
        }
        let img = raw
            .map(first_frame)
            .filter(|img| img.width == sprite.width && img.height == sprite.height)
            .unwrap_or_else(|| missing_sprite(sprite.width, sprite.height));
        for (l, mip) in mip_chain(&img, levels - 1).iter().enumerate() {
            let Some((dw, dh, plane)) = tex.level_image_mut(l as u32) else { continue };
            paste(plane, dw, dh, mip, sprite.x >> l, sprite.y >> l);
        }
    }
    if !rotated_names.is_empty() {
        log::info!(target: "rustvulkan", "atlas: {} rotated sprites: {}",
            rotated_names.len(), rotated_names.join(", "));
    }
    // Diagnostic: probe the centre texel of engine/command-block sprite rects —
    // proves whether the composed atlas holds the right pixels at the slots the
    // quads' UVs sample, or whether another sprite's pixels landed there. The
    // `atlasprobe` debug token enables this (9 lines per atlas compose).
    if crate::renderer::debug_enabled("atlasprobe") {
        for name in [
            "minecraft:blocks/command_block",
            "minecraft:blocks/repeating_command_block",
            "buildcraftcore:blocks/engine/wood/back",
            "buildcraftcore:blocks/engine/wood/side",
            "buildcraftcore:blocks/engine/creative/back",
            "buildcraftcore:blocks/engine/creative/side",
            "buildcraftlib:blocks/engine/trunk_blue",
            "buildcraftlib:blocks/engine/trunk_black",
            "buildcraftlib:blocks/engine/chamber_base",
        ] {
            if let Some(s) = layout.sprites.iter().find(|s| s.name == name) {
                if let Some((dw, _, plane)) = tex.level_image(0) {
                    let i = ((s.y + s.height / 2) * dw + s.x + s.width / 2) as usize * 4;
                    log::info!(target: "rustvulkan",
                        "atlas probe {} @({},{} {}x{}) = rgba{:?}",
                        s.name, s.x, s.y, s.width, s.height, &plane[i..i + 4]);
                }
            } else {
                log::info!(target: "rustvulkan", "atlas probe {name}: absent");
            }
        }
    }
    // Debug tokens of the form atlasprobe:TEXT probe every sprite whose name
    // contains TEXT: its slot, and the centre texel the composed atlas holds.
    let wanted: Vec<String> = std::fs::read_to_string("rustvulkan-debug.txt").unwrap_or_default()
        .split_whitespace().filter_map(|t| t.strip_prefix("atlasprobe:").map(str::to_owned)).collect();
    for s in layout.sprites.iter().filter(|s| wanted.iter().any(|w| s.name.contains(w.as_str()))) {
        if let Some((dw, _, plane)) = tex.level_image(0) {
            let i = ((s.y + s.height / 2) * dw + s.x + s.width / 2) as usize * 4;
            log::info!(target: "rustvulkan", "atlas probe {} @({},{} {}x{}) sent {} = rgba{:?}",
                s.name, s.x, s.y, s.width, s.height, overrides.contains_key(&s.name), &plane[i..i + 4]);
        }
    }
    Some(tex)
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
        let chain = mip_chain(&Image { width: 16, height: 16, rgba: checker }, MIP_LEVELS);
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
            mip_chain(&Image { width: 2, height: 2, rgba: holes }, MIP_LEVELS)[1].rgba[3]
        };
        // (gamma(200) / 4)^(1/2.2) * 255 = 106 stays; (gamma(100) / 4)^(1/2.2) * 255 = 53 < 96 drops.
        assert_eq!((one_of_four(200), one_of_four(100)), (106, 0));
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
    fn compose_layout_uses_sent_pixels_for_sprites_without_a_file() {
        use crate::entity_textures::{AtlasLayout, AtlasSprite};
        let layout = AtlasLayout {
            width: 4, height: 2, flags: 0,
            sprites: vec![
                AtlasSprite { name: "mod:blocks/fluid".into(), x: 0, y: 0, width: 2, height: 2, rotated: false },
                AtlasSprite { name: "mod:blocks/still".into(), x: 2, y: 0, width: 2, height: 2, rotated: false },
            ],
        };
        let mut sent = rustc_hash::FxHashMap::default();
        // Two frames: only the first is stitched; the pair animates.
        sent.insert("mod:blocks/fluid".to_string(), SpriteOverride {
            width: 2, height: 2, frames: 2, frame_time: 3, interpolate: false, entries: Vec::new(),
            rgba: [[10, 20, 30, 255].repeat(4), [40, 50, 60, 255].repeat(4)].concat(),
        });
        sent.insert("mod:blocks/still".to_string(), SpriteOverride {
            width: 2, height: 2, frames: 1, frame_time: 1, interpolate: false, entries: Vec::new(),
            rgba: [7, 8, 9, 128].repeat(4),
        });
        assert!(sent.values().all(SpriteOverride::valid));
        let mut animated = Vec::new();
        // No file resolves: without the sent pixels both would be the checker.
        let tex = compose_layout(&layout, &sent, |_| None, &mut animated).unwrap();
        let (_, _, plane) = tex.level_image(0).unwrap();
        assert_eq!(plane[..4], [10, 20, 30, 255]);
        assert_eq!(plane[8..12], [7, 8, 9, 128]);
        assert_eq!(animated.len(), 1);
        assert_eq!((animated[0].x, animated[0].width), (0, 2));
    }

    #[test]
    fn compose_layout_stitches_sprites_with_per_sprite_mips() {
        use crate::entity_textures::{AtlasLayout, AtlasSprite, FLAG_MIPMAP, FLAG_MIP_LINEAR};
        // Two levels (flags bits 8-11 = levels-1): the composed texture uses the
        // same concatenated-planes layout as a multi-level GL capture.
        let flags = FLAG_MIPMAP | FLAG_MIP_LINEAR | (1 << 8);
        let layout = AtlasLayout {
            width: 32, height: 32, flags,
            sprites: vec![
                AtlasSprite { name: "mc:blocks/red".into(), x: 16, y: 0, width: 16, height: 16, rotated: false },
                // Unresolvable: fills with the missing checker. `rotated` is set
                // too — it's vestigial in 1.12.2 and must change nothing.
                AtlasSprite { name: "mc:blocks/nope".into(), x: 0, y: 16, width: 16, height: 16, rotated: true },
            ],
        };
        let red = || Image { width: 16, height: 16, rgba: [200, 10, 10, 255].repeat(16 * 16) };
        let mut animated = Vec::new();
        let tex = compose_layout(&layout, &Default::default(), |p| {
            (p == "assets/mc/textures/blocks/red.png").then(|| {
                encode_png(16, 16, png::ColorType::Rgba, &red().rgba)
            })
        }, &mut animated).unwrap();
        assert!(animated.is_empty(), "no mcmeta → no schedules");
        assert_eq!(tex.rgba.len(), tex.byte_len());
        let (_, _, l0) = tex.level_image(0).unwrap();
        let px = |x: u32, y: u32| &l0[((y * 32 + x) * 4) as usize..][..4];
        assert_eq!(px(20, 8), [200, 10, 10, 255]);
        assert_eq!(px(12, 20), [248, 0, 248, 255], "unresolved sprite → checker");
        assert_eq!(px(4, 20), [0, 0, 0, 255]);
        assert_eq!(px(0, 0), [0, 0, 0, 0], "unwritten texels stay transparent");
        // Level 1: the red sprite's own 8x8 mip at (16>>1, 0) — the composed
        // chain never bleeds into neighbouring transparent area.
        let (w, _, l1) = tex.level_image(1).unwrap();
        assert_eq!(w, 16);
        let mx = |x: u32, y: u32| &l1[((y * 16 + x) * 4) as usize..][..4];
        assert_eq!(mx(10, 4), [200, 10, 10, 255]);
        assert_eq!(mx(0, 0), [0, 0, 0, 0]);
    }

    fn make_anim(sprite_w: u32, frames: u32, spec: &[u8]) -> Option<SpriteAnim> {
        let rgba: Vec<u8> = (0..sprite_w * sprite_w * frames)
            .flat_map(|i| [(i / (sprite_w * sprite_w)) as u8, 0, 0, 255])
            .collect();
        let strip = Image { width: sprite_w, height: sprite_w * frames, rgba };
        SpriteAnim::new(0, 0, sprite_w, sprite_w, strip, parse_mcmeta(spec)?)
    }

    #[test]
    fn mcmeta_parses_frame_schedules() {
        // Bare ints, {index,time} objects, defaults: frametime 1, no interpolate.
        let spec = parse_mcmeta(br#"{"animation":{"frametime":2,"interpolate":true,
            "frames":[0,{"index":2,"time":5},1]}}"#).unwrap();
        assert_eq!((spec.frame_time, spec.interpolate), (2, true));
        assert_eq!(spec.entries, [(0, 2), (2, 5), (1, 2)]);
        // No animation section → no schedule; a non-object animation too.
        assert!(parse_mcmeta(br#"{"other":{}}"#).is_none());
        assert!(parse_mcmeta(br#"{"animation":true}"#).is_none());
        // Garbage and missing indices fail rather than animating wrongly.
        assert!(parse_mcmeta(b"not json").is_none());
        assert!(parse_mcmeta(br#"{"animation":{"frames":[{"time":3}]}}"#).is_none());
        // A missing frames list means "every strip frame in order".
        let spec = parse_mcmeta(br#"{"animation":{}}"#).unwrap();
        assert_eq!((spec.frame_time, spec.interpolate, spec.entries.len()), (1, false, 0));
    }

    #[test]
    fn sprite_anim_cycles_on_tick_positions() {
        // Three 1x1 frames (values 0, 1, 2), frametime 1 → period 3.
        let mut anim = make_anim(1, 3, br#"{"animation":{}}"#).unwrap();
        let frame = |a: &mut SpriteAnim, t: u64| a.update(t).map(|f| f.rgba[0]);
        assert_eq!(frame(&mut anim, 0), Some(0), "tick 0 shows frame 0");
        assert!(anim.update(0).is_none(), "same tick emits once");
        assert_eq!(frame(&mut anim, 1), Some(1));
        assert_eq!(frame(&mut anim, 2), Some(2));
        assert_eq!(frame(&mut anim, 3), Some(0), "wraps at the period");
        // Mid-tick calls repeat nothing.
        assert!(anim.update(3).is_none());
        // A frametime>1 schedule holds the frame across ticks.
        let mut slow = make_anim(1, 2, br#"{"animation":{"frametime":2}}"#).unwrap();
        assert_eq!(slow.update(0).unwrap().rgba[0], 0);
        assert!(slow.update(1).is_none(), "tick 1 still inside frame 0");
        assert_eq!(slow.update(2).unwrap().rgba[0], 1);
        assert_eq!(slow.update(4).unwrap().rgba[0], 0);
    }

    #[test]
    fn sprite_anim_interpolates_rgb_and_keeps_alpha() {
        // Two frames, frametime 4, interpolate: tif 1..3 blend 75/50/25%.
        let mut anim = make_anim(1, 2, br#"{"animation":{"frametime":4,"interpolate":true}}"#).unwrap();
        assert_eq!(anim.update(0).unwrap().rgba, [0, 0, 0, 255]);
        let mut at = |t| anim.update(t).unwrap().rgba;
        // cur=[0,0,0,255], next=[1,0,0,255]; d0 = 1 - tif/4.
        assert_eq!(at(1), [0, 0, 0, 255], "tif 1: 75% current");
        assert_eq!(at(2), [0, 0, 0, 255], "tif 2: 50/50 → (0.5) truncates");
        assert_eq!(at(3), [0, 0, 0, 255], "tif 3: 25% current");
        assert_eq!(at(4), [1, 0, 0, 255], "next position = frame 1");
    }

    #[test]
    fn sprite_anim_interpolation_math_is_visible() {
        // Use distinct channel values so truncating lerps assert real math:
        // cur=(200,100,50,128), next=(20,60,240,255), frametime 4 → tif 1: 75%.
        let rgba = vec![200, 100, 50, 128, 20, 60, 240, 255];
        let strip = Image { width: 1, height: 2, rgba };
        let spec = parse_mcmeta(br#"{"animation":{"frametime":4,"interpolate":true}}"#).unwrap();
        let mut anim = SpriteAnim::new(0, 0, 1, 1, strip, spec).unwrap();
        anim.update(0);
        assert_eq!(anim.update(1).unwrap().rgba,
            [155, 90, 97, 128], "0.75*cur + 0.25*next truncated, alpha stays");
        assert_eq!(anim.update(4).unwrap().rgba, [20, 60, 240, 255]);
    }

    #[test]
    fn sprite_anim_rejects_static_and_malformed_strips() {
        // One frame → nothing to schedule; a 1-entry order likewise.
        assert!(make_anim(1, 1, br#"{"animation":{}}"#).is_none());
        assert!(make_anim(1, 4, br#"{"animation":{"frames":[1]}}"#).is_none());
        // Strip not divisible by the frame height → no schedule.
        let strip = Image { width: 4, height: 10, rgba: vec![0; 4 * 10 * 4] };
        let spec = AnimSpec { entries: Vec::new(), frame_time: 1, interpolate: false };
        assert!(SpriteAnim::new(0, 0, 4, 4, strip, spec).is_none());
        // An invalid schedule index is skipped, keeping the previous frame.
        let mut anim = make_anim(1, 2, br#"{"animation":{"frames":[0,9]}}"#).unwrap();
        assert!(anim.update(0).is_some());
        assert!(anim.update(1).is_none(), "frame 9 doesn't exist → hold frame 0");
        assert!(anim.update(2).is_some(), "wrap back to frame 0");
    }
}

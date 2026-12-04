use rustc_hash::{FxHashMap, FxHashSet};

pub const MAX_SIDE: u32 = 4096;
pub const MAX_BYTES: usize = MAX_SIDE as usize * MAX_SIDE as usize * 4;
pub const CHUNK_BYTES: usize = 1 << 20;

/// Tag-22 flag bit 6: the captured MIN_FILTER is mipmapped. When the def also
/// carries captured levels (bits 8-11) they are used verbatim; otherwise the
/// upload generates a mip chain (`atlas::mip_chain`) instead of a single level.
pub const FLAG_MIPMAP: u32 = 1 << 6;
/// Tag-22 flag bit 7: mip interpolation is linear (GL_*_MIPMAP_LINEAR).
pub const FLAG_MIP_LINEAR: u32 = 1 << 7;
/// Tag-22 flag bits 8-11: mip levels the Java side read back from GL, minus
/// one — the tag-23 byte stream concatenates every level after level 0.
const FLAG_LEVEL_SHIFT: u32 = 8;

/// Number of mip levels a definition carries (at least 1).
pub fn levels(flags: u32) -> u32 {
    ((flags >> FLAG_LEVEL_SHIFT) & 0xF) + 1
}

/// `(width, height)` of `level`: each dimension halves independently, clamped
/// to 1 — GL's level sizing rule.
pub fn level_dims(width: u32, height: u32, level: u32) -> (u32, u32) {
    (width.checked_shr(level).unwrap_or(0).max(1), height.checked_shr(level).unwrap_or(0).max(1))
}

/// Most levels a texture can hold: halving down to 1×1.
fn max_levels(width: u32, height: u32) -> u32 {
    32 - width.max(height).leading_zeros()
}

pub fn valid_sampler(flags: u32) -> bool {
    flags & !0xFFF == 0 && (flags >> 2) & 3 != 3 && (flags >> 4) & 3 != 3
}

#[derive(Debug)]
pub struct Texture {
    pub width: u32,
    pub height: u32,
    pub flags: u32,
    /// Level 0, then every captured mip level concatenated.
    pub rgba: Vec<u8>,
}

impl Texture {
    pub fn new(width: u32, height: u32, flags: u32) -> Result<Self, String> {
        if width == 0 || height == 0 || width > MAX_SIDE || height > MAX_SIDE {
            return Err(format!("unsupported entity texture dimensions {width}x{height}"));
        }
        if !valid_sampler(flags) {
            return Err(format!("invalid entity sampler flags {flags}"));
        }
        if levels(flags) > max_levels(width, height) {
            return Err(format!("entity texture {width}x{height}: too many levels {flags:#x}"));
        }
        Ok(Self { width, height, flags, rgba: Vec::new() })
    }

    /// Total bytes across all captured levels.
    pub(crate) fn byte_len(&self) -> usize {
        (0..levels(self.flags))
            .map(|l| {
                let (w, h) = level_dims(self.width, self.height, l);
                w as usize * h as usize * 4
            })
            .sum()
    }

    /// `(width, height, rgba)` of `level`, sliced from the concatenated stream.
    pub fn level_image(&self, level: u32) -> Option<(u32, u32, &[u8])> {
        let mut offset = 0usize;
        for l in 0..levels(self.flags) {
            let (w, h) = level_dims(self.width, self.height, l);
            let bytes = w as usize * h as usize * 4;
            if l == level {
                return self.rgba.get(offset..offset + bytes).map(|rgba| (w, h, rgba));
            }
            offset += bytes;
        }
        None
    }

    /// Mutable view of `level`'s plane in the concatenated stream.
    pub fn level_image_mut(&mut self, level: u32) -> Option<(u32, u32, &mut [u8])> {
        let mut offset = 0usize;
        for l in 0..levels(self.flags) {
            let (w, h) = level_dims(self.width, self.height, l);
            let bytes = w as usize * h as usize * 4;
            if l == level {
                return self.rgba.get_mut(offset..offset + bytes).map(|rgba| (w, h, rgba));
            }
            offset += bytes;
        }
        None
    }
}

/// A CPU-origin pixel rectangle for an already-ready texture (TAG 36): the Java
/// side captures the actual `glTexSubImage2D` payload instead of re-reading the
/// whole atlas on the next bind.
#[derive(Clone, Debug, PartialEq)]
pub struct Region {
    pub id: u32,
    pub x: u32,
    pub y: u32,
    pub width: u32,
    pub height: u32,
    pub rgba: Vec<u8>,
}

impl Region {
    /// Shape checks independent of the destination texture.
    pub fn valid(&self) -> bool {
        self.id != 0
            && self.width > 0
            && self.height > 0
            && self
                .x
                .checked_add(self.width)
                .is_some_and(|x| x <= MAX_SIDE)
            && self
                .y
                .checked_add(self.height)
                .is_some_and(|y| y <= MAX_SIDE)
            && (self.width as usize)
                .checked_mul(self.height as usize)
                .and_then(|px| px.checked_mul(4))
                .is_some_and(|bytes| bytes == self.rgba.len() && bytes <= CHUNK_BYTES)
    }

    /// The rectangle must fit the destination level-0 dimensions.
    pub fn fits(&self, width: u32, height: u32) -> bool {
        self.x.checked_add(self.width).is_some_and(|x| x <= width)
            && self.y.checked_add(self.height).is_some_and(|y| y <= height)
    }
}

/// One sprite's slot in the game atlas — the layout Java reads from
/// `TextureMap.mapUploadedSprites` (vanilla's stitcher output).
#[derive(Clone, Debug, PartialEq)]
pub struct AtlasSprite {
    /// `TextureAtlasSprite.getIconName` — `ns:blocks/foo` → `assets/ns/textures/blocks/foo.png`.
    pub name: String,
    pub x: u32,
    pub y: u32,
    pub width: u32,
    pub height: u32,
    pub rotated: bool,
}

/// TAG_ATLAS_LAYOUT: the game's blocks-atlas layout. Rust stitches the same
/// pixels from local PNGs instead of receiving a GL readback.
#[derive(Clone, Debug, PartialEq)]
pub struct AtlasLayout {
    pub width: u32,
    pub height: u32,
    /// Same word semantics as a texture definition (bits 6/7 mip, 8-11 levels-1).
    pub flags: u32,
    pub sprites: Vec<AtlasSprite>,
}

impl AtlasLayout {
    /// Bounds before allocation: sane atlas size, bounded sprite count/rects.
    pub fn valid(&self) -> bool {
        self.width > 0
            && self.width <= MAX_SIDE
            && self.height > 0
            && self.height <= MAX_SIDE
            && valid_sampler(self.flags)
            && levels(self.flags) <= max_levels(self.width, self.height)
            && self.sprites.len() <= 8192
            && self.sprites.iter().all(|s| {
                // Rotated slots legitimately overrun neighbours in 1.12.2
                // (`rotated` is vestigial; uploads use the unrotated size), so
                // only require the sprite's origin inside the atlas.
                !s.name.is_empty()
                    && s.name.len() <= 512
                    && s.width > 0
                    && s.height > 0
                    && s.width <= MAX_SIDE
                    && s.height <= MAX_SIDE
                    && s.x < self.width
                    && s.y < self.height
            })
    }
}

#[derive(Default)]
pub struct TextureCache {
    pub ready: FxHashMap<u32, Texture>,
    pub dirty: FxHashSet<u32>,
    /// Regions committed this frame — drained by the renderer to patch the GPU
    /// texture in place (no re-upload, no bind-group churn).
    pub regions: Vec<Region>,
    pending: FxHashMap<u32, Option<Texture>>,
    pending_regions: Vec<Region>,
    /// Rust-side atlas animation schedules from the atlas-layout compose —
    /// Java stops republishing `glTexSubImage2D` payloads for atlases shipped
    /// via the layout record; these tick on a 50 ms wall clock instead.
    animations: FxHashMap<u32, Vec<crate::atlas::SpriteAnim>>,
    anim_epoch: Option<std::time::Instant>,
    /// Asset-file textures (tag 28) by handle: resources, not world state —
    /// they survive world resets and a re-sent record for the same path is a no-op.
    files: FxHashMap<u32, String>,
}

impl TextureCache {
    /// Whether `id` already holds the decoded asset file `path`.
    pub fn has_file(&self, id: u32, path: &str) -> bool {
        self.files.get(&id).is_some_and(|held| held == path)
    }

    /// Defines `id` as the decoded asset file `path`.
    pub fn begin_file(&mut self, id: u32, path: &str, texture: Texture) {
        self.begin(id, texture);
        self.files.insert(id, path.to_owned());
    }

    /// A world reset keeps only asset-file textures; returns the dropped ones
    /// so the caller can free them off the drain's critical path.
    pub fn retain_files(&mut self) -> Vec<Texture> {
        let files = &self.files;
        let mut dropped: Vec<Texture> = self.ready
            .extract_if(|id, _| !files.contains_key(id))
            .map(|(_, texture)| texture)
            .collect();
        dropped.extend(self.pending
            .extract_if(|id, _| !files.contains_key(id))
            .filter_map(|(_, texture)| texture));
        self.dirty.retain(|id| files.contains_key(id));
        self.regions.clear();
        self.pending_regions.clear();
        self.animations.clear();
        dropped
    }

    pub fn begin(&mut self, id: u32, texture: Texture) {
        self.pending_regions.retain(|region| region.id != id);
        self.animations.remove(&id);
        self.pending.insert(id, Some(texture));
    }

    pub fn append(&mut self, id: u32, offset: u32, bytes: &[u8]) -> Result<(), String> {
        let Some(Some(texture)) = self.pending.get_mut(&id) else {
            return Err(format!("entity texture {id}: data without a definition"));
        };
        if offset as usize != texture.rgba.len() || bytes.len() > texture.byte_len() - texture.rgba.len() {
            self.pending.remove(&id);
            return Err(format!("entity texture {id}: invalid data range at {offset}"));
        }
        texture.rgba.extend_from_slice(bytes);
        Ok(())
    }

    pub fn delete(&mut self, id: u32) {
        self.files.remove(&id);
        self.pending_regions.retain(|region| region.id != id);
        self.animations.remove(&id);
        self.pending.insert(id, None);
    }

    /// Installs the animation schedules `compose_layout` collected for `id`
    /// (the composed blocks atlas). Called right after `begin` — the texture
    /// lands in `ready` at the next commit and the schedules tick from then.
    pub fn set_animations(&mut self, id: u32, anims: Vec<crate::atlas::SpriteAnim>) {
        self.animations.insert(id, anims);
    }

    /// Advances wall-clock animation (50 ms ticks, vanilla's client-tick
    /// rate): each schedule's current frame is written into the CPU copy —
    /// level 0 plus the sprite's own mip chain — and the rect is queued as a
    /// Region, the same patch path a captured `glTexSubImage2D` used to take.
    pub fn animate(&mut self, now: std::time::Instant) {
        if self.animations.is_empty() {
            return;
        }
        let epoch = *self.anim_epoch.get_or_insert(now);
        let tick = now.duration_since(epoch).as_millis() as u64 / 50;
        for (id, anims) in &mut self.animations {
            let Some(tex) = self.ready.get_mut(id) else {
                continue;
            };
            let tex_levels = levels(tex.flags);
            // A released CPU copy can't be kept honest — but a texture only
            // releases when it has no mips (see `release_uploaded`), and the
            // level-0 region alone is what the GPU patch needs.
            let cpu_pixels = tex.rgba.len() == tex.byte_len();
            for anim in anims.iter_mut() {
                let Some(frame) = anim.update(tick) else {
                    continue;
                };
                if cpu_pixels {
                    for (l, mip) in crate::atlas::mip_chain(&frame, tex_levels - 1).iter().enumerate() {
                        let Some((w, h, plane)) = tex.level_image_mut(l as u32) else {
                            continue;
                        };
                        crate::atlas::paste(plane, w, h, mip, anim.x >> l, anim.y >> l);
                    }
                }
                self.regions.push(Region {
                    id: *id,
                    x: anim.x,
                    y: anim.y,
                    width: anim.width,
                    height: anim.height,
                    rgba: frame.rgba,
                });
            }
        }
    }

    /// Stage a pixel-region update against an already-ready texture. A pending
    /// full definition or deletion for the same id wins, so the patch is refused.
    pub fn region(&mut self, region: Region) -> Result<(), String> {
        if !region.valid() {
            return Err(format!("entity texture region {}: invalid shape", region.id));
        }
        if self.pending.contains_key(&region.id) {
            return Err(format!("entity texture region {}: pending definition wins", region.id));
        }
        let Some(texture) = self.ready.get(&region.id) else {
            return Err(format!("entity texture region {}: unknown texture", region.id));
        };
        if !region.fits(texture.width, texture.height) {
            return Err(format!("entity texture region {}: out of bounds", region.id));
        }
        self.pending_regions.push(region);
        Ok(())
    }

    pub fn commit(&mut self) {
        for (id, texture) in self.pending.drain() {
            if let Some(texture) = texture {
                if texture.rgba.len() != texture.byte_len() {
                    log::warn!(target: "rustvulkan", "entity texture {id}: incomplete upload");
                    continue;
                }
                self.ready.insert(id, texture);
            } else {
                self.ready.remove(&id);
            }
            self.dirty.insert(id);
        }
        for region in self.pending_regions.drain(..) {
            let Some(texture) = self.ready.get_mut(&region.id) else {
                log::warn!(target: "rustvulkan", "entity texture region {}: target disappeared", region.id);
                continue;
            };
            if !region.fits(texture.width, texture.height) {
                log::warn!(target: "rustvulkan", "entity texture region {}: out of bounds", region.id);
                continue;
            }
            // Released textures live on the GPU only: the region patches that copy.
            if texture.rgba.len() == texture.byte_len() {
                let row = region.width as usize * 4;
                for line in 0..region.height as usize {
                    let dst = ((region.y as usize + line) * texture.width as usize + region.x as usize) * 4;
                    texture.rgba[dst..dst + row].copy_from_slice(&region.rgba[line * row..(line + 1) * row]);
                }
            }
            self.regions.push(region);
        }
    }

    /// Frees the CPU pixels of textures the GPU now holds (`on_gpu`). Nothing reads
    /// them again: a redefinition brings new pixels, and later regions patch the
    /// GPU copy in place. Dimensions stay for region validation. Returns bytes freed.
    pub fn release_uploaded(&mut self, on_gpu: impl Fn(u32) -> bool) -> usize {
        let mut freed = 0;
        for (id, texture) in &mut self.ready {
            // Mipmapped textures keep their CPU pixels: region updates need them
            // to regenerate the lower levels the GPU can't derive in place.
            if !texture.rgba.is_empty() && on_gpu(*id) && texture.flags & FLAG_MIPMAP == 0 {
                freed += texture.rgba.capacity();
                texture.rgba = Vec::new();
            }
        }
        freed
    }
}

pub fn sampler(flags: u32) -> wgpu::SamplerDescriptor<'static> {
    let wrap = |value| match value {
        1 => wgpu::AddressMode::ClampToEdge,
        2 => wgpu::AddressMode::MirrorRepeat,
        _ => wgpu::AddressMode::Repeat,
    };
    let filter = |linear| if linear { wgpu::FilterMode::Linear } else { wgpu::FilterMode::Nearest };
    wgpu::SamplerDescriptor {
        label: Some("entity texture"),
        address_mode_u: wrap((flags >> 2) & 3),
        address_mode_v: wrap((flags >> 4) & 3),
        min_filter: filter(flags & 1 != 0),
        mag_filter: filter(flags & 2 != 0),
        mipmap_filter: if flags & FLAG_MIP_LINEAR != 0 {
            wgpu::MipmapFilterMode::Linear
        } else {
            wgpu::MipmapFilterMode::Nearest
        },
        ..Default::default()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn world_reset_keeps_only_asset_files() {
        let pixel = || {
            let mut texture = Texture::new(1, 1, 0).unwrap();
            texture.rgba = vec![255; 4];
            texture
        };
        let mut cache = TextureCache::default();
        cache.begin_file(3, "assets/minecraft/textures/font/ascii.png", pixel());
        cache.begin(4, pixel());
        cache.commit();
        cache.retain_files();
        assert!(cache.ready.contains_key(&3) && !cache.ready.contains_key(&4));
        assert!(cache.has_file(3, "assets/minecraft/textures/font/ascii.png"));
        assert!(!cache.has_file(3, "assets/minecraft/textures/entity/pig/pig.png"));
        cache.delete(3);
        cache.commit();
        assert!(!cache.has_file(3, "assets/minecraft/textures/font/ascii.png") && !cache.ready.contains_key(&3));
    }

    fn upload(cache: &mut TextureCache, id: u32, color: u8) {
        cache.begin(id, Texture::new(1, 1, 0).unwrap());
        cache.append(id, 0, &[color; 4]).unwrap();
    }

    /// CPU-origin regions patch the ready texture at commit, notify, and never
    /// mark the texture dirty for a re-upload.
    #[test]
    fn regions_patch_ready_pixels_and_notify() {
        let mut cache = TextureCache::default();
        cache.begin(7, Texture::new(3, 2, 0).unwrap());
        cache.append(7, 0, &[10; 24]).unwrap();
        cache.commit();
        assert_eq!(cache.ready[&7].rgba, [10; 24]);
        assert!(cache.regions.is_empty());

        // Staged but uncommitted: ready is untouched.
        let region = Region { id: 7, x: 1, y: 1, width: 2, height: 1, rgba: vec![1, 2, 3, 4, 5, 6, 7, 8] };
        cache.region(region.clone()).unwrap();
        assert_eq!(cache.ready[&7].rgba, [10; 24], "stage alone does not mutate");
        cache.commit();
        // Only the last two pixels of row 1 change.
        assert_eq!(cache.ready[&7].rgba[..16], [10; 16]);
        assert_eq!(cache.ready[&7].rgba[16..24], [1, 2, 3, 4, 5, 6, 7, 8]);
        assert_eq!(cache.regions.len(), 1);
        assert_eq!(cache.regions[0], region);
        // The initial upload committed a dirty flag for a full re-upload;
        // the region commit leaves that notification untouched.
        cache.dirty.clear();
        cache.region(Region { id: 7, x: 0, y: 0, width: 1, height: 1, rgba: vec![5; 4] }).unwrap();
        cache.commit();
        assert!(!cache.dirty.contains(&7), "region is not a re-upload");

        // Multiple staged patches apply in order; last wins.
        cache.region(Region { id: 7, x: 0, y: 0, width: 1, height: 1, rgba: vec![1, 1, 1, 1] }).unwrap();
        cache.region(Region { id: 7, x: 0, y: 0, width: 1, height: 1, rgba: vec![9, 9, 9, 9] }).unwrap();
        cache.commit();
        assert_eq!(cache.ready[&7].rgba[..4], [9, 9, 9, 9]);
        assert_eq!(cache.regions.len(), 4);
        assert_eq!(cache.regions[2].rgba, [1, 1, 1, 1]);
        assert_eq!(cache.regions[3].rgba, [9, 9, 9, 9]);
    }

    /// Every invalid region is refused without mutating state; pending
    /// definitions/deletions win over staged patches.
    #[test]
    fn region_rejects_and_pending_definitions_win() {
        let mut cache = TextureCache::default();
        cache.begin(7, Texture::new(2, 1, 9).unwrap());
        cache.append(7, 0, &[42; 8]).unwrap();
        cache.commit();
        assert!(cache.region(Region { id: 8, x: 0, y: 0, width: 1, height: 1, rgba: vec![0; 4] }).is_err(), "unknown id");
        assert!(cache.region(Region { id: 7, x: 2, y: 0, width: 1, height: 1, rgba: vec![0; 4] }).is_err(), "out of bounds");
        assert!(cache.region(Region { id: 7, x: 0, y: 0, width: 1, height: 1, rgba: vec![0; 8] }).is_err(), "bad length");
        assert!(cache.region(Region { id: 0, x: 0, y: 0, width: 1, height: 1, rgba: vec![0; 4] }).is_err(), "zero id");
        // A pending full definition refuses staged patches.
        cache.begin(7, Texture::new(2, 1, 9).unwrap());
        assert!(cache.region(Region { id: 7, x: 0, y: 0, width: 1, height: 1, rgba: vec![0; 4] }).is_err(), "pending definition wins");
        // And staged patches are dropped when a definition/delete lands later.
        let mut cache2 = TextureCache::default();
        cache2.begin(7, Texture::new(2, 1, 9).unwrap());
        cache2.append(7, 0, &[42; 8]).unwrap();
        cache2.commit();
        cache2.region(Region { id: 7, x: 0, y: 0, width: 1, height: 1, rgba: vec![7; 4] }).unwrap();
        cache2.begin(7, Texture::new(2, 1, 9).unwrap());
        cache2.append(7, 0, &[3; 8]).unwrap();
        cache2.commit();
        assert_eq!(cache2.ready[&7].rgba, [3; 8], "full replacement wins over the staged patch");
        assert!(cache2.regions.is_empty(), "staged patch did not leak into notifications");
        // A delete after a staged patch retires the target and emits no region.
        let mut cache3 = TextureCache::default();
        cache3.begin(7, Texture::new(2, 1, 9).unwrap());
        cache3.append(7, 0, &[42; 8]).unwrap();
        cache3.commit();
        cache3.region(Region { id: 7, x: 0, y: 0, width: 1, height: 1, rgba: vec![7; 4] }).unwrap();
        cache3.delete(7);
        cache3.commit();
        assert!(!cache3.ready.contains_key(&7), "deleted target is gone");
        assert!(cache3.regions.is_empty(), "no region notification for a deleted texture");
    }

    #[test]
    fn uploaded_textures_release_their_cpu_pixels_and_still_take_regions() {
        let mut cache = TextureCache::default();
        upload(&mut cache, 7, 9);
        upload(&mut cache, 8, 9);
        cache.commit();
        let full = cache.ready[&7].byte_len();
        // Only 7 is on the GPU: 8's pixels stay for its pending upload.
        // Reports the allocation actually freed (capacity, at least the pixel bytes).
        assert!(cache.release_uploaded(|id| id == 7) >= full);
        assert!(cache.ready[&7].rgba.is_empty() && cache.ready[&8].rgba.len() == full);
        assert_eq!(cache.release_uploaded(|id| id == 7), 0, "nothing left to free");
        // A region against a released texture still validates and reaches the GPU patch list.
        let region = Region { id: 7, x: 0, y: 0, width: 1, height: 1, rgba: vec![1, 2, 3, 4] };
        cache.region(region.clone()).unwrap();
        cache.commit();
        assert_eq!(cache.regions, [region]);
        assert!(cache.ready[&7].rgba.is_empty());
    }

    #[test]
    fn chunked_texture_is_published_only_when_the_frame_finishes() {
        let mut cache = TextureCache::default();
        cache.begin(7, Texture::new(2, 1, 9).unwrap());
        cache.append(7, 0, &[255, 0, 128, 255]).unwrap();
        assert!(!cache.ready.contains_key(&7));
        cache.append(7, 4, &[0, 255, 0, 0]).unwrap();
        assert!(!cache.ready.contains_key(&7));
        cache.commit();
        assert_eq!(cache.ready[&7].rgba, [255, 0, 128, 255, 0, 255, 0, 0]);
        assert_eq!(cache.ready[&7].flags, 9);
        assert!(cache.dirty.remove(&7));
        cache.commit();
        assert!(cache.dirty.is_empty());
    }

    #[test]
    fn incomplete_or_bad_replacements_keep_the_previous_texture() {
        let mut cache = TextureCache::default();
        upload(&mut cache, 7, 42);
        cache.commit();
        cache.dirty.clear();
        cache.begin(7, Texture::new(2, 2, 0).unwrap());
        cache.append(7, 0, &[0; 4]).unwrap();
        cache.commit();
        assert_eq!(cache.ready[&7].rgba, [42; 4]);
        assert!(cache.dirty.is_empty());
        cache.begin(7, Texture::new(1, 1, 0).unwrap());
        assert!(cache.append(7, 1, &[0; 4]).is_err());
        assert!(cache.append(7, 0, &[0; 4]).is_err());
        cache.commit();
        assert_eq!(cache.ready[&7].rgba, [42; 4]);
    }

    #[test]
    fn replacement_deletion_and_id_reuse_are_atomic() {
        let mut cache = TextureCache::default();
        upload(&mut cache, 7, 42);
        cache.commit();
        upload(&mut cache, 7, 84);
        assert_eq!(cache.ready[&7].rgba, [42; 4]);
        cache.commit();
        assert_eq!(cache.ready[&7].rgba, [84; 4]);
        cache.delete(7);
        assert!(cache.ready.contains_key(&7));
        cache.commit();
        assert!(!cache.ready.contains_key(&7));
        cache.delete(7);
        upload(&mut cache, 7, 126);
        cache.commit();
        assert_eq!(cache.ready[&7].rgba, [126; 4]);
    }

    #[test]
    fn rejects_oversized_unknown_and_overlapping_chunks() {
        let mut cache = TextureCache::default();
        assert!(cache.append(7, 0, &[0; 4]).is_err());
        cache.begin(7, Texture::new(1, 1, 0).unwrap());
        assert!(cache.append(7, 0, &[0; 5]).is_err());
        cache.begin(7, Texture::new(1, 1, 0).unwrap());
        cache.append(7, 0, &[0; 2]).unwrap();
        assert!(cache.append(7, 0, &[0; 2]).is_err());
        cache.commit();
        assert!(cache.ready.is_empty());
    }

    #[test]
    fn large_textures_span_multiple_feed_batches() {
        let mut cache = TextureCache::default();
        cache.begin(1, Texture::new(1024, 1024, 0).unwrap());
        let chunk = vec![123; CHUNK_BYTES];
        for offset in (0..4 * CHUNK_BYTES).step_by(CHUNK_BYTES) {
            cache.append(1, offset as u32, &chunk).unwrap();
        }
        cache.commit();
        assert_eq!(cache.ready[&1].rgba.len(), 4 * CHUNK_BYTES);
        assert!(cache.ready[&1].rgba.iter().all(|&byte| byte == 123));
    }

    #[test]
    fn dimensions_and_sampler_flags_are_bounded() {
        for (w, h) in [(0, 1), (1, 0), (MAX_SIDE + 1, 1), (u32::MAX, u32::MAX)] {
            assert!(Texture::new(w, h, 0).is_err());
        }
        for flags in [12, 48, 256, u32::MAX] {
            assert!(Texture::new(1, 1, flags).is_err());
        }
        assert_eq!(Texture::new(MAX_SIDE, MAX_SIDE, 0).unwrap().byte_len(), MAX_BYTES);
        assert!(Texture::new(1, 1, FLAG_MIPMAP | FLAG_MIP_LINEAR).is_ok());
        let nearest = sampler(0);
        assert_eq!(nearest.address_mode_u, wgpu::AddressMode::Repeat);
        assert_eq!(nearest.min_filter, wgpu::FilterMode::Nearest);
        assert_eq!(nearest.mipmap_filter, wgpu::MipmapFilterMode::Nearest);
        let mixed = sampler(1 | 2 | (1 << 2) | (2 << 4));
        assert_eq!(mixed.address_mode_u, wgpu::AddressMode::ClampToEdge);
        assert_eq!(mixed.address_mode_v, wgpu::AddressMode::MirrorRepeat);
        assert_eq!(mixed.mag_filter, wgpu::FilterMode::Linear);
        assert_eq!(mixed.min_filter, wgpu::FilterMode::Linear);
        assert_eq!(sampler(FLAG_MIPMAP | FLAG_MIP_LINEAR).mipmap_filter, wgpu::MipmapFilterMode::Linear);
    }
}

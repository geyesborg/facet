//! Native GUI command transport + retained renderer data.
//!
//! The Java side publishes `GuiDraw`/`GuiClear` records (tags 37/38) that mirror
//! the captured fixed-function state verbatim; this module owns the typed
//! commands, validation, GL->wgpu math, and the uniform layout consumed by
//! `gui_renderer.rs`/`gui.wgsl`. No GL calls live here.

use glam::{Mat3, Mat4, Vec4};

// Vertex/draw flags.
pub const NORMALIZE: u32 = 1;
pub const RESCALE: u32 = 2;
pub const FLAT: u32 = 4;
pub const SCISSOR: u32 = 8;

// Texture stage flags.
pub const TEXTURE_ENABLED: u32 = 1;
/// Stage output is RGB (otherwise RGBA; readback is always RGBA).
pub const TEXTURE_RGB: u32 = 2;
/// Vanilla enchant-glint sweeps: Java normalised the matrix's x translation
/// to zero and we replay it on our own clock (3 s pass A, ~4.9 s pass B), so
/// a GUI showing enchanted items can stay "still" while the glint runs.
pub const GLINT_A: u32 = 4;
pub const GLINT_B: u32 = 8;

pub const MAX_STAGES: usize = 3;

/// The x translation a flagged stage's sweep should have at `clock_ms`:
/// vanilla's scale(8)*translate(t,0,0)*rotate ends up translating by the
/// period fraction (3 s forward for GLINT_A, ~4.9 s back for GLINT_B).
pub(crate) fn glint_tx(pass_b: bool, clock_ms: u64) -> f32 {
    if pass_b {
        -((clock_ms % 4873) as f32 / 4873.0)
    } else {
        (clock_ms % 3000) as f32 / 3000.0
    }
}

/// Milliseconds driving Java-deferred texture animation; any epoch works
/// since the sweeps are periodic.
pub(crate) fn anim_clock_ms() -> u64 {
    static EPOCH: std::sync::OnceLock<std::time::Instant> = std::sync::OnceLock::new();
    EPOCH.get_or_init(std::time::Instant::now).elapsed().as_millis() as u64
}
pub const MAX_FB: u32 = 1 << 20;

const IDENTITY: [f32; 16] = [
    1.0, 0.0, 0.0, 0.0,
    0.0, 1.0, 0.0, 0.0,
    0.0, 0.0, 1.0, 0.0,
    0.0, 0.0, 0.0, 1.0,
];

#[derive(Clone, Debug, PartialEq)]
pub struct TextureStage {
    pub texture: u32, pub sampler: u32, pub flags: u32,
    pub matrix: [f32; 16], pub coords: [f32; 4],
    pub mode: u32, pub combine_rgb: u32, pub combine_alpha: u32,
    pub source_rgb: [u32; 3], pub source_alpha: [u32; 3],
    pub operand_rgb: [u32; 3], pub operand_alpha: [u32; 3],
    pub rgb_scale: u32, pub alpha_scale: u32, pub color: [f32; 4],
}

impl Default for TextureStage {
    fn default() -> Self {
        Self {
            texture: 0, sampler: 0, flags: 0,
            matrix: IDENTITY, coords: [0.0, 0.0, 0.0, 1.0],
            mode: 8448, combine_rgb: 8448, combine_alpha: 8448,
            source_rgb: [5890, 34168, 34166], source_alpha: [5890, 34168, 34166],
            operand_rgb: [768, 768, 770], operand_alpha: [770, 770, 770],
            rgb_scale: 1, alpha_scale: 1, color: [0.0; 4],
        }
    }
}

impl TextureStage {
    pub fn enabled(&self) -> bool {
        self.flags & TEXTURE_ENABLED != 0
    }

    pub fn valid(&self) -> bool {
        let flags = self.flags & !(TEXTURE_ENABLED | TEXTURE_RGB | GLINT_A | GLINT_B);
        // An enabled stage with texture 0 binds the white fallback rather than
        // rejecting the draw — GL treats an enabled unit with nothing bound as
        // undefined sampling, and the lightmap unit can legitimately arrive
        // here when its bind bypassed the mirror.
        if flags != 0 {
            return false;
        }
        // Filter, wrap and the mipmap bits (6: mipmapped, 7: linear between
        // levels) — a mod drawing atlas sprites in a GUI keeps the atlas's
        // mipmapped filter (vanilla's item renderer switches it off first).
        let sampler = self.sampler;
        if sampler > 255 || (sampler >> 4) & 3 == 3 || (sampler >> 2) & 3 == 3 {
            return false;
        }
        if !matches!(self.mode, 8448 | 7681 | 8449 | 3042 | 260 | 34160) {
            return false;
        }
        {
            let rgb = matches!(self.combine_rgb, 7681 | 8448 | 260 | 34164 | 34165 | 34023 | 34478 | 34479);
            let alpha = matches!(self.combine_alpha, 7681 | 8448 | 260 | 34164 | 34165 | 34023);
            if !rgb || !alpha {
                return false;
            }
            let sources = |s: &[u32; 3]| s.iter().all(|v| matches!(*v, 5890 | 34166 | 34167 | 34168 | 33984..=33986));
            if !sources(&self.source_rgb) || !sources(&self.source_alpha) {
                return false;
            }
            if !self.operand_rgb.iter().all(|v| matches!(*v, 768..=771)) {
                return false;
            }
            if !self.operand_alpha.iter().all(|v| matches!(*v, 770 | 771)) {
                return false;
            }
            if !matches!(self.rgb_scale, 1 | 2 | 4) || !matches!(self.alpha_scale, 1 | 2 | 4) {
                return false;
            }
        }
        self.matrix.iter().chain(self.coords.iter()).all(|v| v.is_finite())
            && self.color.iter().all(|v| v.is_finite())
    }
}

#[derive(Clone, Debug, PartialEq)]
pub struct Draw {
    pub mesh: u32, pub flags: u32, pub framebuffer: [u32; 2],
    pub viewport: [i32; 4], pub scissor: [i32; 4], pub depth_range: [f32; 2],
    pub projection: [f32; 16], pub modelview: [f32; 16],
    pub color: [f32; 4], pub normal: [f32; 4],
    pub light0: [f32; 4], pub light1: [f32; 4],
    pub diffuse0: [f32; 4], pub diffuse1: [f32; 4],
    pub ambient: [f32; 4], pub emission: [f32; 4],
    pub state: crate::entity_state::DrawState,
    pub stages: [TextureStage; MAX_STAGES],
}

impl Default for Draw {
    fn default() -> Self {
        Self {
            mesh: 0, flags: 0, framebuffer: [1, 1],
            viewport: [0, 0, 1, 1], scissor: [0; 4], depth_range: [0.0, 1.0],
            projection: IDENTITY, modelview: IDENTITY,
            color: [1.0; 4], normal: [0.0, 0.0, 1.0, 0.0],
            light0: [0.0; 4], light1: [0.0; 4],
            diffuse0: [0.0; 4], diffuse1: [0.0; 4],
            ambient: [0.0; 4], emission: [0.0; 4],
            state: crate::entity_state::DrawState { flags: 0, ..Default::default() },
            stages: Default::default(),
        }
    }
}

impl Draw {
    pub fn lighting_enabled(&self) -> bool {
        self.state.flags & crate::entity_state::LIGHTING != 0
    }

    pub fn valid(&self) -> bool {
        self.mesh != 0 && self.valid_body()
    }

    /// Everything `valid` checks except the mesh handle: meshless draw bodies
    /// (text, particles, rects, panorama) arrive with `mesh` 0 — their quads
    /// are generated/expanded natively instead.
    pub fn valid_body(&self) -> bool {
        if self.flags & !0xF != 0
            || self.framebuffer[0] < 1 || self.framebuffer[0] > MAX_FB
            || self.framebuffer[1] < 1 || self.framebuffer[1] > MAX_FB
            || self.viewport[2] < 0 || self.viewport[3] < 0
            || self.scissor[2] < 0 || self.scissor[3] < 0
        {
            return false;
        }
        let mut floats = self.depth_range.iter()
            .chain(self.projection.iter()).chain(self.modelview.iter())
            .chain(self.color.iter()).chain(self.normal.iter())
            .chain(self.light0.iter()).chain(self.light1.iter())
            .chain(self.diffuse0.iter()).chain(self.diffuse1.iter())
            .chain(self.ambient.iter()).chain(self.emission.iter());
        if !floats.all(|v| v.is_finite())
            || !(0.0..=1.0).contains(&self.depth_range[0])
            || !(0.0..=1.0).contains(&self.depth_range[1])
        {
            return false;
        }
        // Affine model-view: bottom row must be the homogeneous row.
        let m = Mat4::from_cols_array(&self.modelview);
        if m.row(3) != Vec4::new(0.0, 0.0, 0.0, 1.0) {
            return false;
        }
        if !self.state.valid() || self.state.flags & crate::entity_state::FOG != 0 {
            return false;
        }
        // Lighting is supported only for directional lights (w == 0).
        if self.lighting_enabled() && (self.light0[3] != 0.0 || self.light1[3] != 0.0) {
            return false;
        }
        self.stages.iter().all(TextureStage::valid)
            // One shared blend constant across GL's separate RGB/alpha factors:
            // a constant-color RGB factor can't share with a constant-alpha factor.
            && !(self.state.flags & crate::entity_state::BLEND != 0
                && self.state.blend[..2].iter().any(|f| matches!(*f, 32769 | 32770))
                && self.state.blend[..2].iter().any(|f| matches!(*f, 32771 | 32772)))
    }

    /// FNV-1a over every wire-meaningful field — an interning key only; hits
    /// are content-verified by the caller, so a collision costs a miss, never
    /// a substituted draw.
    pub fn fingerprint(&self) -> u64 {
        let mut h = 0xcbf29ce484222325u64;
        let mut mix = |w: u32| h = (h ^ w as u64).wrapping_mul(0x100000001b3);
        mix(self.mesh);
        mix(self.flags);
        for &w in &self.framebuffer { mix(w); }
        for &w in &self.viewport { mix(w as u32); }
        for &w in &self.scissor { mix(w as u32); }
        for w in self.depth_range.iter().chain(&self.projection).chain(&self.modelview)
            .chain(&self.color).chain(&self.normal).chain(&self.light0).chain(&self.light1)
            .chain(&self.diffuse0).chain(&self.diffuse1).chain(&self.ambient).chain(&self.emission)
        {
            mix(w.to_bits());
        }
        mix(self.state.flags);
        mix(self.state.depth);
        mix(self.state.alpha_func);
        mix(self.state.alpha_ref.to_bits());
        for &w in &self.state.blend { mix(w); }
        for w in self.state.blend_color.iter().chain(&self.state.polygon_offset) { mix(w.to_bits()); }
        for s in &self.stages {
            mix(s.texture);
            mix(s.sampler);
            mix(s.flags);
            mix(s.mode);
            mix(s.combine_rgb);
            mix(s.combine_alpha);
            mix(s.rgb_scale);
            mix(s.alpha_scale);
            for &w in s.source_rgb.iter().chain(&s.source_alpha)
                .chain(&s.operand_rgb).chain(&s.operand_alpha)
            {
                mix(w);
            }
            for w in s.matrix.iter().chain(&s.coords).chain(&s.color) { mix(w.to_bits()); }
        }
        h
    }

    /// Inverse-transpose normal matrix; identity when lighting is off.
    /// `None` = singular matrix with lighting enabled (caller skips the draw).
    pub fn normal_matrix(&self) -> Option<(Mat3, f32)> {
        if !self.lighting_enabled() {
            return Some((Mat3::IDENTITY, 1.0));
        }
        let mv = Mat3::from_mat4(Mat4::from_cols_array(&self.modelview));
        if mv.determinant() == 0.0 {
            return None;
        }
        let normal = mv.inverse().transpose();
        if !normal.to_cols_array().iter().all(|v| v.is_finite()) {
            return None;
        }
        // Third row of inverse(modelview) = third column of the normal matrix.
        let rescale = 1.0 / normal.z_axis.length();
        rescale.is_finite().then_some((normal, rescale))
    }
}

#[derive(Clone, Debug)]
pub struct Clear {
    pub mask: u32, pub color_mask: u32, pub depth_write: bool,
    pub framebuffer: [u32; 2], pub scissor_enabled: bool, pub scissor: [i32; 4],
    pub color: [f32; 4], pub depth: f32,
}

impl Clear {
    pub fn valid(&self) -> bool {
        self.mask & !0x4100 == 0
            && self.color_mask <= 15
            && self.framebuffer[0] >= 1 && self.framebuffer[0] <= MAX_FB
            && self.framebuffer[1] >= 1 && self.framebuffer[1] <= MAX_FB
            && self.scissor[2] >= 0 && self.scissor[3] >= 0
            && self.color.iter().all(|v| v.is_finite())
            && (0.0..=1.0).contains(&self.depth)
    }
}

#[derive(Clone, Debug)]
pub enum Command {
    Draw(std::rc::Rc<Draw>),
    /// Semantic glyph run (tag 46): the draw body supplies the same captured
    /// fixed-function state as `Draw`; `glyphs` expands on-GPU against the
    /// uploaded font metrics instead of CPU-regenerated quad meshes.
    Text(std::rc::Rc<Draw>, std::rc::Rc<Vec<crate::gui_text::Glyph>>),
    Clear(Clear),
}

impl Command {
    pub fn valid(&self) -> bool {
        match self {
            Self::Draw(draw) => draw.valid(),
            Self::Text(draw, _) => draw.valid_body(),
            Self::Clear(clear) => clear.valid(),
        }
    }
}

/// GL clip -> wgpu clip conversion preserving the clip planes:
/// `n <= f` maps `z' = (w - z) / 2` (reverse depth, near=1, far=0);
/// `n > f` maps `z' = (w + z) / 2`. The depth range is applied through the
/// native viewport, never folded into the matrix.
pub fn z_convert(projection: &Mat4, near: f32, far: f32) -> (Mat4, [f32; 2]) {
    let sign = if near <= far { -1.0 } else { 1.0 };
    let convert = Mat4::from_cols(
        Vec4::X, Vec4::Y,
        Vec4::new(0.0, 0.0, sign * 0.5, 0.0),
        Vec4::new(0.0, 0.0, 0.5, 1.0),
    );
    let range = if near <= far { [1.0 - far, 1.0 - near] } else { [1.0 - near, 1.0 - far] };
    (convert * *projection, range)
}

/// XY viewport mapping applied after the projection, in framebuffer units:
/// `sx = vpw / fbw`, `tx = (2 vpx + vpw) / fbw - 1`.
pub fn xy_viewport(fb: [u32; 2], viewport: [i32; 4]) -> Mat4 {
    let fbw = fb[0] as f64;
    let fbh = fb[1] as f64;
    let vpx = viewport[0] as f64;
    let vpy = viewport[1] as f64;
    let vpw = viewport[2] as f64;
    let vph = viewport[3] as f64;
    Mat4::from_cols(
        Vec4::new((vpw / fbw) as f32, 0.0, 0.0, 0.0),
        Vec4::new(0.0, (vph / fbh) as f32, 0.0, 0.0),
        Vec4::new(0.0, 0.0, 1.0, 0.0),
        Vec4::new(((2.0 * vpx + vpw) / fbw - 1.0) as f32,
            ((2.0 * vpy + vph) / fbh - 1.0) as f32, 0.0, 1.0),
    )
}

/// Effective clip rect in FBO pixels: FBO ∩ viewport ∩ (scissor if enabled),
/// bottom-left GL -> top-left raster bounds [left, top, right, bottom].
/// `None` = empty.
pub fn clip_rect(fb: [u32; 2], viewport: [i32; 4], scissor_on: bool, scissor: [i32; 4]) -> Option<[f32; 4]> {
    let [vx, vy, vw, vh] = viewport.map(f64::from);
    let mut l = 0.0f64.max(vx);
    let mut t = 0.0f64.max(fb[1] as f64 - (vy + vh));
    let mut r = (fb[0] as f64).min(vx + vw);
    let mut b = (fb[1] as f64).min(fb[1] as f64 - vy);
    if scissor_on {
        // GL scissor is bottom-left origin -> top-left raster.
        let sx = scissor[0] as f64;
        let sw = scissor[2] as f64;
        let sy = fb[1] as f64 - (scissor[1] as f64 + scissor[3] as f64);
        let sh = scissor[3] as f64;
        l = l.max(sx);
        t = t.max(sy);
        r = r.min(sx + sw);
        b = b.min(sy + sh);
    }
    if !(r > l && b > t) {
        return None;
    }
    Some([l as f32, t as f32, r as f32, b as f32])
}

#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
pub struct StageUniform {
    pub meta: [f32; 4],
    pub source_rgb: [f32; 4],
    pub source_alpha: [f32; 4],
    pub operands_rgb: [f32; 4],
    pub operands_alpha: [f32; 4],
    pub color: [f32; 4],
}

#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
pub struct GuiUniform {
    pub clip: [[f32; 4]; 4],
    pub normal_mat: [[f32; 4]; 4],
    pub texture_matrices: [[[f32; 4]; 4]; MAX_STAGES],
    pub current_coords: [[f32; 4]; MAX_STAGES],
    pub color: [f32; 4],
    pub current_normal: [f32; 4],
    pub params: [f32; 4],
    pub light0: [f32; 4], pub light1: [f32; 4],
    pub diffuse0: [f32; 4], pub diffuse1: [f32; 4],
    pub ambient: [f32; 4], pub emission: [f32; 4],
    pub stages: [StageUniform; MAX_STAGES],
    pub clip_rect: [f32; 4],
    /// glPolygonOffset(factor, units); only used by the fs_main_offset entry.
    pub polygon: [f32; 4],
    /// glDepthRange [min, max] in Vulkan's [0,1] depth convention, remapped in
    /// the vertex stage so draws never touch the render-pass viewport.
    pub depth_range: [f32; 4],
}

const _: () = assert!(size_of::<GuiUniform>() == 848);

#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
pub struct ClearUniform {
    pub color: [f32; 4],
    pub clip_rect: [f32; 4],
    pub params: [f32; 4],
}

const _: () = assert!(size_of::<ClearUniform>() == 48);

#[cfg(test)]
mod tests {
    use super::*;

    fn draw() -> Draw {
        Draw { mesh: 7, ..Draw::default() }
    }

    #[test]
    fn draw_validation_rejects_bad_states() {
        let mut d = draw();
        assert!(d.valid());
        let mut bad = draw();
        bad.flags = 16;
        assert!(!bad.valid(), "flags beyond the supported mask");
        bad = draw();
        bad.mesh = 0;
        assert!(!bad.valid(), "mesh is required");
        d = draw();
        d.framebuffer = [0, 1];
        assert!(!d.valid(), "framebuffer must be nonzero");
        d = draw();
        d.viewport[2] = -1;
        assert!(!d.valid(), "negative viewport");
        d = draw();
        d.modelview[15] = 0.5;
        assert!(!d.valid(), "non-affine model-view");
        d = draw();
        d.color[0] = f32::NAN;
        assert!(!d.valid(), "nonfinite color");
        d = draw();
        d.state.flags |= crate::entity_state::FOG;
        assert!(!d.valid(), "FOG unsupported");
        d = draw();
        d.state.flags = crate::entity_state::LIGHTING;
        d.light0[3] = 1.0;
        assert!(!d.valid(), "point light unsupported");
        let mut stage = TextureStage { flags: TEXTURE_ENABLED, texture: 0, ..Default::default() };
        assert!(stage.valid(), "enabled stage with texture 0 binds white");
        stage.texture = 7;
        assert!(stage.valid());
        stage.combine_rgb = 0;
        stage.mode = 34160;
        assert!(!stage.valid(), "bad combine mode");
    }

    #[test]
    fn z_convert_reverses_depth_and_maps_range() {
        let projection = Mat4::IDENTITY;
        let (m, range) = z_convert(&projection, 0.0, 1.0);
        let p = m * Vec4::new(0.0, 0.0, 0.5, 1.0);
        assert!((p.z - (1.0 - 0.5) / 2.0).abs() < 1e-6, "n<=f: z'=(w-z)/2");
        assert_eq!(range, [0.0, 1.0]);
        let (_, range) = z_convert(&projection, 1.0, 0.0);
        assert_eq!(range, [0.0, 1.0], "n>f swaps the mapped range");
        let (m, _) = z_convert(&projection, 1.0, 0.0);
        let p = m * Vec4::new(0.0, 0.0, 0.5, 1.0);
        assert!((p.z - (1.0 + 0.5) / 2.0).abs() < 1e-6, "n>f: z'=(w+z)/2");
    }

    #[test]
    fn glint_flags_replay_the_sweep_and_stay_valid() {
        let mut d = draw();
        d.stages[0].flags |= GLINT_A;
        d.stages[1].flags |= GLINT_B;
        assert!(d.valid_body());
        // A is the 3 s pass sweeping +x; B the ~4.9 s pass sweeping -x.
        assert!((glint_tx(false, 1500) - 0.5).abs() < 1e-6);
        assert!((glint_tx(true, 4873 * 3 / 4) + 0.75).abs() < 1e-3);
    }

    #[test]
    fn mipmapped_samplers_are_valid_stages() {
        // A mod drawing atlas sprites in a GUI keeps the atlas's mipmapped
        // filter (bits 6/7); out-of-range bits and wrap mode 3 stay invalid.
        let mut d = draw();
        d.stages[0].sampler = 192;
        assert!(d.valid_body());
        d.stages[0].sampler = 256;
        assert!(!d.valid_body());
        d.stages[0].sampler = 192 | 3 << 2;
        assert!(!d.valid_body());
    }

    #[test]
    fn clip_rect_intersects_fbo_and_scissor() {
        assert_eq!(clip_rect([4, 4], [0, 0, 4, 4], false, [0; 4]), Some([0.0, 0.0, 4.0, 4.0]));
        // Scissor GL (0,0) bottom-left = bottom-left raster half.
        assert_eq!(clip_rect([4, 4], [0, 0, 4, 4], true, [0, 0, 2, 2]), Some([0.0, 2.0, 2.0, 4.0]));
        assert_eq!(clip_rect([4, 4], [0, 0, 4, 4], true, [0, 0, 0, 0]), None, "empty scissor");
    }

    #[test]
    fn xy_viewport_scales_and_translates() {
        let m = xy_viewport([8, 4], [1, 0, 6, 4]);
        let p = m * Vec4::new(0.0, 0.0, 0.0, 1.0);
        assert!((p.x - ((2.0 + 6.0) / 8.0 - 1.0)).abs() < 1e-6);
        assert!((p.y - ((0.0 + 4.0) / 4.0 - 1.0)).abs() < 1e-6);
        let p = m * Vec4::new(1.0, 0.0, 0.0, 1.0);
        assert!((p.x - ((6.0 / 8.0) + ((2.0 + 6.0) / 8.0 - 1.0))).abs() < 1e-6);
    }

    #[test]
    fn normal_matrix_rescale() {
        let mut d = draw();
        d.state.flags = crate::entity_state::LIGHTING;
        d.modelview = Mat4::from_scale(glam::Vec3::splat(2.0)).to_cols_array();
        let (_, rescale) = d.normal_matrix().unwrap();
        assert!((rescale - 2.0).abs() < 1e-6, "undo inverse-transpose scale 1/2");
        d.modelview = (Mat4::from_scale(glam::Vec3::new(2.0, 3.0, 4.0))
            * Mat4::from_rotation_y(std::f32::consts::FRAC_PI_2)).to_cols_array();
        assert!((d.normal_matrix().unwrap().1 - 2.0).abs() < 1e-6, "third row, not third column, of inverse");
        d.modelview = Mat4::from_cols_array(&d.modelview).to_cols_array();
        d.modelview[0] = 0.0; // force singular
        d.modelview[5] = 0.0;
        d.modelview[10] = 0.0;
        assert!(d.normal_matrix().is_none(), "singular matrix rejected");
    }
}

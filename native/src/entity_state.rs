use glam::Mat4;
#[cfg(test)]
use glam::Mat3;

pub const CULL: u32 = 1;
pub const DEPTH_TEST: u32 = 2;
pub const DEPTH_WRITE: u32 = 4;
pub const BLEND: u32 = 8;
pub const LIGHTING: u32 = 16;
pub const ALPHA_TEST: u32 = 32;
pub const FRONT_CW: u32 = 64;
pub const CULL_FRONT: u32 = 128;
pub const CULL_BOTH: u32 = 256;
pub const COLOR_WRITE_OFF: u32 = 15 << 9;
/// GL_FOG enabled at capture: uniform-only, never part of the pipeline key.
pub const FOG: u32 = 1 << 13;
/// GL_POLYGON_OFFSET_FILL enabled at capture: biases depth like glPolygonOffset.
pub const POLYGON_OFFSET: u32 = 1 << 14;
/// GL_POLYGON_OFFSET_LINE / GL_POLYGON_OFFSET_POINT enabled at capture.
pub const POLYGON_OFFSET_LINE: u32 = 1 << 15;
pub const POLYGON_OFFSET_POINT: u32 = 1 << 16;
/// Any polygon-offset mode enabled — factor/units are shared across modes.
pub const POLYGON_OFFSET_ANY: u32 = POLYGON_OFFSET | POLYGON_OFFSET_LINE | POLYGON_OFFSET_POINT;
/// RenderGlobal.renderEntityOutline replay — the call renders into the outline
/// mask, not the scene. Never part of the pipeline key.
pub const OUTLINE: u32 = 1 << 17;
/// First-person hand pass: drawn with the hand projection, depth-forward.
pub const HAND: u32 = 1 << 18;

pub fn standard_lights(view: Mat4) -> [[f32; 4]; 2] {
    [glam::Vec3::new(0.2, 1.0, -0.7), glam::Vec3::new(-0.2, 1.0, 0.7)]
        .map(|direction| view.transform_vector3(direction).normalize_or_zero().extend(0.0).to_array())
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct DrawState {
    pub flags: u32,
    pub depth: u32,
    pub blend: [u32; 6],
    pub alpha_func: u32,
    pub alpha_ref: f32,
    pub blend_color: [f32; 4],
    /// glPolygonOffset(factor, units) — applied via fragment depth output.
    pub polygon_offset: [f32; 2],
}

impl Default for DrawState {
    fn default() -> Self {
        Self {
            flags: DEPTH_TEST | DEPTH_WRITE | LIGHTING | ALPHA_TEST | FOG,
            depth: 515,
            blend: [770, 771, 1, 0, 32774, 32774],
            alpha_func: 516,
            alpha_ref: 0.1,
            blend_color: [0.0; 4],
            polygon_offset: [0.0; 2],
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct PipelineKey {
    pub flags: u32,
    pub depth: u32,
    pub blend: [u32; 6],
}

impl DrawState {
    pub fn valid(self) -> bool {
        self.flags & !(511 | COLOR_WRITE_OFF | FOG | POLYGON_OFFSET_ANY | OUTLINE | HAND) == 0 && (512..=519).contains(&self.depth) && (512..=519).contains(&self.alpha_func)
            && self.alpha_ref.is_finite() && (0.0..=1.0).contains(&self.alpha_ref)
            && self.blend_color.iter().all(|v| v.is_finite() && (0.0..=1.0).contains(v))
            && self.polygon_offset.iter().all(|v| v.is_finite() && v.abs() <= 1000.0)
            && self.blend[..4].iter().all(|v| matches!(v, 0 | 1 | 768..=776 | 32769..=32772))
            && self.blend[4..].iter().all(|v| matches!(v, 32774..=32776 | 32778 | 32779))
    }

    pub fn key(self) -> PipelineKey {
        PipelineKey {
            flags: self.flags & (CULL | DEPTH_TEST | DEPTH_WRITE | BLEND | FRONT_CW | CULL_FRONT | COLOR_WRITE_OFF | POLYGON_OFFSET_ANY),
            depth: if self.flags & DEPTH_TEST != 0 { self.depth } else { 519 },
            blend: if self.flags & BLEND != 0 { self.blend } else { [0; 6] },
        }
    }

    pub fn material(self) -> [f32; 4] {
        [
            if self.flags & LIGHTING != 0 { 1.0 } else { 0.0 },
            if self.flags & ALPHA_TEST != 0 { self.alpha_func.saturating_sub(512) as f32 } else { 7.0 },
            self.alpha_ref,
            if self.flags & FOG != 0 { 1.0 } else { 0.0 },
        ]
    }

    pub fn blend_constant(self) -> wgpu::Color {
        let mut color = self.blend_color;
        if self.blend[..2].iter().any(|factor| matches!(factor, 32771 | 32772)) {
            color = [color[3]; 4];
        }
        let [r, g, b, a] = color.map(f64::from);
        wgpu::Color { r, g, b, a }
    }
}

#[cfg(test)]
pub fn normal_matrix(modelview: Mat4) -> Option<Mat4> {
    let linear = Mat3::from_mat4(modelview);
    let determinant = linear.determinant();
    if !determinant.is_finite() || determinant.abs() < 1e-12 {
        return None;
    }
    Some(Mat4::from_mat3(linear.inverse().transpose()))
}

pub fn draw_capacity(required: usize, stride: u64, limit: u64) -> Option<u64> {
    let bytes = (required.max(1) as u64).checked_mul(stride)?;
    if bytes > limit || bytes > u64::from(u32::MAX) {
        return None;
    }
    Some(bytes.checked_next_power_of_two()?.min(limit).min(u64::from(u32::MAX)))
}

pub fn depth_compare(gl: u32) -> wgpu::CompareFunction {
    match gl {
        512 => wgpu::CompareFunction::Never,
        513 => wgpu::CompareFunction::Greater,
        514 => wgpu::CompareFunction::Equal,
        515 => wgpu::CompareFunction::GreaterEqual,
        516 => wgpu::CompareFunction::Less,
        517 => wgpu::CompareFunction::NotEqual,
        518 => wgpu::CompareFunction::LessEqual,
        _ => wgpu::CompareFunction::Always,
    }
}

fn factor(gl: u32) -> wgpu::BlendFactor {
    match gl {
        0 => wgpu::BlendFactor::Zero,
        1 => wgpu::BlendFactor::One,
        768 => wgpu::BlendFactor::Src,
        769 => wgpu::BlendFactor::OneMinusSrc,
        770 => wgpu::BlendFactor::SrcAlpha,
        771 => wgpu::BlendFactor::OneMinusSrcAlpha,
        772 => wgpu::BlendFactor::DstAlpha,
        773 => wgpu::BlendFactor::OneMinusDstAlpha,
        774 => wgpu::BlendFactor::Dst,
        775 => wgpu::BlendFactor::OneMinusDst,
        776 => wgpu::BlendFactor::SrcAlphaSaturated,
        32769 | 32771 => wgpu::BlendFactor::Constant,
        32770 | 32772 => wgpu::BlendFactor::OneMinusConstant,
        _ => wgpu::BlendFactor::One,
    }
}

fn operation(gl: u32) -> wgpu::BlendOperation {
    match gl {
        32775 => wgpu::BlendOperation::Min,
        32776 => wgpu::BlendOperation::Max,
        32778 => wgpu::BlendOperation::Subtract,
        32779 => wgpu::BlendOperation::ReverseSubtract,
        _ => wgpu::BlendOperation::Add,
    }
}

pub fn blend_state(values: [u32; 6]) -> wgpu::BlendState {
    let component = |src, dst, op| wgpu::BlendComponent {
        src_factor: if matches!(op, 32775 | 32776) { wgpu::BlendFactor::One } else { factor(src) },
        dst_factor: if matches!(op, 32775 | 32776) { wgpu::BlendFactor::One } else { factor(dst) },
        operation: operation(op),
    };
    wgpu::BlendState {
        color: component(values[0], values[1], values[4]),
        alpha: component(values[2], values[3], values[5]),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use glam::Vec3;

    #[test]
    fn standard_lighting_rotates_with_the_capture_view_not_the_entity() {
        let shade = |normal: Vec3, lights: [[f32; 4]; 2]| {
            (0.4 + lights.iter().map(|v| normal.dot(Vec3::new(v[0], v[1], v[2])).max(0.0) * 0.6).sum::<f32>()).min(1.0)
        };
        for normal in [Vec3::X, Vec3::Y, Vec3::Z, -Vec3::Y] {
            let expected = shade(normal, standard_lights(Mat4::IDENTITY));
            for yaw in [0.0f32, 85.0, 180.0, 270.0] {
                let view = Mat4::from_rotation_x(0.2) * Mat4::from_rotation_z(0.3) * Mat4::from_rotation_y(yaw.to_radians());
                assert!((shade(view.transform_vector3(normal), standard_lights(view)) - expected).abs() < 1e-6);
                assert_eq!(standard_lights(Mat4::from_translation(Vec3::splat(1000.0)) * view), standard_lights(view));
            }
        }
    }

    #[test]
    fn normals_remain_perpendicular_under_nonuniform_scale() {
        let matrix = Mat4::from_scale(Vec3::new(2.0, 1.0, 1.0));
        let normal = normal_matrix(matrix).unwrap().transform_vector3(Vec3::new(1.0, 1.0, 0.0)).normalize();
        let tangent = matrix.transform_vector3(Vec3::new(1.0, -1.0, 0.0));
        assert!(normal.dot(tangent).abs() < 1e-6);
        assert!(normal_matrix(Mat4::from_scale(Vec3::ZERO)).is_none());
    }

    #[test]
    fn draw_storage_grows_past_the_old_limit() {
        assert!(draw_capacity(1025, 256, 1 << 24).unwrap() >= 1025 * 256);
        assert!(draw_capacity(10000, 256, 1 << 24).unwrap() >= 10000 * 256);
        assert!(draw_capacity(usize::MAX, 256, 1 << 24).is_none());
        assert!(draw_capacity(1025, 256, 1024 * 256).is_none());
    }

    #[test]
    fn pipeline_state_preserves_blending_and_reverse_depth() {
        let mut state = DrawState::default();
        assert_eq!(state.key().flags & CULL, 0);
        assert_eq!(depth_compare(state.depth), wgpu::CompareFunction::GreaterEqual);
        state.flags |= BLEND;
        assert_ne!(state.key(), DrawState::default().key());
        assert_eq!(blend_state(state.blend).color.src_factor, wgpu::BlendFactor::SrcAlpha);
        state.flags &= !DEPTH_TEST;
        assert_eq!(depth_compare(state.key().depth), wgpu::CompareFunction::Always);
        state.flags &= !ALPHA_TEST;
        assert_eq!(state.material()[1], 7.0);
    }

    #[test]
    fn constant_alpha_is_broadcast_for_rgb_blending() {
        let mut state = DrawState { blend_color: [0.1, 0.2, 0.3, 0.75], ..Default::default() };
        state.blend[0] = 32769;
        assert_eq!(state.blend_constant().r, f64::from(0.1f32));
        state.blend[0] = 32771;
        assert_eq!(state.blend_constant(), wgpu::Color { r: 0.75, g: 0.75, b: 0.75, a: 0.75 });
    }

    #[test]
    fn color_masks_select_distinct_pipelines_without_changing_depth_state() {
        let opaque = DrawState::default();
        for disabled in 0..16 {
            let state = DrawState { flags: opaque.flags | (disabled << 9), ..opaque };
            assert!(state.valid());
            assert_eq!(state.key().flags & COLOR_WRITE_OFF, disabled << 9);
            assert_eq!(state.key().flags & (DEPTH_TEST | DEPTH_WRITE), DEPTH_TEST | DEPTH_WRITE);
        }
        assert!(!DrawState { flags: 1 << 20, ..opaque }.valid());
    }
}

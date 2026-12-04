use glam::{DVec3, Mat4, Vec3};

use crate::{FrameCamera, GlElement, GlList, ListCall, atlas::Rect, entity_state};

pub const ATLAS_TEXTURE: u32 = 0x8000_0000;
const MESH_BASE: u32 = 0x8000_0010;
pub const MAX_LAYERS: usize = 128;

#[derive(Clone, Copy, Debug)]
pub struct Fire {
    pub entity: u32,
    pub position: DVec3,
    pub width: f32,
    pub height: f32,
    pub bottom_offset: f32,
    pub view_yaw: f32,
    pub lightmap: [f32; 2],
}

impl Fire {
    pub fn layers(self) -> Option<usize> {
        if !self.position.is_finite() || !self.view_yaw.is_finite()
            || !self.bottom_offset.is_finite() || self.bottom_offset.abs() > 1024.0
            || !self.width.is_finite() || self.width <= 0.0 || self.width > 1024.0
            || !self.height.is_finite() || self.height <= 0.0 || self.height > 1024.0
            || self.lightmap.iter().any(|v| !v.is_finite())
        {
            return None;
        }
        let mut height = self.height / (self.width * 1.4);
        if height <= 0.0 {
            return Some(0);
        }
        for count in 1..=MAX_LAYERS {
            height -= 0.45;
            if height <= 0.0 {
                return Some(count);
            }
        }
        None
    }

    pub fn append_draws(self, camera: FrameCamera, calls: &mut Vec<std::rc::Rc<ListCall>>) -> Result<(), String> {
        let count = self.layers().ok_or_else(|| format!("entity {}: invalid fire dimensions", self.entity))?;
        let scale = self.width * 1.4;
        let depth = -0.3 + (self.height / scale).trunc() * 0.02;
        let root = camera.view
            * Mat4::from_translation((self.position - camera.eye).as_vec3())
            * Mat4::from_scale(Vec3::splat(scale))
            * Mat4::from_rotation_y(-self.view_yaw.to_radians())
            * Mat4::from_translation(Vec3::new(0.0, 0.0, depth));
        if !root.is_finite() {
            return Err(format!("entity {}: non-finite fire transform", self.entity));
        }
        let (mut width, mut bottom, mut z) = (1.0, self.bottom_offset, 0.0);
        for layer in 0..count {
            let modelview = root * Mat4::from_translation(Vec3::new(0.0, -bottom, z))
                * Mat4::from_scale(Vec3::new(width, 1.0, 1.0));
            calls.push(std::rc::Rc::new(ListCall {
                list: MESH_BASE + (layer % 2 * 2 + usize::from(layer / 2 % 2 == 0)) as u32,
                texture: ATLAS_TEXTURE, modelview: modelview.to_cols_array(), color: [1.0; 4], lightmap: self.lightmap,
                state: entity_state::DrawState {
                    flags: entity_state::CULL | entity_state::DEPTH_TEST | entity_state::DEPTH_WRITE | entity_state::ALPHA_TEST | entity_state::FOG,
                    ..Default::default()
                },
                ..Default::default()
            }));
            bottom -= 0.45;
            width *= 0.9;
            z += 0.03;
        }
        Ok(())
    }
}

pub fn is_mesh(id: u32) -> bool {
    (MESH_BASE..MESH_BASE + 4).contains(&id)
}

pub fn meshes(rects: [Rect; 2]) -> [GlList; 4] {
    std::array::from_fn(|i| {
        let rect = rects[i / 2];
        let (right, left) = if i % 2 == 1 { (rect.u0, rect.u1) } else { (rect.u1, rect.u0) };
        let mut bytes = Vec::with_capacity(128);
        for (position, uv) in [
            ([0.5, 0.0, 0.0], [right, rect.v1]),
            ([-0.5, 0.0, 0.0], [left, rect.v1]),
            ([-0.5, 1.4, 0.0], [left, rect.v0]),
            ([0.5, 1.4, 0.0], [right, rect.v0]),
        ] {
            for value in position.into_iter().chain(uv).chain([0.0, 0.0, -1.0]) {
                bytes.extend(value.to_le_bytes());
            }
        }
        GlList {
            id: MESH_BASE + i as u32, mode: 7, vertices: 4, stride: 32,
            elements: vec![
                GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
                GlElement { usage: 1, ty: 0, count: 3, offset: 20 },
            ], bytes,
        }
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    pub fn pig() -> Fire {
        Fire { entity: 42, position: DVec3::new(30_000_000.0, 65.0, 30_000_003.0),
            width: 0.9, height: 0.9, bottom_offset: 0.0, view_yaw: 0.0, lightmap: [240.0; 2] }
    }

    #[test]
    fn flame_layers_follow_vanilla_dimensions_spacing_and_sprite_order() {
        let fire = Fire { height: 3.0, width: 1.0, ..pig() };
        let camera = FrameCamera { eye: fire.position, ..Default::default() };
        let mut calls = Vec::new();
        fire.append_draws(camera, &mut calls).unwrap();
        assert_eq!(calls.len(), 5);
        assert_eq!(calls.iter().map(|c| c.list - MESH_BASE).collect::<Vec<_>>(), [1, 3, 0, 2, 1]);
        let a = Mat4::from_cols_array(&calls[0].modelview);
        let b = Mat4::from_cols_array(&calls[1].modelview);
        assert!((b.x_axis.length() / a.x_axis.length() - 0.9).abs() < 1e-6);
        assert!((b.w_axis.y - a.w_axis.y - 0.45 * 1.4).abs() < 1e-6);
        assert!((b.w_axis.z - a.w_axis.z + 0.03 * 1.4).abs() < 1e-6);
        assert!(calls.iter().all(|call| call.overlay == [0.0; 4] && call.state.flags & entity_state::LIGHTING == 0
            && call.state.flags & entity_state::BLEND == 0 && call.lightmap == [240.0; 2]));
        assert_eq!(pig().layers(), Some(2));
    }

    #[test]
    fn fire_faces_the_camera_without_tilting_and_keeps_large_position_precision() {
        for yaw in [0.0f32, 90.0, 180.0, 270.0] {
            let fire = Fire { view_yaw: yaw, ..pig() };
            let camera = FrameCamera::from_angles(fire.position - DVec3::Y, yaw, 0.0);
            let mut calls = Vec::new();
            fire.append_draws(camera, &mut calls).unwrap();
            let matrix = Mat4::from_cols_array(&calls[0].modelview);
            assert!((matrix.transform_vector3(Vec3::Y).normalize() - Vec3::Y).length() < 1e-5);
            assert!((matrix.transform_vector3(Vec3::NEG_Z).normalize() - Vec3::Z).length() < 1e-5);
            let mut local = Vec::new();
            Fire { position: fire.position - camera.eye, ..fire }
                .append_draws(FrameCamera { eye: DVec3::ZERO, ..camera }, &mut local).unwrap();
            assert_eq!(calls[0].modelview, local[0].modelview);
        }
    }

    #[test]
    fn uv_variants_use_current_atlas_rects_and_bounds_prevent_unbounded_layers() {
        let rect = Rect { u0: 0.1, v0: 0.2, u1: 0.3, v1: 0.4 };
        let meshes = meshes([rect, Rect { u0: 0.5, u1: 0.7, ..rect }]);
        let first_u = |i: usize| f32::from_le_bytes(meshes[i].bytes[12..16].try_into().unwrap());
        assert_eq!([first_u(0), first_u(1), first_u(2), first_u(3)], [0.3, 0.1, 0.7, 0.5]);
        for width in [0.0, -1.0, f32::NAN, f32::INFINITY, f32::MIN_POSITIVE] {
            let mut calls = Vec::new();
            assert!(Fire { width, ..pig() }.append_draws(FrameCamera::default(), &mut calls).is_err());
            assert!(calls.is_empty());
        }
    }
}

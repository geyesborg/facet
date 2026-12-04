use glam::{DVec3, EulerRot, Mat4, Vec3, Vec4};

use crate::{FrameCamera, ListCall, entity_state::DrawState};

pub const MAX_PARTS: usize = 4096;
pub const NO_PARENT: u32 = u32::MAX;

pub fn valid_root_matrix(matrix: Mat4) -> bool {
    matrix.is_finite() && matrix.x_axis.w == 0.0 && matrix.y_axis.w == 0.0
        && matrix.z_axis.w == 0.0 && matrix.w_axis.w == 1.0
}

/// Multiply two affine matrices without paying for their constant projective row.
/// Pose roots and node transforms are always affine, unlike arbitrary captured
/// list modelviews.
fn mul_affine(a: Mat4, b: Mat4) -> Mat4 {
    let ax = a.x_axis.truncate();
    let ay = a.y_axis.truncate();
    let az = a.z_axis.truncate();
    let transform = |v: Vec3| ax * v.x + ay * v.y + az * v.z;
    let x = transform(b.x_axis.truncate());
    let y = transform(b.y_axis.truncate());
    let z = transform(b.z_axis.truncate());
    let w = transform(b.w_axis.truncate()) + a.w_axis.truncate();
    Mat4::from_cols(
        Vec4::new(x.x, x.y, x.z, 0.0),
        Vec4::new(y.x, y.y, y.z, 0.0),
        Vec4::new(z.x, z.y, z.z, 0.0),
        Vec4::new(w.x, w.y, w.z, 1.0),
    )
}

#[derive(Clone, Copy, Debug)]
pub struct Transform {
    pub translation: Vec3,
    pub rotation: Vec3,
    pub scale: Vec3,
    pub visible: bool,
}

impl Default for Transform {
    fn default() -> Self {
        Self { translation: Vec3::ZERO, rotation: Vec3::ZERO, scale: Vec3::ONE, visible: true }
    }
}

impl Transform {
    pub fn valid(self) -> bool {
        self.translation.is_finite() && self.rotation.is_finite() && self.scale.is_finite()
    }

    pub fn matrix(self) -> Mat4 {
        let rotation = if self.rotation.x == 0.0 && self.rotation.y == 0.0 {
            if self.rotation.z == 0.0 { Mat4::IDENTITY } else { Mat4::from_rotation_z(self.rotation.z) }
        } else if self.rotation.x == 0.0 && self.rotation.z == 0.0 {
            Mat4::from_rotation_y(self.rotation.y)
        } else if self.rotation.y == 0.0 && self.rotation.z == 0.0 {
            Mat4::from_rotation_x(self.rotation.x)
        } else {
            Mat4::from_euler(EulerRot::ZYX, self.rotation.z, self.rotation.y, self.rotation.x)
        };
        let mut matrix = rotation;
        if self.scale.x != 1.0 {
            matrix.x_axis *= self.scale.x;
        }
        if self.scale.y != 1.0 {
            matrix.y_axis *= self.scale.y;
        }
        if self.scale.z != 1.0 {
            matrix.z_axis *= self.scale.z;
        }
        matrix.w_axis = Vec4::new(self.translation.x, self.translation.y, self.translation.z, 1.0);
        matrix
    }
}

/// One sparse pose-node edit. Words 0..8 are raw f32 bits in transform field
/// order (translation xyz, rotation xyz, scale xyz); word 9 is visibility.
/// Only words selected by `mask` carry wire data.
#[derive(Clone, Copy, Debug)]
pub struct NodeEdit {
    pub node: u32,
    pub mask: u32,
    pub words: [u32; 10],
}

impl NodeEdit {
    pub fn valid(&self) -> bool {
        self.node < MAX_PARTS as u32 && self.mask != 0 && self.mask < 1 << 10
            && (0..10).all(|field| {
                self.mask & (1 << field) == 0 || if field == 9 {
                    self.words[field] <= 1
                } else {
                    f32::from_bits(self.words[field]).is_finite()
                }
            })
    }

    pub fn apply(&self, transform: &mut Transform) -> bool {
        if !self.valid() {
            return false;
        }
        let mut changed = *transform;
        for field in 0..9 {
            if self.mask & (1 << field) != 0 {
                let value = f32::from_bits(self.words[field]);
                match field {
                    0 => changed.translation.x = value,
                    1 => changed.translation.y = value,
                    2 => changed.translation.z = value,
                    3 => changed.rotation.x = value,
                    4 => changed.rotation.y = value,
                    5 => changed.rotation.z = value,
                    6 => changed.scale.x = value,
                    7 => changed.scale.y = value,
                    _ => changed.scale.z = value,
                }
            }
        }
        if self.mask & (1 << 9) != 0 {
            changed.visible = self.words[9] != 0;
        }
        if !changed.valid() {
            return false;
        }
        *transform = changed;
        true
    }
}

/// Affine root matrix fields in column-major order, omitting the constant
/// projective row fields 3, 7, 11 and 15.
pub const PLACEMENT_ROOT_FIELDS: [usize; 12] = [0, 1, 2, 4, 5, 6, 8, 9, 10, 12, 13, 14];

/// Sparse pose placement edit. Mask bits 0..11 select
/// [`PLACEMENT_ROOT_FIELDS`]; bits 12..14 select position x/y/z. Only selected
/// words carry wire data, decoded into the array slot matching their mask bit.
#[derive(Clone, Copy, Debug, Default)]
pub struct PlacementEdit {
    pub mask: u32,
    pub root_words: [u32; 12],
    pub position_words: [u64; 3],
}

impl PlacementEdit {
    pub fn valid(&self) -> bool {
        self.mask != 0 && self.mask < 1 << 15
            && (0..12).all(|field| {
                self.mask & (1 << field) == 0 || f32::from_bits(self.root_words[field]).is_finite()
            })
            && (0..3).all(|field| {
                self.mask & (1 << (12 + field)) == 0 || f64::from_bits(self.position_words[field]).is_finite()
            })
    }

    /// Applies the edit atomically. Unselected position/root words retain the
    /// cached pose values, so Java and Rust drift identically only when both
    /// started from the same cached placement.
    pub fn apply(&self, position: &mut DVec3, root: &mut Mat4) -> bool {
        if !self.valid() {
            return false;
        }
        let mut changed_position = *position;
        for field in 0..3 {
            if self.mask & (1 << (12 + field)) != 0 {
                let value = f64::from_bits(self.position_words[field]);
                match field {
                    0 => changed_position.x = value,
                    1 => changed_position.y = value,
                    _ => changed_position.z = value,
                }
            }
        }
        let mut cols = root.to_cols_array();
        for field in 0..12 {
            if self.mask & (1 << field) != 0 {
                cols[PLACEMENT_ROOT_FIELDS[field]] = f32::from_bits(self.root_words[field]);
            }
        }
        let changed_root = Mat4::from_cols_array(&cols);
        if !changed_position.is_finite() || !valid_root_matrix(changed_root) {
            return false;
        }
        *position = changed_position;
        *root = changed_root;
        true
    }
}

#[derive(Clone, Debug)]
pub struct Part {
    pub mesh: u32,
    pub parent: u32,
    pub bind: Transform,
}

#[derive(Clone, Debug)]
pub struct Model {
    pub id: u32,
    pub parts: Vec<Part>,
}

impl Model {
    pub fn new(id: u32, parts: Vec<Part>) -> Result<Self, String> {
        if id == 0 || parts.is_empty() || parts.len() > MAX_PARTS
            || parts.iter().enumerate().any(|(i, part)| !part.bind.valid() || (part.parent != NO_PARENT && part.parent as usize >= i))
        {
            return Err(format!("invalid model {id}: parts must be finite and ordered parent-before-child"));
        }
        Ok(Self { id, parts })
    }
}

#[derive(Clone, Copy, Debug)]
pub struct Material {
    pub texture: u32,
    pub sampler: u32,
    pub color: [f32; 4],
    pub lightmap: [f32; 2],
    pub state: DrawState,
    pub overlay: [f32; 4],
    /// GL_TEXTURE matrix at draw time — enchant glints and portal-style
    /// effects animate it; identity for ordinary poses.
    pub tex_matrix: Mat4,
}

impl Material {
    pub fn valid(&self) -> bool {
        self.color.iter().chain(&self.lightmap).all(|v| v.is_finite())
            && self.state.valid() && crate::entity_textures::valid_sampler(self.sampler)
            && self.overlay.iter().all(|v| v.is_finite() && (0.0..=1.0).contains(v))
            && self.tex_matrix.is_finite()
    }
}

impl Default for Material {
    fn default() -> Self {
        Self { texture: 0, sampler: 0, color: [1.0; 4], lightmap: [240.0; 2], state: DrawState::default(), overlay: [0.0; 4], tex_matrix: Mat4::IDENTITY }
    }
}

#[derive(Clone, Debug)]
pub struct Instance {
    pub model: u32,
    pub entity: u32,
    pub position: DVec3,
    pub material: Material,
    /// Shared so a cached body replay (`MatrixModelPoseSame`) and the
    /// `pose_bodies` copy are refcount bumps, not per-part Vec clones.
    /// `Arc` — instances cross the world-thread channel inside updates.
    pub parts: std::sync::Arc<Vec<Transform>>,
}

impl Instance {
    pub fn valid(&self) -> bool {
        self.model != 0 && self.position.is_finite()
            && !self.parts.is_empty() && self.parts.len() <= MAX_PARTS && self.parts.iter().all(|p| p.valid())
            && self.material.valid()
    }

    pub fn append_draws_with_root(&self, model: &Model, camera: FrameCamera, local_root: Mat4, calls: &mut Vec<std::rc::Rc<ListCall>>) -> Result<(), String> {
        let node_matrices = self.parts.iter().map(|part| part.matrix()).collect::<Vec<_>>();
        self.append_draws_with_node_matrices(model, camera, local_root, &node_matrices, calls)
    }

    /// Append using per-node local matrices precomputed from this immutable pose body.
    /// The hierarchy multiplication order is unchanged: caching removes the repeated
    /// trigonometry in `Transform::matrix`, not any camera-dependent composition.
    pub fn append_draws_with_node_matrices(&self, model: &Model, camera: FrameCamera, local_root: Mat4, node_matrices: &[Mat4], calls: &mut Vec<std::rc::Rc<ListCall>>) -> Result<(), String> {
        let mut composed = Vec::with_capacity(self.parts.len());
        self.append_draws_with_node_matrices_scratch(model, camera, local_root, node_matrices, calls, &mut composed)
    }

    /// Scratch-backed form used by the frame commit loop: one renderer-owned vector
    /// is reused across poses instead of allocating a hierarchy workspace per pose.
    pub fn append_draws_with_node_matrices_scratch(&self, model: &Model, camera: FrameCamera, local_root: Mat4,
        node_matrices: &[Mat4], calls: &mut Vec<std::rc::Rc<ListCall>>, composed: &mut Vec<(Mat4, bool)>,
    ) -> Result<(), String> {
        if self.model != model.id || self.parts.len() != model.parts.len() || node_matrices.len() != self.parts.len()
            || !self.valid() || !valid_root_matrix(local_root)
        {
            return Err(format!("entity {}: pose does not match model {}", self.entity, model.id));
        }
        let root = mul_affine(
            mul_affine(camera.view, Mat4::from_translation((self.position - camera.eye).as_vec3())),
            local_root,
        );
        composed.clear();
        for (index, (part, pose)) in model.parts.iter().zip(self.parts.iter()).enumerate() {
            let (parent, visible) = if part.parent == NO_PARENT {
                (root, true)
            } else {
                composed[part.parent as usize]
            };
            let matrix = mul_affine(parent, node_matrices[index]);
            if !matrix.is_finite() {
                return Err(format!("entity {}: non-finite composed model transform", self.entity));
            }
            composed.push((matrix, visible && pose.visible));
        }
        let material = self.material;
        for (part, &(matrix, visible)) in model.parts.iter().zip(composed.iter()) {
            if visible && part.mesh != 0 {
                calls.push(std::rc::Rc::new(ListCall {
                    list: part.mesh, texture: material.texture, sampler: material.sampler,
                    modelview: matrix.to_cols_array(), color: material.color,
                    lightmap: material.lightmap, state: material.state, overlay: material.overlay,
                    tex_matrix: material.tex_matrix, scissor: None, stencil: None,
                }));
            }
        }
        Ok(())
    }
}

pub fn valid_asset_path(path: &str) -> bool {
    path.starts_with("assets/") && !path.contains(['\\', ':', '\0'])
        && path.split('/').all(|part| !part.is_empty() && part != "." && part != "..")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn model() -> Model {
        Model::new(1, vec![
            Part { mesh: 0, parent: NO_PARENT, bind: Transform::default() },
            Part { mesh: 7, parent: 0, bind: Transform { translation: Vec3::X, ..Default::default() } },
            Part { mesh: 8, parent: 1, bind: Transform { translation: Vec3::Y, ..Default::default() } },
        ]).unwrap()
    }

    fn instance(model: &Model) -> Instance {
        Instance {
            model: model.id, entity: 42, position: DVec3::new(30_000_000.0, 65.0, 30_000_000.0),
            material: Material::default(), parts: std::sync::Arc::new(model.parts.iter().map(|p| p.bind).collect()),
        }
    }

    #[test]
    fn affine_multiply_matches_full_matrix_multiply() {
        let a = Transform {
            translation: Vec3::new(4.0, -2.0, 0.5),
            rotation: Vec3::new(0.3, -0.7, 1.1),
            scale: Vec3::new(1.5, 0.75, 2.0),
            visible: true,
        }.matrix();
        let b = Transform {
            translation: Vec3::new(-1.0, 3.0, 2.5),
            rotation: Vec3::new(-1.2, 0.4, 0.2),
            scale: Vec3::new(0.5, 1.25, 1.75),
            visible: true,
        }.matrix();
        assert!(mul_affine(a, b).abs_diff_eq(a * b, 1e-5), "{:?} vs {:?}", mul_affine(a, b), a * b);
    }

    #[test]
    fn transform_matrix_fast_paths_match_generic_euler_composition() {
        let generic = |transform: Transform| {
            Mat4::from_translation(transform.translation)
                * Mat4::from_euler(EulerRot::ZYX, transform.rotation.z, transform.rotation.y, transform.rotation.x)
                * Mat4::from_scale(transform.scale)
        };
        let rotations = [
            Vec3::ZERO,
            Vec3::new(0.31, 0.0, 0.0),
            Vec3::new(0.0, -0.47, 0.0),
            Vec3::new(0.0, 0.0, 1.91),
            Vec3::new(0.31, -0.47, 1.91),
        ];
        for rotation in rotations {
            let transform = Transform {
                translation: Vec3::new(3.25, -2.5, 0.75),
                rotation,
                scale: Vec3::new(1.5, 0.75, 2.0),
                visible: true,
            };
            assert!(transform.matrix().abs_diff_eq(generic(transform), 1e-6),
                "rotation {rotation:?}: {:?} vs {:?}", transform.matrix(), generic(transform));
        }
    }

    #[test]
    fn composes_arbitrary_hierarchy_and_inherits_visibility() {
        let model = model();
        let mut pose = instance(&model);
        std::sync::Arc::make_mut(&mut pose.parts)[0].rotation.z = std::f32::consts::FRAC_PI_2;
        let camera = FrameCamera::from_angles(pose.position, 180.0, 0.0);
        let mut calls = Vec::new();
        pose.append_draws_with_root(&model, camera, Mat4::IDENTITY, &mut calls).unwrap();
        assert_eq!(calls.iter().map(|c| c.list).collect::<Vec<_>>(), [7, 8]);
        let p = Mat4::from_cols_array(&calls[1].modelview).transform_point3(Vec3::ZERO);
        assert!((p - Vec3::new(-1.0, 1.0, 0.0)).length() < 1e-5);
        std::sync::Arc::make_mut(&mut pose.parts)[1].visible = false;
        calls.clear();
        pose.append_draws_with_root(&model, camera, Mat4::IDENTITY, &mut calls).unwrap();
        assert!(calls.is_empty());
    }

    #[test]
    fn shared_model_instances_keep_independent_poses_and_materials() {
        let model = model();
        let mut a = instance(&model);
        let mut b = a.clone();
        a.material.color = [1.0, 0.3, 0.3, 1.0];
        a.material.overlay = [1.0, 0.0, 0.0, 0.3];
        b.material.sampler = 3;
        std::sync::Arc::make_mut(&mut b.parts)[1].translation.x = 2.0;
        let camera = FrameCamera { eye: a.position, ..Default::default() };
        let mut calls = Vec::new();
        a.append_draws_with_root(&model, camera, Mat4::IDENTITY, &mut calls).unwrap();
        b.append_draws_with_root(&model, camera, Mat4::IDENTITY, &mut calls).unwrap();
        assert_eq!(calls[0].color, a.material.color);
        assert_eq!(calls[2].color, [1.0; 4]);
        assert_eq!(calls[2].sampler, 3);
        assert_eq!(calls[0].overlay, [1.0, 0.0, 0.0, 0.3]);
        assert_eq!(calls[2].overlay, [0.0; 4]);
        assert_ne!(calls[0].modelview, calls[2].modelview);
        assert_eq!(model.parts[1].bind.translation, Vec3::X);
    }

    #[test]
    fn malformed_models_and_poses_are_rejected_atomically() {
        for parent in [0, 1, 999] {
            assert!(Model::new(1, vec![Part { mesh: 1, parent, bind: Transform::default() }]).is_err());
        }
        let model = model();
        let mut pose = instance(&model);
        std::sync::Arc::make_mut(&mut pose.parts).pop();
        let mut calls = Vec::new();
        assert!(pose.append_draws_with_root(&model, FrameCamera::default(), Mat4::IDENTITY, &mut calls).is_err());
        assert!(calls.is_empty());
        let mut invalid = instance(&model);
        for value in [f32::NAN, -0.1, 1.1] {
            invalid.material.overlay[3] = value;
            assert!(!invalid.valid());
        }
        for path in ["../skin.png", "assets/../secret.png", "assets/c:/skin.png", "assets/a\\b.png"] {
            assert!(!valid_asset_path(path));
        }
        assert!(valid_asset_path("assets/minecraft/textures/entity/pig/pig.png"));
    }
}

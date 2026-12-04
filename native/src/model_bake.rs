// Rust-side item model baking: parses model JSON + sprite pixels straight
// from the asset roots and produces meshes in the shared stride-32
// position3/uv2/normal3 layout, grouped by `tintindex` — replacing Java's
// `IBakedModel` quad conversion for JSON-derived item models.
//
// Bytecode-verified ports of vanilla's `FaceBakery` and `ItemModelGenerator`
// (1.12.2): corner tables, `BlockFaceUV` index rotation, element rotation
// with rescale, per-face default UVs, and the alpha-edge span rims of
// `builtin/generated`. `ItemOverrideList` resolution stays Java-side — the
// file record names the override-resolved model's own JSON.

use rustc_hash::{FxHashMap, FxHashSet};

/// `TAG_MODEL_FILE` record (tag 67): the model JSON to bake plus the
/// `(tintIndex, mesh)` pairs Java allocated — one record replaces the mesh
/// records for a flat item model; its flat definition arrives separately.
#[derive(Clone, Debug)]
pub struct ModelFile {
    pub path: String,
    pub pairs: Vec<(i32, u32)>,
}

/// One baked quad: four vertices of `pos3, uv2, normal3` f32 (stride 32).
pub type Quad = [[f32; 8]; 4];

/// Baked tint groups: `(tintIndex, quads)` in first-seen order — the same
// grouping Java's `ItemModels` produced from `BakedQuad`s.
pub type Groups = Vec<(i32, Vec<Quad>)>;

const MISSING: &str = "missingno";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Facing {
    Down = 0,
    Up = 1,
    North = 2,
    South = 3,
    West = 4,
    East = 5,
}

impl Facing {
    const ALL: [Facing; 6] = [Facing::Down, Facing::Up, Facing::North, Facing::South, Facing::West, Facing::East];

    fn name(self) -> &'static str {
        match self {
            Facing::Down => "down",
            Facing::Up => "up",
            Facing::North => "north",
            Facing::South => "south",
            Facing::West => "west",
            Facing::East => "east",
        }
    }

    /// `EnumFacing` unit vector — the face's normal.
    fn normal(self) -> [f32; 3] {
        match self {
            Facing::Down => [0.0, -1.0, 0.0],
            Facing::Up => [0.0, 1.0, 0.0],
            Facing::North => [0.0, 0.0, -1.0],
            Facing::South => [0.0, 0.0, 1.0],
            Facing::West => [-1.0, 0.0, 0.0],
            Facing::East => [1.0, 0.0, 0.0],
        }
    }
}

/// `EnumFaceDirection` corner tables: per face, 4 vertices as `(x, y, z)`
/// index triples into the bounds array `[min.y, max.y, min.z, max.z, min.x, max.x]`
/// (`EnumFacing.getIndex()` order — the min side carries the negative facing).
const CORNERS: [[(usize, usize, usize); 4]; 6] = [
    // DOWN
    [(4, 0, 3), (4, 0, 2), (5, 0, 2), (5, 0, 3)],
    // UP
    [(4, 1, 2), (4, 1, 3), (5, 1, 3), (5, 1, 2)],
    // NORTH
    [(5, 1, 2), (5, 0, 2), (4, 0, 2), (4, 1, 2)],
    // SOUTH
    [(4, 1, 3), (4, 0, 3), (5, 0, 3), (5, 1, 3)],
    // WEST
    [(4, 1, 2), (4, 0, 2), (4, 0, 3), (4, 1, 3)],
    // EAST
    [(5, 1, 3), (5, 0, 3), (5, 0, 2), (5, 1, 2)],
];

#[derive(serde::Deserialize)]
struct ModelJson {
    parent: Option<String>,
    #[serde(default)]
    textures: FxHashMap<String, String>,
    /// Vanilla falls back to the parent's elements only when this list is
    /// empty — absent deserializes as empty there, so `default` folds to the
    /// same check.
    #[serde(default)]
    elements: Vec<Element>,
    /// Forge-only fields (`IModelCustomData.process`): a custom `loader` or
    /// `custom`/`customData` (TRSR transforms) can bake geometry the elements
    /// list doesn't describe — presence rejects the chain.
    #[serde(default)]
    loader: Option<serde_json::Value>,
    #[serde(default)]
    custom: Option<serde_json::Value>,
    #[serde(default, rename = "customData")]
    custom_data: Option<serde_json::Value>,
}

#[derive(serde::Deserialize)]
struct Element {
    from: [f32; 3],
    to: [f32; 3],
    rotation: Option<PartRotation>,
    #[serde(default = "yes")]
    shade: bool,
    #[serde(default)]
    faces: FxHashMap<String, Face>,
}

#[derive(serde::Deserialize)]
struct PartRotation {
    /// Model pixels — scaled by 0.0625 to model units at bake time.
    origin: [f32; 3],
    axis: String,
    /// `JsonUtils.getFloat(json, "angle", 0)` — absent is a legal no-rotation
    /// in vanilla, so it defaults rather than failing the model.
    #[serde(default)]
    angle: f32,
    #[serde(default)]
    rescale: bool,
}

#[derive(serde::Deserialize)]
struct Face {
    uv: Option<[f32; 4]>,
    #[serde(default)]
    rotation: i32,
    texture: String,
    /// The `getQuads(state, side)` bucket this face is filed under. Items bake
    /// every face regardless; block states use it for the cull buckets —
    /// rotated by the variant's `ModelRotation` before bucketing.
    cullface: Option<String>,
    #[serde(default = "neg1")]
    tintindex: i32,
}

fn yes() -> bool {
    true
}

fn neg1() -> i32 {
    -1
}

struct Chain {
    /// Leaf-first: `[item.json, parent, grandparent, ...]`.
    models: Vec<ModelJson>,
    /// The `builtin/…` terminal the chain hangs off, if any.
    builtin: Option<String>,
}

/// Reads the leaf model file (an asset path like
/// `assets/minecraft/models/item/apple.json`), walking `parent` refs —
/// which are model locs (`item/generated`, `domain:block/cube`), converted
/// to asset paths. `Err` when a file is missing/malformed, the chain cycles,
/// or it ends at a builtin we can't bake (`builtin/entity` et al. —
/// `builtin/generated` is the one terminal this module produces).
fn read_chain(path: &str, read: &mut dyn FnMut(&str) -> Option<Vec<u8>>) -> Result<Chain, String> {
    let mut models = Vec::new();
    let mut seen = FxHashSet::default();
    let mut file = path.to_string();
    let mut builtin = None;
    loop {
        if models.len() >= 32 {
            return Err(format!("model parent loop at {file}"));
        }
        if !seen.insert(file.clone()) {
            return Err(format!("model parent loop at {file}"));
        }
        let bytes = read(&file).ok_or_else(|| format!("missing model file {file}"))?;
        let json: ModelJson = serde_json::from_slice(&bytes).map_err(|e| format!("{file}: {e}"))?;
        if json.loader.is_some() || json.custom.is_some() || json.custom_data.is_some() {
            return Err(format!("{file}: Forge loader/custom data cannot bake"));
        }
        let Some(parent) = json.parent.clone() else {
            models.push(json);
            break;
        };
        if parent == "builtin/generated" {
            models.push(json);
            builtin = Some(parent);
            break;
        }
        if parent.starts_with("builtin/") {
            return Err(format!("unsupported builtin model {parent}"));
        }
        file = model_file(&parent).ok_or_else(|| format!("bad model ref {parent}"))?;
        models.push(json);
    }
    Ok(Chain { models, builtin })
}

/// `item/generated` / `block/cube` / `domain:block/cube` → `assets/…/models/….json`.
fn model_file(loc: &str) -> Option<String> {
    let (ns, rel) = loc.split_once(':').unwrap_or(("minecraft", loc));
    if ns.is_empty() || rel.is_empty() || rel.contains("..") {
        return None;
    }
    Some(format!("assets/{ns}/models/{rel}.json"))
}

/// Texture ref → `assets/<ns>/textures/<path>.png` (for the generated bake).
fn texture_file(loc: &str) -> Option<String> {
    let (ns, rel) = loc.split_once(':').unwrap_or(("minecraft", loc));
    if ns.is_empty() || rel.is_empty() || rel.contains("..") {
        return None;
    }
    Some(format!("assets/{ns}/textures/{rel}.png"))
}

/// Sprite name used by the atlas layout (`domain:path` form).
fn sprite_name(loc: &str) -> String {
    let (ns, rel) = loc.split_once(':').unwrap_or(("minecraft", loc));
    format!("{ns}:{rel}")
}

impl Chain {
    /// `ModelBlock.func_178308_c`: resolve a `#ref` texture name through the
    /// merged child-over-parent map; cycles and unresolved refs → None
    /// (vanilla's `missingno`). A literal value that isn't in the map is
    /// missingno too — matching `func_178302_a`, which treats every lookup
    /// as a ref.
    fn texture(&self, key: &str) -> Option<String> {
        self.texture_with(None, key)
    }

    /// `texture` plus a Forge variant `textures` overlay (`IModel.retexture`):
    /// the variant's map wins per key over the chain's merged map; `#`-ref
    /// values resolve through the same merged view.
    fn texture_with(&self, overlay: Option<&[(String, String)]>, key: &str) -> Option<String> {
        let key = key.strip_prefix('#').unwrap_or(key);
        let mut merged: FxHashMap<&str, &str> = FxHashMap::default();
        for model in self.models.iter().rev() {
            for (k, v) in &model.textures {
                merged.insert(k, v);
            }
        }
        if let Some(overlay) = overlay {
            for (k, v) in overlay {
                merged.insert(k.as_str(), v.as_str());
            }
        }
        let mut value = *merged.get(key)?;
        let mut hops = FxHashSet::default();
        while let Some(next) = value.strip_prefix('#') {
            if !hops.insert(next) {
                return None;
            }
            value = *merged.get(next)?;
        }
        Some(value.to_string())
    }

    /// `ModelBlock.func_178298_a`: first non-empty elements list leaf→root.
    fn elements(&self) -> &[Element] {
        for model in &self.models {
            if !model.elements.is_empty() {
                return &model.elements;
            }
        }
        &[]
    }
}

/// The (tint, quads) bucket for `tint`, inserting on first use — preserves
/// `ItemModels`' first-seen group order.
fn group(groups: &mut Groups, tint: i32) -> &mut Vec<Quad> {
    match groups.iter().position(|(t, _)| *t == tint) {
        Some(i) => &mut groups[i].1,
        None => {
            groups.push((tint, Vec::new()));
            &mut groups.last_mut().unwrap().1
        }
    }
}

/// `BlockFaceUV` accessor: vertex index rotates by `rotation / 90` slots —
/// u comes from uv[0]/uv[2], v from uv[1]/uv[3] of the rotated corner.
fn face_uv(uvs: &[f32; 4], rotation: i32, vertex: usize) -> (f32, f32) {
    let j = (vertex + (rotation / 90).rem_euclid(4) as usize) % 4;
    (if j <= 1 { uvs[0] } else { uvs[2] }, if j == 0 || j == 3 { uvs[1] } else { uvs[3] })
}

/// `BlockPart.func_178236_a`: the default face UV when `"uv"` is absent —
/// the element's bounds projected onto the face plane (texture pixels).
fn default_uv(from: &[f32; 3], to: &[f32; 3], facing: Facing) -> [f32; 4] {
    match facing {
        Facing::Down => [from[0], 16.0 - to[2], to[0], 16.0 - from[2]],
        Facing::Up => [from[0], from[2], to[0], to[2]],
        Facing::North => [16.0 - to[0], 16.0 - to[1], 16.0 - from[0], 16.0 - from[1]],
        Facing::South => [from[0], 16.0 - to[1], to[0], 16.0 - from[1]],
        Facing::West => [from[2], 16.0 - to[1], to[2], 16.0 - from[1]],
        Facing::East => [16.0 - to[2], 16.0 - to[1], 16.0 - from[2], 16.0 - from[1]],
    }
}

/// `FaceBakery.func_178407_a` + `func_178406_a`: rotate `p` about
/// `rotation.origin` (model units), then scale by the rescale vector.
fn rotate_part(p: [f32; 3], rotation: &PartRotation) -> [f32; 3] {
    let rad = rotation.angle * 0.017_453_292_f32;
    let (s, c) = rad.sin_cos();
    let (dx, dy, dz) = (p[0] - rotation.origin[0], p[1] - rotation.origin[1], p[2] - rotation.origin[2]);
    let q = match rotation.axis.as_str() {
        "y" => [dx * c + dz * s, dy, -dx * s + dz * c],
        "z" => [dx * c - dy * s, dx * s + dy * c, dz],
        _ => [dx, dy * c - dz * s, dy * s + dz * c],
    };
    let scale = if rotation.rescale {
        let k = if rotation.angle.abs() == 22.5 {
            1.0 / (std::f64::consts::FRAC_PI_8 as f32).cos() - 1.0
        } else {
            1.0 / (std::f64::consts::FRAC_PI_4 as f32).cos() - 1.0
        };
        let mut scale = match rotation.axis.as_str() {
            "y" => [1.0, 0.0, 1.0],
            "z" => [1.0, 1.0, 0.0],
            _ => [0.0, 1.0, 1.0],
        };
        for v in &mut scale {
            *v = *v * k + 1.0;
        }
        scale
    } else {
        [1.0, 1.0, 1.0]
    };
    [
        q[0] * scale[0] + rotation.origin[0],
        q[1] * scale[1] + rotation.origin[1],
        q[2] * scale[2] + rotation.origin[2],
    ]
}

/// `FaceBakery.func_178410_a`: the quad's facing from positions —
/// `(v2-v1) × (v0-v1)` normalised, nearest of the six axes (ties → first
/// match, none → UP).
fn face_facing(quad: &Quad) -> Facing {
    let (v0, v1, v2) = (quad[0], quad[1], quad[2]);
    let a = [v0[0] - v1[0], v0[1] - v1[1], v0[2] - v1[2]];
    let b = [v2[0] - v1[0], v2[1] - v1[1], v2[2] - v1[2]];
    let n = [b[1] * a[2] - b[2] * a[1], b[2] * a[0] - b[0] * a[2], b[0] * a[1] - b[1] * a[0]];
    let len = (n[0] * n[0] + n[1] * n[1] + n[2] * n[2]).sqrt().max(1e-9);
    let n = [n[0] / len, n[1] / len, n[2] / len];
    let mut best = None;
    let mut dot = 0.0;
    for facing in Facing::ALL {
        let axis = facing.normal();
        let d = n[0] * axis[0] + n[1] * axis[1] + n[2] * axis[2];
        if d >= 0.0 && d > dot {
            dot = d;
            best = Some(facing);
        }
    }
    best.unwrap_or(Facing::Up)
}

/// `FaceBakery.func_178408_a`: unrotated parts re-snap — positions rebuilt
/// from the quad's OWN sorted bounds through the detected normal's corner
/// table (normalising `from > to` element boxes), UVs carried by 1e-5
/// position match. Rotated parts skip this: their winding stands.
fn resnap(quad: &mut Quad, facing: Facing) {
    // Bounds slots in `EnumFacing.getIndex()` order: [min.y, max.y, min.z,
    // max.z, min.x, max.x] — sorted from the quad's real vertices this time.
    let mut b = [f32::INFINITY, f32::NEG_INFINITY, f32::INFINITY, f32::NEG_INFINITY, f32::INFINITY, f32::NEG_INFINITY];
    for v in quad.iter() {
        b[0] = b[0].min(v[1]);
        b[1] = b[1].max(v[1]);
        b[2] = b[2].min(v[2]);
        b[3] = b[3].max(v[2]);
        b[4] = b[4].min(v[0]);
        b[5] = b[5].max(v[0]);
    }
    let old = *quad;
    for (i, &(xi, yi, zi)) in CORNERS[facing as usize].iter().enumerate() {
        let p = [b[xi], b[yi], b[zi]];
        quad[i][0] = p[0];
        quad[i][1] = p[1];
        quad[i][2] = p[2];
        for src in &old {
            if (src[0] - p[0]).abs() < 1e-5 && (src[1] - p[1]).abs() < 1e-5 && (src[2] - p[2]).abs() < 1e-5 {
                quad[i][3] = src[3];
                quad[i][4] = src[4];
            }
        }
    }
}

/// `FaceBakery.func_178414_a`: corners from the facing table, element
/// rotation applied, then the variant's `ModelRotation` (position rotated
/// about the block centre and the vertex stored at the permuted slot
/// `rotateVertex`, keeping vertex `i`'s UVs), `BlockFaceUV` through the
/// (possibly uv-locked) uv rect, normal from positions. `(qx, qy)` are the
/// variant's x/y quarter-turns; items pass `(0, 0), false`.
fn bake_face(
    from: [f32; 3],
    to: [f32; 3],
    facing: Facing,
    face: &Face,
    part: Option<&PartRotation>,
    rot: (u8, u8),
    uvlock: bool,
    rect: crate::atlas::Rect,
) -> Quad {
    // `func_178403_a` bounds in `EnumFacing.getIndex()` order:
    // [min.y(DOWN), max.y(UP), min.z(NORTH), max.z(SOUTH), min.x(WEST), max.x(EAST)].
    let mm = [from[1] / 16.0, to[1] / 16.0, from[2] / 16.0, to[2] / 16.0, from[0] / 16.0, to[0] / 16.0];
    let raw = face.uv.unwrap_or_else(|| default_uv(&from, &to, facing));
    // uvLock replaces the face's uv rect AND its rotation with the locked
    // one (`applyUVLock`); without it the face's own rotation stands.
    let (uvs, uv_rot) = if uvlock { apply_uv_lock(raw, facing, rot) } else { (raw, face.rotation) };
    let mut quad: Quad = [[0.0; 8]; 4];
    for (i, &(xi, yi, zi)) in CORNERS[facing as usize].iter().enumerate() {
        let mut p = [mm[xi], mm[yi], mm[zi]];
        if let Some(rot) = part {
            p = rotate_part(p, rot);
        }
        let j = if rot == (0, 0) {
            i
        } else {
            p = model_rotate(p, rot);
            rotate_vertex(facing, i, rot)
        };
        let (u, v) = face_uv(&uvs, uv_rot, i);
        quad[j] = [
            p[0],
            p[1],
            p[2],
            rect.u0 + (rect.u1 - rect.u0) * (u / 16.0),
            rect.v0 + (rect.v1 - rect.v0) * (v / 16.0),
            0.0,
            0.0,
            0.0,
        ];
    }
    // `func_178410_a` faces the RAW quad (pre-resnap); `func_178408_a` then
    // reorders unrotated quads through it. The BakedQuad keeps that facing.
    let facing = face_facing(&quad);
    if part.is_none() {
        resnap(&mut quad, facing);
    }
    let n = facing.normal();
    for vertex in &mut quad {
        vertex[5..8].copy_from_slice(&n);
    }
    quad
}

/// `EnumFacing.rotateAround(Axis.X)` — UP -> NORTH -> DOWN -> SOUTH -> UP.
fn rotate_x(f: Facing) -> Facing {
    match f {
        Facing::North => Facing::Down,
        Facing::Down => Facing::South,
        Facing::South => Facing::Up,
        Facing::Up => Facing::North,
        x => x,
    }
}

/// `EnumFacing.rotateAround(Axis.Y)` — NORTH -> EAST -> SOUTH -> WEST -> NORTH.
fn rotate_y(f: Facing) -> Facing {
    match f {
        Facing::North => Facing::East,
        Facing::East => Facing::South,
        Facing::South => Facing::West,
        Facing::West => Facing::North,
        x => x,
    }
}

/// `EnumFacing.getAxis` — Y for up/down, X for west/east, Z otherwise.
fn axis(f: Facing) -> u8 {
    match f {
        Facing::Down | Facing::Up => 0,
        Facing::West | Facing::East => 1,
        _ => 2,
    }
}

/// `ModelRotation.rotateFace`: X quarters first, then Y quarters — but a
/// facing that ended up ON the Y axis is not rotated further.
fn rotate_face(f: Facing, (qx, qy): (u8, u8)) -> Facing {
    let mut f = f;
    for _ in 0..qx {
        f = rotate_x(f);
    }
    if axis(f) != 0 {
        for _ in 0..qy {
            f = rotate_y(f);
        }
    }
    f
}

/// `ModelRotation.rotateVertex` — the store-slot permutation that keeps
/// UV->texel alignment through the position rotation: X-axis faces advance
/// `quartersX`; a face that becomes Y-facing advances `quartersY` too.
fn rotate_vertex(face: Facing, i: usize, (qx, qy): (u8, u8)) -> usize {
    let mut i = i;
    if axis(face) == 1 {
        i = (i + qx as usize) % 4;
    }
    let mut f = face;
    for _ in 0..qx {
        f = rotate_x(f);
    }
    if axis(f) == 0 {
        i = (i + qy as usize) % 4;
    }
    i
}

/// `ModelRotation.matrix` applied about (0.5, 0.5, 0.5): rotX(-x) first,
/// then rotY(-y) — matching `Matrix4f.mul(rotY(-y), rotX(-x))`.
fn model_rotate(p: [f32; 3], (qx, qy): (u8, u8)) -> [f32; 3] {
    let (sx, cx) = (-f32::from(qx) * 90.0).to_radians().sin_cos();
    let (sy, cy) = (-f32::from(qy) * 90.0).to_radians().sin_cos();
    let (x, y, z) = (p[0] - 0.5, p[1] - 0.5, p[2] - 0.5);
    let (y1, z1) = (y * cx - z * sx, y * sx + z * cx);
    let (x2, z2) = (x * cy + z1 * sy, -x * sy + z1 * cy);
    [x2 + 0.5, y1 + 0.5, z2 + 0.5]
}

/// `FaceBakery.UV_ROTATIONS` — `getIndex` is `16 * facing.ordinal +
/// rotation.ordinal`; every unlisted pair defaults to `UV_ROTATION_270`.
/// Values are the new `BlockFaceUV.rotation` as quarter-turns (0/1/2/3 for
/// 0/90/180/270). The explicit entries are transcribed from FaceBakery's
/// static initialiser (the `_270` entries are the default).
const UV_LOCK: [[u8; 6]; 16] = {
    const D: usize = 0;
    const U: usize = 1;
    const N: usize = 2;
    const S: usize = 3;
    const W: usize = 4;
    const E: usize = 5;
    const ZERO: &[(usize, usize)] = &[
        (0, D), (0, U), (0, N), (0, S), (0, W), (0, E),
        (1, E), (1, N), (1, S), (1, W),
        (2, E), (2, N), (2, S), (2, W),
        (3, E), (3, N), (3, S), (3, W),
        (4, D), (4, S),
        (5, D),
        (6, D), (6, N),
        (7, D),
        (8, D), (8, U),
        (12, S), (12, U),
        (13, U),
        (14, N), (14, U),
        (15, U),
    ];
    const INVERSE: &[(usize, usize)] = &[
        (2, D), (2, U),
        (4, N), (4, U),
        (5, U),
        (6, S), (6, U),
        (7, U),
        (8, E), (8, N), (8, S), (8, W),
        (9, E), (9, S), (9, W), (9, U),
        (10, D), (10, E), (10, N), (10, S), (10, U),
        (11, E), (11, N), (11, S), (11, W),
        (12, D), (12, N),
        (13, D),
        (14, D),
        (15, D),
    ];
    const NINETY: &[(usize, usize)] = &[
        (1, U),
        (3, D),
        (4, E),
        (5, E), (5, N), (5, S),
        (6, E),
        (7, E),
        (12, W),
        (9, D),
        (11, U),
        (13, W),
        (14, W),
        (15, N), (15, W),
    ];
    let mut t = [[3u8; 6]; 16];
    let mut i = 0;
    while i < ZERO.len() {
        t[ZERO[i].0][ZERO[i].1] = 0;
        i += 1;
    }
    let mut i = 0;
    while i < INVERSE.len() {
        t[INVERSE[i].0][INVERSE[i].1] = 2;
        i += 1;
    }
    let mut i = 0;
    while i < NINETY.len() {
        t[NINETY[i].0][NINETY[i].1] = 1;
        i += 1;
    }
    t
};

/// `FaceBakery.applyUVLock`: the rotated `BlockFaceUV` for
/// `(rotation, facing)`. `rotateUV`'s `getVertexRotatedRev` re-lookup cancels
/// the face's own rotation — the inputs are always the raw rect — and the
/// table's rotation replaces `face.rotation` wholesale.
fn apply_uv_lock(uvs: [f32; 4], facing: Facing, (qx, qy): (u8, u8)) -> ([f32; 4], i32) {
    let (u0, v0, u1, v1) = (uvs[0], uvs[1], uvs[2], uvs[3]);
    match UV_LOCK[qx as usize * 4 + qy as usize][facing as usize] {
        0 => ([u0, v0, u1, v1], 0),
        2 => ([16.0 - u0, 16.0 - v0, 16.0 - u1, 16.0 - v1], 0),
        1 => ([16.0 - v0, u1, 16.0 - v1, u0], 90),
        _ => ([v1, 16.0 - u0, v0, 16.0 - u1], 270),
    }
}

// ---------------------------------------------------------------------------
// `ItemLayerModel.getQuadsForSprite` — Forge's `builtin/generated` generator.
// `ModelLoader.VanillaModelWrapper.bake` routes `hasItemModel` models (a root
// `builtin/generated` parent) through `ItemLayerModel`, replacing vanilla's
// `ItemModelGenerator` entirely: edges use alpha <= 0.1*255 (not ==0), any
// partial alpha switches spans to per-run quads, v is bottom-up, rim normals
// remap UP<->DOWN, and FaceData's index stride is vMax (not uMax).

/// `getAlpha(pixels, uMax, vMax, u, v)` — v is bottom-up (`vMax-1-v` row).
fn layer_alpha(px: &[u8], w: usize, v_max: usize, u: usize, v: usize) -> i32 {
    let i = ((v_max - 1 - v) * w + u) * 4 + 3;
    px.get(i).copied().unwrap_or(0) as i32
}

/// `buildSideQuad` — one degenerate side quad in 0..1 block space; `u`,`v`,`size`
/// are sprite pixels. `side` is the ENUM face (the emitted quad's orientation
/// is `remap(side)`, which flips UP<->DOWN).
fn side_quad(side: Side, rect: crate::atlas::Rect, u: i32, v: i32, size: i32, w: f32, h: f32) -> Quad {
    let eps = 1e-2f32;
    let x0 = u as f32 / w;
    let y0 = v as f32 / h;
    let (mut x1, mut y1) = (x0, y0);
    let (mut z0, mut z1) = (7.5 / 16.0f32, 8.5 / 16.0f32);
    match side {
        // Fall-through cases like the Java switch: WEST/DOWN swap z AND
        // extend; EAST/UP only extend.
        Side::West => {
            z0 = 8.5 / 16.0;
            z1 = 7.5 / 16.0;
            y1 = (v + size) as f32 / h;
        }
        Side::East => y1 = (v + size) as f32 / h,
        Side::Down => {
            z0 = 8.5 / 16.0;
            z1 = 7.5 / 16.0;
            x1 = (u + size) as f32 / w;
        }
        Side::Up => x1 = (u + size) as f32 / w,
    }
    let (dx, dy) = side.dir();
    let dx = dx as f32 * eps / w;
    let dy = dy as f32 * eps / h;
    let iu = |u: f32| rect.u0 + (rect.u1 - rect.u0) * u / 16.0;
    let iv = |v: f32| rect.v0 + (rect.v1 - rect.v0) * v / 16.0;
    let (u0, u1) = (iu(16.0 * (x0 - dx)), iu(16.0 * (x1 - dx)));
    let (v0, v1) = (iv(16.0 * (1.0 - y0 - dy)), iv(16.0 * (1.0 - y1 - dy)));
    let (nx, ny, nz) = side.normal();
    [
        [x0, y0, z0, u0, v0, nx, ny, nz],
        [x1, y1, z0, u1, v1, nx, ny, nz],
        [x1, y1, z1, u1, v1, nx, ny, nz],
        [x0, y0, z1, u0, v0, nx, ny, nz],
    ]
}

/// The four edge facings `FaceData` tracks, in bit-array order.
#[derive(Clone, Copy, PartialEq, Eq)]
enum Side {
    West,
    East,
    Up,
    Down,
}

impl Side {
    /// `getDirectionVec` (x,y) — the eps UV offset direction.
    fn dir(self) -> (i32, i32) {
        match self {
            Side::West => (-1, 0),
            Side::East => (1, 0),
            Side::Up => (0, 1),
            Side::Down => (0, -1),
        }
    }

    /// `remap` + `getDirectionVec` — the quad's normal: Y facings flip.
    fn normal(self) -> (f32, f32, f32) {
        match self {
            Side::West => (-1.0, 0.0, 0.0),
            Side::East => (1.0, 0.0, 0.0),
            Side::Up => (0.0, -1.0, 0.0),
            Side::Down => (0.0, 1.0, 0.0),
        }
    }
}

/// `getQuadsForSprite` for one layer: NORTH/SOUTH sheets plus the merged-run
/// rim quads from `FaceData`. `rgba`/`w`/`h` describe the whole PNG strip;
/// `frame_h` is the sprite's icon height (`sprite.getIconHeight`/`uMax`/`vMax`).
fn layer_quads(rgba: &[u8], w: u32, h: u32, frame_h: u32, tint: i32, rect: crate::atlas::Rect, groups: &mut Groups) {
    // Sheets (emitted before rims in Forge's list — same net quad set).
    let (zf, zb) = (7.5 / 16.0f32, 8.5 / 16.0f32);
    group(groups, tint).push([
        [0.0, 0.0, zf, rect.u0, rect.v1, 0.0, 0.0, -1.0],
        [0.0, 1.0, zf, rect.u0, rect.v0, 0.0, 0.0, -1.0],
        [1.0, 1.0, zf, rect.u1, rect.v0, 0.0, 0.0, -1.0],
        [1.0, 0.0, zf, rect.u1, rect.v1, 0.0, 0.0, -1.0],
    ]);
    group(groups, tint).push([
        [0.0, 0.0, zb, rect.u0, rect.v1, 0.0, 0.0, 1.0],
        [1.0, 0.0, zb, rect.u1, rect.v1, 0.0, 0.0, 1.0],
        [1.0, 1.0, zb, rect.u1, rect.v0, 0.0, 0.0, 1.0],
        [0.0, 1.0, zb, rect.u0, rect.v0, 0.0, 0.0, 1.0],
    ]);
    let (uw, vh) = (w as usize, frame_h as usize);
    if uw == 0 || vh == 0 || rgba.len() < 4 {
        return;
    }
    // FaceData bitsets [WEST, EAST, UP, DOWN] — getIndex is `v * vMax + u`
    // (vMax stride, a Forge quirk for non-square sprites); the allocation
    // covers the maximum reachable index `(vMax-1)*vMax + (uMax-1)`.
    let stride = vh * vh + uw;
    // Java's BitSet is one bit per entry; `vec![bool]` is one byte. A
    // pathological sprite (the decoder allows h ≤ 512K) would request
    // hundreds of GB and abort — skip the rims past a bound that still
    // covers every real icon (~2048px; vanilla sprites are 16px).
    if stride > (1 << 22) {
        return;
    }
    let mut face = [
        vec![false; stride],
        vec![false; stride],
        vec![false; stride],
        vec![false; stride],
    ];
    let mut translucent = false;
    let frames = (h / frame_h).max(1);
    for f in 0..frames {
        let base = (f * frame_h) as usize * uw * 4;
        let rows = frame_h.min(h - f * frame_h) as usize;
        let px = &rgba[base..(base + rows * uw * 4).min(rgba.len())];
        let mut ptv = vec![true; uw];
        for v in 0..vh {
            let mut ptu = true;
            for u in 0..uw {
                let a = layer_alpha(px, uw, vh, u, v);
                let t = a as f32 / 255.0 <= 0.1;
                if !t && a < 255 {
                    translucent = true;
                }
                if ptu && !t {
                    face[Side::West as usize][v * vh + u] = true;
                }
                if !ptu && t {
                    face[Side::East as usize][v * vh + u - 1] = true;
                }
                if ptv[u] && !t {
                    face[Side::Up as usize][v * vh + u] = true;
                }
                if !ptv[u] && t {
                    face[Side::Down as usize][(v - 1) * vh + u] = true;
                }
                ptu = t;
                ptv[u] = t;
            }
            if !ptu {
                face[Side::East as usize][v * vh + uw - 1] = true;
            }
        }
        for u in 0..uw {
            if !ptv[u] {
                face[Side::Down as usize][(vh - 1) * vh + u] = true;
            }
        }
    }
    // HORIZONTALS = {UP, DOWN}: per v-row, merged u-runs (single quad covering
    // first..last edge when the sprite has no partial alpha; contiguous runs
    // when it does — and a trailing translucent run extends to uMax, which is
    // exactly what Forge's never-updated uEnd produces).
    for (side, off) in [(Side::Up, 0i32), (Side::Down, 1)] {
        for v in 0..vh {
            let mut u_start = 0usize;
            let mut u_end = uw;
            let mut building = false;
            for u in 0..uw {
                let f = face[side as usize][v * vh + u];
                if !translucent {
                    if f {
                        if !building {
                            building = true;
                            u_start = u;
                        }
                        u_end = u + 1;
                    }
                } else if building && !f {
                    group(groups, tint).push(side_quad(side, rect, u_start as i32, v as i32 + off, (u - u_start) as i32, w as f32, frame_h as f32));
                    building = false;
                } else if !building && f {
                    building = true;
                    u_start = u;
                }
            }
            if building {
                group(groups, tint).push(side_quad(side, rect, u_start as i32, v as i32 + off, (u_end - u_start) as i32, w as f32, frame_h as f32));
            }
        }
    }
    // VERTICALS = {WEST, EAST}: per u-column, merged v-runs.
    for (side, off) in [(Side::West, 0i32), (Side::East, 1)] {
        for u in 0..uw {
            let mut v_start = 0usize;
            let mut v_end = vh;
            let mut building = false;
            for v in 0..vh {
                let f = face[side as usize][v * vh + u];
                if !translucent {
                    if f {
                        if !building {
                            building = true;
                            v_start = v;
                        }
                        v_end = v + 1;
                    }
                } else if building && !f {
                    group(groups, tint).push(side_quad(side, rect, u as i32 + off, v_start as i32, (v - v_start) as i32, w as f32, frame_h as f32));
                    building = false;
                } else if !building && f {
                    building = true;
                    v_start = v;
                }
            }
            if building {
                group(groups, tint).push(side_quad(side, rect, u as i32 + off, v_start as i32, (v_end - v_start) as i32, w as f32, frame_h as f32));
            }
        }
    }
}

/// Resolves and bakes a model file: the chain, merged texture map, then
/// either the generated-sprite path or the elements path. `Err` only when
/// Java's precheck should already have caught it (missing/malformed files,
/// unbakeable builtins) — missing *textures* degrade to the atlas's
/// missingno rect instead of failing.
pub fn bake(
    path: &str,
    read: &mut dyn FnMut(&str) -> Option<Vec<u8>>,
    atlas: &FxHashMap<String, crate::atlas::Rect>,
    atlas_px: &FxHashMap<String, (u32, u32)>,
) -> Result<Groups, String> {
    let chain = read_chain(path, read)?;
    let rect_of = |name: &str| atlas_rect(atlas, name);
    let mut groups: Groups = Vec::new();
    if chain.builtin.as_deref() == Some("builtin/generated") {
        // layer0.. contiguous, first absent stops — `ItemLayerModel`'s
        // getTextures has no upper bound (vanilla's LAYERS cap is 5); the
        // wire's 64-pair bound effectively gates absurd layer counts anyway.
        for layer in 0..64 {
            let key = format!("layer{layer}");
            let Some(tex) = chain.texture(&key) else {
                break;
            };
            let name = sprite_name(&tex);
            let rect = rect_of(&name);
            // Rim spans need the sprite's alpha; a missing PNG still leaves
            // the front/back sheets (matching a missing-texture look).
            if let Some(img) = texture_file(&tex).and_then(|f| read(&f)).and_then(|b| crate::atlas::decode_png(&b).ok()) {
                let frame_h = atlas_px.get(&name).map(|&(_, h)| h).unwrap_or(img.height);
                layer_quads(&img.rgba, img.width, img.height, frame_h, layer, rect, &mut groups);
            } else {
                layer_quads(&[], 0, 0, 1, layer, rect, &mut groups);
            }
        }
        if groups.is_empty() {
            return Err(format!("{path}: generated model with no layers"));
        }
        let total: usize = groups.iter().map(|(_, q)| q.len()).sum();
        if total > 65536 {
            return Err(format!("{path}: {total} quads exceeds bound"));
        }
        return Ok(groups);
    }
    let elements = chain.elements();
    if elements.is_empty() {
        return Err(format!("{path}: no elements in model chain"));
    }
    // Sanity bound: Java's own quad-export gate rejects past 65536 quads, so
    // anything larger here is a hostile/corrupt file, not a real model.
    if elements.len() > 4096 {
        return Err(format!("{path}: {} elements exceeds bound", elements.len()));
    }
    for element in elements {
        let rotation = element.rotation.as_ref().map(|r| PartRotation {
            origin: [r.origin[0] * 0.0625, r.origin[1] * 0.0625, r.origin[2] * 0.0625],
            axis: r.axis.clone(),
            angle: r.angle,
            rescale: r.rescale,
        });
        for facing in Facing::ALL {
            let Some(face) = element.faces.get(facing.name()) else {
                continue;
            };
            // Unresolved texture → missingno quad (vanilla draws it too).
            let tex = chain.texture(&face.texture).unwrap_or_else(|| MISSING.to_string());
            let rect = rect_of(&sprite_name(&tex));
            group(&mut groups, face.tintindex).push(bake_face(
                element.from,
                element.to,
                facing,
                face,
                rotation.as_ref(),
                (0, 0),
                false,
                rect,
            ));
        }
    }
    if groups.iter().all(|(_, q)| q.is_empty()) {
        return Err(format!("{path}: elements produced no quads"));
    }
    let total: usize = groups.iter().map(|(_, q)| q.len()).sum();
    if total > 65536 {
        return Err(format!("{path}: {total} quads exceeds bound"));
    }
    Ok(groups)
}

// ---------------------------------------------------------------------------
// Block-state bake (`TAG_STATE_FILE`, tag 68): a state's resolved variant(s)
// as `(model file, x, y, uvlock)` parts, baked here into the `StateQuad`
// shape `StateTable.encodeQuad` ships — replacing the per-state Java
// `IBakedModel.getQuads` export for JSON-derived block models.
//
// `StatePart` is what Java's blockstate resolution emits: one `variants[key]`
// entry or one matching `multipart` `apply`. `ModelRotation` handles the
// x/y/uvLock fields; `MultipartBakedModel` selection and custom state
// mappers stay Java-side.

/// One `(model, x, y, uvlock)` entry from a blockstate `variants`/`apply`.
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub struct StatePart {
    pub path: String,
    /// Variant `x`/`y` as quarter-turns (the wire's degrees / 90).
    pub x: u8,
    pub y: u8,
    pub uvlock: bool,
    /// Forge V1 variant `textures` overlay — empty for vanilla variants.
    pub textures: Vec<(String, String)>,
}

/// `FaceBakery.getFaceShadeColor` — the baked vertex colour when the
/// element's `shade` flag is on: face brightness as ARGB gray; `-1`
/// (`0xFFFFFFFF`) when shading is off.
fn shade_color(facing: Facing, shade: bool) -> u32 {
    if !shade {
        return u32::MAX;
    }
    let b: f32 = match facing {
        Facing::Down => 0.5,
        Facing::Up => 1.0,
        Facing::North | Facing::South => 0.8,
        Facing::West | Facing::East => 0.6,
    };
    let i = (b * 255.0).clamp(0.0, 255.0) as u32;
    0xFF00_0000 | i << 16 | i << 8 | i
}

/// `StateTable.spriteOpaque`: whether every sprite texel the quad's UVs
/// cover is fully opaque — the occlusion certificate for the meshing side.
/// `uvs` are the quad's emitted atlas UVs, `rect` the sprite's atlas rect,
/// `(w, h)` the icon dims, `px` the sprite's frame-0 RGBA — exactly the
/// `getFrameTextureData(0)` Java scans, sent-override pixels included.
fn sprite_opaque(
    uvs: &[[f32; 2]; 4],
    rect: crate::atlas::Rect,
    (w, h): (u32, u32),
    px: &[u8],
) -> bool {
    let (du, dv) = (rect.u1 - rect.u0, rect.v1 - rect.v0);
    if du <= 0.0 || dv <= 0.0 || w == 0 || h == 0 || px.len() < (w * h * 4) as usize {
        return false;
    }
    let (mut x0, mut y0, mut x1, mut y1) = (f32::MAX, f32::MAX, -f32::MAX, -f32::MAX);
    for [u, v] in uvs {
        let su = (u - rect.u0) / du * w as f32;
        let sv = (v - rect.v0) / dv * h as f32;
        x0 = x0.min(su);
        x1 = x1.max(su);
        y0 = y0.min(sv);
        y1 = y1.max(sv);
    }
    let (xa, xb) = ((x0.floor() as i32).max(0), (x1.floor() as i32).min(w as i32 - 1));
    let (ya, yb) = ((y0.floor() as i32).max(0), (y1.floor() as i32).min(h as i32 - 1));
    for y in ya..=yb {
        for x in xa..=xb {
            if px[(y as usize * w as usize + x as usize) * 4 + 3] != 0xFF {
                return false;
            }
        }
    }
    true
}

/// What the state bake needs from the asset world: file bytes by
/// `assets/...` path, and a sprite's frame-0 pixels `(rgba, iconW, iconH)`
/// by sprite name (`domain:path`) — `None` when no pixels exist at all.
pub trait AssetIo {
    fn asset(&mut self, path: &str) -> Option<Vec<u8>>;
    fn sprite_pixels(&mut self, name: &str) -> Option<std::rc::Rc<(Vec<u8>, u32, u32)>>;
}

/// Bakes one block state's variant list into `StateQuad`s. The generated
/// (`builtin/generated`) chain is legal for completeness; its quads land in
/// the general bucket with `shouldApplyDiffuseLighting` false.
pub fn bake_state(
    parts: &[StatePart],
    io: &mut dyn AssetIo,
    atlas: &FxHashMap<String, crate::atlas::Rect>,
    atlas_px: &FxHashMap<String, (u32, u32)>,
) -> Result<Vec<crate::world::StateQuad>, String> {
    let mut out: Vec<crate::world::StateQuad> = Vec::new();
    for part in parts {
        let chain = read_chain(&part.path, &mut |p: &str| io.asset(p))?;
        let rot = (part.x, part.y);
        let ov: Option<&[(String, String)]> =
            if part.textures.is_empty() { None } else { Some(&part.textures) };
        if chain.builtin.as_deref() == Some("builtin/generated") {
            // A generated model as block geometry is not a vanilla pattern but
            // a legal chain; its quads all sit in the general bucket.
            let mut groups: Groups = Vec::new();
            for layer in 0..64 {
                let key = format!("layer{layer}");
                let Some(tex) = chain.texture_with(ov, &key) else { break };
                let name = sprite_name(&tex);
                let rect = atlas_rect(atlas, &name);
                if let Some(img) =
                    texture_file(&tex).and_then(|f| io.asset(&f)).and_then(|b| crate::atlas::decode_png(&b).ok())
                {
                    let frame_h = atlas_px.get(&name).map(|&(_, h)| h).unwrap_or(img.height);
                    layer_quads(&img.rgba, img.width, img.height, frame_h, layer, rect, &mut groups);
                } else {
                    layer_quads(&[], 0, 0, 1, layer, rect, &mut groups);
                }
            }
            for (tint, quads) in groups {
                // The layer's sprite — the same probe as element faces.
                let tex = chain.texture_with(ov, &format!("layer{tint}")).unwrap_or_else(|| MISSING.to_string());
                let name = sprite_name(&tex);
                let rect = atlas_rect(atlas, &name);
                let probe = io.sprite_pixels(&name).or_else(|| io.sprite_pixels("minecraft:missingno"));
                for quad in quads {
                    let mut uvs = [[0.0; 2]; 4];
                    let mut pos = [glam::Vec3::ZERO; 4];
                    for v in 0..4 {
                        pos[v] = glam::Vec3::new(quad[v][0], quad[v][1], quad[v][2]);
                        uvs[v] = [quad[v][3], quad[v][4]];
                    }
                    let opaque =
                        probe.as_ref().is_some_and(|px| sprite_opaque(&uvs, rect, (px.1, px.2), &px.0));
                    out.push(crate::world::StateQuad {
                        pos,
                        uv: uvs,
                        color: [u32::MAX; 4],
                        cull: None,
                        face: face_facing_dir(&quad),
                        diffuse: false,
                        opaque,
                        tinted: tint >= 0,
                        tint_index: tint.clamp(0, 15) as u8,
                        layer: None,
                    });
                }
            }
            continue;
        }
        let elements = chain.elements();
        if elements.is_empty() {
            return Err(format!("{}: no elements in model chain", part.path));
        }
        if elements.len() > 4096 {
            return Err(format!("{}: {} elements exceeds bound", part.path, elements.len()));
        }
        for element in elements {
            let rotation = element.rotation.as_ref().map(|r| PartRotation {
                origin: [r.origin[0] * 0.0625, r.origin[1] * 0.0625, r.origin[2] * 0.0625],
                axis: r.axis.clone(),
                angle: r.angle,
                rescale: r.rescale,
            });
            for facing in Facing::ALL {
                let Some(face) = element.faces.get(facing.name()) else { continue };
                let tex = chain.texture_with(ov, &face.texture).unwrap_or_else(|| MISSING.to_string());
                let rect = atlas_rect(atlas, &sprite_name(&tex));
                let quad = bake_face(
                    element.from,
                    element.to,
                    facing,
                    face,
                    rotation.as_ref(),
                    rot,
                    part.uvlock,
                    rect,
                );
                // `ModelLoader`: the cullFace bucket rotates with the model;
                // a null cullFace stays in the general list.
                let cull = face.cullface.as_deref().and_then(facing_of).map(|c| rotate_face(c, rot));
                push_state_quad(&mut out, io, atlas, &chain, ov, &quad, facing, cull, face, element.shade);
            }
        }
    }
    if out.len() > 65536 {
        return Err(format!("{} quads exceeds bound", out.len()));
    }
    Ok(out)
}

/// The sprite's atlas rect, or missingno's when the name is absent.
fn atlas_rect(atlas: &FxHashMap<String, crate::atlas::Rect>, name: &str) -> crate::atlas::Rect {
    atlas
        .get(name)
        .or_else(|| atlas.get("minecraft:missingno"))
        .or_else(|| atlas.get("missingno"))
        .copied()
        .unwrap_or(crate::atlas::Rect { u0: 0.0, v0: 0.0, u1: 1.0, v1: 0.0 })
}

/// Converts a `bake_face` quad into a `StateQuad` — the record
/// `StateTable.encodeQuad` ships for `IBakedModel.getQuads` output.
fn push_state_quad(
    out: &mut Vec<crate::world::StateQuad>,
    io: &mut dyn AssetIo,
    atlas: &FxHashMap<String, crate::atlas::Rect>,
    chain: &Chain,
    overlay: Option<&[(String, String)]>,
    quad: &Quad,
    declared: Facing,
    cull: Option<Facing>,
    face: &Face,
    shade: bool,
) {
    let detected = face_facing(quad);
    let mut uvs = [[0.0; 2]; 4];
    let mut pos = [glam::Vec3::ZERO; 4];
    for v in 0..4 {
        pos[v] = glam::Vec3::new(quad[v][0], quad[v][1], quad[v][2]);
        uvs[v] = [quad[v][3], quad[v][4]];
    }
    let tex = chain.texture_with(overlay, &face.texture).unwrap_or_else(|| MISSING.to_string());
    let name = sprite_name(&tex);
    let rect = atlas_rect(atlas, &name);
    // A missing/unloadable sprite bakes as generated missingno pixels
    // in Java — all alpha 0xFF, hence opaque. The missingno sprite
    // (override or file) gives the same answer.
    let probe = io.sprite_pixels(&name).or_else(|| io.sprite_pixels("minecraft:missingno"));
    let opaque = probe.is_some_and(|px| sprite_opaque(&uvs, rect, (px.1, px.2), &px.0));
    out.push(crate::world::StateQuad {
        pos,
        uv: uvs,
        color: [shade_color(declared, shade); 4],
        cull: cull.map(|c| crate::world::Dir::ALL[c as usize]),
        face: Some(crate::world::Dir::ALL[detected as usize]),
        diffuse: shade,
        opaque,
        tinted: face.tintindex >= 0,
        tint_index: face.tintindex.clamp(0, 15) as u8,
        layer: None,
    });
}

/// `Facing` from a JSON direction name (`"up"` etc.); `cullface` and faces
/// share the vocabulary.
fn facing_of(name: &str) -> Option<Facing> {
    Facing::ALL.iter().copied().find(|f| f.name() == name)
}

/// `face_facing` as a `world::Dir` (the detected normal of a baked quad).
fn face_facing_dir(quad: &Quad) -> Option<crate::world::Dir> {
    Some(crate::world::Dir::ALL[face_facing(quad) as usize])
}

/// Packs tint groups into `GlList` records (mode 7, stride 32, the
/// position3/uv2/normal3 element table `EntityModels.writeMesh` uses).
/// Pairs map Java's harvested `(tintIndex, mesh)` — a tint with no baked
/// quads still gets an (empty) mesh so the flat node draws nothing.
pub fn group_lists(groups: &Groups, pairs: &[(i32, u32)]) -> Vec<crate::GlList> {
    let mut out = Vec::with_capacity(pairs.len());
    for &(tint, mesh) in pairs {
        let quads = groups.iter().find(|(t, _)| *t == tint).map(|(_, q)| q.as_slice()).unwrap_or(&[]);
        let mut bytes = Vec::with_capacity(quads.len() * 128);
        for quad in quads {
            for vertex in quad {
                for f in vertex {
                    bytes.extend_from_slice(&f.to_le_bytes());
                }
            }
        }
        out.push(crate::GlList {
            id: mesh,
            mode: 7,
            vertices: (quads.len() * 4) as u32,
            stride: 32,
            elements: vec![
                crate::GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                crate::GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
                crate::GlElement { usage: 1, ty: 0, count: 3, offset: 20 },
            ],
            bytes,
        });
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn no_read() -> impl FnMut(&str) -> Option<Vec<u8>> {
        |_| None
    }

    fn atlas() -> (FxHashMap<String, crate::atlas::Rect>, FxHashMap<String, (u32, u32)>) {
        let rect = crate::atlas::Rect { u0: 0.25, v0: 0.5, u1: 0.375, v1: 0.75 };
        (
            FxHashMap::from_iter([
                ("minecraft:items/apple".to_string(), rect),
                ("minecraft:missingno".to_string(), crate::atlas::Rect { u0: 0.0, v0: 0.0, u1: 0.125, v1: 0.125 }),
            ]),
            FxHashMap::from_iter([("minecraft:items/apple".to_string(), (16, 16))]),
        )
    }

    fn files(entries: &[(&str, &str)]) -> impl FnMut(&str) -> Option<Vec<u8>> {
        let map: FxHashMap<String, Vec<u8>> = entries.iter().map(|(k, v)| (k.to_string(), v.as_bytes().to_vec())).collect();
        move |path| map.get(path).cloned()
    }

    /// `AssetIo` over a literal file map; sprite pixels are an all-opaque
    /// 16x16 (or a caller-supplied per-name table).
    struct TestIo {
        files: FxHashMap<String, Vec<u8>>,
        pixels: FxHashMap<String, std::rc::Rc<(Vec<u8>, u32, u32)>>,
    }

    impl TestIo {
        fn new(entries: &[(&str, &str)]) -> Self {
            let files = entries.iter().map(|(k, v)| (k.to_string(), v.as_bytes().to_vec())).collect();
            let opaque = std::rc::Rc::new((vec![0xFFu8; 16 * 16 * 4], 16u32, 16u32));
            TestIo { files, pixels: FxHashMap::from_iter([("minecraft:missingno".to_string(), opaque)]) }
        }

        fn with_pixels(mut self, name: &str, rgba: Vec<u8>, w: u32, h: u32) -> Self {
            self.pixels.insert(name.to_string(), std::rc::Rc::new((rgba, w, h)));
            self
        }
    }

    impl AssetIo for TestIo {
        fn asset(&mut self, path: &str) -> Option<Vec<u8>> {
            self.files.get(path).cloned()
        }
        fn sprite_pixels(&mut self, name: &str) -> Option<std::rc::Rc<(Vec<u8>, u32, u32)>> {
            self.pixels.get(name).cloned()
        }
    }

    /// 4x4 opaque PNG block at (1..5, 1..5) of a 16x16 sprite — the generated
    /// path is exercised by calling `layer_quads` directly (decode_png needs
    /// zlib). In ItemLayerModel's bottom-up v space the block is v=11..14.
    #[test]
    fn generated_sheets_and_rims() {
        let mut px = vec![0u8; 16 * 16 * 4];
        for y in 1..5i32 {
            for x in 1..5i32 {
                px[(y * 16 + x) as usize * 4 + 3] = 0xFF;
            }
        }
        let rect = crate::atlas::Rect { u0: 0.0, v0: 0.0, u1: 1.0, v1: 1.0 };
        let mut groups: Groups = Vec::new();
        layer_quads(&px, 16, 16, 16, 0, rect, &mut groups);
        let quads = &groups[0].1;
        // NORTH/SOUTH sheets + UP/DOWN/WEST/EAST merged rims.
        assert_eq!(quads.len(), 2 + 4);
        // Front sheet is NORTH-facing at z = 7.5/16, back SOUTH at 8.5/16.
        assert!(quads[0].iter().all(|v| (v[2] - 7.5 / 16.0).abs() < 1e-6 && v[7] == -1.0));
        assert!(quads[1].iter().all(|v| (v[2] - 8.5 / 16.0).abs() < 1e-6 && v[7] == 1.0));
        // UP rim: x = 1..5/16, flat at y = 11/16, remap'd normal is DOWN.
        let up = &quads[2];
        assert!(up.iter().all(|v| (v[1] - 11.0 / 16.0).abs() < 1e-6 && v[6] == -1.0));
        assert!((up[0][0] - 1.0 / 16.0).abs() < 1e-6 && (up[1][0] - 5.0 / 16.0).abs() < 1e-6);
        // DOWN rim at v+1 = 15/16, z swapped (8.5 first), remap'd normal UP.
        let down = &quads[3];
        assert!(down.iter().all(|v| (v[1] - 15.0 / 16.0).abs() < 1e-6 && v[6] == 1.0));
        assert!((down[0][2] - 8.5 / 16.0).abs() < 1e-6);
        // WEST rim flat at x = 1/16 normal -x; EAST at u+1 = 5/16 normal +x.
        let west = &quads[4];
        assert!(west.iter().all(|v| (v[0] - 1.0 / 16.0).abs() < 1e-6 && v[5] == -1.0));
        let east = &quads[5];
        assert!(east.iter().all(|v| (v[0] - 5.0 / 16.0).abs() < 1e-6 && v[5] == 1.0));
    }

    #[test]
    fn chain_resolves_textures_and_elements() {
        let mut read = files(&[
            ("assets/minecraft/models/item/x.json",
             r#"{"parent":"item/generated","textures":{"layer0":"items/apple"}}"#),
            ("assets/minecraft/models/item/generated.json",
             r#"{"parent":"builtin/generated"}"#),
        ]);
        let chain = read_chain("assets/minecraft/models/item/x.json", &mut read).unwrap();
        assert_eq!(chain.builtin.as_deref(), Some("builtin/generated"));
        assert_eq!(chain.texture("layer0").as_deref(), Some("items/apple"));
    }

    #[test]
    fn chain_cycle_and_missing_stop() {
        let mut cyclic = files(&[
            ("assets/minecraft/models/item/a.json", r#"{"parent":"item/b"}"#),
            ("assets/minecraft/models/item/b.json", r#"{"parent":"item/a"}"#),
        ]);
        assert!(read_chain("assets/minecraft/models/item/a.json", &mut cyclic).is_err());
        assert!(read_chain("assets/minecraft/models/item/gone.json", &mut no_read()).is_err());
    }

    #[test]
    fn element_faces_group_by_tint() {
        let mut read = files(&[
            ("assets/minecraft/models/item/cube.json", r##"{
                "textures":{"side":"items/apple"},
                "elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{
                    "up":{"texture":"#side","tintindex":3},
                    "north":{"texture":"#side"},
                    "down":{"uv":[0,0,16,16],"rotation":90,"texture":"missing_literal"}
                }}]}"##),
        ]);
        let (atlas, px) = atlas();
        // Facing::ALL order: down (-1, missing_literal) then up (3) then north (-1).
        let groups = bake("assets/minecraft/models/item/cube.json", &mut read, &atlas, &px).unwrap();
        assert_eq!(groups.len(), 2);
        assert_eq!(groups[0].0, -1);
        assert_eq!(groups[0].1.len(), 2); // down + north
        assert_eq!(groups[1].0, 3);
        assert_eq!(groups[1].1.len(), 1); // up
        // down sampled the missingno rect; north the apple rect.
        assert!(groups[0].1[0].iter().all(|v| v[3] >= 0.0 && v[3] <= 0.125));
        assert!(groups[0].1[1].iter().all(|v| v[3] >= 0.25 && v[3] <= 0.375));
    }

    #[test]
    fn element_face_positions_and_normals() {
        let rect = crate::atlas::Rect { u0: 0.0, v0: 0.0, u1: 1.0, v1: 1.0 };
        let face = Face { uv: None, rotation: 0, texture: String::new(), cullface: None, tintindex: -1 };
        let up = bake_face([0.0, 0.0, 0.0], [16.0, 16.0, 16.0], Facing::Up, &face, None, (0, 0), false, rect);
        assert!(up.iter().all(|v| (v[1] - 1.0).abs() < 1e-6), "up face at max y");
        assert!(up.iter().all(|v| v[6] == 1.0), "up face normal is +y");
        // from.y > to.y inverts the winding — resnap keeps the quad coherent.
        let inv = bake_face([0.0, 16.0, 0.0], [16.0, 0.0, 16.0], Facing::Up, &face, None, (0, 0), false, rect);
        assert!(inv.iter().all(|v| v[4..8].iter().all(|f| f.is_finite())));
    }

    #[test]
    fn group_lists_packs_pairs() {
        let groups: Groups = vec![(-1, vec![[[0.5f32; 8]; 4]]), (2, vec![])];
        let lists = group_lists(&groups, &[(-1, 7), (2, 9)]);
        assert_eq!(lists.len(), 2);
        assert_eq!(lists[0].id, 7);
        assert_eq!(lists[0].vertices, 4);
        assert_eq!(lists[0].bytes.len(), 128);
        assert_eq!(lists[1].id, 9);
        assert_eq!(lists[1].vertices, 0);
        assert!(lists[1].bytes.is_empty());
    }

    /// A one-element cube model file baked through `bake_state`: cullface
    /// buckets rotate with the variant, shade colour is per-element, the
    /// declared face's tintindex flags the quad.
    #[test]
    fn state_cube_with_rotation_and_cull() {
        let mut io = TestIo::new(&[
            ("assets/minecraft/models/block/cube.json", r##"{
                "textures":{"all":"blocks/stone"},
                "elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{
                    "up":{"texture":"#all","cullface":"up","tintindex":1},
                    "north":{"texture":"#all","cullface":"north"}
                }}]}"##),
        ])
        .with_pixels("minecraft:blocks/stone", vec![0xFFu8; 16 * 16 * 4], 16, 16);
        let rect = crate::atlas::Rect { u0: 0.0, v0: 0.0, u1: 0.25, v1: 0.25 };
        let atlas = FxHashMap::from_iter([("minecraft:blocks/stone".to_string(), rect)]);
        let px = FxHashMap::default();
        let parts = vec![StatePart {
            path: "assets/minecraft/models/block/cube.json".into(),
            x: 1, // 90 degrees X
            y: 0,
            uvlock: false,
            textures: Vec::new(),
        }];
        let quads = bake_state(&parts, &mut io, &atlas, &px).unwrap();
        assert_eq!(quads.len(), 2);
        // cullface "up" rotated once around X -> NORTH (UP -> NORTH -> ...).
        let up = quads.iter().find(|q| q.cull == Some(crate::world::Dir::North)).expect("up->north cull");
        assert!(up.tinted);
        // cullface "north" rotated once around X -> DOWN.
        let north = quads.iter().find(|q| q.cull == Some(crate::world::Dir::Down)).expect("north->down cull");
        assert!(!north.tinted);
        // shade colors differ per declared face (UP=1.0, NORTH=0.8 brightness).
        assert_ne!(up.color[0], north.color[0]);
        // Opaque sprite -> opaque certificate.
        assert!(up.opaque && north.opaque);
        // Positions rotated about (0.5,0.5,0.5): the cube stays unit.
        for q in &quads {
            for p in q.pos {
                assert!(p.x >= -1e-4 && p.x <= 1.0 + 1e-4 && p.y >= -1e-4 && p.y <= 1.0 + 1e-4);
            }
        }
    }

    #[test]
    fn rotate_face_and_vertex_tables() {
        // rotateFace: X first, then Y unless the face ended on the Y axis.
        assert_eq!(rotate_face(Facing::Up, (1, 0)), Facing::North);
        assert_eq!(rotate_face(Facing::Up, (2, 0)), Facing::Down);
        assert_eq!(rotate_face(Facing::North, (0, 1)), Facing::East);
        assert_eq!(rotate_face(Facing::North, (1, 1)), Facing::Down); // X made it Y-axis -> no Y turn
        assert_eq!(rotate_face(Facing::East, (0, 2)), Facing::West);
        // rotateVertex: X-axis faces permute by quartersX; faces ENDING on
        // the Y axis permute by quartersY (UP rotated 0 X-turns stays Y).
        assert_eq!(rotate_vertex(Facing::East, 0, (1, 0)), 1);
        assert_eq!(rotate_vertex(Facing::Up, 0, (0, 1)), 1);
        assert_eq!(rotate_vertex(Facing::Up, 0, (1, 1)), 0); // X turned UP->NORTH (Z axis), no Y add
        assert_eq!(rotate_vertex(Facing::North, 0, (0, 1)), 0); // stays Z-axis -> no Y add
        assert_eq!(rotate_vertex(Facing::North, 0, (1, 1)), 1); // X turned NORTH->DOWN (Y axis), +qy
    }

    #[test]
    fn uv_lock_identity_and_rotation() {
        // (x0,y0) identity -> raw rect, face rotation 0.
        assert_eq!(apply_uv_lock([0.0, 0.0, 16.0, 16.0], Facing::Up, (0, 0)), ([0.0, 0.0, 16.0, 16.0], 0));
        // Table entry X90_Y0/UP = UV_ROTATION_INVERSE per FaceBakery's static init.
        assert_eq!(
            apply_uv_lock([4.0, 2.0, 12.0, 8.0], Facing::Up, (1, 0)),
            ([16.0 - 4.0, 16.0 - 2.0, 16.0 - 12.0, 16.0 - 8.0], 0)
        );
        // And a genuine UV_ROTATION_90 entry: X90_Y0/EAST.
        assert_eq!(
            apply_uv_lock([4.0, 2.0, 12.0, 8.0], Facing::East, (1, 0)),
            ([16.0 - 2.0, 12.0, 16.0 - 8.0, 4.0], 90)
        );
    }

    #[test]
    fn sprite_opaque_scan() {
        let rect = crate::atlas::Rect { u0: 0.0, v0: 0.0, u1: 1.0, v1: 1.0 };
        // Fully opaque.
        assert!(sprite_opaque(&[[0.0, 0.0]; 4], rect, (16, 16), &vec![0xFFu8; 16 * 16 * 4]));
        // One transparent texel in range -> not opaque.
        let mut px = vec![0xFFu8; 16 * 16 * 4];
        px[3] = 0;
        assert!(!sprite_opaque(&[[0.0, 0.0]; 4], rect, (16, 16), &px));
        // Degenerate inputs fail closed.
        assert!(!sprite_opaque(&[[0.0, 0.0]; 4], rect, (0, 0), &[]));
    }

    /// Forge V1 variant `textures`: the part's map wins per-key over the
    /// model's own `textures`, including `#ref` indirection inside it.
    #[test]
    fn state_part_texture_overlay_remaps_sprites() {
        let mut io = TestIo::new(&[
            ("assets/minecraft/models/block/cube.json", r##"{
                "textures":{"side":"blocks/stone","all":"#side"},
                "elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{
                    "up":{"texture":"#all","cullface":"up"},
                    "north":{"texture":"#side"}
                }}]}"##),
        ])
        .with_pixels("minecraft:blocks/dirt", vec![0xFFu8; 16 * 16 * 4], 16, 16)
        .with_pixels("minecraft:blocks/stone", vec![0xFFu8; 16 * 16 * 4], 16, 16);
        let stone = crate::atlas::Rect { u0: 0.0, v0: 0.0, u1: 0.25, v1: 0.25 };
        let dirt = crate::atlas::Rect { u0: 0.5, v0: 0.5, u1: 0.75, v1: 0.75 };
        let atlas = FxHashMap::from_iter([
            ("minecraft:blocks/stone".to_string(), stone),
            ("minecraft:blocks/dirt".to_string(), dirt),
        ]);
        let px = FxHashMap::default();
        // Overlay remaps `side` -> dirt; `#all` (model's own ref to `#side`)
        // resolves through the merged map and lands on dirt too.
        let parts = vec![StatePart {
            path: "assets/minecraft/models/block/cube.json".into(),
            x: 0, y: 0, uvlock: false,
            textures: vec![("side".to_string(), "blocks/dirt".to_string())],
        }];
        let quads = bake_state(&parts, &mut io, &atlas, &px).unwrap();
        assert_eq!(quads.len(), 2);
        for q in &quads {
            for [u, v] in q.uv {
                assert!((0.5..=0.75).contains(&u) && (0.5..=0.75).contains(&v),
                    "face landed off the dirt rect: {u},{v}");
            }
        }
    }

    /// A part whose JSON chain breaks fails the whole bake, not silently half.
    #[test]
    fn state_part_missing_model_errors() {
        let mut io = TestIo::new(&[]);
        let (atlas, px) = atlas();
        let parts = vec![StatePart {
            path: "assets/minecraft/models/block/gone.json".into(),
            x: 0,
            y: 0,
            uvlock: false,
            textures: Vec::new(),
        }];
        assert!(bake_state(&parts, &mut io, &atlas, &px).is_err());
    }
}

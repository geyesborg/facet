//! Block models, resolved and baked on the Rust side from the asset roots.
//!
//! Java only tells us each state's model location (`ns:path#variant`, from its state
//! mapper). From there this follows the game's own data files:
//! blockstate file → variant(s) (vanilla `variants`, `multipart`, or Forge's
//! `forge_marker` format) → model JSON with `parent` inheritance and `#texture` variables →
//! elements → quads, baked the way `FaceBakery` does it (same vertex order, default UVs,
//! UV rotation, element rotation with rescale, 90° variant rotations, cullface rotation).
//! Not handled yet: `uvlock`, custom model loaders (OBJ/B3D, code-built `IBakedModel`s).

use std::collections::{BTreeMap, HashMap, HashSet};
use std::sync::Arc;

use glam::{Mat3, Vec3};
use serde_json::{Map, Value};

use crate::assets::Assets;
use crate::atlas::Atlas;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Dir {
    Down,
    Up,
    North,
    South,
    West,
    East,
}

impl Dir {
    pub const ALL: [Dir; 6] = [Dir::Down, Dir::Up, Dir::North, Dir::South, Dir::West, Dir::East];

    fn from_name(name: &str) -> Option<Dir> {
        Some(match name {
            "down" | "bottom" => Dir::Down,
            "up" | "top" => Dir::Up,
            "north" => Dir::North,
            "south" => Dir::South,
            "west" => Dir::West,
            "east" => Dir::East,
            _ => return None,
        })
    }

    pub fn offset(self) -> glam::IVec3 {
        use glam::IVec3;
        match self {
            Dir::Down => IVec3::NEG_Y,
            Dir::Up => IVec3::Y,
            Dir::North => IVec3::NEG_Z,
            Dir::South => IVec3::Z,
            Dir::West => IVec3::NEG_X,
            Dir::East => IVec3::X,
        }
    }

    /// The direction closest to `v`.
    fn nearest(v: Vec3) -> Dir {
        let a = v.abs();
        if a.x >= a.y && a.x >= a.z {
            if v.x > 0.0 { Dir::East } else { Dir::West }
        } else if a.y >= a.z {
            if v.y > 0.0 { Dir::Up } else { Dir::Down }
        } else if v.z > 0.0 {
            Dir::South
        } else {
            Dir::North
        }
    }

    /// Vanilla's fixed directional shading.
    fn shade(self) -> f32 {
        match self {
            Dir::Down => 0.5,
            Dir::Up => 1.0,
            Dir::North | Dir::South => 0.8,
            Dir::West | Dir::East => 0.6,
        }
    }
}

/// One baked quad, in block space (`0..1`), counter-clockwise seen from outside.
#[derive(Clone, Debug)]
pub struct BakedQuad {
    pub pos: [Vec3; 4],
    /// Atlas coordinates.
    pub uv: [[f32; 2]; 4],
    /// Skip this quad when the neighbour on this side hides it.
    pub cull: Option<Dir>,
    pub tinted: bool,
    pub shade: f32,
    /// The quad's facing (`BakedQuad.getFace`, from its normal): drives smooth lighting.
    pub face: Dir,
    /// Lies on the block boundary for its facing (vanilla `fillQuadBounds` flag 0).
    pub flush: bool,
}

/// Vanilla's bounds flag 0: all corners on the block face for `face` (within 1e-4).
fn flush(face: Dir, pos: &[Vec3; 4]) -> bool {
    pos.iter().all(|p| match face {
        Dir::Down => p.y < 1.0e-4,
        Dir::Up => p.y > 0.9999,
        Dir::North => p.z < 1.0e-4,
        Dir::South => p.z > 0.9999,
        Dir::West => p.x < 1.0e-4,
        Dir::East => p.x > 0.9999,
    })
}

#[derive(Debug, Default)]
pub struct BlockModel {
    pub quads: Vec<BakedQuad>,
}

/// A blockstate variant: which model, how it's rotated, texture overrides (Forge format).
#[derive(Clone, Debug, Default)]
struct Variant {
    model: Option<String>,
    x: i32,
    y: i32,
    textures: HashMap<String, String>,
}

#[derive(Debug)]
struct RawModel {
    parent: Option<String>,
    textures: HashMap<String, String>,
    elements: Option<Vec<Element>>,
}

#[derive(Debug)]
struct Element {
    from: Vec3,
    to: Vec3,
    rotation: Option<(Vec3, Vec3, f32, bool)>,
    shade: bool,
    faces: Vec<(Dir, Face)>,
}

#[derive(Debug)]
struct Face {
    uv: Option<[f32; 4]>,
    texture: String,
    cullface: Option<Dir>,
    rotation: i32,
    tinted: bool,
}

/// A model's elements and its fully merged texture variables.
type Resolved = (Arc<Vec<Element>>, HashMap<String, String>);

#[derive(Default)]
pub struct Models {
    blockstates: HashMap<String, Option<Arc<Value>>>,
    raw: HashMap<String, Option<Arc<RawModel>>>,
    baked: HashMap<String, Option<Arc<BlockModel>>>,
    reported: HashSet<String>,
}

impl Models {
    /// The baked model for a model location (`ns:path#variant`), or `None` when it can't be
    /// resolved (reported once per location).
    pub fn bake(&mut self, location: &str, assets: &mut Assets, atlas: &Atlas) -> Option<Arc<BlockModel>> {
        if let Some(done) = self.baked.get(location) {
            return done.clone();
        }
        let result = self.bake_uncached(location, assets, atlas);
        let model = match result {
            Ok(model) => Some(Arc::new(model)),
            Err(err) => {
                if self.reported.insert(location.to_string()) {
                    log::warn!(target: "rustvulkan", "model {location}: {err}");
                }
                None
            }
        };
        self.baked.insert(location.to_string(), model.clone());
        model
    }

    fn bake_uncached(&mut self, location: &str, assets: &mut Assets, atlas: &Atlas) -> Result<BlockModel, String> {
        let (file, variant) = location.split_once('#').unwrap_or((location, "normal"));
        let (ns, path) = split_location(file);
        let blockstate = self
            .blockstate(&format!("assets/{ns}/blockstates/{path}.json"), assets)
            .ok_or("no blockstate file")?;
        let variants = select_variants(&blockstate, variant)?;
        let mut model = BlockModel::default();
        for v in variants {
            let name = v.model.as_deref().ok_or("variant without a model")?;
            let (elements, textures) = self.resolve(name, ns, assets, &v.textures)?;
            let rotation = Mat3::from_rotation_y((-v.y as f32).to_radians()) * Mat3::from_rotation_x((-v.x as f32).to_radians());
            for element in elements.iter() {
                bake_element(element, &textures, rotation, atlas, &mut model.quads);
            }
        }
        Ok(model)
    }

    fn blockstate(&mut self, path: &str, assets: &mut Assets) -> Option<Arc<Value>> {
        self.blockstates
            .entry(path.to_string())
            .or_insert_with(|| {
                let bytes = assets.read(path)?;
                serde_json::from_slice(&bytes).ok().map(Arc::new)
            })
            .clone()
    }

    /// Elements and fully merged texture variables of a blockstate model reference.
    fn resolve(
        &mut self,
        name: &str,
        default_ns: &str,
        assets: &mut Assets,
        overrides: &HashMap<String, String>,
    ) -> Result<Resolved, String> {
        let (ns, path) = split_location_or(name, default_ns);
        // Blockstate model names are relative to models/block/ in 1.12; fall back to models/.
        let first = [format!("{ns}:block/{path}"), format!("{ns}:{path}")]
            .into_iter()
            .find(|loc| self.raw(loc, assets).is_some())
            .ok_or_else(|| format!("model {name} not found"))?;
        let mut textures = HashMap::new();
        let mut elements = None;
        let mut next = Some(first);
        let mut depth = 0;
        while let Some(loc) = next.take() {
            depth += 1;
            if depth > 32 || loc.starts_with("builtin/") || loc.starts_with("minecraft:builtin/") {
                break;
            }
            let raw = self.raw(&loc, assets).ok_or_else(|| format!("parent model {loc} not found"))?;
            for (k, v) in &raw.textures {
                textures.entry(k.clone()).or_insert_with(|| v.clone());
            }
            if elements.is_none() {
                elements = raw.elements.as_ref().map(|e| e.iter().map(Element::clone_shallow).collect::<Vec<_>>());
            }
            next = raw.parent.clone();
        }
        for (k, v) in overrides {
            textures.insert(k.clone(), v.clone());
        }
        Ok((Arc::new(elements.unwrap_or_default()), textures))
    }

    fn raw(&mut self, location: &str, assets: &mut Assets) -> Option<Arc<RawModel>> {
        if let Some(found) = self.raw.get(location) {
            return found.clone();
        }
        let (ns, path) = split_location(location);
        let parsed = assets
            .read(&format!("assets/{ns}/models/{path}.json"))
            .and_then(|b| serde_json::from_slice::<Value>(&b).ok())
            .map(|v| Arc::new(parse_model(&v)));
        self.raw.insert(location.to_string(), parsed.clone());
        parsed
    }
}

impl Element {
    fn clone_shallow(&self) -> Element {
        Element {
            from: self.from,
            to: self.to,
            rotation: self.rotation,
            shade: self.shade,
            faces: self
                .faces
                .iter()
                .map(|(d, f)| {
                    (*d, Face { uv: f.uv, texture: f.texture.clone(), cullface: f.cullface, rotation: f.rotation, tinted: f.tinted })
                })
                .collect(),
        }
    }
}

/// `ns:path` → (`ns`, `path`), namespace defaulting to `minecraft`.
fn split_location(loc: &str) -> (&str, &str) {
    split_location_or(loc, "minecraft")
}

fn split_location_or<'a>(loc: &'a str, default_ns: &'a str) -> (&'a str, &'a str) {
    loc.split_once(':').unwrap_or((default_ns, loc))
}

fn parse_props(variant: &str) -> BTreeMap<&str, &str> {
    variant.split(',').filter_map(|kv| kv.split_once('=')).collect()
}

/// The variants a blockstate file selects for a variant string.
fn select_variants(blockstate: &Value, variant: &str) -> Result<Vec<Variant>, String> {
    if blockstate.get("forge_marker").is_some() {
        return Ok(vec![forge_variant(blockstate, variant)]);
    }
    if let Some(variants) = blockstate.get("variants").and_then(Value::as_object) {
        let wanted = parse_props(variant);
        let entry = variants
            .get(variant)
            .or_else(|| variants.iter().find(|(k, _)| parse_props(k) == wanted).map(|(_, v)| v))
            .ok_or_else(|| format!("no variant {variant}"))?;
        return Ok(vec![vanilla_variant(entry)]);
    }
    if let Some(parts) = blockstate.get("multipart").and_then(Value::as_array) {
        let props = parse_props(variant);
        return Ok(parts
            .iter()
            .filter(|part| part.get("when").is_none_or(|w| when_matches(w, &props)))
            .filter_map(|part| part.get("apply").map(vanilla_variant))
            .collect());
    }
    Err("blockstate has neither variants nor multipart".into())
}

/// A vanilla variant entry: an object, or a weighted list (take the first).
fn vanilla_variant(entry: &Value) -> Variant {
    let obj = entry.as_array().and_then(|a| a.first()).unwrap_or(entry);
    let mut v = Variant::default();
    merge_variant(&mut v, obj);
    v
}

fn merge_variant(v: &mut Variant, obj: &Value) {
    let obj = obj.as_array().and_then(|a| a.first()).unwrap_or(obj);
    if let Some(m) = obj.get("model").and_then(Value::as_str) {
        v.model = Some(m.to_string());
    }
    if let Some(x) = obj.get("x").and_then(Value::as_i64) {
        v.x = x as i32;
    }
    if let Some(y) = obj.get("y").and_then(Value::as_i64) {
        v.y = y as i32;
    }
    if let Some(t) = obj.get("textures").and_then(Value::as_object) {
        for (k, val) in t {
            if let Some(s) = val.as_str() {
                v.textures.insert(k.clone(), s.to_string());
            }
        }
    }
}

/// Forge blockstate v1: `defaults`, then either the full variant key or one entry per
/// property (`variants.<prop>.<value>`) merged on top.
fn forge_variant(blockstate: &Value, variant: &str) -> Variant {
    let mut v = Variant::default();
    if let Some(defaults) = blockstate.get("defaults") {
        merge_variant(&mut v, defaults);
    }
    let Some(variants) = blockstate.get("variants").and_then(Value::as_object) else {
        return v;
    };
    if let Some(full) = variants.get(variant) {
        merge_variant(&mut v, full);
        return v;
    }
    for (prop, value) in parse_props(variant) {
        if let Some(entry) = variants.get(prop).and_then(|p| p.get(value)) {
            merge_variant(&mut v, entry);
        }
    }
    v
}

/// Multipart `when`: all listed properties match (values may be `a|b`), or `OR`/`AND` lists.
fn when_matches(when: &Value, props: &BTreeMap<&str, &str>) -> bool {
    let Some(obj) = when.as_object() else {
        return false;
    };
    if let Some(any) = obj.get("OR").and_then(Value::as_array) {
        return any.iter().any(|w| when_matches(w, props));
    }
    if let Some(all) = obj.get("AND").and_then(Value::as_array) {
        return all.iter().all(|w| when_matches(w, props));
    }
    obj.iter().all(|(k, v)| {
        let want = match v {
            Value::String(s) => s.clone(),
            other => other.to_string(),
        };
        let have = props.get(k.as_str()).copied().unwrap_or("");
        want.split('|').any(|w| w == have)
    })
}

/// A full cube with one atlas tile on every face, culled on every side: fluids and the
/// flat-colour fallback.
pub fn cube(atlas: &Atlas, tile: usize, tinted: bool) -> BlockModel {
    let rect = atlas.rect(tile);
    let quads = Dir::ALL
        .iter()
        .map(|&dir| {
            let pos = corners(dir, Vec3::ZERO, Vec3::ONE);
            let uv = std::array::from_fn(|i| {
                let [u, v] = vertex_uv([0.0, 0.0, 16.0, 16.0], 0, i);
                rect.at(u, v)
            });
            BakedQuad { pos, uv, cull: Some(dir), tinted, shade: dir.shade(), face: dir, flush: true }
        })
        .collect();
    BlockModel { quads }
}

fn parse_model(v: &Value) -> RawModel {
    let parent = v.get("parent").and_then(Value::as_str).map(|p| {
        let (pns, path) = split_location_or(p, "minecraft");
        format!("{pns}:{path}")
    });
    let textures = v
        .get("textures")
        .and_then(Value::as_object)
        .map(|t| t.iter().filter_map(|(k, v)| v.as_str().map(|s| (k.clone(), s.to_string()))).collect())
        .unwrap_or_default();
    let elements = v.get("elements").and_then(Value::as_array).map(|els| els.iter().filter_map(parse_element).collect());
    RawModel { parent, textures, elements }
}

fn vec3(v: Option<&Value>) -> Option<Vec3> {
    let a = v?.as_array()?;
    Some(Vec3::new(a.first()?.as_f64()? as f32, a.get(1)?.as_f64()? as f32, a.get(2)?.as_f64()? as f32))
}

fn parse_element(e: &Value) -> Option<Element> {
    let from = vec3(e.get("from"))? / 16.0;
    let to = vec3(e.get("to"))? / 16.0;
    let rotation = e.get("rotation").and_then(|r| {
        let origin = vec3(r.get("origin"))? / 16.0;
        let axis = match r.get("axis")?.as_str()? {
            "x" => Vec3::X,
            "y" => Vec3::Y,
            "z" => Vec3::Z,
            _ => return None,
        };
        let angle = r.get("angle")?.as_f64()? as f32;
        let rescale = r.get("rescale").and_then(Value::as_bool).unwrap_or(false);
        Some((origin, axis, angle, rescale))
    });
    let shade = e.get("shade").and_then(Value::as_bool).unwrap_or(true);
    let faces = e
        .get("faces")
        .and_then(Value::as_object)
        .map(|f: &Map<String, Value>| {
            f.iter()
                .filter_map(|(name, face)| {
                    let dir = Dir::from_name(name)?;
                    let uv = face.get("uv").and_then(Value::as_array).and_then(|a| {
                        let n: Vec<f32> = a.iter().filter_map(|x| x.as_f64().map(|x| x as f32)).collect();
                        (n.len() == 4).then(|| [n[0], n[1], n[2], n[3]])
                    });
                    Some((
                        dir,
                        Face {
                            uv,
                            texture: face.get("texture")?.as_str()?.to_string(),
                            cullface: face.get("cullface").and_then(Value::as_str).and_then(Dir::from_name),
                            rotation: face.get("rotation").and_then(Value::as_i64).unwrap_or(0) as i32,
                            tinted: face.get("tintindex").and_then(Value::as_i64).is_some_and(|t| t >= 0),
                        },
                    ))
                })
                .collect()
        })
        .unwrap_or_default();
    Some(Element { from, to, rotation, shade, faces })
}

/// Follows `#variable` references to a texture name.
fn resolve_texture(name: &str, textures: &HashMap<String, String>) -> Option<String> {
    let mut current = name.to_string();
    for _ in 0..16 {
        match current.strip_prefix('#') {
            Some(var) => current = textures.get(var)?.clone(),
            None => return Some(current),
        }
    }
    None
}

/// `EnumFaceDirection` corner order for each face of an element spanning `f..t`.
fn corners(dir: Dir, f: Vec3, t: Vec3) -> [Vec3; 4] {
    let v = Vec3::new;
    match dir {
        Dir::Down => [v(f.x, f.y, t.z), v(f.x, f.y, f.z), v(t.x, f.y, f.z), v(t.x, f.y, t.z)],
        Dir::Up => [v(f.x, t.y, f.z), v(f.x, t.y, t.z), v(t.x, t.y, t.z), v(t.x, t.y, f.z)],
        Dir::North => [v(t.x, t.y, f.z), v(t.x, f.y, f.z), v(f.x, f.y, f.z), v(f.x, t.y, f.z)],
        Dir::South => [v(f.x, t.y, t.z), v(f.x, f.y, t.z), v(t.x, f.y, t.z), v(t.x, t.y, t.z)],
        Dir::West => [v(f.x, t.y, f.z), v(f.x, f.y, f.z), v(f.x, f.y, t.z), v(f.x, t.y, t.z)],
        Dir::East => [v(t.x, t.y, t.z), v(t.x, f.y, t.z), v(t.x, f.y, f.z), v(t.x, t.y, f.z)],
    }
}

/// `BlockPart` default UVs (in 0..16 pixels) when a face doesn't give any.
fn default_uv(dir: Dir, f: Vec3, t: Vec3) -> [f32; 4] {
    let (f, t) = (f * 16.0, t * 16.0);
    match dir {
        Dir::Down => [f.x, 16.0 - t.z, t.x, 16.0 - f.z],
        Dir::Up => [f.x, f.z, t.x, t.z],
        Dir::North => [16.0 - t.x, 16.0 - t.y, 16.0 - f.x, 16.0 - f.y],
        Dir::South => [f.x, 16.0 - t.y, t.x, 16.0 - f.y],
        Dir::West => [f.z, 16.0 - t.y, t.z, 16.0 - f.y],
        Dir::East => [16.0 - t.z, 16.0 - t.y, 16.0 - f.z, 16.0 - f.y],
    }
}

/// `BlockFaceUV.getVertexU/V` with the face's UV rotation, as 0..1 within the tile.
fn vertex_uv(uv: [f32; 4], rotation: i32, i: usize) -> [f32; 2] {
    let j = (i + (rotation.rem_euclid(360) / 90) as usize) % 4;
    let u = uv[if j == 0 || j == 1 { 0 } else { 2 }];
    let v = uv[if j == 0 || j == 3 { 1 } else { 3 }];
    [u / 16.0, v / 16.0]
}

fn bake_element(element: &Element, textures: &HashMap<String, String>, variant: Mat3, atlas: &Atlas, out: &mut Vec<BakedQuad>) {
    let center = Vec3::splat(0.5);
    for (dir, face) in &element.faces {
        let mut pos = corners(*dir, element.from, element.to);
        if let Some((origin, axis, angle, rescale)) = element.rotation {
            let rot = Mat3::from_axis_angle(axis, angle.to_radians());
            let scale = if rescale && angle != 0.0 {
                let k = 1.0 / angle.to_radians().cos();
                Vec3::ONE + (Vec3::ONE - axis) * (k - 1.0)
            } else {
                Vec3::ONE
            };
            for p in &mut pos {
                *p = rot * (*p - origin) * scale + origin;
            }
        }
        for p in &mut pos {
            *p = variant * (*p - center) + center;
        }
        let uv = face.uv.unwrap_or_else(|| default_uv(*dir, element.from, element.to));
        let tile = resolve_texture(&face.texture, textures).and_then(|t| atlas.tile(&t)).unwrap_or(Atlas::MISSING);
        let rect = atlas.rect(tile);
        let uv = std::array::from_fn(|i| {
            let [u, v] = vertex_uv(uv, face.rotation, i);
            rect.at(u, v)
        });
        let normal = (pos[1] - pos[0]).cross(pos[2] - pos[0]);
        let facing = Dir::nearest(normal);
        out.push(BakedQuad {
            pos,
            uv,
            cull: face.cullface.map(|c| Dir::nearest(variant * c.offset().as_vec3())),
            tinted: face.tinted,
            shade: if element.shade { facing.shade() } else { 1.0 },
            face: facing,
            flush: flush(facing, &pos),
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    /// A throwaway asset root with vanilla-shaped files.
    fn assets(files: &[(&str, &str)]) -> (Assets, std::path::PathBuf) {
        let dir = std::env::temp_dir().join(format!("rv-models-{}-{}", std::process::id(), files.len()));
        for (name, body) in files {
            let path = dir.join(name);
            std::fs::create_dir_all(path.parent().unwrap()).unwrap();
            std::fs::File::create(path).unwrap().write_all(body.as_bytes()).unwrap();
        }
        (Assets::open(&[dir.to_string_lossy().into_owned()]), dir)
    }

    const CUBE: &str = r##"{ "elements": [ { "from": [0,0,0], "to": [16,16,16], "faces": {
        "down":  { "texture": "#down",  "cullface": "down" },
        "up":    { "texture": "#up",    "cullface": "up" },
        "north": { "texture": "#north", "cullface": "north" },
        "south": { "texture": "#south", "cullface": "south" },
        "west":  { "texture": "#west",  "cullface": "west" },
        "east":  { "texture": "#east",  "cullface": "east" } } } ] }"##;
    const CUBE_ALL: &str = r##"{ "parent": "block/cube", "textures": { "particle": "#all", "down": "#all", "up": "#all",
        "north": "#all", "east": "#all", "south": "#all", "west": "#all" } }"##;

    #[test]
    fn cube_all_bakes_six_outward_faces_with_cullfaces() {
        let (mut a, dir) = assets(&[
            ("assets/minecraft/blockstates/stone.json", r#"{ "variants": { "normal": { "model": "stone" } } }"#),
            ("assets/minecraft/models/block/stone.json", r#"{ "parent": "block/cube_all", "textures": { "all": "blocks/stone" } }"#),
            ("assets/minecraft/models/block/cube_all.json", CUBE_ALL),
            ("assets/minecraft/models/block/cube.json", CUBE),
        ]);
        let atlas = Atlas::build(&mut a);
        let model = Models::default().bake("minecraft:stone#normal", &mut a, &atlas).unwrap();
        assert_eq!(model.quads.len(), 6);
        for q in &model.quads {
            let normal = (q.pos[1] - q.pos[0]).cross(q.pos[2] - q.pos[0]).normalize();
            let cull = q.cull.unwrap();
            assert_eq!(normal, cull.offset().as_vec3(), "faces point toward their cullface");
        }
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn variant_rotation_turns_cullfaces_and_multipart_combines_parts() {
        let (mut a, dir) = assets(&[
            ("assets/minecraft/blockstates/log.json", r#"{ "variants": { "axis=x": { "model": "slab", "x": 90, "y": 90 } } }"#),
            ("assets/minecraft/blockstates/fence.json", r#"{ "multipart": [
                { "apply": { "model": "slab" } },
                { "when": { "north": "true" }, "apply": { "model": "slab" } },
                { "when": { "OR": [ { "east": "true" }, { "west": "true|maybe" } ] }, "apply": { "model": "slab", "y": 90 } } ] }"#),
            ("assets/minecraft/models/block/slab.json", r##"{ "elements": [ { "from": [0,0,0], "to": [16,8,16], "faces": {
                "up": { "texture": "#t" }, "down": { "texture": "#t", "cullface": "down" } } } ] }"##),
        ]);
        let atlas = Atlas::build(&mut a);
        let mut models = Models::default();
        let log = models.bake("minecraft:log#axis=x", &mut a, &atlas).unwrap();
        let culled: Vec<Dir> = log.quads.iter().filter_map(|q| q.cull).collect();
        assert_eq!(culled, vec![Dir::West], "down rotated x=90 then y=90 faces west");
        let fence = models.bake("minecraft:fence#east=false,north=true,west=maybe", &mut a, &atlas).unwrap();
        assert_eq!(fence.quads.len(), 6, "base + north + OR part, two faces each");
        assert!(models.bake("minecraft:missing#normal", &mut a, &atlas).is_none());
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn forge_blockstates_merge_defaults_and_properties() {
        let bs: Value = serde_json::from_str(
            r#"{ "forge_marker": 1, "defaults": { "model": "mymod:base", "textures": { "all": "mymod:blocks/a" } },
                 "variants": { "color": { "red": { "textures": { "all": "mymod:blocks/red" } } },
                               "facing": { "east": { "y": 90 } } } }"#,
        )
        .unwrap();
        let v = select_variants(&bs, "color=red,facing=east").unwrap().remove(0);
        assert_eq!(v.model.as_deref(), Some("mymod:base"));
        assert_eq!(v.textures["all"], "mymod:blocks/red");
        assert_eq!(v.y, 90);
    }

    #[test]
    fn uv_rotation_follows_block_face_uv() {
        let uv = [0.0, 0.0, 16.0, 16.0];
        assert_eq!(vertex_uv(uv, 0, 0), [0.0, 0.0]);
        assert_eq!(vertex_uv(uv, 0, 2), [1.0, 1.0]);
        assert_eq!(vertex_uv(uv, 90, 0), [0.0, 1.0]);
    }
}

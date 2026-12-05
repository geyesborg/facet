//! MSC3 GPU replay harness for the first JavaMesher compute slice.
//!
//! The CPU mesh_replay oracle remains the semantic reference. This binary packs
//! the same capture into GPU tables, runs mesh_replay_gpu.wgsl for the strict
//! full-cube smooth-AO subset, and byte-compares each supported cell against
//! celloracle.bin (written by `mesh_replay --dump-oracle`).
//!
//! Run: cargo run --release --bin mesh_gpu_replay -- ../build/meshdump

use std::collections::HashMap;
use std::path::Path;

use bytemuck::{Pod, Zeroable};
use wgpu::util::DeviceExt;

const VOL: usize = 18 * 18 * 18;
const SEC_RAW: usize = 0;
const SEC_LIGHT: usize = SEC_RAW + VOL;
const SEC_AO: usize = SEC_LIGHT + VOL;
const SEC_RES: usize = SEC_AO + VOL;
const SEC_TINT: usize = SEC_RES + 4096;
const SEC_INFO: usize = SEC_TINT + 4096;
const SEC_COMBINED: usize = SEC_INFO + 4096;
const SEC_BIOME: usize = SEC_COMBINED + VOL;
const SEC_TNOISE: usize = SEC_BIOME + 324;
const SEC_STRIDE: usize = SEC_TNOISE + 324;
const VERT_CAP: usize = 128;
// Per-slot counts [cell*4+layer] followed by vertex-pool offsets at +16384.
const COUNTS_U32: usize = 4096 * 4 * 2;
const OUT_U32: usize = 4096 * 4 * VERT_CAP * 7;
const OUT_BYTES: usize = OUT_U32 * 4;
const COUNTS_BYTES: usize = COUNTS_U32 * 4;
const SORT_CAP: usize = 1024;
const SORTED_U32: usize = 4 + SORT_CAP * 4 * 7;
const SORTED_BYTES: usize = SORTED_U32 * 4;
const DENSE_CAP_VERTS: usize = 32768;
const DENSE_HEADER_U32: usize = 16;
const DENSE_U32: usize = DENSE_HEADER_U32 + 4 * DENSE_CAP_VERTS * 7;
const DENSE_BYTES: usize = DENSE_U32 * 4;

struct Reader<'a> {
    data: &'a [u8],
    pos: usize,
}

impl<'a> Reader<'a> {
    fn new(data: &'a [u8]) -> Self {
        Self { data, pos: 0 }
    }
    fn i32(&mut self) -> i32 {
        let v = i32::from_be_bytes(self.data[self.pos..self.pos + 4].try_into().unwrap());
        self.pos += 4;
        v
    }
    fn u32le(&mut self) -> u32 {
        let v = u32::from_le_bytes(self.data[self.pos..self.pos + 4].try_into().unwrap());
        self.pos += 4;
        v
    }
    fn f32(&mut self) -> f32 {
        f32::from_bits(self.i32() as u32)
    }
    fn bytes(&mut self, n: usize) -> &'a [u8] {
        let b = &self.data[self.pos..self.pos + n];
        self.pos += n;
        b
    }
    fn string(&mut self) -> String {
        let n = self.i32() as usize;
        String::from_utf8_lossy(self.bytes(n)).into_owned()
    }
}

#[derive(Default)]
struct RawFacts {
    render_type: i32,
    layer_mask: i32,
    default_invisible: bool,
    opaque_cube: bool,
    full_cube: bool,
    light_opacity: i32,
    light_value: i32,
    offset_type: i32,
    class_name: String,
    registry: String,
    bbox: [f32; 6],
    material_flags: i32,
    liquid_level: i32,
    full_block: bool,
    face_shape_solid: i32,
}

#[derive(Default, Clone)]
struct Quad {
    data: Vec<i32>,
    elements: Vec<(i32, i32, i32, i32)>, // usage, type, component count, uv index
    class_name: String,
    face: i32,
    tint_index: i32,
    shade: bool,
    item_layout: bool,
}

#[derive(Default)]
struct Model {
    ao: bool,
    quads: [[Vec<Quad>; 7]; 4],
    weighted: bool,
    variants: Vec<(i32, [[Vec<Quad>; 7]; 4])>,
    class_name: String,
}

struct Section {
    pos: [i32; 3],
    camera: [f32; 3],
    biome: Vec<u8>,
    raw: Vec<i32>,
    light: Vec<i32>,
    combined: Vec<i32>,
    ao: Vec<f32>,
    res: Vec<i32>,
    tints: HashMap<(i32, i32), i32>,
    layers: [Vec<u8>; 4],
}

struct Table {
    facts: HashMap<i32, RawFacts>,
    models: HashMap<i32, Model>,
}

fn parse_table(path: &Path) -> Table {
    let data = std::fs::read(path).expect("statetable.bin");
    let mut r = Reader::new(&data);
    assert_eq!(r.i32(), 0x4D535431, "table magic");
    let mut table = Table { facts: HashMap::new(), models: HashMap::new() };
    while r.pos < data.len() {
        let kind = r.i32();
        if kind == 1 {
            let id = r.i32();
            let render_type = r.i32();
            let layer_mask = r.i32();
            let default_invisible = r.i32() != 0;
            let opaque_cube = r.i32() != 0;
            let full_cube = r.i32() != 0;
            let _tile_entity = r.i32();
            let _ao_value = r.f32();
            let light_opacity = r.i32();
            let light_value = r.i32();
            let offset_type = r.i32();
            let _should_overridden = r.i32();
            let _does_overridden = r.i32();
            let class_name = r.string();
            let registry = r.string();
            // v2 facts extension: material flags, liquid level, fullBlock,
            // bounding box, face-shape bits. The first GPU slice does not use
            // them, but consuming them keeps the parser aligned.
            let material_flags = r.i32();
            let liquid_level = r.i32();
            let full_block = r.i32() != 0;
            let mut bbox = [0.0f32; 6];
            for b in &mut bbox {
                *b = r.f32();
            }
            let face_shape_solid = r.i32();
            table.facts.insert(id, RawFacts {
                render_type, layer_mask, default_invisible, opaque_cube, full_cube,
                light_opacity, light_value, offset_type, class_name, registry, bbox,
                material_flags, liquid_level, full_block, face_shape_solid,
            });
        } else if kind == 4 || kind == 5 {
            let res_id = r.i32();
            let ao = r.i32() != 0;
            let class_name = r.string();
            let weighted = kind == 5;
            let mut model = Model { ao, weighted, class_name, ..Default::default() };
            if weighted {
                let nv = r.i32();
                for _ in 0..nv {
                    let weight = r.i32();
                    let quads = parse_layered_quad_lists(&mut r);
                    model.variants.push((weight, quads));
                }
            } else {
                model.quads = parse_layered_quad_lists(&mut r);
            }
            table.models.insert(res_id, model);
        } else {
            panic!("unsupported table record kind {kind}; regenerate the MSC3 capture");
        }
    }
    table
}

fn parse_quad_lists(r: &mut Reader) -> [Vec<Quad>; 7] {
    let mut out: [Vec<Quad>; 7] = Default::default();
    for face in 0..7 {
        let nq = r.i32();
        for _ in 0..nq {
            let dlen = r.i32() as usize;
            let qface = r.i32();
            let tint = r.i32();
            let shade = r.i32() != 0;
            let qcls = r.string();
            let nelem = r.i32();
            let item_layout = dlen == 28 && nelem == 4;
            let mut elements = Vec::with_capacity(nelem as usize);
            for _ in 0..nelem {
                elements.push((r.i32(), r.i32(), r.i32(), r.i32()));
            }
            let mut data = Vec::with_capacity(dlen);
            for _ in 0..dlen {
                data.push(r.i32());
            }
            out[face].push(Quad { data, elements, class_name: qcls, face: qface, tint_index: tint, shade, item_layout });
        }
    }
    out
}

fn parse_layered_quad_lists(r: &mut Reader) -> [[Vec<Quad>; 7]; 4] {
    let mut out: [[Vec<Quad>; 7]; 4] = Default::default();
    for layer in 0..4 {
        out[layer] = parse_quad_lists(r);
    }
    out
}

fn parse_sections(path: &Path) -> Vec<Section> {
    let data = std::fs::read(path).expect("sections.bin");
    let mut r = Reader::new(&data);
    assert_eq!(r.i32(), 0x4D534333, "sections magic: MSC3 required");
    let mut out = Vec::new();
    while r.pos < data.len() {
        let pos = [r.i32(), r.i32(), r.i32()];
        let camera = [r.f32(), r.f32(), r.f32()];
        let mut raw = Vec::with_capacity(VOL);
        for _ in 0..VOL { raw.push(r.i32()); }
        let mut light = Vec::with_capacity(VOL);
        for _ in 0..VOL { light.push(r.i32()); }
        let mut combined = Vec::with_capacity(VOL);
        for _ in 0..VOL { combined.push(r.i32()); }
        let mut ao = Vec::with_capacity(VOL);
        for _ in 0..VOL { ao.push(r.f32()); }
        let biome = r.bytes(324).to_vec();
        let mut res = Vec::with_capacity(4096);
        for _ in 0..4096 { res.push(r.i32()); }
        let nti = r.i32();
        let mut tints = HashMap::new();
        for _ in 0..nti {
            let cell = r.i32();
            let tint = r.i32();
            let multiplier = r.i32();
            tints.insert((cell, tint), multiplier);
        }
        let mut layers: [Vec<u8>; 4] = Default::default();
        for layer in &mut layers {
            let len = r.i32() as usize;
            *layer = r.bytes(len).to_vec();
        }
        out.push(Section { pos, camera, biome, raw, light, combined, ao, res, tints, layers });
    }
    out
}

#[derive(Clone, Copy)]
struct OracleCell {
    cell: u32,
    len: [u32; 4],
    off: [usize; 4],
}

struct OracleSection {
    cells: Vec<OracleCell>,
}

struct OracleFile {
    data: Vec<u8>,
    sections: Vec<OracleSection>,
}

impl OracleFile {
    fn layer(&self, section: usize, index: usize, layer: usize) -> &[u8] {
        let c = &self.sections[section].cells[index];
        &self.data[c.off[layer]..c.off[layer] + c.len[layer] as usize]
    }
}

fn parse_oracle(path: &Path) -> OracleFile {
    let data = std::fs::read(path).expect("celloracle.bin — run mesh_replay --dump-oracle first");
    let mut r = Reader::new(&data);
    assert_eq!(&r.bytes(4), b"MCR1");
    let nsec = r.u32le() as usize;
    let mut sections = Vec::with_capacity(nsec);
    for _ in 0..nsec {
        let _pos = [r.u32le(), r.u32le(), r.u32le()];
        let mut cells = Vec::with_capacity(4096);
        for _ in 0..4096 {
            let cell = r.u32le();
            let len = [r.u32le(), r.u32le(), r.u32le(), r.u32le()];
            let mut off = [0usize; 4];
            for layer in 0..4 {
                off[layer] = r.pos;
                r.pos += len[layer] as usize;
            }
            cells.push(OracleCell { cell, len, off });
        }
        sections.push(OracleSection { cells });
    }
    OracleFile { data, sections }
}

#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
struct GpuFacts {
    a: [u32; 4],
    b: [u32; 4],
    bbox_min: [f32; 4],
    bbox_max: [f32; 4],
    c: [u32; 4],
    d: [u32; 4],
}

#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
struct GpuModel {
    qc: [[u32; 4]; 14],
    info: [u32; 4],
    extra: [u32; 4],
}

#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
struct GpuQuad {
    data: [u32; 28],
    meta: [u32; 12],
}

fn vertex_type_size(ty: i32) -> Option<i32> {
    // VertexFormatElement.EnumType ordinals: FLOAT, UBYTE, BYTE, USHORT,
    // SHORT, UINT, INT. The Java fast path supports the first five only.
    match ty {
        0 => Some(4),
        1 | 2 => Some(1),
        3 | 4 => Some(2),
        _ => None,
    }
}

fn pack_elem(byte_off: i32, ty: i32, count: i32, size: i32) -> u32 {
    (byte_off as u32 & 0xff)
        | ((ty as u32 & 7) << 8)
        | ((count as u32 & 15) << 11)
        | ((size as u32 & 7) << 15)
}

/// Reconstructs the Java QuadPlan for a captured baked quad. VertexFormat
/// offsets are cumulative  values, so the element list captured in
/// MSC3 is sufficient for the standard contiguous formats. Returns element
/// descriptors for position/color/uv0/uv1/normal plus the byte stride.
fn quad_decode_plan(q: &Quad) -> Option<([u32; 5], u32)> {
    let mut elems = [0u32; 5];
    let mut present = [false; 5];
    let mut byte_off = 0i32;
    for &(usage, ty, count, index) in &q.elements {
        let Some(size) = vertex_type_size(ty) else { return None };
        let slot = match usage {
            0 => Some(0), // POSITION
            1 => Some(4), // NORMAL
            2 => Some(1), // COLOR
            3 if index == 0 => Some(2), // UV0
            3 if index == 1 => Some(3), // UV1
            _ => None,
        };
        if let Some(slot) = slot {
            elems[slot] = pack_elem(byte_off, ty, count, size);
            present[slot] = true;
        }
        byte_off += size * count;
    }
    let stride = byte_off;
    if stride <= 0 || q.data.len() != stride as usize || q.data.len() > 28 {
        return None;
    }
    if !present[0] || (elems[0] >> 11) & 15 < 3 {
        return None;
    }
    Some((elems, stride as u32))
}

fn cpu_qdec(q: &Quad, vertex_start_bytes: u32, desc: u32, component: u32) -> f32 {
    let count = (desc >> 11) & 15;
    if component >= count {
        return 0.0;
    }
    let size = (desc >> 15) & 7;
    let pos = vertex_start_bytes + (desc & 255) + size * component;
    let index = (pos >> 2) as usize;
    let offset = pos & 3;
    let mut bits = (q.data[index] as u32) >> (offset * 8);
    if (pos + size - 1) / 4 != pos >> 2 {
        bits |= (q.data[index + 1] as u32) << ((4 - offset) * 8);
    }
    let mask = (256u32 << (8 * (size - 1))) - 1;
    bits &= mask;
    match (desc >> 8) & 7 {
        0 => f32::from_bits(bits),
        1 => bits as f32 / 255.0f32,
        3 => bits as f32 / 65535.0f32,
        2 => (bits as u8 as i8) as f32 / 127.0f32,
        _ => (bits as u16 as i16) as f32 / 32767.0f32,
    }
}

fn cpu_qpos(q: &Quad, stride: u32, desc: u32, v: u32) -> [f32; 3] {
    let vs = v * stride;
    [
        cpu_qdec(q, vs, desc, 0),
        cpu_qdec(q, vs, desc, 1),
        cpu_qdec(q, vs, desc, 2),
    ]
}

/// Exact host evaluation of the generated cross-product normal, including the
/// f32 accumulation followed by double-precision sqrt/reciprocal in Java.
fn generated_quad_normal(q: &Quad, elems: &[u32; 5], stride: u32) -> [f32; 3] {
    let ndesc = elems[4];
    if ((ndesc >> 11) & 15) >= 3 {
        let nx0 = cpu_qdec(q, 0, ndesc, 0);
        let ny0 = cpu_qdec(q, 0, ndesc, 1);
        let nz0 = cpu_qdec(q, 0, ndesc, 2);
        if nx0 != -1.0 || ny0 != -1.0 || nz0 != -1.0 {
            return [0.0; 3];
        }
    }
    let p0 = cpu_qpos(q, stride, elems[0], 0);
    let p1 = cpu_qpos(q, stride, elems[0], 1);
    let p2 = cpu_qpos(q, stride, elems[0], 2);
    let p3 = cpu_qpos(q, stride, elems[0], 3);
    let ax = p3[0] - p1[0];
    let ay = p3[1] - p1[1];
    let az = p3[2] - p1[2];
    let bx = p2[0] - p0[0];
    let by = p2[1] - p0[1];
    let bz = p2[2] - p0[2];
    let mut gnx = by * az - bz * ay;
    let mut gny = ax * bz - az * bx;
    let mut gnz = bx * ay - by * ax;
    let sum = gnx * gnx + gny * gny + gnz * gnz;
    let nlen = (1.0f64 / (sum as f64).sqrt()) as f32;
    gnx *= nlen;
    gny *= nlen;
    gnz *= nlen;
    [gnx, gny, gnz]
}

fn quad_gpu_meta(q: &Quad) -> Option<[u32; 12]> {
    let (elems, stride) = quad_decode_plan(q)?;
    let mut meta = [0u32; 12];
    meta[0] = q.face as u32;
    meta[1] = q.tint_index as u32;
    meta[2] = u32::from(q.shade);
    meta[3] = stride;
    meta[4..9].copy_from_slice(&elems);
    let gn = generated_quad_normal(q, &elems, stride);
    meta[9] = gn[0].to_bits();
    meta[10] = gn[1].to_bits();
    meta[11] = gn[2].to_bits();
    Some(meta)
}

fn quad_lists_supported(facts: &RawFacts, quads: &[[Vec<Quad>; 7]; 4]) -> bool {
    for layer in 0..4 {
        if facts.layer_mask & (1 << layer) == 0 {
            continue;
        }
        let mut total = 0usize;
        for face_list in 0..7 {
            total += quads[layer][face_list].len();
            for q in &quads[layer][face_list] {
                // The captured class must be plain BakedQuad: subclasses may
                // override pipe() with arbitrary Java behaviour. A future table
                // version can export the exact pipeOverridden boolean instead.
                if q.class_name != "net.minecraft.client.renderer.block.model.BakedQuad"
                    || quad_decode_plan(q).is_none()
                    || !(q.tint_index == -1 || q.tint_index == 0)
                {
                    return false;
                }
            }
        }
        if total > VERT_CAP / 4 {
            return false;
        }
    }
    true
}

fn vanilla_model_class(class: &str) -> bool {
    // BuildCraft's ModelPipe is deterministic for a resolved extended state and
    // render layer (verified bytecode: random is unused; layer branching is
    // captured per layer). Other arbitrary mod models remain conservative.
    class.contains("VanillaModelWrapper") || class.contains("MultipartBakedModel") || class.contains("WeightedBakedModel")
        || class.ends_with("ModelPipe")
}

fn eligible(facts: &RawFacts, model: &Model) -> bool {
    if facts.render_type != 3 || facts.layer_mask == 0 || facts.default_invisible
        || !vanilla_model_class(&model.class_name)
    {
        return false;
    }
    if model.weighted {
        !model.variants.is_empty()
            && model.variants.iter().all(|(_, quads)| quad_lists_supported(facts, quads))
    } else {
        quad_lists_supported(facts, &model.quads)
    }
}

fn fact_class_bits(f: &RawFacts) -> u32 {
    let fence_like = f.class_name.ends_with("BlockFence") || f.class_name.ends_with("BlockPane")
        || f.class_name.ends_with("BlockWall") || f.class_name.ends_with("BlockFenceGate");
    let snow = f.class_name.ends_with("BlockSnow");
    let leaves = f.class_name.ends_with("BlockOldLeaf") || f.class_name.ends_with("BlockNewLeaf");
    let pistonish = f.class_name.contains("Piston") || f.class_name.contains("BlockStairs");
    u32::from(f.default_invisible)
        | u32::from(fence_like) << 1
        | u32::from(snow) << 2
        | u32::from(leaves) << 3
        | u32::from(pistonish) << 4
        | u32::from(f.class_name.contains("BlockBeacon")) << 5
        | u32::from(f.class_name.contains("BlockCauldron")) << 6
        | u32::from(f.class_name.contains("BlockHopper")) << 7
}

fn fill_model(quads: &mut Vec<GpuQuad>, lists: &[[Vec<Quad>; 7]; 4]) -> GpuModel {
    let mut pod = GpuModel::zeroed();
    pod.info[0] = 1;
    for layer in 0..4 {
        for face_list in 0..7 {
            let list_index = layer * 7 + face_list;
            let base = quads.len() as u32;
            let count = lists[layer][face_list].len() as u32;
            for q in &lists[layer][face_list] {
                let mut data = [0u32; 28];
                for (dst, &src) in data.iter_mut().zip(&q.data) {
                    *dst = src as u32;
                }
                let meta = quad_gpu_meta(q).expect("eligible quad decode plan");
                quads.push(GpuQuad { data, meta });
            }
            let slot = list_index / 2;
            if list_index & 1 == 0 {
                pod.qc[slot][0] = base;
                pod.qc[slot][1] = count;
            } else {
                pod.qc[slot][2] = base;
                pod.qc[slot][3] = count;
            }
            pod.info[1] += count;
        }
    }
    pod
}

fn tint_kind(id: i32, f: &RawFacts) -> u32 {
    // In this flattened capture state space, the observed birch-leaf states are
    // ids 124/132. Their vanilla colour is a fixed multiplier, independent of biome.
    if id == 124 || id == 132 {
        return 4;
    }
    match f.registry.as_str() {
        "minecraft:grass" | "minecraft:tallgrass" | "minecraft:reeds" | "minecraft:double_plant" => 1,
        "minecraft:leaves" | "minecraft:leaves2" | "minecraft:vine" => 2,
        "minecraft:water" | "minecraft:flowing_water" => 3,
        "minecraft:lava" | "minecraft:flowing_lava" => 5,
        _ => 0,
    }
}

fn build_tables(table: &Table) -> (Vec<GpuFacts>, Vec<GpuModel>, Vec<GpuQuad>) {
    let max_fact = table.facts.keys().max().copied().unwrap_or(0) as usize;
    let mut facts = vec![GpuFacts::zeroed(); max_fact + 1];
    for (&id, f) in &table.facts {
        facts[id as usize] = GpuFacts {
            a: [f.render_type as u32, f.layer_mask as u32, u32::from(f.opaque_cube), u32::from(f.full_cube)],
            b: [f.light_value as u32, f.light_opacity as u32, f.offset_type as u32, fact_class_bits(f)],
            bbox_min: [f.bbox[0], f.bbox[1], f.bbox[2], 0.0],
            bbox_max: [f.bbox[3], f.bbox[4], f.bbox[5], 0.0],
            c: [f.material_flags as u32, f.liquid_level as u32, u32::from(f.full_block), f.face_shape_solid as u32],
            d: [tint_kind(id, f), if id == 124 || id == 132 { 8431445 } else { u32::MAX }, 0, 0],
        };
    }

    let max_model = table.models.keys().max().copied().unwrap_or(0) as usize;
    let mut models = vec![GpuModel::zeroed(); max_model + 1];
    let mut variant_pods = Vec::new();
    let mut quads = Vec::new();
    for (&id, m) in &table.models {
        let mut pod = GpuModel::zeroed();
        pod.info[0] = u32::from(m.ao);
        if m.weighted {
            let variant_base = (max_model + 1 + variant_pods.len()) as u32;
            pod.info[2] = m.variants.len() as u32;
            pod.info[3] = variant_base;
            pod.extra[0] = m.variants.iter().map(|(weight, _)| *weight as u32).sum();
            for (weight, lists) in &m.variants {
                let mut vp = fill_model(&mut quads, lists);
                vp.extra[1] = *weight as u32;
                variant_pods.push(vp);
            }
        } else {
            pod = fill_model(&mut quads, &m.quads);
            pod.info[0] = u32::from(m.ao);
        }
        models[id as usize] = pod;
    }
    models.extend(variant_pods);
    (facts, models, quads)
}

fn pack_sections(sections: &[Section], table: &Table) -> (Vec<u32>, Vec<Vec<bool>>) {
    let mut data = vec![0u32; sections.len() * SEC_STRIDE];
    let mut eligible_cells = Vec::with_capacity(sections.len());
    for (si, s) in sections.iter().enumerate() {
        let base = si * SEC_STRIDE;
        let mut elig = vec![false; 4096];
        for i in 0..VOL {
            data[base + SEC_RAW + i] = s.raw[i] as u32;
            data[base + SEC_LIGHT + i] = s.light[i] as u32;
            data[base + SEC_AO + i] = s.ao[i].to_bits();
        }
        for i in 0..VOL {
            data[base + SEC_COMBINED + i] = s.combined[i] as u32;
        }
        let noise = temperature_noise_values(s);
        for i in 0..324 {
            data[base + SEC_BIOME + i] = s.biome[i] as u32;
            data[base + SEC_TNOISE + i] = noise[i].to_bits();
        }
        for i in 0..4096 {
            data[base + SEC_RES + i] = s.res[i] as u32;
            data[base + SEC_TINT + i] = u32::MAX;
        }
        for (&(cell, tint), &multiplier) in &s.tints {
            if tint == 0 && (0..4096).contains(&cell) {
                data[base + SEC_TINT + cell as usize] = multiplier as u32;
            }
        }
        for cz in 0..16i32 {
            for cy in 0..16i32 {
                for cx in 0..16i32 {
                    let cell = (cx + 16 * (cz + 16 * cy)) as usize;
                    let vslot = ((cx + 1) + 18 * ((cz + 1) + 18 * (cy + 1))) as usize;
                    let Some(facts) = table.facts.get(&s.raw[vslot]) else { continue };
                    if facts.render_type == 1 {
                        if facts.layer_mask != 0 && (facts.material_flags & 3) != 0 {
                            elig[cell] = true;
                            data[base + SEC_INFO + cell] = 1;
                        }
                        continue;
                    }
                    let Some(model) = table.models.get(&s.res[cell]) else { continue };
                    if eligible(facts, model) {
                        elig[cell] = true;
                        data[base + SEC_INFO + cell] = 1;
                    }
                }
            }
        }
        eligible_cells.push(elig);
    }
    (data, eligible_cells)
}

// ---- Java Random and simplex noise used by Biome.TEMPERATURE_NOISE ---------

struct JavaRandom {
    seed: u64,
}

impl JavaRandom {
    fn new(seed: u64) -> Self {
        Self { seed: (seed ^ 0x5DEECE66D) & ((1u64 << 48) - 1) }
    }
    fn next(&mut self, bits: u32) -> u32 {
        self.seed = (self.seed.wrapping_mul(0x5DEECE66D).wrapping_add(0xB)) & ((1u64 << 48) - 1);
        (self.seed >> (48 - bits)) as u32
    }
    fn next_double(&mut self) -> f64 {
        let hi = self.next(26) as u64;
        let lo = self.next(27) as u64;
        (((hi << 27) + lo) as f64) / 9007199254740992.0
    }
    fn next_int_bound(&mut self, bound: i32) -> i32 {
        if bound & (bound - 1) == 0 {
            return ((bound as u64).wrapping_mul(self.next(31) as u64) >> 31) as i32;
        }
        loop {
            let bits = self.next(31) as i32;
            let val = bits % bound;
            if bits - val + (bound - 1) >= 0 {
                return val;
            }
        }
    }
}

struct SimplexNoise {
    p: [u8; 512],
}

impl SimplexNoise {
    fn new(rand: &mut JavaRandom) -> Self {
        let _xo = rand.next_double() * 256.0;
        let _yo = rand.next_double() * 256.0;
        let _zo = rand.next_double() * 256.0;
        let mut p = [0u8; 512];
        for i in 0..256 {
            p[i] = i as u8;
        }
        for l in 0..256 {
            let j = rand.next_int_bound(256 - l as i32) as usize + l;
            p.swap(l, j);
            p[l + 256] = p[l];
        }
        Self { p }
    }
    fn fast_floor(v: f64) -> i32 {
        let i = v as i32;
        if v > 0.0 { i } else { i - 1 }
    }
    fn value(&self, xin: f64, zin: f64) -> f64 {
        const GRAD3: [[i32; 3]; 12] = [
            [1, 1, 0], [-1, 1, 0], [1, -1, 0], [-1, -1, 0],
            [1, 0, 1], [-1, 0, 1], [1, 0, -1], [-1, 0, -1],
            [0, 1, 1], [0, -1, 1], [0, 1, -1], [0, -1, -1],
        ];
        let sqrt3 = 3.0f64.sqrt();
        let f2 = 0.5 * (sqrt3 - 1.0);
        let d4 = (xin + zin) * f2;
        let i = Self::fast_floor(xin + d4);
        let j = Self::fast_floor(zin + d4);
        let d5 = (3.0 - sqrt3) / 6.0;
        let d6 = (i + j) as f64 * d5;
        let d7 = i as f64 - d6;
        let d8 = j as f64 - d6;
        let d9 = xin - d7;
        let d10 = zin - d8;
        let (k, l) = if d9 > d10 { (1i32, 0i32) } else { (0, 1) };
        let d11 = d9 - k as f64 + d5;
        let d12 = d10 - l as f64 + d5;
        let d13 = d9 - 1.0 + 2.0 * d5;
        let d14 = d10 - 1.0 + 2.0 * d5;
        let i1 = (i & 255) as usize;
        let j1 = (j & 255) as usize;
        let gi0 = self.p[(i1 + self.p[j1] as usize) & 511] as usize % 12;
        let gi1 = self.p[(i1 + k as usize + self.p[(j1 + l as usize) & 511] as usize) & 511] as usize % 12;
        let gi2 = self.p[(i1 + 1 + self.p[(j1 + 1) & 511] as usize) & 511] as usize % 12;
        let dot = |gi: usize, x: f64, y: f64| GRAD3[gi][0] as f64 * x + GRAD3[gi][1] as f64 * y;
        let mut d0 = 0.0;
        let mut d15 = 0.5 - d9 * d9 - d10 * d10;
        if d15 >= 0.0 {
            d15 *= d15;
            d0 = d15 * d15 * dot(gi0, d9, d10);
        }
        let mut d1 = 0.0;
        let mut d16 = 0.5 - d11 * d11 - d12 * d12;
        if d16 >= 0.0 {
            d16 *= d16;
            d1 = d16 * d16 * dot(gi1, d11, d12);
        }
        let mut d2 = 0.0;
        let mut d17 = 0.5 - d13 * d13 - d14 * d14;
        if d17 >= 0.0 {
            d17 *= d17;
            d2 = d17 * d17 * dot(gi2, d13, d14);
        }
        70.0 * (d0 + d1 + d2)
    }
}

fn temperature_noise_values(s: &Section) -> [f32; 324] {
    let mut rand = JavaRandom::new(1234);
    let noise = SimplexNoise::new(&mut rand);
    let mut out = [0.0f32; 324];
    for z in 0..18i32 {
        for x in 0..18i32 {
            let wx = s.pos[0] + x - 1;
            let wz = s.pos[2] + z - 1;
            let nx = (wx as f32) / 8.0f32;
            let nz = (wz as f32) / 8.0f32;
            out[(x + 18 * z) as usize] = (noise.value(nx as f64, nz as f64) * 4.0) as f32;
        }
    }
    out
}

// ---- fluid sprite/slope tables --------------------------------------------

const LUT_SIN_BASE: usize = 4096;
const SLOPE_HALF: i32 = 60;
const SLOPE_SPAN: usize = (2 * SLOPE_HALF as usize + 1).pow(2);
const LUT_SLOPE_BASE: usize = LUT_SIN_BASE + 65536;
const LUT_SPRITE_BASE: usize = LUT_SLOPE_BASE + 2 * SLOPE_SPAN;
const FLUID_HEIGHT_CATEGORIES: usize = 18;
const FLUID_HEIGHT_ENTRIES: usize = FLUID_HEIGHT_CATEGORIES.pow(4);
const LUT_FLUID_HEIGHT_BASE: usize = LUT_SPRITE_BASE + 20;
const LUT_OFFSET_BASE: usize = LUT_FLUID_HEIGHT_BASE + FLUID_HEIGHT_ENTRIES;
const LUT_BIOME_BASE: usize = LUT_OFFSET_BASE + 32;
const LUT_GRASS_BASE: usize = LUT_BIOME_BASE + 256 * 4;
const LUT_FOLIAGE_BASE: usize = LUT_GRASS_BASE + 65536;
const LUT_NORM_UBYTE_BASE: usize = LUT_FOLIAGE_BASE + 65536;
const LUT_NORM_SBYTE_BASE: usize = LUT_NORM_UBYTE_BASE + 256;
const LUT_NORM_USHORT_BASE: usize = LUT_NORM_SBYTE_BASE + 256;
const LUT_NORM_SSHORT_BASE: usize = LUT_NORM_USHORT_BASE + 65536;

fn parse_fluid_sprites(path: &Path) -> [[f32; 4]; 5] {
    let data = std::fs::read(path).expect("fluids.bin");
    let mut r = Reader::new(&data);
    let mut out = [[0.0f32; 4]; 5];
    for sprite in &mut out {
        for v in sprite {
            *v = r.f32();
        }
    }
    out
}

fn fast_inv_sqrt(x: f64) -> f64 {
    let d0 = 0.5 * x;
    let mut i = x.to_bits() as i64;
    i = 6910469410427058090i64.wrapping_sub(i >> 1);
    let mut y = f64::from_bits(i as u64);
    y = y * (1.5 - d0 * y * y);
    y
}

fn atan2_tab() -> &'static ([f64; 257], [f64; 257]) {
    use std::sync::OnceLock;
    static T: OnceLock<([f64; 257], [f64; 257])> = OnceLock::new();
    T.get_or_init(|| {
        let mut asine = [0.0f64; 257];
        let mut cost = [0.0f64; 257];
        for j in 0..257 {
            let d0 = j as f64 / 256.0;
            let d1 = d0.asin();
            cost[j] = d1.cos();
            asine[j] = d1;
        }
        (asine, cost)
    })
}

fn mh_atan2(y_in: f64, x_in: f64) -> f64 {
    let mut y = y_in;
    let mut x = x_in;
    let d0 = x * x + y * y;
    if d0.is_nan() {
        return f64::NAN;
    }
    let neg_y = y < 0.0;
    if neg_y { y = -y; }
    let neg_x = x < 0.0;
    if neg_x { x = -x; }
    let swapped = y > x;
    if swapped {
        std::mem::swap(&mut x, &mut y);
    }
    let d9 = fast_inv_sqrt(d0);
    x *= d9;
    y *= d9;
    let frac_bias = f64::from_bits(4805340802404319232u64);
    let d2 = frac_bias + y;
    let i = (d2.to_bits() as u32) as usize;
    let (asine, cost) = atan2_tab();
    let d3 = asine[i];
    let d4 = cost[i];
    let d5 = d2 - frac_bias;
    let d6 = y * d4 - x * d5;
    let d7 = (6.0 + d6 * d6) * d6 * 0.16666666666666666;
    let mut d8 = d3 + d7;
    if swapped {
        d8 = std::f64::consts::FRAC_PI_2 - d8;
    }
    if neg_x {
        d8 = std::f64::consts::PI - d8;
    }
    if neg_y {
        d8 = -d8;
    }
    d8
}

fn fluid_norm3(x: f64, y: f64, z: f64) -> (f64, f64, f64) {
    let d0 = ((x * x + y * y + z * z).sqrt()) as f32 as f64;
    if d0 < 1.0e-4 {
        (0.0, 0.0, 0.0)
    } else {
        (x / d0, y / d0, z / d0)
    }
}

fn slope_entry(dx: i32, dz: i32, downward: bool) -> f32 {
    if dx == 0 && dz == 0 {
        return -1000.0;
    }
    let mut x = dx as f64;
    let mut y = 0.0;
    let mut z = dz as f64;
    if downward {
        let n = fluid_norm3(x, y, z);
        x = n.0;
        y = n.1 - 6.0;
        z = n.2;
    }
    let n = fluid_norm3(x, y, z);
    if n.0 == 0.0 && n.2 == 0.0 {
        -1000.0
    } else {
        (mh_atan2(n.2, n.0) as f32) - (std::f64::consts::FRAC_PI_2 as f32)
    }
}

fn load_colormap(path: &Path) -> Vec<u32> {
    let bytes = std::fs::read(path).expect("colormap png");
    let mut decoder = png::Decoder::new(std::io::Cursor::new(bytes));
    decoder.set_transformations(png::Transformations::normalize_to_color8());
    let mut reader = decoder.read_info().unwrap();
    let mut buf = vec![0; reader.output_buffer_size().unwrap()];
    let info = reader.next_frame(&mut buf).unwrap();
    assert_eq!((info.width, info.height), (256, 256));
    let data = &buf[..info.buffer_size()];
    let mut out = Vec::with_capacity(65536);
    match info.color_type {
        png::ColorType::Rgba => {
            for px in data.chunks_exact(4) {
                out.push((px[0] as u32) << 16 | (px[1] as u32) << 8 | px[2] as u32);
            }
        }
        png::ColorType::Rgb => {
            for px in data.chunks_exact(3) {
                out.push((px[0] as u32) << 16 | (px[1] as u32) << 8 | px[2] as u32);
            }
        }
        other => panic!("unsupported colormap color type {other:?}"),
    }
    assert_eq!(out.len(), 65536);
    out
}

fn vanilla_biome_props(id: usize) -> (f32, f32, u32) {
    // Values needed by this capture plus the vanilla defaults. This is a proof
    // table; production must export per-biome resolver behaviour/properties on
    // resource reload because modded biomes can override colour methods.
    match id {
        1 => (0.8, 0.4, 16777215),       // plains
        2 => (2.0, 0.0, 16777215),       // desert
        3 => (0.2, 0.3, 16777215),       // extreme hills
        4 | 18 => (0.7, 0.8, 16777215),  // forest, forest hills
        5 => (0.25, 0.8, 16777215),      // taiga
        6 => (0.8, 0.9, 14745518),       // swampland
        7 => (0.5, 0.5, 16777215),       // river
        8 => (2.0, 0.0, 16777215),       // hell
        10 | 11 => (0.0, 0.5, 16777215), // frozen ocean/river
        12 | 13 => (0.0, 0.5, 16777215), // ice plains/mountains
        14 | 15 => (0.9, 1.0, 16777215), // mushroom island/shore
        16 => (0.8, 0.4, 16777215),      // beach
        17 => (2.0, 0.0, 16777215),      // desert hills
        _ => (0.5, 0.5, 16777215),
    }
}

fn extend_lut_with_fluids(lw: &mut Vec<f32>, sprites: [[f32; 4]; 5], grass: &[u32], foliage: &[u32]) {
    lw.resize(LUT_SIN_BASE, 0.0);
    for i in 0..65536 {
        lw.push((f64::from(i) * std::f64::consts::TAU / 65536.0).sin() as f32);
    }
    for downward in [false, true] {
        for dx in -SLOPE_HALF..=SLOPE_HALF {
            for dz in -SLOPE_HALF..=SLOPE_HALF {
                lw.push(slope_entry(dx, dz, downward));
            }
        }
    }
    for sprite in sprites {
        lw.extend_from_slice(&sprite);
    }
    // Exact host-side closure of getFluidHeight over the finite corner-state
    // space. This avoids GPU reciprocal/division rounding differences: corner
    // categories are 0=solid/no contribution, 1=non-solid (+1), 2+n=liquid
    // level n, encoded base-18 in the original j=0..4 sampling order.
    for encoded in 0..FLUID_HEIGHT_ENTRIES {
        let mut v = encoded;
        let mut count = 0i32;
        let mut sum = 0.0f32;
        for _j in 0..4 {
            let cat = v % FLUID_HEIGHT_CATEGORIES;
            v /= FLUID_HEIGHT_CATEGORIES;
            if cat == 1 {
                sum += 1.0;
                count += 1;
            } else if cat >= 2 {
                let k = (cat - 2) as i32;
                let m = if k >= 8 { 0 } else { k };
                let percent = (m + 1) as f32 / 9.0;
                if k >= 8 || k == 0 {
                    sum += percent * 10.0;
                    count += 10;
                }
                sum += percent;
                count += 1;
            }
        }
        lw.push(if count == 0 { 0.0 } else { 1.0 - sum / count as f32 });
    }
    // Block.getOffset's float-division -> double-arithmetic -> float-cast
    // chain has only sixteen inputs per axis.
    for n in 0..16 {
        let d = n as f32 / 15.0f32;
        lw.push((((d as f64) - 0.5f64) * 0.5f64) as f32);
    }
    for n in 0..16 {
        let d = n as f32 / 15.0f32;
        lw.push((((d as f64) - 1.0f64) * 0.2f64) as f32);
    }
    for id in 0..256 {
        let (temp, rain, water) = vanilla_biome_props(id);
        lw.push(temp);
        lw.push(rain);
        lw.push(f32::from_bits(water));
        lw.push(0.0);
    }
    for &c in grass {
        lw.push(f32::from_bits(c));
    }
    for &c in foliage {
        lw.push(f32::from_bits(c));
    }
    for n in 0..256 {
        lw.push(n as f32 / 255.0f32);
    }
    for n in 0..256 {
        lw.push((n as u8 as i8) as f32 / 127.0f32);
    }
    for n in 0..65536 {
        lw.push(n as f32 / 65535.0f32);
    }
    for n in 0..65536 {
        lw.push((n as u16 as i16) as f32 / 32767.0f32);
    }
    assert_eq!(lw.len(), LUT_NORM_SSHORT_BASE + 65536);
}

// ---- lattice LUT: exact copy of mesh_replay's CPU-side precomputation -----

const LW_STRIDE: usize = 32;

fn compute_lattice() -> (Vec<f32>, Vec<u32>) {
    let mut w = vec![0.0; 125 * LW_STRIDE];
    let mut ao = vec![0u32; 125 * 8];
    for xi in 0..5 {
        for yi in 0..5 {
            for zi in 0..5 {
                let x = (xi as i32 - 2) as f32 * 0.5;
                let y = (yi as i32 - 2) as f32 * 0.5;
                let z = (zi as i32 - 2) as f32 * 0.5;
                lw_entry(x, y, z, &mut w, &mut ao, xi * 25 + yi * 5 + zi);
            }
        }
    }
    (w, ao)
}

fn lw_entry(x0: f32, y0: f32, z0: f32, w: &mut [f32], ao_idx: &mut [u32], li: usize) {
    let wb = li * LW_STRIDE;
    let ab = li * 8;
    let sx = if x0 < 0.0 { 1usize } else { 2 };
    let sy = if y0 < 0.0 { 1usize } else { 2 };
    let sz = if z0 < 0.0 { 1usize } else { 2 };
    let axo = if x0 < 0.0 { x0 + 1.0 } else { x0 };
    let ayo = if y0 < 0.0 { y0 + 1.0 } else { y0 };
    let azo = if z0 < 0.0 { z0 + 1.0 } else { z0 };
    w[wb + 25] = 0.0 + axo;
    w[wb + 26] = 1.0 - axo;
    w[wb + 27] = 0.0 + ayo;
    w[wb + 28] = 1.0 - ayo;
    w[wb + 29] = 0.0 + azo;
    w[wb + 30] = 1.0 - azo;
    for t in 0..8usize {
        let xb = if t >= 4 { 0 } else { 1 };
        let yb = if t & 2 != 0 { 0 } else { 1 };
        let zb = if t & 1 != 0 { 0 } else { 1 };
        ao_idx[ab + t] = ((sx - xb) * 9 + (sy - yb) * 3 + (sz - zb)) as u32;
    }
    let mut x = x0 * 2.0;
    let mut y = y0 * 2.0;
    let mut z = z0 * 2.0;
    let l2 = x * x + y * y + z * z;
    if l2 > 6.0 - 2e-2 {
        let s = ((6.0f32 - 2e-2) / l2).sqrt();
        x *= s;
        y *= s;
        z *= s;
    }
    let mut ax = if x > 0.0 { x } else { -x };
    let mut ay = if y > 0.0 { y } else { -y };
    let mut az = if z > 0.0 { z } else { -z };
    let e1 = 1.0 + 1e-4;
    if ax > 2.0 - 1e-4 && ay <= e1 && az <= e1 {
        x = if x < 0.0 { -2.0 + 1e-4 } else { 2.0 - 1e-4 };
    } else if ay > 2.0 - 1e-4 && az <= e1 && ax <= e1 {
        y = if y < 0.0 { -2.0 + 1e-4 } else { 2.0 - 1e-4 };
    } else if az > 2.0 - 1e-4 && ax <= e1 && ay <= e1 {
        z = if z < 0.0 { -2.0 + 1e-4 } else { 2.0 - 1e-4 };
    }
    ax = if x > 0.0 { x } else { -x };
    ay = if y > 0.0 { y } else { -y };
    az = if z > 0.0 { z } else { -z };
    if ax <= e1 && ay + az > 3.0 - 1e-4 {
        let s = (3.0f32 - 1e-4) / (ay + az);
        y *= s;
        z *= s;
    } else if ay <= e1 && az + ax > 3.0 - 1e-4 {
        let s = (3.0f32 - 1e-4) / (az + ax);
        z *= s;
        x *= s;
    } else if az <= e1 && ax + ay > 3.0 - 1e-4 {
        let s = (3.0f32 - 1e-4) / (ax + ay);
        x *= s;
        y *= s;
    } else if ax + ay + az > 4.0 - 1e-4 {
        let s = (4.0f32 - 1e-4) / (ax + ay + az);
        x *= s;
        y *= s;
        z *= s;
    }
    let mut s = 0.0f32;
    let mut ci = 0;
    for ix in 0..2 {
        for iy in 0..2 {
            for iz in 0..2 {
                let vx = x * (1 - ix * 2) as f32;
                let vy = y * (1 - iy * 2) as f32;
                let vz = z * (1 - iz * 2) as f32;
                let s3 = vx + vy + vz + 4.0;
                let sx2 = vy + vz + 3.0;
                let sy2 = vz + vx + 3.0;
                let sz2 = vx + vy + 3.0;
                let bw = (2.0 * vx + vy + vz + 6.0) / (s3 * sy2 * sz2 * (vx + 2.0));
                let yw = (2.0 * vy + vz + vx + 6.0) / (s3 * sz2 * sx2 * (vy + 2.0));
                let zw = (2.0 * vz + vx + vy + 6.0) / (s3 * sx2 * sy2 * (vz + 2.0));
                s += bw;
                s += yw;
                s += zw;
                w[wb + ci * 3] = bw;
                w[wb + ci * 3 + 1] = yw;
                w[wb + ci * 3 + 2] = zw;
                ci += 1;
            }
        }
    }
    w[wb + 24] = s;
}

fn debug_fluid_height(s: &Section, table: &Table, vx: i32, vy: i32, vz: i32, lava: bool) {
    println!("debug fluid height at v=({vx},{vy},{vz})");
    let mut count = 0i32;
    let mut sum = 0.0f32;
    for j in 0..4i32 {
        let dx = -(j & 1);
        let dz = -((j >> 1) & 1);
        let x = vx + dx;
        let y = vy + 1;
        let z = vz + dz;
        let above = if (0..18).contains(&x) && (0..18).contains(&y) && (0..18).contains(&z) {
            s.raw[(x + 18 * (z + 18 * y)) as usize]
        } else { -1 };
        let af = table.facts.get(&above);
        let above_level = af.map(|f| {
            let ismat = if lava { f.material_flags & 2 != 0 } else { f.material_flags & 1 != 0 };
            if ismat { f.liquid_level } else { -1 }
        }).unwrap_or(-1);
        if above_level >= 0 {
            println!(" corner {j}: above level {above_level} => 1.0");
            return;
        }
        let x = vx + dx;
        let y = vy;
        let z = vz + dz;
        let raw = if (0..18).contains(&x) && (0..18).contains(&y) && (0..18).contains(&z) {
            s.raw[(x + 18 * (z + 18 * y)) as usize]
        } else { -1 };
        let Some(f2) = table.facts.get(&raw) else {
            sum += 1.0;
            count += 1;
            println!(" corner {j}: missing raw={raw} sum={sum:e}/{:08x} count={count}", sum.to_bits());
            continue;
        };
        let ismat = if lava { f2.material_flags & 2 != 0 } else { f2.material_flags & 1 != 0 };
        if ismat {
            let k = f2.liquid_level;
            let m = if k >= 8 { 0 } else { k };
            let percent = (m + 1) as f32 / 9.0;
            if k >= 8 || k == 0 {
                sum += percent * 10.0;
                count += 10;
                println!(" corner {j}: level {k} weighted sum={sum:e}/{:08x} count={count}", sum.to_bits());
            }
            sum += percent;
            count += 1;
            println!(" corner {j}: level {k} pct={percent:e}/{:08x} sum={sum:e}/{:08x} count={count}", percent.to_bits(), sum.to_bits());
        } else if f2.material_flags & 4 == 0 {
            sum += 1.0;
            count += 1;
            println!(" corner {j}: nonsolid {} sum={sum:e}/{:08x} count={count}", f2.registry, sum.to_bits());
        } else {
            println!(" corner {j}: solid {} raw={} flags={:x}", f2.registry, raw, f2.material_flags);
        }
    }
    let div = sum / count as f32;
    let h = 1.0 - div;
    let after = h - 0.001f32;
    println!(" result sum={sum:e}/{:08x} count={count} div={div:e}/{:08x} h={h:e}/{:08x} after={after:e}/{:08x}", sum.to_bits(), div.to_bits(), h.to_bits(), after.to_bits());
}

// Host-side exact Java-double implementation of the biome colour resolver. The
// GPU shader performs the same finite pipeline in f32 after the host-computed
// simplex sample; this audit checks the semantic port against every captured
// (cell,tint) multiplier and exposes any approximation mismatch directly.
fn java_colormap_color(temp: f32, rain: f32, map: &[u32]) -> u32 {
    let temp64 = temp.clamp(0.0, 1.0) as f64;
    let rain64 = rain.clamp(0.0, 1.0) as f64;
    let humidity = rain64 * temp64;
    let ti = ((1.0 - temp64) * 255.0) as i32;
    let hi = ((1.0 - humidity) * 255.0) as i32;
    map[((hi << 8) | ti) as usize]
}

fn java_single_biome_color(s: &Section, noise: &[f32; 324], vx: i32, wy: i32, vz: i32, kind: u32, grass: &[u32], foliage: &[u32]) -> u32 {
    let slot = (vx + 18 * vz) as usize;
    let props = vanilla_biome_props(s.biome[slot] as usize);
    if kind == 3 {
        return props.2;
    }
    let mut temp = props.0;
    if wy > 64 {
        // Java: noise is sampled at (float)x / 8.0f, cast to double, then the
        // noise*4 result is cast to float before all remaining arithmetic.
        temp = props.0 - ((noise[slot] + wy as f32 - 64.0) * 0.05 / 30.0);
    }
    java_colormap_color(temp, props.1, if kind == 2 { foliage } else { grass })
}

fn java_blended_biome_color(s: &Section, noise: &[f32; 324], vx: i32, wy: i32, vz: i32, kind: u32, grass: &[u32], foliage: &[u32]) -> u32 {
    let mut sr = 0u32;
    let mut sg = 0u32;
    let mut sb = 0u32;
    for dz in -1..=1 {
        for dx in -1..=1 {
            let c = java_single_biome_color(s, noise, vx + dx, wy, vz + dz, kind, grass, foliage);
            sr += (c >> 16) & 255;
            sg += (c >> 8) & 255;
            sb += c & 255;
        }
    }
    (((sr / 9) & 255) << 16) | (((sg / 9) & 255) << 8) | ((sb / 9) & 255)
}

fn audit_tints(sections: &[Section], table: &Table, grass: &[u32], foliage: &[u32]) {
    let mut total = 0usize;
    let mut semantic = 0usize;
    let mut exact = 0usize;
    let mut constant = 0usize;
    let mut fallback = 0usize;
    let mut mismatches = Vec::new();
    let mut by_kind = std::collections::BTreeMap::<u32, (usize, usize)>::new();
    for s in sections {
        let noise = temperature_noise_values(s);
        for (&(cell, tint), &captured) in &s.tints {
            if tint != 0 {
                continue;
            }
            total += 1;
            let cx = cell & 15;
            let cz = (cell >> 4) & 15;
            let cy = cell >> 8;
            let vslot = ((cx + 1) + 18 * ((cz + 1) + 18 * (cy + 1))) as usize;
            let raw = s.raw[vslot];
            let Some(f) = table.facts.get(&raw) else { continue };
            let kind = tint_kind(raw, f);
            if kind == 0 {
                fallback += 1;
                continue;
            }
            semantic += 1;
            let computed = if kind == 4 || kind == 5 {
                constant += 1;
                if kind == 4 { 8431445 } else { u32::MAX }
            } else {
                java_blended_biome_color(
                    s,
                    &noise,
                    cx + 1,
                    s.pos[1] + cy,
                    cz + 1,
                    kind,
                    grass,
                    foliage,
                )
            };
            let e = by_kind.entry(kind).or_default();
            e.0 += 1;
            if computed == captured as u32 {
                exact += 1;
                e.1 += 1;
            } else if mismatches.len() < 12 {
                mismatches.push((s.pos, cell, f.registry.clone(), kind, captured as u32, computed));
            }
        }
    }
    println!("tint audit: semantic {semantic}/{total}, exact {exact}/{semantic}, constants {constant}, fallback {fallback}");
    for (kind, (n, ok)) in by_kind {
        println!("tint audit kind {kind}: exact {ok}/{n}");
    }
    for (pos, cell, reg, kind, captured, computed) in mismatches {
        println!("tint audit mismatch {pos:?} cell {cell} {reg} kind {kind}: captured {captured:06x} computed {computed:06x}");
    }
}

fn main() {
    let dir = std::env::args().nth(1).unwrap_or_else(|| "../build/meshdump".into());
    let dir = Path::new(&dir);
    let max_sections = std::env::args().find_map(|a| a.strip_prefix("--max-sections=").and_then(|v| v.parse().ok())).unwrap_or(usize::MAX);
    let table = parse_table(&dir.join("statetable.bin"));
    let mut sections = parse_sections(&dir.join("sections.bin"));
    sections.truncate(max_sections.min(sections.len()));
    let oracle = parse_oracle(&dir.join("celloracle.bin"));
    if std::env::args().any(|a| a == "--analyze-tints") {
        let mut uses: std::collections::BTreeMap<(String, i32), usize> = std::collections::BTreeMap::new();
        let mut values: std::collections::BTreeMap<String, std::collections::BTreeMap<i32, usize>> = std::collections::BTreeMap::new();
        for s in &sections {
            for (&(cell, tint), _) in &s.tints {
                let cx = cell & 15;
                let cz = (cell >> 4) & 15;
                let cy = cell >> 8;
                let vslot = ((cx + 1) + 18 * ((cz + 1) + 18 * (cy + 1))) as usize;
                let raw = s.raw[vslot];
                let name = table.facts.get(&raw).map(|f| f.registry.clone()).unwrap_or_else(|| "?".into());
                *uses.entry((name.clone(), tint)).or_default() += 1;
                *values.entry(name).or_default().entry(s.tints[&(cell, tint)]).or_default() += 1;
            }
        }
        for ((name, tint), count) in uses {
            println!("tint use {name} tint={tint} count={count}");
        }
        for (name, vals) in values {
            let sample: Vec<_> = vals.iter().take(12).collect();
            println!("tint values {name} distinct={} sample={sample:?}", vals.len());
        }
        std::process::exit(0);
    }
    if std::env::args().any(|a| a == "--audit-tints") {
        audit_tints(
            &sections,
            &table,
            &load_colormap(&dir.join("grass.png")),
            &load_colormap(&dir.join("foliage.png")),
        );
        std::process::exit(0);
    }
    if std::env::args().any(|a| a == "--audit-tints") {
        audit_tints(
            &sections,
            &table,
            &load_colormap(&dir.join("grass.png")),
            &load_colormap(&dir.join("foliage.png")),
        );
        std::process::exit(0);
    }
    let (facts, models, quads) = build_tables(&table);
    if std::env::args().any(|a| a == "--debug-fluid") {
        for s in &sections {
            if s.pos == [-96, 64, 272] {
                debug_fluid_height(s, &table, 12, 2, 1, false);
            }
        }
    }
    let (section_words, eligible_cells) = pack_sections(&sections, &table);
    let mut output_cells = 0usize;
    let mut covered_output_cells = 0usize;
    let mut missed_samples = Vec::new();
    for (si, s) in sections.iter().enumerate() {
        for oc in &oracle.sections[si].cells {
            if oc.len.iter().all(|&n| n == 0) {
                continue;
            }
            output_cells += 1;
            let cell = oc.cell as usize;
            if eligible_cells[si][cell] {
                covered_output_cells += 1;
            } else if missed_samples.len() < 16 {
                let cx = cell & 15;
                let cz = (cell >> 4) & 15;
                let cy = cell >> 8;
                let vslot = ((cx + 1) + 18 * ((cz + 1) + 18 * (cy + 1))) as usize;
                let raw = s.raw[vslot];
                let reg = table.facts.get(&raw).map(|f| f.registry.clone()).unwrap_or_else(|| "?".into());
                let mcls = table.models.get(&s.res[cell]).map(|m| m.class_name.clone()).unwrap_or_else(|| "?".into());
                missed_samples.push((si, cell, reg, mcls));
            }
        }
    }
    println!("coverage: gpu-eligible output cells {covered_output_cells}/{output_cells}");
    for (si, cell, reg, mcls) in missed_samples {
        println!("coverage miss: section {si} cell {cell} {reg} model {mcls}");
    }
    let (mut lw, lwao) = compute_lattice();
    extend_lut_with_fluids(
        &mut lw,
        parse_fluid_sprites(&dir.join("fluids.bin")),
        &load_colormap(&dir.join("grass.png")),
        &load_colormap(&dir.join("foliage.png")),
    );
    println!("tables: {} facts, {} models, {} quads; sections {}; slice input {:.1} MiB",
        facts.len(), models.len(), quads.len(), sections.len(), section_words.len() * 4 / 1024 / 1024);

    let instance = wgpu::Instance::new(wgpu::InstanceDescriptor::new_without_display_handle());
    let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
    let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
        label: Some("mesh gpu replay"),
        required_limits: wgpu::Limits {
            max_buffer_size: adapter.limits().max_buffer_size,
            max_storage_buffer_binding_size: adapter.limits().max_storage_buffer_binding_size,
            max_storage_buffers_per_shader_stage: adapter.limits().max_storage_buffers_per_shader_stage,
            ..Default::default()
        },
        ..Default::default()
    })).unwrap();
    println!("adapter: {}", adapter.get_info().name);

    let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
        label: Some("mesh replay gpu"),
        source: wgpu::ShaderSource::Wgsl(include_str!("../mesh_replay_gpu.wgsl").into()),
    });
    let storage_read = |binding| wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::COMPUTE,
        count: None,
        ty: wgpu::BindingType::Buffer { ty: wgpu::BufferBindingType::Storage { read_only: true }, has_dynamic_offset: false, min_binding_size: None },
    };
    let storage_rw = |binding| wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::COMPUTE,
        count: None,
        ty: wgpu::BindingType::Buffer { ty: wgpu::BufferBindingType::Storage { read_only: false }, has_dynamic_offset: false, min_binding_size: None },
    };
    let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("mesh replay layout"),
        entries: &[
            storage_read(0), storage_read(1), storage_read(2), storage_read(3),
            storage_read(4), storage_read(5), storage_rw(6), storage_rw(7),
            storage_rw(9), storage_rw(10), storage_read(11), storage_read(8), storage_rw(12),
        ],
    });
    let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
        label: Some("mesh replay pipeline layout"),
        bind_group_layouts: &[Some(&layout)],
        immediate_size: 0,
    });
    let pipeline = device.create_compute_pipeline(&wgpu::ComputePipelineDescriptor {
        label: Some("mesh replay pipeline"),
        layout: Some(&pipeline_layout),
        module: &shader,
        entry_point: Some("mesh_cells"),
        compilation_options: Default::default(),
        cache: None,
    });
    let dense_pipeline = device.create_compute_pipeline(&wgpu::ComputePipelineDescriptor {
        label: Some("dense compaction pipeline"),
        layout: Some(&pipeline_layout),
        module: &shader,
        entry_point: Some("compact_dense"),
        compilation_options: Default::default(),
        cache: None,
    });
    let sort_pipeline = device.create_compute_pipeline(&wgpu::ComputePipelineDescriptor {
        label: Some("translucent sort pipeline"),
        layout: Some(&pipeline_layout),
        module: &shader,
        entry_point: Some("sort_translucent"),
        compilation_options: Default::default(),
        cache: None,
    });

    let usage = wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST;
    let facts_buf = device.create_buffer_init(&wgpu::util::BufferInitDescriptor { label: Some("facts"), contents: bytemuck::cast_slice(&facts), usage });
    let models_buf = device.create_buffer_init(&wgpu::util::BufferInitDescriptor { label: Some("models"), contents: bytemuck::cast_slice(&models), usage });
    let quads_buf = device.create_buffer_init(&wgpu::util::BufferInitDescriptor { label: Some("quads"), contents: bytemuck::cast_slice(&quads), usage });
    let sections_buf = device.create_buffer_init(&wgpu::util::BufferInitDescriptor { label: Some("sections"), contents: bytemuck::cast_slice(&section_words), usage });
    let lw_buf = device.create_buffer_init(&wgpu::util::BufferInitDescriptor { label: Some("lattice weights"), contents: bytemuck::cast_slice(&lw), usage });
    let lwao_buf = device.create_buffer_init(&wgpu::util::BufferInitDescriptor { label: Some("lattice ao"), contents: bytemuck::cast_slice(&lwao), usage });
    let counts_buf = device.create_buffer(&wgpu::BufferDescriptor { label: Some("counts"), size: COUNTS_BYTES as u64, usage: usage | wgpu::BufferUsages::COPY_SRC, mapped_at_creation: false });
    let out_buf = device.create_buffer(&wgpu::BufferDescriptor { label: Some("out"), size: OUT_BYTES as u64, usage: usage | wgpu::BufferUsages::COPY_SRC, mapped_at_creation: false });
    let job_buf = device.create_buffer(&wgpu::BufferDescriptor { label: Some("job"), size: 32, usage, mapped_at_creation: false });
    let alloc_buf = device.create_buffer(&wgpu::BufferDescriptor { label: Some("vertex allocator"), size: 16, usage, mapped_at_creation: false });
    let sorted_buf = device.create_buffer(&wgpu::BufferDescriptor { label: Some("sorted"), size: SORTED_BYTES as u64, usage: usage | wgpu::BufferUsages::COPY_SRC, mapped_at_creation: false });
    let dense_buf = device.create_buffer(&wgpu::BufferDescriptor { label: Some("dense"), size: DENSE_BYTES as u64, usage: usage | wgpu::BufferUsages::COPY_SRC, mapped_at_creation: false });
    // Resident-mode world-section store (3072 words per slot). The replay
    // never sets job bit 1, so a single dummy slot satisfies the binding.
    let store_buf = device.create_buffer(&wgpu::BufferDescriptor { label: Some("section store"), size: 3072 * 4, usage, mapped_at_creation: false });
    let readback_size = (COUNTS_BYTES + OUT_BYTES + SORTED_BYTES + DENSE_BYTES) as u64;
    let readback = device.create_buffer(&wgpu::BufferDescriptor { label: Some("readback"), size: readback_size, usage: wgpu::BufferUsages::MAP_READ | wgpu::BufferUsages::COPY_DST, mapped_at_creation: false });
    let bind = device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("mesh replay bind"),
        layout: &layout,
        entries: &[
            wgpu::BindGroupEntry { binding: 0, resource: facts_buf.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 1, resource: models_buf.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 2, resource: quads_buf.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 3, resource: sections_buf.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 4, resource: lw_buf.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 5, resource: lwao_buf.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 6, resource: counts_buf.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 7, resource: out_buf.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 8, resource: job_buf.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 9, resource: sorted_buf.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 10, resource: dense_buf.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 11, resource: store_buf.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 12, resource: alloc_buf.as_entire_binding() },
        ],
    });

    let mut total_cells = 0usize;
    let mut exact_cells = 0usize;
    let mut total_vertices = 0usize;
    let mut exact_vertices = 0usize;
    let mut mismatches = 0usize;
    let mut first_report: Option<String> = None;
    let mut direct_sections_exact = 0usize;
    let mut first_direct_report: Option<String> = None;
    let mut sorted_sections_exact = 0usize;
    let mut sorted_sections_total = 0usize;
    let mut sorted_overflows = 0usize;
    let mut first_sorted_report: Option<String> = None;
    let mut dense_overflows = 0usize;

    for (si, s) in sections.iter().enumerate() {
        let camx = (s.camera[0] as f64 - s.pos[0] as f64) as f32;
        let camy = (s.camera[1] as f64 - s.pos[1] as f64) as f32;
        let camz = (s.camera[2] as f64 - s.pos[2] as f64) as f32;
        let job = [
            (si * SEC_STRIDE) as u32,
            s.pos[0] as u32,
            s.pos[1] as u32,
            s.pos[2] as u32,
            camx.to_bits(),
            camy.to_bits(),
            camz.to_bits(),
            // Bit 0: SEC_TINT holds the captured per-cell CPU multipliers, the
            // same host-resolved biome-colour contract production uses.
            1,
        ];
        queue.write_buffer(&job_buf, 0, bytemuck::cast_slice(&job));
        queue.write_buffer(&alloc_buf, 0, bytemuck::cast_slice(&[0u32; 4]));
        let mut encoder = device.create_command_encoder(&Default::default());
        {
            let mut pass = encoder.begin_compute_pass(&Default::default());
            pass.set_pipeline(&pipeline);
            pass.set_bind_group(0, &bind, &[]);
            pass.dispatch_workgroups(16, 1, 1);
        }
        {
            let mut pass = encoder.begin_compute_pass(&Default::default());
            pass.set_pipeline(&dense_pipeline);
            pass.set_bind_group(0, &bind, &[]);
            pass.dispatch_workgroups(1, 1, 1);
        }
        {
            let mut pass = encoder.begin_compute_pass(&Default::default());
            pass.set_pipeline(&sort_pipeline);
            pass.set_bind_group(0, &bind, &[]);
            pass.dispatch_workgroups(1, 1, 1);
        }
        encoder.copy_buffer_to_buffer(&counts_buf, 0, &readback, 0, COUNTS_BYTES as u64);
        encoder.copy_buffer_to_buffer(&out_buf, 0, &readback, COUNTS_BYTES as u64, OUT_BYTES as u64);
        encoder.copy_buffer_to_buffer(&sorted_buf, 0, &readback, (COUNTS_BYTES + OUT_BYTES) as u64, SORTED_BYTES as u64);
        encoder.copy_buffer_to_buffer(&dense_buf, 0, &readback, (COUNTS_BYTES + OUT_BYTES + SORTED_BYTES) as u64, DENSE_BYTES as u64);
        queue.submit([encoder.finish()]);
        let (tx, rx) = std::sync::mpsc::channel();
        readback.slice(..).map_async(wgpu::MapMode::Read, move |r| { let _ = tx.send(r); });
        device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
        rx.recv().unwrap().unwrap();
        let bytes = readback.slice(..).get_mapped_range().unwrap();
        let counts: &[u32] = bytemuck::cast_slice(&bytes[..COUNTS_BYTES]);
        let verts = &bytes[COUNTS_BYTES..COUNTS_BYTES + OUT_BYTES];
        let sorted_bytes = &bytes[COUNTS_BYTES + OUT_BYTES..COUNTS_BYTES + OUT_BYTES + SORTED_BYTES];
        let dense_bytes = &bytes[COUNTS_BYTES + OUT_BYTES + SORTED_BYTES..COUNTS_BYTES + OUT_BYTES + SORTED_BYTES + DENSE_BYTES];
        let sorted_head: &[u32] = bytemuck::cast_slice(&sorted_bytes[..16]);
        let dense_head: &[u32] = bytemuck::cast_slice(&dense_bytes[..64]);

        for (oci, oc) in oracle.sections[si].cells.iter().enumerate() {
            let cell = oc.cell as usize;
            if !eligible_cells[si][cell] {
                continue;
            }
            total_cells += 1;
            let mut cell_exact = true;
            let mut detail = String::new();
            for layer in 0..4 {
                let expected = oracle.layer(si, oci, layer);
                let got_count = counts[cell * 4 + layer] as usize;
                total_vertices += expected.len() / 28;
                if got_count * 28 != expected.len() {
                    cell_exact = false;
                    detail = format!("cell {cell} layer {layer} count gpu={} cpu={}", got_count, expected.len() / 28);
                    break;
                }
                let base = counts[16384 + cell * 4 + layer] as usize * 28;
                let got = &verts[base..base + expected.len()];
                if got != expected {
                    let diff = got.iter().zip(expected).position(|(a, b)| a != b).unwrap();
                    cell_exact = false;
                    let vi = diff / 28;
                    let mut gv = String::new();
                    let mut cv = String::new();
                    for wi in 0..7 {
                        let gb = &got[vi * 28 + wi * 4..vi * 28 + wi * 4 + 4];
                        let cb = &expected[vi * 28 + wi * 4..vi * 28 + wi * 4 + 4];
                        gv.push_str(&format!(" {:02x}{:02x}{:02x}{:02x}", gb[3], gb[2], gb[1], gb[0]));
                        cv.push_str(&format!(" {:02x}{:02x}{:02x}{:02x}", cb[3], cb[2], cb[1], cb[0]));
                    }
                    let mut difflist = String::new();
                    for vi2 in 0..expected.len()/28 {
                        for wi2 in 0..7 {
                            let gb = &got[vi2 * 28 + wi2 * 4..vi2 * 28 + wi2 * 4 + 4];
                            let cb = &expected[vi2 * 28 + wi2 * 4..vi2 * 28 + wi2 * 4 + 4];
                            if gb != cb {
                                difflist.push_str(&format!(" v{}w{}:g{:02x}{:02x}{:02x}{:02x}/c{:02x}{:02x}{:02x}{:02x}", vi2, wi2, gb[3],gb[2],gb[1],gb[0],cb[3],cb[2],cb[1],cb[0]));
                            }
                        }
                    }
                    detail = format!("cell {cell} layer {layer} first byte diff {} vertex {} word {} gpu={:02x} cpu={:02x} gpuwords{} cpuwords{} diffs{}",
                        diff, vi, (diff % 28) / 4, got[diff], expected[diff], gv, cv, difflist);
                    break;
                }
                exact_vertices += expected.len() / 28;
            }
            if cell_exact {
                exact_cells += 1;
            } else {
                mismatches += 1;
                if first_report.is_none() {
                    let cx = cell & 15;
                    let cz = (cell >> 4) & 15;
                    let cy = cell >> 8;
                    let vslot = (cx + 1) + 18 * ((cz + 1) + 18 * (cy + 1));
                    let raw = s.raw[vslot];
                    let name = table.facts.get(&raw).map(|f| f.registry.as_str()).unwrap_or("?");
                    first_report = Some(format!("section {:?} {detail} block {name}", s.pos));
                }
            }
        }
        let mut direct_exact = true;
        for layer in 0..3 {
            let count = dense_head[layer] as usize;
            let overflow = dense_head[4 + layer] != 0;
            if overflow {
                dense_overflows += 1;
            }
            let byte_base = (DENSE_HEADER_U32 + layer * DENSE_CAP_VERTS * 7) * 4;
            let byte_len = count * 28;
            let assembled = if overflow || byte_base + byte_len > dense_bytes.len() {
                &[]
            } else {
                &dense_bytes[byte_base..byte_base + byte_len]
            };
            if overflow || assembled != s.layers[layer].as_slice() {
                direct_exact = false;
                if first_direct_report.is_none() {
                    let diff = assembled.iter().zip(s.layers[layer].iter()).position(|(a, b)| a != b)
                        .unwrap_or_else(|| assembled.len().min(s.layers[layer].len()));
                    first_direct_report = Some(format!(
                        "section {:?} layer {layer} GPU dense golden mismatch gpu_len={} golden_len={} overflow={overflow} first_diff={diff}",
                        s.pos, assembled.len(), s.layers[layer].len()
                    ));
                }
            }
        }
        if direct_exact {
            direct_sections_exact += 1;
        }
        sorted_sections_total += 1;
        if sorted_head[2] != 0 {
            sorted_overflows += 1;
            if first_sorted_report.is_none() {
                first_sorted_report = Some(format!("section {:?} translucent quads {} exceed GPU sort capacity", s.pos, sorted_head[1]));
            }
        } else {
            let got_len = sorted_head[0] as usize * 112;
            let got = &sorted_bytes[16..16 + got_len];
            let expected = &s.layers[3];
            if got == expected.as_slice() {
                sorted_sections_exact += 1;
            } else if first_sorted_report.is_none() {
                let diff = got.iter().zip(expected.iter()).position(|(a, b)| a != b)
                    .unwrap_or_else(|| got.len().min(expected.len()));
                std::fs::write(dir.join("gpu_sorted.bin"), got).unwrap();
                std::fs::write(dir.join("golden_sorted.bin"), expected).unwrap();
                first_sorted_report = Some(format!("section {:?} sorted len gpu={} cpu={} first byte diff {}", s.pos, got.len(), expected.len(), diff));
            }
        }
        drop(bytes);
        readback.unmap();
        if (si + 1) % 32 == 0 {
            println!("{}/{} sections: cells exact {}/{}, vertices exact {}/{}", si + 1, sections.len(), exact_cells, total_cells, exact_vertices, total_vertices);
        }
    }

    println!("GPU-compacted opaque/cutout golden sections exact {direct_sections_exact}/{}; dense overflows {dense_overflows}", sections.len());
    if let Some(r) = first_direct_report {
        println!("first direct golden mismatch: {r}");
    }
    println!("GPU slice result: cells exact {exact_cells}/{total_cells}; oracle vertices exact {exact_vertices}/{total_vertices}; mismatching cells {mismatches}");
    println!("translucent sorted sections exact {sorted_sections_exact}/{sorted_sections_total}; overflows {sorted_overflows}");
    if let Some(report) = first_report {
        println!("first mismatch: {report}");
    }
    if let Some(report) = first_sorted_report {
        println!("first sorted mismatch: {report}");
    }
}

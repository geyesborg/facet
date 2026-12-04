//! Offline golden replay for the GPU mesher harness (docs/GPU_MESHER.md).
//! Parses meshdump captures (sections.bin + statetable.bin), re-meshes each
//! section on CPU with the exact JavaMesher semantics and byte-compares the
//! per-layer output. This is the executable spec the WGSL shader is ported
//! against — once CPU replay matches goldens, the same logic moves to WGSL.
//!
//! Run: cargo run --release --bin mesh_replay -- <meshdump dir>

use std::collections::HashMap;
use std::fmt::Write as _;
use std::path::Path;

struct Reader<'a> {
    data: &'a [u8],
    pos: usize,
}

impl<'a> Reader<'a> {
    fn new(data: &'a [u8]) -> Self {
        Reader { data, pos: 0 }
    }
    fn i32(&mut self) -> i32 {
        let v = i32::from_be_bytes(self.data[self.pos..self.pos + 4].try_into().unwrap());
        self.pos += 4;
        v
    }
    fn f32(&mut self) -> f32 {
        f32::from_bits(self.i32() as u32)
    }
    fn u8(&mut self) -> u8 {
        let v = self.data[self.pos];
        self.pos += 1;
        v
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
    fn has_more(&self) -> bool {
        self.pos + 40 <= self.data.len()
    }
}

#[derive(Default)]
struct RawFacts {
    render_type: i32,
    layer_mask: i32,
    default_invisible: bool,
    opaque_cube: bool,
    full_cube: bool,
    ao_value: f32,
    light_opacity: i32,
    light_value: i32,
    offset_type: i32,
    should_overridden: bool,
    does_overridden: bool,
    class_name: String,
    // v2 fluid/culling facts extension
    mat_water: bool,
    mat_lava: bool,
    mat_solid: bool,
    mat_blocks_movement: bool,
    liquid_level: i32,
    full_block: bool,
    bbox: [f32; 6],
    face_shape_solid: i32, // bit per EnumFacing ordinal
}

#[derive(Default, Clone)]
struct Quad {
    data: Vec<i32>,
    elements: Vec<(i32, i32, i32, i32)>,
    face: i32,
    tint_index: i32,
    shade: bool,
    item_layout: bool, // 28 ints, pos/color/uv0/uv1-absent/normal byte layout
}

#[derive(Default)]
struct Model {
    ao: bool,
    /// [layer][face-list], where face-list 0 = general and 1..6 = faces
    /// (EnumFacing order). Old captures repeat one layer-independent set.
    quads: [[Vec<Quad>; 7]; 4],
    /// WeightedBakedModel variants: (weight, quads per layer/face).
    variants: Vec<(i32, [[Vec<Quad>; 7]; 4])>,
}

/// MathHelper.getCoordinateRandom, exact: x*3129871 is INT multiplication
/// (wraps in 32 bits, then widens); z's is long.
fn position_random(x: i32, y: i32, z: i32) -> i64 {
    let xi = x.wrapping_mul(3129871) as i64;
    let mut i = xi ^ (z as i64).wrapping_mul(116129781) ^ (y as i64);
    i = i.wrapping_mul(i).wrapping_mul(42317861).wrapping_add(i.wrapping_mul(11));
    i
}

struct Section {
    pos: [i32; 3],
    camera: [f32; 3], // rebuildChunk camera position used by translucent sorting
    raw: Vec<i32>,   // 18^3 x + 18*(z + 18*y)
    light: Vec<i32>, // 18^3 (state-packed<<1)|opaquebit, -1 holes
    combined: Vec<i32>, // 18^3 raw getCombinedLight(pos, 0), MSC3+
    ao: Vec<f32>,
    res: Vec<i32>, // 4096 x + 16*(z + 16*y)
    tints: HashMap<(i32, i32), i32>,
    layers: [Vec<u8>; 4],
}

struct Table {
    names: std::collections::HashMap<i32, String>,
    facts: HashMap<i32, RawFacts>,
    models: HashMap<i32, Model>,
}

fn parse_table(path: &Path) -> Table {
    let data = std::fs::read(path).expect("statetable.bin");
    let mut r = Reader::new(&data);
    assert_eq!(r.i32(), 0x4D535431, "table magic");
    let mut table = Table { names: HashMap::new(), facts: HashMap::new(), models: HashMap::new() };
    while r.pos < data.len() {
        let kind = r.i32();
        if kind == 1 {
            let id = r.i32();
            let f = RawFacts {
                render_type: r.i32(),
                layer_mask: r.i32(),
                default_invisible: r.i32() != 0,
                opaque_cube: r.i32() != 0,
                full_cube: r.i32() != 0,
                ao_value: {
                    let _te = r.i32();
                    r.f32()
                },
                light_opacity: r.i32(),
                light_value: r.i32(),
                offset_type: r.i32(),
                should_overridden: r.i32() != 0,
                does_overridden: r.i32() != 0,
                class_name: String::new(),
                ..Default::default()
            };
            let mut f = f;
            f.class_name = r.string();
            let reg = r.string();
            // v2 extension (present in new captures; absent bytes read as EOF-zero
            // in old ones — detect by remaining length instead)
            if r.has_more() {
                let mflags = r.i32();
                f.mat_water = mflags & 1 != 0;
                f.mat_lava = mflags & 2 != 0;
                f.mat_solid = mflags & 4 != 0;
                f.mat_blocks_movement = mflags & 8 != 0;
                f.liquid_level = r.i32();
                f.full_block = r.i32() != 0;
                for i in 0..6 {
                    f.bbox[i] = r.f32();
                }
                f.face_shape_solid = r.i32();
            }
            table.names.insert(id, reg);
            table.facts.insert(id, f);
        } else if (2..=5).contains(&kind) {
            let res_id = r.i32();
            let ao = r.i32() != 0;
            let _cls = r.string();
            let layered = kind >= 4;
            let weighted = kind == 3 || kind == 5;
            let mut model = Model { ao, ..Default::default() };
            if weighted {
                // Weighted model: variant count then (weight, quads) per variant.
                let nv = r.i32();
                for _ in 0..nv {
                    let weight = r.i32();
                    let quads = if layered {
                        parse_layered_quad_lists(&mut r)
                    } else {
                        replicate_layers(parse_quad_lists(&mut r))
                    };
                    model.variants.push((weight, quads));
                }
            } else {
                model.quads = if layered {
                    parse_layered_quad_lists(&mut r)
                } else {
                    replicate_layers(parse_quad_lists(&mut r))
                };
            }
            table.models.insert(res_id, model);
        } else {
            panic!("bad table record kind {kind}");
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
            let _qcls = r.string();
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
            out[face].push(Quad {
                data,
                elements,
                face: qface,
                tint_index: tint,
                shade,
                item_layout,
            });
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

fn replicate_layers(qs: [Vec<Quad>; 7]) -> [[Vec<Quad>; 7]; 4] {
    let a = qs.clone();
    let b = qs.clone();
    let c = qs.clone();
    [a, b, c, qs]
}

fn parse_sections(path: &Path) -> Vec<Section> {
    let data = std::fs::read(path).expect("sections.bin");
    let mut r = Reader::new(&data);
    let magic = r.i32();
    assert!(magic == 0x4D534331 || magic == 0x4D534332 || magic == 0x4D534333, "sections magic");
    let has_camera = magic >= 0x4D534332;
    let has_combined = magic >= 0x4D534333;
    let mut out = Vec::new();
    let n = 18 * 18 * 18;
    while r.pos < data.len() {
        let pos = [r.i32(), r.i32(), r.i32()];
        let camera = if has_camera { [r.f32(), r.f32(), r.f32()] } else { [0.0; 3] };
        let mut raw = Vec::with_capacity(n);
        for _ in 0..n {
            raw.push(r.i32());
        }
        let mut light = Vec::with_capacity(n);
        for _ in 0..n {
            light.push(r.i32());
        }
        let mut combined = Vec::with_capacity(n);
        if has_combined {
            for _ in 0..n {
                combined.push(r.i32());
            }
        } else {
            // Pre-MSC3 fallback: state-packed light is only an approximation
            // of raw combined light, but preserves the old harness behavior.
            for &v in &light {
                combined.push(if v < 0 { 0 } else { (v as u32 >> 1) as i32 });
            }
        }
        let mut ao = Vec::with_capacity(n);
        for _ in 0..n {
            ao.push(r.f32());
        }
        let _biome = r.bytes(324);
        let mut res = Vec::with_capacity(4096);
        for _ in 0..4096 {
            res.push(r.i32());
        }
        let nti = r.i32();
        let mut tints = HashMap::new();
        for _ in 0..nti {
            let c = r.i32();
            let t = r.i32();
            let m = r.i32();
            tints.insert((c, t), m);
        }
        let mut layers: [Vec<u8>; 4] = Default::default();
        for l in &mut layers {
            let len = r.i32() as usize;
            *l = r.bytes(len).to_vec();
        }
        out.push(Section { pos, camera, raw, light, combined, ao, res, tints, layers });
    }
    out
}

/// BufferBuilder.sortVertexData for the translucent layer: stable descending
/// quad-centre distance order. The camera input is the rebuildChunk argument
/// plus the buffer translation (both exact double math before the f32 cast).
fn sort_translucent_quads(bytes: &mut Vec<u8>, pos: [i32; 3], camera: [f32; 3]) {
    const QUAD_BYTES: usize = 4 * 28;
    if bytes.len() % QUAD_BYTES != 0 {
        return;
    }
    let quads = bytes.len() / QUAD_BYTES;
    if quads < 2 {
        return;
    }
    let cx = (camera[0] as f64 - pos[0] as f64) as f32;
    let cy = (camera[1] as f64 - pos[1] as f64) as f32;
    let cz = (camera[2] as f64 - pos[2] as f64) as f32;
    let read = |vert: usize, comp: usize| -> f32 {
        let o = vert * 28 + comp * 4;
        f32::from_le_bytes(bytes[o..o + 4].try_into().unwrap())
    };
    let mut distances = Vec::with_capacity(quads);
    for q in 0..quads {
        let v = q * 4;
        let x0 = read(v, 0);
        let y0 = read(v, 1);
        let z0 = read(v, 2);
        let x1 = read(v + 1, 0);
        let y1 = read(v + 1, 1);
        let z1 = read(v + 1, 2);
        let x2 = read(v + 2, 0);
        let y2 = read(v + 2, 1);
        let z2 = read(v + 2, 2);
        let x3 = read(v + 3, 0);
        let y3 = read(v + 3, 1);
        let z3 = read(v + 3, 2);
        let dx = (x0 + x1 + x2 + x3) * 0.25 - cx;
        let dy = (y0 + y1 + y2 + y3) * 0.25 - cy;
        let dz = (z0 + z1 + z2 + z3) * 0.25 - cz;
        distances.push(dx * dx + dy * dy + dz * dz);
    }
    let mut order: Vec<usize> = (0..quads).collect();
    // Java Arrays.sort(Integer[]) is stable; Floats.compare is descending here.
    order.sort_by(|&a, &b| distances[b].partial_cmp(&distances[a]).unwrap_or(std::cmp::Ordering::Equal));
    let original = bytes.clone();
    bytes.clear();
    for q in order {
        bytes.extend_from_slice(&original[q * QUAD_BYTES..(q + 1) * QUAD_BYTES]);
    }
}

// ---- Exact Java float helpers ---------------------------------------------

/// Math.round(float): (int)Math.floor(x + 0.5f) — the sum is f32, widened.
fn jround(x: f32) -> i32 {
    ((x + 0.5f32) as f64).floor() as i32
}

fn clamp(x: f32, lo: f32, hi: f32) -> f32 {
    if x < lo {
        lo
    } else if x > hi {
        hi
    } else {
        x
    }
}

// ---- Lattice weight table (exact port of computeLwEntry) -------------------

const LW_STRIDE: usize = 32;

struct Lattice {
    w: Vec<f32>,   // 125 * 32
    ao: Vec<u8>,   // 125 * 8 indices
}

fn compute_lattice() -> Lattice {
    let mut lw = Lattice { w: vec![0.0; 125 * LW_STRIDE], ao: vec![0u8; 125 * 8] };
    for xi in 0..5 {
        for yi in 0..5 {
            for zi in 0..5 {
                let x = (xi as i32 - 2) as f32 * 0.5;
                let y = (yi as i32 - 2) as f32 * 0.5;
                let z = (zi as i32 - 2) as f32 * 0.5;
                let li = xi * 25 + yi * 5 + zi;
                lw_entry(x, y, z, &mut lw, li);
            }
        }
    }
    lw
}

fn lw_entry(x0: f32, y0: f32, z0: f32, lw: &mut Lattice, li: usize) {
    let wb = li * LW_STRIDE;
    let ab = li * 8;
    // getAo factors from original coords.
    let sx = if x0 < 0.0 { 1usize } else { 2 };
    let sy = if y0 < 0.0 { 1usize } else { 2 };
    let sz = if z0 < 0.0 { 1usize } else { 2 };
    let axo = if x0 < 0.0 { x0 + 1.0 } else { x0 };
    let ayo = if y0 < 0.0 { y0 + 1.0 } else { y0 };
    let azo = if z0 < 0.0 { z0 + 1.0 } else { z0 };
    lw.w[wb + 25] = 0.0 + axo;
    lw.w[wb + 26] = 1.0 - axo;
    lw.w[wb + 27] = 0.0 + ayo;
    lw.w[wb + 28] = 1.0 - ayo;
    lw.w[wb + 29] = 0.0 + azo;
    lw.w[wb + 30] = 1.0 - azo;
    for t in 0..8usize {
        let xb = if t >= 4 { 0 } else { 1 };
        let yb = if t & 2 != 0 { 0 } else { 1 };
        let zb = if t & 1 != 0 { 0 } else { 1 };
        lw.ao[ab + t] = ((sx - xb) * 9 + (sy - yb) * 3 + (sz - zb)) as u8;
    }
    // calcLightmap transform, verbatim.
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
                lw.w[wb + ci * 3] = bw;
                lw.w[wb + ci * 3 + 1] = yw;
                lw.w[wb + ci * 3 + 2] = zw;
                ci += 1;
            }
        }
    }
    lw.w[wb + 24] = s;
}

fn lattice_index(x: f32, y: f32, z: f32) -> i32 {
    let x2 = x * 2.0;
    let y2 = y * 2.0;
    let z2 = z * 2.0;
    if !(-2.0..=2.0).contains(&x2) || !(-2.0..=2.0).contains(&y2) || !(-2.0..=2.0).contains(&z2) {
        return -1;
    }
    let xi = x2 as i32;
    let yi = y2 as i32;
    let zi = z2 as i32;
    if x2 != xi as f32 || y2 != yi as f32 || z2 != zi as f32 {
        return -1;
    }
    (xi + 2) * 25 + (yi + 2) * 5 + (zi + 2)
}


// ---- Fluid meshing (port of BlockFluidRenderer.emitFluid chain) -----------

struct Fluids {
    // [still, flow] x [minU, maxU, minV, maxV]
    water: [[f32; 4]; 2],
    lava: [[f32; 4]; 2],
    overlay: [f32; 4],
}

fn parse_fluids(path: &Path) -> Fluids {
    let data = std::fs::read(path).expect("fluids.bin");
    let mut r = Reader::new(&data);
    let mut water = [[0.0f32; 4]; 2];
    let mut lava = [[0.0f32; 4]; 2];
    for s in 0..2 {
        for i in 0..4 {
            water[s][i] = r.f32();
        }
    }
    for s in 0..2 {
        for i in 0..4 {
            lava[s][i] = r.f32();
        }
    }
    let overlay = if data.len() >= 80 {
        [r.f32(), r.f32(), r.f32(), r.f32()]
    } else {
        // v1 captures predate overlay export; vanilla 1.12 atlas values.
        [0.671875, 0.6875, 0.28125, 0.3125]
    };
    Fluids { water, lava, overlay }
}

// MathHelper SIN_TABLE: (float)Math.sin(i * PI * 2 / 65536)
fn sin_table() -> &'static [f32; 65536] {
    use std::sync::OnceLock;
    static T: OnceLock<Box<[f32; 65536]>> = OnceLock::new();
    T.get_or_init(|| {
        let mut t = Box::new([0.0f32; 65536]);
        for i in 0..65536 {
            t[i] = ((i as f64) * std::f64::consts::PI * 2.0 / 65536.0).sin() as f32;
        }
        t
    })
}

fn mh_sin(v: f32) -> f32 {
    sin_table()[((v * 10430.378f32) as i32 & 65535) as usize]
}
fn mh_cos(v: f32) -> f32 {
    sin_table()[((v * 10430.378f32 + 16384.0) as i32 & 65535) as usize]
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

/// MathHelper.atan2 — custom table implementation, verbatim.
fn mh_atan2(y_in: f64, x_in: f64) -> f64 {
    let mut y = y_in;
    let mut x = x_in;
    let d0 = x * x + y * y;
    if d0.is_nan() {
        return f64::NAN;
    }
    let neg_y = y < 0.0;
    if neg_y {
        y = -y;
    }
    let neg_x = x < 0.0;
    if neg_x {
        x = -x;
    }
    let swapped = y > x;
    if swapped {
        std::mem::swap(&mut x, &mut y);
    }
    let d9 = fast_inv_sqrt(d0);
    x *= d9;
    y *= d9;
    let frac_bias = f64::from_bits(4805340802404319232u64);
    let d2 = frac_bias + y;
    let i = (d2.to_bits() as u32) as usize; // java (int) truncation: low 32 bits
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

// ---- Cell light state (port of CellLight/updateLightMatrix) ----------------

#[derive(Default, Clone)]
struct CellLight {
    shx: f32,
    shy: f32,
    shz: f32,
    full: bool,
    packed: [i32; 7],
    sky_light: [f32; 24],
    block_light: [f32; 24],
    ao: [f32; 27],
}

fn combine(c0: i32, s10: i32, s20: i32, s30: i32, t0: i32, t1: i32, t2: i32, t3: i32) -> f32 {
    let mut c = c0;
    let mut s1 = s10;
    let mut s2 = s20;
    let mut s3 = s30;
    if c == 0 && t0 == 0 {
        c = (s1.max(s2) - 1).max(0);
    }
    if s1 == 0 && t1 == 0 {
        s1 = (c - 1).max(0);
    }
    if s2 == 0 && t2 == 0 {
        s2 = (c - 1).max(0);
    }
    if s3 == 0 && t3 == 0 {
        s3 = ((s1.max(s2)) - 1).max(0);
    }
    (c + s1 + s2 + s3) as f32 * 0x20 as f32 / (4 * 0xFFFF) as f32
}

fn main() {
    if std::env::args().any(|a| a == "--dump-lattice") {
        let l = compute_lattice();
        for v in &l.w {
            println!("{:x}", v.to_bits());
        }
        for v in &l.ao {
            println!("{}", v);
        }
        return;
    }
    let dir = std::env::args().nth(1).unwrap_or_else(|| "../build/meshdump".into());
    let dir = Path::new(&dir);
    let table = parse_table(&dir.join("statetable.bin"));
    let fluids = parse_fluids(&dir.join("fluids.bin"));
    let sections = parse_sections(&dir.join("sections.bin"));
    println!(
        "table: {} raw states, {} models; {} sections",
        table.facts.len(),
        table.models.len(),
        sections.len()
    );
    let _lattice = compute_lattice();

    let mut stats = String::new();
    let mut total = 0;
    let mut exact = 0;
    let mut layer_miss = [0i32; 4];
    let mut count_mismatch = 0i32;
    let mut content_mismatch = 0i32;
    let verbose = std::env::var("REPLAY_VERBOSE").is_ok();
    for s in &sections {
        total += 1;
        let report = replay_section(s, &table, &fluids);
        if report.iter().all(|r| r.matching) {
            exact += 1;
        } else {
            for (l, r) in report.iter().enumerate() {
                if !r.matching {
                    layer_miss[l] += 1;
                    if r.golden_verts != r.replay_verts {
                        count_mismatch += 1;
                        write!(
                            stats,
                            "  {:?} L{l} count golden={} replay={}\n",
                            s.pos, r.golden_verts, r.replay_verts
                        )
                        .unwrap();
                    } else {
                        content_mismatch += 1;
                        if verbose {
                            write!(
                                stats,
                                "  {:?} L{l} content first-diff vert {} byte {} (of {} verts)\n",
                                s.pos,
                                r.first_diff / 28,
                                r.first_diff,
                                r.golden_verts
                            )
                            .unwrap();
                        }
                    }
                }
            }
        }
    }
    let mut int_hist = [0usize; 7];
    let mut byte_hist = [0usize; 28];
    for s in &sections {
        let outs = replay_section_out(s, &table, &fluids);
        if std::env::args().any(|a| a == "--dumpl3") && s.pos == [-96, 80, 272] {
            std::fs::write("/tmp/replay_l3.bin", &outs.0[3]).unwrap();
            std::fs::write("/tmp/golden_l3.bin", &s.layers[3]).unwrap();
        }
        for l in 0..4 {
            let g = &s.layers[l];
            let r = &outs.0[l];
            if g.len() == r.len() && g != r {
                for (i, (a, b)) in g.iter().zip(r.iter()).enumerate() {
                    if a != b {
                        int_hist[(i % 28) / 4] += 1;
                        byte_hist[i % 28] += 1;
                        break;
                    }
                }
            }
        }
    }
    println!("first-diff int-index histogram (0-2 pos, 3 color, 4-5 uv, 6 lightmap): {int_hist:?}");
    println!("first-diff byte-in-vertex histogram: {byte_hist:?}");
    println!("sections byte-exact: {exact}/{total}");
    println!("layer mismatch counts: {layer_miss:?} (count-mismatch {count_mismatch}, content-only {content_mismatch})");
    print!("{stats}");
    // Diff dump: the first section+layer with an aligned content mismatch.
    for s in &sections {
        let report = replay_section(s, &table, &fluids);
        if report.iter().any(|r| !r.matching && r.golden_verts == r.replay_verts && r.golden_verts > 0) {
            diff_dump(s, &table, &fluids);
            break;
        }
    }
    let args: Vec<String> = std::env::args().collect();
    if let Some(i) = args.iter().position(|a| a == "--dump-oracle") {
        let path = args.get(i + 1).expect("--dump-oracle <path>");
        write_cell_oracle(Path::new(path), &sections, &table, &fluids);
        println!("cell oracle written: {path}");
    }
}

/// Writes per-cell, pre-translucent-sort CPU oracle bytes. This is the split
/// GPU harness needs while coverage is partial: every cell record is present
/// in the same x-fastest/y/z scan order, with four per-layer byte lengths.
fn write_cell_oracle(path: &Path, sections: &[Section], table: &Table, fluids: &Fluids) {
    let mut out = Vec::new();
    out.extend_from_slice(b"MCR1");
    out.extend_from_slice(&(sections.len() as u32).to_le_bytes());
    for s in sections {
        for x in s.pos {
            out.extend_from_slice(&x.to_le_bytes());
        }
        let (_, _, _, cells) = replay_section_out(s, table, fluids);
        assert_eq!(cells.len(), 4096);
        for c in &cells {
            out.extend_from_slice(&c.cell.to_le_bytes());
            for layer in &c.layers {
                out.extend_from_slice(&(layer.len() as u32).to_le_bytes());
            }
            for layer in &c.layers {
                out.extend_from_slice(layer);
            }
        }
    }
    std::fs::write(path, out).unwrap();
}

struct CellOracle {
    cell: u32,
    layers: [Vec<u8>; 4],
}

struct LayerReport {
    matching: bool,
    golden_verts: usize,
    replay_verts: usize,
    first_diff: usize,
}

/// Replays one section's MODEL cells (ITEM quads, full-cube culling) and
/// byte-compares per layer. Incremental spec — mismatches drive the next fix.
fn replay_section(s: &Section, table: &Table, fluids: &Fluids) -> [LayerReport; 4] {
    replay_section_out(s, table, fluids).1
}

fn replay_section_out(s: &Section, table: &Table, fluids: &Fluids) -> ([Vec<u8>; 4], [LayerReport; 4], Vec<(usize, i32, i32, bool)>, Vec<CellOracle>) {
    let mut out: [Vec<u8>; 4] = Default::default();
    let mut trace: Vec<(usize, i32, i32, bool)> = Vec::new();
    let mut oracle = Vec::with_capacity(4096);
    let mut cl = CellLight::default();
    // Cell scan order: x fastest, then y, then z.
    for cz in 0..16i32 {
        for cy in 0..16i32 {
            for cx in 0..16i32 {
                let cell = (cx + 16 * (cz + 16 * cy)) as usize;
                let volx = (cx + 1) as i32;
                let voly = (cy + 1) as i32;
                let volz = (cz + 1) as i32;
                let vslot = (volx + 18 * (volz + 18 * voly)) as usize;
                let raw_id = s.raw[vslot];
                let facts = match table.facts.get(&raw_id) {
                    Some(f) => f,
                    None => continue,
                };
                let mut cell_out: [Vec<u8>; 4] = Default::default();
                if facts.layer_mask == 0 || facts.default_invisible {
                    oracle.push(CellOracle { cell: cell as u32, layers: cell_out });
                    continue;
                }
                if facts.render_type != 3 {
                    // LIQUID ordinal 1: fluid emission into the masked layers
                    if facts.render_type == 1 {
                        for layer in 0..4 {
                            if facts.layer_mask & (1 << layer) == 0 {
                                continue;
                            }
                            emit_fluid(s, table, fluids, facts, cx, cy, cz, cell as i32, &mut cell_out[layer as usize]);
                        }
                    }
                    for layer in 0..4 {
                        out[layer].extend_from_slice(&cell_out[layer]);
                    }
                    oracle.push(CellOracle { cell: cell as u32, layers: cell_out });
                    continue;
                }
                let res_id = s.res[cell];
                if res_id == 0 {
                    oracle.push(CellOracle { cell: cell as u32, layers: cell_out });
                    continue;
                }
                let model = match table.models.get(&res_id) {
                    Some(m) => m,
                    None => {
                        oracle.push(CellOracle { cell: cell as u32, layers: cell_out });
                        continue;
                    }
                };
                for layer in 0..4 {
                    if facts.layer_mask & (1 << layer) == 0 {
                        continue;
                    }
                    emit_cell(s, table, facts, model, &mut cl, cx, cy, cz, cell, vslot, layer, &mut cell_out[layer as usize], &mut trace);
                }
                for layer in 0..4 {
                    out[layer].extend_from_slice(&cell_out[layer]);
                }
                oracle.push(CellOracle { cell: cell as u32, layers: cell_out });
            }
        }
    }
    sort_translucent_quads(&mut out[3], s.pos, s.camera);
    let mut result: [LayerReport; 4] = [
        LayerReport { matching: false, golden_verts: 0, replay_verts: 0, first_diff: 0 },
        LayerReport { matching: false, golden_verts: 0, replay_verts: 0, first_diff: 0 },
        LayerReport { matching: false, golden_verts: 0, replay_verts: 0, first_diff: 0 },
        LayerReport { matching: false, golden_verts: 0, replay_verts: 0, first_diff: 0 },
    ];
    for l in 0..4 {
        let g = &s.layers[l];
        let r = &out[l];
        let first_diff = g.iter().zip(r.iter()).position(|(a, b)| a != b)
            .unwrap_or_else(|| g.len().min(r.len()));
        result[l] = LayerReport {
            matching: g == r,
            golden_verts: g.len() / 28,
            replay_verts: r.len() / 28,
            first_diff,
        };
    }
    (out, result, trace, oracle)
}

/// Hex-dump diagnostic: first mismatching section, first mismatching layer,
/// the three vertices around the first diff, golden vs replay.
fn diff_dump(s: &Section, table: &Table, fluids: &Fluids) {
    let (out, report, tr, _) = replay_section_out(s, table, fluids);
    for l in 0..4 {
        let r = &report[l];
        if r.matching || r.golden_verts != r.replay_verts {
            continue;
        }
        let v = r.first_diff / 28;
        println!("{:?} L{l} first diff at vertex {v}", s.pos);
        {
            let g = &s.layers[l];
            let m = &out[l];
            let mut ndiff = 0;
            let mut lm1diffs: Vec<i32> = Vec::new();
            for vv in 0..g.len().min(m.len()) / 28 {
                if g[vv*28..vv*28+28] != m[vv*28..vv*28+28] {
                    ndiff += 1;
                    let gi = i32::from_le_bytes([g[vv*28+24],g[vv*28+25],g[vv*28+26],g[vv*28+27]]);
                    let mi = i32::from_le_bytes([m[vv*28+24],m[vv*28+25],m[vv*28+26],m[vv*28+27]]);
                    lm1diffs.push((gi >> 16) - (mi >> 16));
                }
            }
            println!("  diff vertices: {ndiff}/{} lm1-signed-deltas: {:?}", g.len()/28, &lm1diffs[..lm1diffs.len().min(16)]);
        }
        // provenance: nth vertex of this layer in emission order
        let mut count = -1i32;
        for (cell, tint, layer, smooth) in &tr {
            if *layer == l as i32 {
                count += 1;
                if count == v as i32 {
                    let cx = cell % 16; let cz0 = (cell / 16) % 16; let cy = cell / 256;
                    let vx = cx + 1; let vslot = vx + 18 * ((cz0 + 1) + 18 * (cy + 1));
                    let raw = s.raw[vslot];
                    let reg = table.names.get(&raw).cloned().unwrap_or_else(|| format!("id{raw}"));
                    println!("  -> cell ({cx},{cy},{cz0}) block {reg} tint {tint} smooth {smooth}");
                    break;
                }
            }
        }
        for dv in v.saturating_sub(1)..=(v + 1).min(r.golden_verts - 1) {
            let g = &s.layers[l][dv * 28..dv * 28 + 28];
            let m = &out[l][dv * 28..dv * 28 + 28];
            println!("  v{dv} golden {}", hex(g));
            println!("  v{dv} replay {}", hex(m));
        }
        break;
    }
}

fn hex(b: &[u8]) -> String {
    b.iter().map(|x| format!("{x:02x}")).collect()
}

#[allow(clippy::too_many_arguments)]
fn emit_cell(
    s: &Section,
    table: &Table,
    facts: &RawFacts,
    model: &Model,
    cl: &mut CellLight,
    cx: i32,
    cy: i32,
    cz: i32,
    cell: usize,
    vslot: usize,
    layer: i32,
    out: &mut Vec<u8>,
    trace: &mut Vec<(usize, i32, i32, bool)>,
) {
    // smooth flag approximation: static light value + model ao
    let smooth = facts.light_value == 0 && model.ao;
    // Block.getOffset: coordinate hash on (absX, 0, absZ), float division by
    // 15 then double arithmetic, finally cast to float in ensureLight.
    if facts.offset_type == 0 {
        cl.shx = 0.0;
        cl.shy = 0.0;
        cl.shz = 0.0;
    } else {
        let ax = s.pos[0].wrapping_add(cx);
        let az = s.pos[2].wrapping_add(cz);
        let i = position_random(ax, 0, az);
        // float division, then double arithmetic, then float cast (exact).
        let dx = ((i >> 16) & 15) as f32 / 15.0f32;
        let ox = ((dx as f64) - 0.5f64) * 0.5f64;
        let oy = if facts.offset_type == 2 {
            let dy = ((i >> 20) & 15) as f32 / 15.0f32;
            ((dy as f64) - 1.0f64) * 0.2f64
        } else {
            0.0f64
        };
        let dz = ((i >> 24) & 15) as f32 / 15.0f32;
        let oz = ((dz as f64) - 0.5f64) * 0.5f64;
        cl.shx = ox as f32;
        cl.shy = oy as f32;
        cl.shz = oz as f32;
    }
    if !smooth {
        cl.full = facts.full_cube;
        // packed lights: [0] at cell, [side+1] at neighbour. Vanilla invokes
        // the meshed state's getPackedLightmapCoords at each position, so the
        // meshed state's own lightValue applies even inside a neighbor cell.
        cl.packed[0] = packed_with_light_value(s, vslot, facts.light_value);
        for side in 0..6 {
            let (dx, dy, dz) = face_offset(side);
            let nv = (vslot as i32 + dx + 18 * dz + 18 * 18 * dy) as usize;
            cl.packed[side as usize + 1] = packed_with_light_value(s, nv, facts.light_value);
        }
    } else {
        update_light_matrix(s, table, facts, cl, vslot);
    }
    // Weighted-model variant selection: replicates WeightedBakedModel's
    // getRandomModel — abs((int)rand >> 16) % totalWeight, cumulative scan.
    let quads: &[Vec<Quad>; 7] = if model.variants.is_empty() {
        &model.quads[layer as usize]
    } else {
        let ax = s.pos[0].wrapping_add(cx);
        let ay = s.pos[1].wrapping_add(cy);
        let az = s.pos[2].wrapping_add(cz);
        let rand = position_random(ax, ay, az);
        let total: i32 = model.variants.iter().map(|(w, _)| w).sum();
        let mut w = (((rand as i32) >> 16).abs()).rem_euclid(total);
        let mut idx = model.variants.len() - 1;
        for (i, (weight, _)) in model.variants.iter().enumerate() {
            w -= weight;
            if w < 0 {
                idx = i;
                break;
            }
        }
        &model.variants[idx].1[layer as usize]
    };
    // Emission order: general first, then faces 0..5 with culling.
    for q in &quads[0] {
        emit_quad(s, cl, q, cx, cy, cz, cell, smooth, layer, out, trace);
    }
    for face in 0..6 {
        if quads[face + 1].is_empty() {
            continue;
        }
        if !side_rendered(s, table, facts, vslot, face as i32) {
            continue;
        }
        for q in &quads[face + 1] {
            emit_quad(s, cl, q, cx, cy, cz, cell, smooth, layer, out, trace);
        }
    }
    let _ = layer;
    let _ = cx;
    let _ = cy;
    let _ = cz;
    let _ = cell;
}


// ---- Fluid emission (port of emitFluid chain) ------------------------------

fn vslot_at(cx: i32, cy: i32, cz: i32) -> usize {
    // volume-local halo coords: cell-local +1
    (cx + 18 * (cz + 18 * cy)) as usize
}

fn facts_at<'t>(s: &Section, table: &'t Table, vx: i32, vy: i32, vz: i32) -> Option<&'t RawFacts> {
    if !(0..18).contains(&vx) || !(0..18).contains(&vy) || !(0..18).contains(&vz) {
        return None;
    }
    let id = s.raw[vslot_at(vx, vy, vz)];
    table.facts.get(&id)
}

fn liquid_level_at(s: &Section, table: &Table, vx: i32, vy: i32, vz: i32, lava: bool) -> i32 {
    match facts_at(s, table, vx, vy, vz) {
        Some(f) => {
            let ismat = if lava { f.mat_lava } else { f.mat_water };
            if ismat { f.liquid_level } else { -1 }
        }
        None => -1,
    }
}

fn rendered_depth(s: &Section, table: &Table, vx: i32, vy: i32, vz: i32, lava: bool) -> i32 {
    let d = liquid_level_at(s, table, vx, vy, vz, lava);
    if d >= 8 { 0 } else { d }
}

fn liquid_height_percent(meta: i32) -> f32 {
    let m = if meta >= 8 { 0 } else { meta };
    (m + 1) as f32 / 9.0
}

fn fluid_height(s: &Section, table: &Table, vx: i32, vy: i32, vz: i32, lava: bool) -> f32 {
    // Port of getFluidHeight — volume-local coords of the fluid cell.
    let mut i = 0i32;
    let mut f = 0.0f32;
    for j in 0..4i32 {
        let dx = -(j & 1);
        let dz = -(j >> 1 & 1);
        if liquid_level_at(s, table, vx + dx, vy + 1, vz + dz, lava) >= 0 {
            return 1.0;
        }
        let f2 = facts_at(s, table, vx + dx, vy, vz + dz);
        let ismat = f2.map(|q| if lava { q.mat_lava } else { q.mat_water }).unwrap_or(false);
        if ismat {
            let k = f2.unwrap().liquid_level;
            if k >= 8 || k == 0 {
                f += liquid_height_percent(k) * 10.0;
                i += 10;
            }
            f += liquid_height_percent(k);
            i += 1;
        } else {
            let solid = f2.map(|q| q.mat_solid).unwrap_or(false);
            if !solid {
                f += 1.0;
                i += 1;
            }
        }
    }
    1.0 - f / i as f32
}

fn is_solid_face(s: &Section, table: &Table, vx: i32, vy: i32, vz: i32, face_ord: i32) -> bool {
    facts_at(s, table, vx, vy, vz)
        .map(|f| f.face_shape_solid & (1 << face_ord) != 0)
        .unwrap_or(false)
}

fn causes_downward_current(s: &Section, table: &Table, vx: i32, vy: i32, vz: i32, side_ord: i32, lava: bool) -> bool {
    let f = match facts_at(s, table, vx, vy, vz) {
        Some(f) => f,
        None => return false,
    };
    let ismat = if lava { f.mat_lava } else { f.mat_water };
    if ismat {
        return false;
    }
    if side_ord == 1 {
        // EnumFacing.UP
        return true;
    }
    // Material.ICE not captured — treated as non-ice (edge-case gap).
    let pistonish = f.class_name.contains("Piston") || f.class_name.contains("BlockStairs");
    let exception = pistonish
        || f.class_name.contains("BlockBeacon")
        || f.class_name.contains("BlockCauldron")
        || f.class_name.contains("BlockHopper");
    !exception && (f.face_shape_solid & (1 << side_ord)) != 0
}

/// getFlow port — returns (x,y,z) double vector, normalized per Vec3d.normalize
/// (with the FLOAT sqrt quirk: MathHelper.sqrt(double) truncates to float).
fn fluid_flow(s: &Section, table: &Table, vx: i32, vy: i32, vz: i32, lava: bool, level: i32) -> (f64, f64, f64) {
    let norm = |x: f64, y: f64, z: f64| -> (f64, f64, f64) {
        let d0 = ((x * x + y * y + z * z).sqrt()) as f32 as f64; // MathHelper.sqrt(double) = (float)Math.sqrt
        if d0 < 1.0e-4 {
            (0.0, 0.0, 0.0)
        } else {
            (x / d0, y / d0, z / d0)
        }
    };
    let mut d0 = 0.0f64;
    let mut d1 = 0.0f64;
    let mut d2 = 0.0f64;
    let i = if level >= 8 { 0 } else { level };
    // EnumFacing.Plane.HORIZONTAL iteration: NORTH,SOUTH,WEST,EAST? actual order
    // is by horizontal index — values order in Plane.HORIZONTAL iterates
    // EnumFacing order filtered: NORTH(2),SOUTH(3),WEST(4),EAST(5).
    for &(dx, dz) in &[(0i32, -1i32), (0, 1), (-1, 0), (1, 0)] {
        let j = rendered_depth(s, table, vx + dx, vy, vz + dz, lava);
        if j < 0 {
            let blocks = facts_at(s, table, vx + dx, vy, vz + dz)
                .map(|f| f.mat_blocks_movement)
                .unwrap_or(true);
            if !blocks {
                let j2 = rendered_depth(s, table, vx + dx, vy - 1, vz + dz, lava);
                if j2 >= 0 {
                    let k = j2 - (i - 8);
                    d0 += dx as f64 * k as f64;
                    d2 += dz as f64 * k as f64;
                }
            }
        } else {
            let l = j - i;
            d0 += dx as f64 * l as f64;
            d2 += dz as f64 * l as f64;
        }
    }
    let _ = d1;
    let mut vec = (d0, 0.0f64, d2);
    if level >= 8 {
        for &(dx, dz, face_ord) in &[(0i32, -1i32, 2i32), (0, 1, 3), (-1, 0, 4), (1, 0, 5)] {
            if causes_downward_current(s, table, vx + dx, vy, vz + dz, face_ord, lava)
                || causes_downward_current(s, table, vx + dx, vy + 1, vz + dz, face_ord, lava)
            {
                let n = norm(vec.0, vec.1, vec.2);
                vec = (n.0 + 0.0, n.1 - 6.0, n.2 + 0.0);
                break;
            }
        }
    }
    norm(vec.0, vec.1, vec.2)
}

/// shouldSideBeRendered for liquids: same-material neighbor culls; UP always;
/// other faces: bbox interior check then neighbor doesSideBlockRendering
/// (opaque-cube approximation).
fn liquid_side_rendered(s: &Section, table: &Table, vx: i32, vy: i32, vz: i32, side: i32, lava: bool) -> bool {
    let (dx, dy, dz) = face_offset(side);
    let nf = facts_at(s, table, vx + dx, vy + dy, vz + dz);
    let nmat_same = nf.map(|f| if lava { f.mat_lava } else { f.mat_water }).unwrap_or(false);
    if nmat_same {
        return false;
    }
    if side == 1 {
        return true;
    }
    // bbox interior test: liquid bbox is full height-variable; use captured bbox
    let f = facts_at(s, table, vx, vy, vz).unwrap();
    let bb = f.bbox;
    match side {
        0 if bb[1] > 0.0 => return true,
        1 if bb[4] < 1.0 => return true,
        2 if bb[2] > 0.0 => return true,
        3 if bb[5] < 1.0 => return true,
        4 if bb[0] > 0.0 => return true,
        5 if bb[3] < 1.0 => return true,
        _ => {}
    }
    !nf.map(|q| q.opaque_cube).unwrap_or(false)
}

fn should_render_sides(s: &Section, table: &Table, vx: i32, vy: i32, vz: i32, lava: bool) -> bool {
    for i in -1..=1i32 {
        for j in -1..=1i32 {
            if let Some(f) = facts_at(s, table, vx + i, vy, vz + j) {
                let ismat = if lava { f.mat_lava } else { f.mat_water };
                if !ismat && !f.full_block {
                    return true;
                }
            } else {
                return true;
            }
        }
    }
    false
}

fn interp_u(sprite: &[f32; 4], u: f32) -> f32 {
    sprite[0] + (sprite[1] - sprite[0]) * u / 16.0
}
fn interp_v(sprite: &[f32; 4], v: f32) -> f32 {
    sprite[2] + (sprite[3] - sprite[2]) * v / 16.0
}

/// Writes one fluid vertex into the layer byte buffer: pos 3xf32 LE (double
/// math then cast), color RGBA bytes, uv 2xf32, lightmap 2xi16 LE
/// (block first, then sky — BufferBuilder USHORT case).
fn fluid_vert(
    out: &mut Vec<u8>,
    x: f64, y: f64, z: f64,
    r: f32, g: f32, b: f32,
    u: f32, v: f32,
    sky: i32, block: i32,
    xoff: f64, yoff: f64, zoff: f64,
) {
    let px = ((x + xoff) as f32).to_bits();
    let py = ((y + yoff) as f32).to_bits();
    let pz = ((z + zoff) as f32).to_bits();
    out.extend_from_slice(&px.to_le_bytes());
    out.extend_from_slice(&py.to_le_bytes());
    out.extend_from_slice(&pz.to_le_bytes());
    out.push((r * 255.0) as i32 as u8);
    out.push((g * 255.0) as i32 as u8);
    out.push((b * 255.0) as i32 as u8);
    out.push(255);
    out.extend_from_slice(&u.to_bits().to_le_bytes());
    out.extend_from_slice(&v.to_bits().to_le_bytes());
    out.extend_from_slice(&(block as i16).to_le_bytes());
    out.extend_from_slice(&(sky as i16).to_le_bytes());
}

#[allow(clippy::too_many_arguments)]
fn emit_fluid(
    s: &Section,
    table: &Table,
    fluids: &Fluids,
    facts: &RawFacts,
    cx: i32, cy: i32, cz: i32,
    cell: i32,
    out: &mut Vec<u8>,
) {
    let lava = facts.mat_lava;
    let sprites = if lava { fluids.lava } else { fluids.water };
    let level = facts.liquid_level;
    let color = *s.tints.get(&(cell, 0)).unwrap_or(&-1);
    let f = ((color >> 16 & 0xFF) as f32) / 255.0;
    let f1 = ((color >> 8 & 0xFF) as f32) / 255.0;
    let f2 = ((color & 0xFF) as f32) / 255.0;
    let vx = cx + 1;
    let vy = cy + 1;
    let vz = cz + 1;
    let flag1 = liquid_side_rendered(s, table, vx, vy, vz, 1, lava); // UP
    let flag2 = liquid_side_rendered(s, table, vx, vy, vz, 0, lava); // DOWN
    let mut abool = [false; 4];
    for i in 0..4 {
        abool[i] = liquid_side_rendered(s, table, vx, vy, vz, 2 + i as i32, lava);
    }
    if !flag1 && !flag2 && !abool.iter().any(|&b| b) {
        return;
    }
    let need_heights = flag1 || abool.iter().any(|&b| b);
    let mut f7 = 0.0f32;
    let mut f8 = 0.0f32;
    let mut f9 = 0.0f32;
    let mut f10 = 0.0f32;
    if need_heights {
        f7 = fluid_height(s, table, vx, vy, vz, lava);
        f8 = fluid_height(s, table, vx, vy, vz + 1, lava);
        f9 = fluid_height(s, table, vx + 1, vy, vz + 1, lava);
        f10 = fluid_height(s, table, vx + 1, vy, vz, lava);
        if std::env::args().any(|a| a == "--trace-fluid") && s.pos == [-96, 64, 272] && cell == 267 {
            eprintln!("cpu trace cell {cell} heights {:08x} {:08x} {:08x} {:08x}", f7.to_bits(), f8.to_bits(), f9.to_bits(), f10.to_bits());
        }
    }
    // world-coord doubles of the cell origin
    let d0 = (s.pos[0] + cx) as f64;
    let d1 = (s.pos[1] + cy) as f64;
    let d2 = (s.pos[2] + cz) as f64;
    let xoff = -(s.pos[0] as f64);
    let yoff = -(s.pos[1] as f64);
    let zoff = -(s.pos[2] as f64);

    let packed_here = fluid_light_at(s, vslot_at(vx, vy, vz));
    if flag1 {
        let flow = fluid_flow(s, table, vx, vy, vz, lava, level);
        let f12 = if flow.0 == 0.0 && flow.2 == 0.0 {
            -1000.0f32
        } else {
            // Java casts atan2 and PI/2 to float BEFORE subtracting.
            (mh_atan2(flow.2, flow.0) as f32) - (std::f64::consts::FRAC_PI_2 as f32)
        };
        let sprite = if f12 > -999.0 { sprites[1] } else { sprites[0] };
        // vanilla mutates f7..f10 themselves — side faces use the reduced values too
        f7 -= 0.001;
        f8 -= 0.001;
        f9 -= 0.001;
        f10 -= 0.001;
        let h7 = f7;
        let h8 = f8;
        let h9 = f9;
        let h10 = f10;
        let (f13, f14, f15, f16, f17, f18, f19, f20);
        if f12 < -999.0 {
            f13 = interp_u(&sprite, 0.0);
            f17 = interp_v(&sprite, 0.0);
            f14 = f13;
            f18 = interp_v(&sprite, 16.0);
            f15 = interp_u(&sprite, 16.0);
            f19 = f18;
            f16 = f15;
            f20 = f17;
        } else {
            let f21 = mh_sin(f12) * 0.25;
            let f22 = mh_cos(f12) * 0.25;
            f13 = interp_u(&sprite, 8.0 + (-f22 - f21) * 16.0);
            f17 = interp_v(&sprite, 8.0 + (-f22 + f21) * 16.0);
            f14 = interp_u(&sprite, 8.0 + (-f22 + f21) * 16.0);
            f18 = interp_v(&sprite, 8.0 + (f22 + f21) * 16.0);
            f15 = interp_u(&sprite, 8.0 + (f22 + f21) * 16.0);
            f19 = interp_v(&sprite, 8.0 + (f22 - f21) * 16.0);
            f16 = interp_u(&sprite, 8.0 + (f22 - f21) * 16.0);
            f20 = interp_v(&sprite, 8.0 + (-f22 - f21) * 16.0);
        }
        let k2 = packed_here;
        let l2 = (k2 >> 16) & 65535;
        let i3 = k2 & 65535;
        let f24 = f;
        let f25 = f1;
        let f26 = f2;
        fluid_vert(out, d0, d1 + h7 as f64, d2, f24, f25, f26, f13, f17, l2, i3, xoff, yoff, zoff);
        fluid_vert(out, d0, d1 + h8 as f64, d2 + 1.0, f24, f25, f26, f14, f18, l2, i3, xoff, yoff, zoff);
        fluid_vert(out, d0 + 1.0, d1 + h9 as f64, d2 + 1.0, f24, f25, f26, f15, f19, l2, i3, xoff, yoff, zoff);
        fluid_vert(out, d0 + 1.0, d1 + h10 as f64, d2, f24, f25, f26, f16, f20, l2, i3, xoff, yoff, zoff);
        if should_render_sides(s, table, vx, vy + 1, vz, lava) {
            fluid_vert(out, d0, d1 + h7 as f64, d2, f24, f25, f26, f13, f17, l2, i3, xoff, yoff, zoff);
            fluid_vert(out, d0 + 1.0, d1 + h10 as f64, d2, f24, f25, f26, f16, f20, l2, i3, xoff, yoff, zoff);
            fluid_vert(out, d0 + 1.0, d1 + h9 as f64, d2 + 1.0, f24, f25, f26, f15, f19, l2, i3, xoff, yoff, zoff);
            fluid_vert(out, d0, d1 + h8 as f64, d2 + 1.0, f24, f25, f26, f14, f18, l2, i3, xoff, yoff, zoff);
        }
    }
    if flag2 {
        let sp = sprites[0];
        let f35 = sp[0];
        let f36 = sp[1];
        let f37 = sp[2];
        let f38 = sp[3];
        // light at the block BELOW
        let l1 = fluid_light_at(s, vslot_at(vx, vy - 1, vz));
        let i2 = (l1 >> 16) & 65535;
        let j2 = l1 & 65535;
        fluid_vert(out, d0, d1, d2 + 1.0, 0.5, 0.5, 0.5, f35, f38, i2, j2, xoff, yoff, zoff);
        fluid_vert(out, d0, d1, d2, 0.5, 0.5, 0.5, f35, f37, i2, j2, xoff, yoff, zoff);
        fluid_vert(out, d0 + 1.0, d1, d2, 0.5, 0.5, 0.5, f36, f37, i2, j2, xoff, yoff, zoff);
        fluid_vert(out, d0 + 1.0, d1, d2 + 1.0, 0.5, 0.5, 0.5, f36, f38, i2, j2, xoff, yoff, zoff);
    }
    for i1 in 0..4i32 {
        let mut j1 = 0i32;
        let mut k1 = 0i32;
        if i1 == 0 { k1 -= 1; }
        if i1 == 1 { k1 += 1; }
        if i1 == 2 { j1 -= 1; }
        if i1 == 3 { j1 += 1; }
        let nvx = vx + j1;
        let nvz = vz + k1;
        let mut sprite = sprites[1];
        if !lava {
            // waterOverlay when the neighbor face shape opposite the side is SOLID
            let face_ord = 2 + i1;
            let opp = match face_ord {
                2 => 3, 3 => 2, 4 => 5, _ => 4,
            };
            if is_solid_face(s, table, nvx, vy, nvz, opp) {
                sprite = [-1.0; 4]; // marker: waterOverlay — not captured, see below
            }
        }
        if !abool[i1 as usize] {
            continue;
        }
        let (f39, f40, d3, d5, d4, d6);
        if i1 == 0 {
            f39 = f7; f40 = f10;
            d3 = d0; d5 = d0 + 1.0;
            d4 = d2 + 0.001f32 as f64; d6 = d2 + 0.001f32 as f64;
        } else if i1 == 1 {
            f39 = f9; f40 = f8;
            d3 = d0 + 1.0; d5 = d0;
            d4 = d2 + 1.0 - 0.001f32 as f64; d6 = d2 + 1.0 - 0.001f32 as f64;
        } else if i1 == 2 {
            f39 = f8; f40 = f7;
            d3 = d0 + 0.001f32 as f64; d5 = d0 + 0.001f32 as f64;
            d4 = d2 + 1.0; d6 = d2;
        } else {
            f39 = f10; f40 = f9;
            d3 = d0 + 1.0 - 0.001f32 as f64; d5 = d0 + 1.0 - 0.001f32 as f64;
            d4 = d2; d6 = d2 + 1.0;
        }
        let is_overlay = sprite[0] < 0.0;
        let sp = if is_overlay { fluids.overlay } else { sprite };
        let f41 = interp_u(&sp, 0.0);
        let f27 = interp_u(&sp, 8.0);
        let f28 = interp_v(&sp, (1.0 - f39) * 16.0 * 0.5);
        let f29 = interp_v(&sp, (1.0 - f40) * 16.0 * 0.5);
        let f30 = interp_v(&sp, 8.0);
        let jl = fluid_light_at(s, vslot_at(nvx, vy, nvz));
        let k = (jl >> 16) & 65535;
        let l = jl & 65535;
        let f31 = if i1 < 2 { 0.8 } else { 0.6 };
        let f32 = f31 * f;
        let f33 = f31 * f1;
        let f34 = f31 * f2;
        fluid_vert(out, d3, d1 + f39 as f64, d4, f32, f33, f34, f41, f28, k, l, xoff, yoff, zoff);
        fluid_vert(out, d5, d1 + f40 as f64, d6, f32, f33, f34, f27, f29, k, l, xoff, yoff, zoff);
        fluid_vert(out, d5, d1, d6, f32, f33, f34, f27, f30, k, l, xoff, yoff, zoff);
        fluid_vert(out, d3, d1, d4, f32, f33, f34, f41, f30, k, l, xoff, yoff, zoff);
        if !is_overlay {
            fluid_vert(out, d3, d1, d4, f32, f33, f34, f41, f30, k, l, xoff, yoff, zoff);
            fluid_vert(out, d5, d1, d6, f32, f33, f34, f27, f30, k, l, xoff, yoff, zoff);
            fluid_vert(out, d5, d1 + f40 as f64, d6, f32, f33, f34, f27, f29, k, l, xoff, yoff, zoff);
            fluid_vert(out, d3, d1 + f39 as f64, d4, f32, f33, f34, f41, f28, k, l, xoff, yoff, zoff);
        }
    }
}

fn light_at(s: &Section, vslot: usize) -> i32 {
    let v = s.light[vslot];
    if v < 0 {
        0
    } else {
        (v as u32 >> 1) as i32
    }
}

/// IBlockAccess.getCombinedLight(pos, lightValue) from the MSC3 raw light
/// volume. This is what Block.getPackedLightmapCoords uses for the meshed
/// state's neighbors: importantly, the light value belongs to the meshed
/// state, not to the neighbor state occupying that position.
fn packed_with_light_value(s: &Section, vslot: usize, light_value: i32) -> i32 {
    let v = s.combined[vslot];
    let packed = if v < 0 { 0u32 } else { v as u32 };
    let sky = packed >> 20;
    let mut block = (packed >> 4) & 0xFFF;
    if block < light_value as u32 {
        block = light_value as u32;
    }
    ((sky << 20) | (block << 4)) as i32
}

/// BlockLiquid.getPackedLightmapCoords: max the low/high light bytes of the
/// query position and the position above it. MSC3 captures the raw
/// getCombinedLight(pos, 0) values this needs; vertical stride is 18*18.
fn fluid_light_at(s: &Section, vslot: usize) -> i32 {
    let raw = |slot: usize| {
        let v = s.combined[slot];
        if v < 0 { 0 } else { v }
    };
    let i = raw(vslot);
    let j = raw(vslot + 18 * 18);
    let k = i & 0xFF;
    let l = j & 0xFF;
    let i1 = (i >> 16) & 0xFF;
    let j1 = (j >> 16) & 0xFF;
    (if k > l { k } else { l }) | ((if i1 > j1 { i1 } else { j1 }) << 16)
}

fn face_offset(side: i32) -> (i32, i32, i32) {
    // EnumFacing 1.12 order: DOWN,UP,NORTH,SOUTH,WEST,EAST
    match side {
        0 => (0, -1, 0),
        1 => (0, 1, 0),
        2 => (0, 0, -1),
        3 => (0, 0, 1),
        4 => (-1, 0, 0),
        _ => (1, 0, 0),
    }
}

fn update_light_matrix(s: &Section, _table: &Table, facts: &RawFacts, cl: &mut CellLight, vslot: usize) {
    let mut t = [0i32; 27];
    let mut sv = [0i32; 27];
    let mut bv = [0i32; 27];
    let mut li = 0;
    for x in 0..3i32 {
        for y in 0..3i32 {
            for z in 0..3i32 {
                let i = vslot + (x - 1) as usize + 18 * ((z - 1) as usize + 18 * (y - 1) as usize);
                // careful: the volume slot arithmetic must use signed offsets;
                // recompute properly below in pass 2.
                let _ = i;
                li += 1;
            }
        }
    }
    // Straightforward correct indexing: halo slot = x + 18*(z + 18*y)
    let hx = (vslot % 18) as i32;
    let hz = ((vslot / 18) % 18) as i32;
    let hy = (vslot / (18 * 18)) as i32;
    li = 0;
    for x in 0..3i32 {
        for y in 0..3i32 {
            for z in 0..3i32 {
                let i = (hx + x - 1) + 18 * ((hz + z - 1) + 18 * (hy + y - 1));
                let i = i as usize;
                let v = s.light[i];
                let brightness = if v < 0 { 0 } else { (v as u32 >> 1) as i32 };
                t[li] = if v < 0 { 0 } else { v & 1 };
                sv[li] = (brightness >> 0x14) & 0xF;
                bv[li] = (brightness >> 0x04) & 0xF;
                cl.ao[li] = s.ao[i];
                li += 1;
            }
        }
    }
    for side in 0..6 {
        let (dx, dy, dz) = face_offset(side);
        // doesSideBlockRendering approximation: opaque cube
        if facts.opaque_cube {
            continue;
        }
        let x = dx + 1;
        let y = dy + 1;
        let z = dz + 1;
        let si = (x * 9 + y * 3 + z) as usize;
        let ci = 9 + 3 + 1;
        sv[si] = sv[si].max(sv[ci] - 1);
        bv[si] = bv[si].max(bv[ci] - 1);
    }
    for x in 0..2usize {
        for y in 0..2usize {
            for z in 0..2usize {
                let x1 = x * 2;
                let y1 = y * 2;
                let z1 = z * 2;
                let xyz = x1 * 9 + y1 * 3 + z1;
                let xz1 = x1 * 9 + 3 + z1;
                let xy1 = x1 * 9 + y1 * 3 + 1;
                let yz1 = 9 + y1 * 3 + z1;
                let x01 = x1 * 9 + 3 + 1;
                let y01 = 9 + y1 * 3 + 1;
                let z01 = 9 + 3 + z1;
                let sxyz = sv[xyz];
                let bxyz = bv[xyz];
                let txz = t[xz1];
                let txy = t[xy1];
                let tyz = t[yz1];
                let sxz = sv[xz1];
                let sxy = sv[xy1];
                let syz = sv[yz1];
                let bxz = bv[xz1];
                let bxy = bv[xy1];
                let byz = bv[yz1];
                let sx = sv[x01];
                let sy = sv[y01];
                let sz = sv[z01];
                let bx = bv[x01];
                let by = bv[y01];
                let bz = bv[z01];
                let tx = t[x01];
                let ty = t[y01];
                let tz = t[z01];
                let txyz = t[xyz];
                let o = x * 4 + y * 2 + z;
                cl.sky_light[o] = combine(
                    sx, sxz, sxy,
                    if txz | txy != 0 { sxyz } else { sx },
                    tx, txz, txy,
                    if txz | txy != 0 { txyz } else { tx },
                );
                cl.block_light[o] = combine(
                    bx, bxz, bxy,
                    if txz | txy != 0 { bxyz } else { bx },
                    tx, txz, txy,
                    if txz | txy != 0 { txyz } else { tx },
                );
                cl.sky_light[8 + o] = combine(
                    sy, sxy, syz,
                    if txy | tyz != 0 { sxyz } else { sy },
                    ty, txy, tyz,
                    if txy | tyz != 0 { txyz } else { ty },
                );
                cl.block_light[8 + o] = combine(
                    by, bxy, byz,
                    if txy | tyz != 0 { bxyz } else { by },
                    ty, txy, tyz,
                    if txy | tyz != 0 { txyz } else { ty },
                );
                cl.sky_light[16 + o] = combine(
                    sz, syz, sxz,
                    if tyz | txz != 0 { sxyz } else { sz },
                    tz, tyz, txz,
                    if tyz | txz != 0 { txyz } else { tz },
                );
                cl.block_light[16 + o] = combine(
                    bz, byz, bxz,
                    if tyz | txz != 0 { bxyz } else { bz },
                    tz, tyz, txz,
                    if tyz | txz != 0 { txyz } else { tz },
                );
            }
        }
    }
}

fn side_rendered(s: &Section, table: &Table, facts: &RawFacts, vslot: usize, face: i32) -> bool {
    // Vanilla Block.shouldSideBeRendered, plus the few overrides present in
    // the capture. bbox is the captured state's own bounding box.
    if facts.class_name.ends_with("BlockFence") || facts.class_name.ends_with("BlockPane")
        || facts.class_name.ends_with("BlockWall") || facts.class_name.ends_with("BlockFenceGate")
    {
        return true;
    }
    if facts.class_name.ends_with("BlockSnow") {
        if face == 1 {
            return true;
        }
        let (dx, dy, dz) = face_offset(face);
        let nv = (vslot as i32 + dx + 18 * dz + 18 * 18 * dy) as usize;
        if let Some(nf) = table.facts.get(&s.raw[nv]) {
            if nf.class_name.ends_with("BlockSnow") && nf.bbox[4] >= facts.bbox[4] {
                return false;
            }
        }
    }
    if facts.class_name.ends_with("BlockOldLeaf") || facts.class_name.ends_with("BlockNewLeaf") {
        // Fast graphics culls adjacent same-block leaves; fancy does not. The
        // captured render layer reflects that global setting (CUTOUT_MIPPED
        // means fancy in this capture).
        if facts.layer_mask & (1 << 1) == 0 {
            let (dx, dy, dz) = face_offset(face);
            let nv = (vslot as i32 + dx + 18 * dz + 18 * 18 * dy) as usize;
            if s.raw[nv] == s.raw[vslot] {
                return false;
            }
        }
    }
    let bb = facts.bbox;
    match face {
        0 if bb[1] > 0.0 => return true,
        1 if bb[4] < 1.0 => return true,
        2 if bb[2] > 0.0 => return true,
        3 if bb[5] < 1.0 => return true,
        4 if bb[0] > 0.0 => return true,
        5 if bb[3] < 1.0 => return true,
        _ => {}
    }
    let (dx, dy, dz) = face_offset(face);
    let nv = (vslot as i32 + dx + 18 * dz + 18 * 18 * dy) as usize;
    let nid = s.raw[nv];
    let nfacts = table.facts.get(&nid);
    !nfacts.map(|f| f.opaque_cube).unwrap_or(false)
}

fn vertex_type_size(ty: i32) -> Option<i32> {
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

fn quad_decode_plan(q: &Quad) -> Option<([u32; 5], u32)> {
    let mut elems = [0u32; 5];
    let mut present = [false; 5];
    let mut byte_off = 0i32;
    for &(usage, ty, count, index) in &q.elements {
        let size = vertex_type_size(ty)?;
        let slot = match usage {
            0 => Some(0),
            1 => Some(4),
            2 => Some(1),
            3 if index == 0 => Some(2),
            3 if index == 1 => Some(3),
            _ => None,
        };
        if let Some(slot) = slot {
            elems[slot] = pack_elem(byte_off, ty, count, size);
            present[slot] = true;
        }
        byte_off += size * count;
    }
    let stride = byte_off;
    if stride <= 0 || q.data.len() != stride as usize {
        return None;
    }
    if !present[0] || (elems[0] >> 11) & 15 < 3 {
        return None;
    }
    Some((elems, stride as u32))
}

fn qdec(q: &Quad, vertex_start_bytes: u32, desc: u32, component: u32) -> f32 {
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

fn qpos(q: &Quad, stride: u32, desc: u32, v: usize) -> [f32; 3] {
    let vs = v as u32 * stride;
    [qdec(q, vs, desc, 0), qdec(q, vs, desc, 1), qdec(q, vs, desc, 2)]
}

fn emit_quad(
    s: &Section,
    cl: &CellLight,
    q: &Quad,
    cx: i32,
    cy: i32,
    cz: i32,
    cell: usize,
    smooth: bool,
    layer_of_out: i32,
    out: &mut Vec<u8>,
    trace: &mut Vec<(usize, i32, i32, bool)>,
) {
    let Some((elems, stride)) = quad_decode_plan(q) else {
        return;
    };
    let mut pos4 = [[0.0f32; 3]; 4];
    for (v, p) in pos4.iter_mut().enumerate() {
        *p = qpos(q, stride, elems[0], v);
    }

    let ndesc = elems[4];
    let mut nrm = [[0.0f32; 3]; 4];
    let mut baked_normals = false;
    if (ndesc >> 11) & 15 >= 3 {
        let nx0 = qdec(q, 0, ndesc, 0);
        let ny0 = qdec(q, 0, ndesc, 1);
        let nz0 = qdec(q, 0, ndesc, 2);
        if nx0 != -1.0 || ny0 != -1.0 || nz0 != -1.0 {
            baked_normals = true;
        }
    }
    if baked_normals {
        for v in 0..4 {
            let vs = v as u32 * stride;
            nrm[v] = [qdec(q, vs, ndesc, 0), qdec(q, vs, ndesc, 1), qdec(q, vs, ndesc, 2)];
        }
    } else {
        let ax = pos4[3][0] - pos4[1][0];
        let ay = pos4[3][1] - pos4[1][1];
        let az = pos4[3][2] - pos4[1][2];
        let bx = pos4[2][0] - pos4[0][0];
        let by = pos4[2][1] - pos4[0][1];
        let bz = pos4[2][2] - pos4[0][2];
        let mut gnx = by * az - bz * ay;
        let mut gny = ax * bz - az * bx;
        let mut gnz = bx * ay - by * ax;
        let nlen = (1.0f64 / ((gnx * gnx + gny * gny + gnz * gnz) as f64).sqrt()) as f32;
        gnx *= nlen;
        gny *= nlen;
        gnz *= nlen;
        for n in &mut nrm {
            *n = [gnx, gny, gnz];
        }
    }

    let tint = if q.tint_index != -1 { q.tint_index } else { -1 };
    let mut multiplier = -1i32;
    if tint != -1 {
        multiplier = *s.tints.get(&(cell as i32, tint)).unwrap_or(&-1);
    }
    let diffuse = q.shade;
    let mut lm = [0.0f32; 2];
    let mut outints = [0i32; 28];
    let uv1desc = elems[3];
    let cdesc = elems[1];
    let uv0desc = elems[2];
    for v in 0..4 {
        let base = v * 7;
        let vs = v as u32 * stride;
        let (nx, ny, nz) = (nrm[v][0], nrm[v][1], nrm[v][2]);
        let px = pos4[v][0] + cl.shx;
        let py = pos4[v][1] + cl.shy;
        let pz = pos4[v][2] + cl.shz;
        let mut x = px - 0.5;
        x += nx * 0.5;
        let mut y = py - 0.5;
        y += ny * 0.5;
        let mut z = pz - 0.5;
        z += nz * 0.5;
        let baked_bl = if (uv1desc >> 11) & 15 != 0 { qdec(q, vs, uv1desc, 0) } else { 0.0 };
        let baked_sl = if (uv1desc >> 11) & 15 != 0 { qdec(q, vs, uv1desc, 1) } else { 0.0 };
        let mut aov = 1.0f32;
        if smooth {
            let li = lattice_index(x, y, z);
            if li >= 0 {
                lattice_lightmap(cl, li as usize, &mut lm);
                aov = lattice_ao(cl, li as usize);
            } else {
                calc_lightmap(cl, x, y, z, &mut lm);
                aov = get_ao(cl, x, y, z);
            }
        } else {
            update_lightmap_flat(cl, nx, ny, nz, x, y, z, &mut lm);
        }
        let mut lm0 = lm[0];
        let mut lm1 = lm[1];
        if (uv1desc >> 11) & 15 != 0 {
            if baked_bl > lm0 {
                lm0 = baked_bl;
            }
            if baked_sl > lm1 {
                lm1 = baked_sl;
            }
        }
        if std::env::args().any(|a| a == "--trace") && smooth {
            let li = lattice_index(x, y, z);
            eprintln!("qv cell({cx},{cy},{cz}) v{v} coords({x:e},{y:e},{z:e}) bits({:08x},{:08x},{:08x}) li={li} lm1={lm1:e} lm1bits={:08x}", x.to_bits(), y.to_bits(), z.to_bits(), lm1.to_bits());
        }
        let (mut cr, mut cg, mut cb, mut ca) = (0.0f32, 0.0f32, 0.0f32, 0.0f32);
        if (cdesc >> 11) & 15 != 0 {
            cr = qdec(q, vs, cdesc, 0);
            cg = qdec(q, vs, cdesc, 1);
            cb = qdec(q, vs, cdesc, 2);
            ca = qdec(q, vs, cdesc, 3);
        }
        if tint != -1 {
            cr *= ((multiplier >> 16) & 0xFF) as f32 / 0xFF as f32;
            cg *= ((multiplier >> 8) & 0xFF) as f32 / 0xFF as f32;
            cb *= (multiplier & 0xFF) as f32 / 0xFF as f32;
        }
        if smooth {
            cr *= aov;
            cg *= aov;
            cb *= aov;
        }
        if diffuse {
            let d = (nx * nx * 0.6 + ny * ny * ((3.0 + ny) / 4.0) + nz * nz * 0.8).min(1.0);
            cr *= d;
            cg *= d;
            cb *= d;
        }
        let fx = (cx as f64 + 0.0) as f32 + px;
        let fy = (cy as f64 + 0.0) as f32 + py;
        let fz = (cz as f64 + 0.0) as f32 + pz;
        outints[base] = fx.to_bits() as i32;
        outints[base + 1] = fy.to_bits() as i32;
        outints[base + 2] = fz.to_bits() as i32;
        outints[base + 3] = (jround(cr * 255.0) & 0xFF)
            | ((jround(cg * 255.0) & 0xFF) << 8)
            | ((jround(cb * 255.0) & 0xFF) << 16)
            | ((jround(ca * 255.0) & 0xFF) << 24);
        if (uv0desc >> 11) & 15 != 0 {
            outints[base + 4] = qdec(q, vs, uv0desc, 0).to_bits() as i32;
            outints[base + 5] = qdec(q, vs, uv0desc, 1).to_bits() as i32;
        } else {
            outints[base + 4] = 0;
            outints[base + 5] = 0;
        }
        outints[base + 6] =
            (jround(lm0 * 32767.0) & 0xFFFF) | ((jround(lm1 * 32767.0) & 0xFFFF) << 16);
    }
    for v in outints {
        out.extend_from_slice(&v.to_le_bytes());
        trace.push((cell, q.tint_index, layer_of_out, smooth));
    }
}

thread_local! {
    static LATTICE: Lattice = compute_lattice();
}

fn lattice_lightmap(cl: &CellLight, li: usize, lm: &mut [f32; 2]) {
    LATTICE.with(|l| {
        let wb = li * LW_STRIDE;
        let mut bl = 0.0f32;
        let mut sl = 0.0f32;
        for ci in 0..8 {
            let bw = l.w[wb + ci * 3];
            bl += bw * cl.block_light[ci];
            sl += bw * cl.sky_light[ci];
            let yw = l.w[wb + ci * 3 + 1];
            bl += yw * cl.block_light[8 + ci];
            sl += yw * cl.sky_light[8 + ci];
            let zw = l.w[wb + ci * 3 + 2];
            bl += zw * cl.block_light[16 + ci];
            sl += zw * cl.sky_light[16 + ci];
        }
        let s = l.w[wb + 24];
        bl /= s;
        sl /= s;
        lm[0] = clamp(bl, 0.0, 15.0 * 0x20 as f32 / 0xFFFF as f32);
        lm[1] = clamp(sl, 0.0, 15.0 * 0x20 as f32 / 0xFFFF as f32);
    });
}

fn lattice_ao(cl: &CellLight, li: usize) -> f32 {
    LATTICE.with(|l| {
        let wb = li * LW_STRIDE;
        let ab = li * 8;
        let xhi = l.w[wb + 25];
        let xlo = l.w[wb + 26];
        let yhi = l.w[wb + 27];
        let ylo = l.w[wb + 28];
        let zhi = l.w[wb + 29];
        let zlo = l.w[wb + 30];
        let ao = cl.ao;
        let mut a = 0.0f32;
        for t in 0..8 {
            let xf = if t >= 4 { xhi } else { xlo };
            let yf = if t & 2 != 0 { yhi } else { ylo };
            let zf = if t & 1 != 0 { zhi } else { zlo };
            a += ao[l.ao[ab + t] as usize] * xf * yf * zf;
        }
        clamp(a, 0.0, 1.0)
    })
}

fn calc_lightmap(cl: &CellLight, x0: f32, y0: f32, z0: f32, lm: &mut [f32; 2]) {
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
    let mut bl = 0.0f32;
    let mut sl = 0.0f32;
    let mut s = 0.0f32;
    for ix in 0..2i32 {
        for iy in 0..2i32 {
            for iz in 0..2i32 {
                let vx = x * (1 - ix * 2) as f32;
                let vy = y * (1 - iy * 2) as f32;
                let vz = z * (1 - iz * 2) as f32;
                let s3 = vx + vy + vz + 4.0;
                let sx = vy + vz + 3.0;
                let sy = vz + vx + 3.0;
                let sz = vx + vy + 3.0;
                let bx = (2.0 * vx + vy + vz + 6.0) / (s3 * sy * sz * (vx + 2.0));
                if std::env::args().any(|a| a == "--trace2") {
                    eprintln!("    w ix{ix}iy{iy}iz{iz} vx={vx:e} vy={vy:e} vz={vz:e} s3={s3:e} sx={sx:e} sy={sy:e} sz={sz:e} bx={bx:e}");
                }
                s += bx;
                let ci = (ix * 4 + iy * 2 + iz) as usize;
                bl += bx * cl.block_light[ci];
                sl += bx * cl.sky_light[ci];
                let by = (2.0 * vy + vz + vx + 6.0) / (s3 * sz * sx * (vy + 2.0));
                s += by;
                bl += by * cl.block_light[8 + ci];
                sl += by * cl.sky_light[8 + ci];
                let bz = (2.0 * vz + vx + vy + 6.0) / (s3 * sx * sy * (vz + 2.0));
                s += bz;
                bl += bz * cl.block_light[16 + ci];
                sl += bz * cl.sky_light[16 + ci];
            }
        }
    }
    bl /= s;
    sl /= s;
    if std::env::args().any(|a| a == "--trace") {
        eprintln!("  cl_gen coords bits({:08x},{:08x},{:08x}) s={s:e} slraw={sl:e} slbits={:08x}", x.to_bits(), y.to_bits(), z.to_bits(), sl.to_bits());
    }
    lm[0] = clamp(bl, 0.0, 15.0 * 0x20 as f32 / 0xFFFF as f32);
    lm[1] = clamp(sl, 0.0, 15.0 * 0x20 as f32 / 0xFFFF as f32);
}

fn get_ao(cl: &CellLight, x0: f32, y0: f32, z0: f32) -> f32 {
    let sx = if x0 < 0.0 { 1usize } else { 2 };
    let sy = if y0 < 0.0 { 1usize } else { 2 };
    let sz = if z0 < 0.0 { 1usize } else { 2 };
    let x = if x0 < 0.0 { x0 + 1.0 } else { x0 };
    let y = if y0 < 0.0 { y0 + 1.0 } else { y0 };
    let z = if z0 < 0.0 { z0 + 1.0 } else { z0 };
    let ao = cl.ao;
    let mut a = 0.0f32;
    a += ao[(sx - 1) * 9 + (sy - 1) * 3 + (sz - 1)] * (1.0 - x) * (1.0 - y) * (1.0 - z);
    a += ao[(sx - 1) * 9 + (sy - 1) * 3 + sz] * (1.0 - x) * (1.0 - y) * z;
    a += ao[(sx - 1) * 9 + sy * 3 + (sz - 1)] * (1.0 - x) * y * (1.0 - z);
    a += ao[(sx - 1) * 9 + sy * 3 + sz] * (1.0 - x) * y * z;
    a += ao[sx * 9 + (sy - 1) * 3 + (sz - 1)] * x * (1.0 - y) * (1.0 - z);
    a += ao[sx * 9 + (sy - 1) * 3 + sz] * x * (1.0 - y) * z;
    a += ao[sx * 9 + sy * 3 + (sz - 1)] * x * y * (1.0 - z);
    a += ao[sx * 9 + sy * 3 + sz] * x * y * z;
    clamp(a, 0.0, 1.0)
}

fn update_lightmap_flat(cl: &CellLight, nx: f32, ny: f32, nz: f32, x: f32, y: f32, z: f32, lm: &mut [f32; 2]) {
    let e1 = 1.0 - 1e-2;
    let e2 = 0.95f32;
    let mut side = -1i32;
    if (cl.full || y < -e1) && ny < -e2 {
        side = 0;
    } else if (cl.full || y > e1) && ny > e2 {
        side = 1;
    } else if (cl.full || z < -e1) && nz < -e2 {
        side = 2;
    } else if (cl.full || z > e1) && nz > e2 {
        side = 3;
    } else if (cl.full || x < -e1) && nx < -e2 {
        side = 4;
    } else if (cl.full || x > e1) && nx > e2 {
        side = 5;
    }
    let i = if side < 0 { 0 } else { side + 1 } as usize;
    let brightness = cl.packed[i];
    lm[0] = (((brightness >> 0x04) & 0xF) as f32 * 0x20 as f32) / 0xFFFF as f32;
    lm[1] = (((brightness >> 0x14) & 0xF) as f32 * 0x20 as f32) / 0xFFFF as f32;
}

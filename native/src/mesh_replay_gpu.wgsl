// First MSC3 GPU replay slice: smooth-AO, full-cube, opaque, ITEM-format
// baked-model cells. Fixed per-cell output slots make the harness independent
// of compaction while the float/bit semantics are being proven.

const SEC_RAW: u32 = 0u;
const SEC_LIGHT: u32 = 5832u;
const SEC_AO: u32 = 11664u;
const SEC_RES: u32 = 17496u;
const SEC_TINT: u32 = 21592u;
const SEC_INFO: u32 = 25688u;
const SEC_COMBINED: u32 = 29784u;
const SEC_BIOME: u32 = 35616u;
const SEC_TNOISE: u32 = 35940u;
// Combined light of the 18x18 plane directly above the halo (production only):
// liquid packed light maxes with the block above, which for the top halo
// plane lies outside the 18^3 volume.
const SEC_ABOVE: u32 = 36264u;
// Resident mode: 27 neighbour store-slot indices (index =
// (dx+1)+3*(dz+1)+9*(dy+1), dx/dy/dz in -1..1) plus a flags word
// (bit 0: world.provider.hasSkyLight) at SEC_NEIGHBORS + 27.
const SEC_NEIGHBORS: u32 = 36588u;
const STORE_WORDS: u32 = 3072u;
const VOL: u32 = 5832u;
const VERT_CAP: u32 = 128u;
const POOL_VERTS: u32 = 2097152u;
const FLUID_VERT_CAP: u32 = 64u;
const LUT_SIN_BASE: u32 = 4096u;
const LUT_SLOPE_BASE: u32 = 69632u;
const SLOPE_SPAN: u32 = 14641u;
const LUT_SPRITE_BASE: u32 = 98914u;
const LUT_FLUID_HEIGHT_BASE: u32 = 98934u;
const LUT_OFFSET_BASE: u32 = 203910u;
const LUT_BIOME_BASE: u32 = 203942u;
const LUT_GRASS_BASE: u32 = 204966u;
const LUT_FOLIAGE_BASE: u32 = 270502u;
const LUT_NORM_UBYTE_BASE: u32 = 336038u;
const LUT_NORM_SBYTE_BASE: u32 = 336294u;
const LUT_NORM_USHORT_BASE: u32 = 336550u;
const LUT_NORM_SSHORT_BASE: u32 = 402086u;
const LIGHT_CUSTOM: u32 = 0u;
const LIGHT_DEFAULT: u32 = 1u;
const LIGHT_LIQUID: u32 = 2u;
const LIGHT_CONSTANT: u32 = 3u;
const CLASS_SLAB: u32 = 256u;
const CLASS_NEIGHBOR_BRIGHT: u32 = 512u;

struct GpuFacts {
    a: vec4u,       // render type, layer mask, opaque cube, full cube
    b: vec4u,       // light value, light opacity, offset type, default invisible
    bbox_min: vec4f,
    bbox_max: vec4f,
    c: vec4u,       // material bits, liquid level bits, full block, face-shape bits
    d: vec4u,       // tint resolver kind, tint constant, packed-light kind, AO bits
}

struct GpuModel {
    // vec4 i holds base/count for quad-list indices 2i and 2i+1.
    qc: array<vec4u, 14>,
    info: vec4u,    // ao, total quads, variant count, variant base
    extra: vec4u,   // total weight, variant weight, unused, unused
}

struct GpuQuad {
    data: array<u32, 28>,
    // face, tint, shade, byte stride; then packed decode descriptors for
    // position/color/uv0/uv1 in meta1 and normal plus padding in meta2.
    qmeta0: vec4u,
    qmeta1: vec4u,
    qmeta2: vec4u,
}

struct CellLight {
    sky_light: array<f32, 24>,
    block_light: array<f32, 24>,
    ao: array<f32, 27>,
    packed: array<u32, 7>,
    full: u32,
}

struct Job {
    sec_base: u32,
    origin_x: u32,
    origin_y: u32,
    origin_z: u32,
    camera_x: u32,
    camera_y: u32,
    camera_z: u32,
    reserved: u32,
}

@group(0) @binding(0) var<storage, read> gfacts: array<GpuFacts>;
@group(0) @binding(1) var<storage, read> gmodels: array<GpuModel>;
@group(0) @binding(2) var<storage, read> gquads: array<GpuQuad>;
@group(0) @binding(3) var<storage, read> gsec: array<u32>;
@group(0) @binding(4) var<storage, read> glw: array<f32>;
@group(0) @binding(5) var<storage, read> glwao: array<u32>;
@group(0) @binding(6) var<storage, read_write> gcounts: array<u32>;
@group(0) @binding(7) var<storage, read_write> gverts: array<u32>;
@group(0) @binding(8) var<storage, read> gjobs: array<Job>;
// Batch-wide bump allocator for per-cell vertex output: [0] next free vertex,
// [1] overflow flag. The host zeroes it before every batch.
@group(0) @binding(12) var<storage, read_write> galloc: array<atomic<u32>>;

// Every entry point dispatches one workgroup row per batch slot
// (workgroup_id.y) and loads that slot's job here first.
var<private> job: Job;
var<private> slot_index: u32;
// Current cell/layer allocation in gverts (vertex units) and its capacity.
var<private> out_base_vertex: u32;
var<private> out_cap: u32;

fn begin_slot(slot: u32) {
    slot_index = slot;
    job = gjobs[slot];
}

fn count_index(cell: u32, layer: u32) -> u32 {
    return slot_index * 32768u + cell * 4u + layer;
}

fn offset_index(cell: u32, layer: u32) -> u32 {
    return slot_index * 32768u + 16384u + cell * 4u + layer;
}

fn dense_base() -> u32 {
    return slot_index * DENSE_WORDS;
}

fn sorted_base() -> u32 {
    return slot_index * SORTED_WORDS;
}

// Reserves vertices for one cell/layer. Capacity is exact for models (counted
// after culling) and a bound for fluids; exhaustion flags the batch overflow.
fn reserve_vertices(cell: u32, layer: u32, cap: u32) {
    out_cap = 0u;
    out_base_vertex = 0u;
    if cap == 0u {
        return;
    }
    let base = atomicAdd(&galloc[0], cap);
    if base + cap > POOL_VERTS {
        atomicStore(&galloc[1], 1u);
        return;
    }
    out_base_vertex = base;
    out_cap = cap;
    gcounts[offset_index(cell, layer)] = base;
}
@group(0) @binding(9) var<storage, read_write> gsorted: array<u32>;
@group(0) @binding(10) var<storage, read_write> gdense: array<u32>;
// GPU-resident world-section store: 8192 slots of 3072 words each
// (2048 words of u16 state-id pairs, then 1024 words of packed
// sky<<4|block light bytes). Only read in resident mode.
@group(0) @binding(11) var<storage, read> gstore: array<u32>;

fn sec_word(rel: u32) -> u32 {
    return gsec[job.sec_base + rel];
}

// ----- world section store accessors ----------------------------------------
// Resident mode (job.reserved bit 1) reads raw state ids and sky/block light
// from the store through the 27 neighbour slots in SEC_NEIGHBORS, computing
// combined light exactly like ChunkCache.getCombinedLight(pos, 0) does.
// Non-resident mode reads the packed 18^3 halo arrays as before.
// Coordinates are relative to the section origin; the reachable range is
// -3..18 vertically and -2..17 horizontally.

fn resident() -> bool {
    return (job.reserved & 2u) != 0u;
}

fn store_index(lx: i32, ly: i32, lz: i32) -> u32 {
    return u32((lx >> 4) + 1 + 3 * ((lz >> 4) + 1) + 9 * ((ly >> 4) + 1));
}

fn store_slot(lx: i32, ly: i32, lz: i32) -> u32 {
    return sec_word(SEC_NEIGHBORS + store_index(lx, ly, lz));
}

fn store_cell(lx: i32, ly: i32, lz: i32) -> u32 {
    return u32((lx & 15) + 16 * ((lz & 15) + 16 * (ly & 15)));
}

fn has_sky_light() -> bool {
    return (sec_word(SEC_NEIGHBORS + 27u) & 1u) != 0u;
}

fn world_state(lx: i32, ly: i32, lz: i32) -> u32 {
    if !resident() {
        return sec_word(SEC_RAW + u32((lx + 1) + 18 * ((lz + 1) + 18 * (ly + 1))));
    }
    let slot = store_slot(lx, ly, lz);
    if slot == 0xffffffffu {
        return 0u;
    }
    let i = store_cell(lx, ly, lz);
    return (gstore[slot * STORE_WORDS + (i >> 1u)] >> ((i & 1u) << 4u)) & 0xffffu;
}

// Chunk.getLightFor-equivalent nibble: the stored byte already folds in
// canSeeSky, hasSkyLight and empty-column defaults.
fn raw_light(skytype: bool, lx: i32, ly: i32, lz: i32) -> u32 {
    let wy = bitcast<i32>(job.origin_y) + ly;
    if wy < 0 || wy >= 256 {
        return select(0u, 15u, skytype);
    }
    let slot = store_slot(lx, ly, lz);
    if slot == 0xffffffffu {
        return select(0u, 15u, skytype);
    }
    let i = store_cell(lx, ly, lz);
    let b = (gstore[slot * STORE_WORDS + 2048u + (i >> 2u)] >> ((i & 3u) << 3u)) & 0xffu;
    return select(b & 15u, b >> 4u, skytype);
}

// ChunkCache.getLightForExt: useNeighborBrightness states take the maximum
// of the six neighbours' chunk light; out-of-range y uses the sky block's
// default light value, and skylight reads short-circuit without hasSkyLight.
fn light_ext(skytype: bool, lx: i32, ly: i32, lz: i32) -> u32 {
    if skytype && !has_sky_light() {
        return 0u;
    }
    let wy = bitcast<i32>(job.origin_y) + ly;
    if wy < 0 || wy >= 256 {
        return select(0u, 15u, skytype);
    }
    if (gfacts[world_state(lx, ly, lz)].b.w & CLASS_NEIGHBOR_BRIGHT) != 0u {
        var l = 0u;
        for (var side = 0u; side < 6u; side++) {
            let d = face_offset_i(side);
            l = max(l, raw_light(skytype, lx + d.x, ly + d.y, lz + d.z));
            if l >= 15u {
                return l;
            }
        }
        return l;
    }
    return raw_light(skytype, lx, ly, lz);
}

// ChunkCache.getCombinedLight(pos, 0) = sky<<20 | block<<4.
fn world_combined(lx: i32, ly: i32, lz: i32) -> u32 {
    if resident() {
        return (light_ext(true, lx, ly, lz) << 20u) | (light_ext(false, lx, ly, lz) << 4u);
    }
    var raw: u32;
    if ly >= 17 {
        raw = sec_word(SEC_ABOVE + u32(lx + 1) + 18u * u32(lz + 1));
    } else {
        raw = sec_word(SEC_COMBINED + u32((lx + 1) + 18 * ((lz + 1) + 18 * (ly + 1))));
    }
    return select(raw, 0u, (raw & 0x80000000u) != 0u);
}

fn combined_with_light_at(lx: i32, ly: i32, lz: i32, light_value: u32) -> u32 {
    let packed = world_combined(lx, ly, lz);
    let sky = packed >> 20u;
    var block = (packed >> 4u) & 0xFFFu;
    if block < light_value {
        block = light_value;
    }
    return (sky << 20u) | (block << 4u);
}

fn bf(w: u32) -> f32 {
    return bitcast<f32>(w);
}

fn clampf(x: f32, lo: f32, hi: f32) -> f32 {
    if x < lo {
        return lo;
    }
    if x > hi {
        return hi;
    }
    return x;
}

fn jround(x: f32) -> i32 {
    return i32(floor(x + 0.5));
}

// ----- Java float parity primitives -----------------------------------------
// GPU compilers may contract a*b+c into one fused operation, and Vulkan only
// bounds f32 division/sqrt error (they need not be correctly rounded). Java
// rounds every operation exactly once, so mesh arithmetic that must be
// byte-identical goes through these helpers.

// Rounds v as its own operation: OR-ing a uniform word that is always zero is
// opaque to the compiler, so the product cannot be fused into a later add.
fn nf(v: f32) -> f32 {
    return bitcast<f32>(bitcast<u32>(v) | (job.reserved >> 16u));
}

// Correctly rounded (round-half-even) a / b by 24-bit integer long division.
// Zero/subnormal/non-finite operands or results use the hardware quotient.
fn jdiv(a: f32, b: f32) -> f32 {
    let ua = bitcast<u32>(a);
    let ub = bitcast<u32>(b);
    let ea = (ua >> 23u) & 255u;
    let eb = (ub >> 23u) & 255u;
    if ea == 0u || eb == 0u || ea == 255u || eb == 255u {
        return a / b;
    }
    var ma = (ua & 0x7fffffu) | 0x800000u;
    let mb = (ub & 0x7fffffu) | 0x800000u;
    var e = i32(ea) - i32(eb) + 127;
    if ma < mb {
        ma = ma << 1u;
        e -= 1;
    }
    var r = ma;
    var q = 0u;
    for (var i = 0u; i < 24u; i++) {
        q = q << 1u;
        if r >= mb {
            r -= mb;
            q |= 1u;
        }
        r = r << 1u;
    }
    if r > mb || (r == mb && (q & 1u) != 0u) {
        q += 1u;
        if q == 0x1000000u {
            q = 0x800000u;
            e += 1;
        }
    }
    if e <= 0 || e >= 255 {
        return a / b;
    }
    return bitcast<f32>(((ua ^ ub) & 0x80000000u) | (u32(e) << 23u) | (q & 0x7fffffu));
}

// Correctly rounded sqrt (equal to Java's (float) Math.sqrt(float)) by
// digit-by-digit integer square root of the 24-bit significand.
fn jsqrt(x: f32) -> f32 {
    let ux = bitcast<u32>(x);
    let ex = (ux >> 23u) & 255u;
    if (ux & 0x80000000u) != 0u || ex == 0u || ex == 255u {
        return sqrt(x);
    }
    var m = (ux & 0x7fffffu) | 0x800000u;
    var big_e = i32(ex) - 127 - 23;
    if (big_e & 1) != 0 {
        m = m << 1u;
        big_e -= 1;
    }
    // isqrt(m * 2^26): 26 bit pairs, the low 13 pairs are zero.
    var q = 0u;
    var r = 0u;
    for (var j = 25; j >= 0; j--) {
        var pair = 0u;
        if j >= 13 {
            pair = (m >> u32(2 * j - 26)) & 3u;
        }
        r = (r << 2u) | pair;
        let t = (q << 2u) | 1u;
        if r >= t {
            r -= t;
            q = (q << 1u) | 1u;
        } else {
            q = q << 1u;
        }
    }
    let nbits = 32u - countLeadingZeros(q);
    var shift = nbits - 24u;
    let round_bit = (q >> (shift - 1u)) & 1u;
    let sticky = (q & ((1u << (shift - 1u)) - 1u)) != 0u || r != 0u;
    var qm = q >> shift;
    if round_bit != 0u && (sticky || (qm & 1u) != 0u) {
        qm += 1u;
        if qm == 0x1000000u {
            qm = 0x800000u;
            shift += 1u;
        }
    }
    let e = (big_e - 26) / 2 + i32(shift) + 23 + 127;
    if e <= 0 || e >= 255 {
        return sqrt(x);
    }
    return bitcast<f32>((u32(e) << 23u) | (qm & 0x7fffffu));
}

fn signed_byte(w: u32) -> f32 {
    let v = w & 255u;
    // Java's (float) (byte) v / 127.0f from the host table.
    return glw[LUT_NORM_SBYTE_BASE + v];
}

fn face_offset_i(side: u32) -> vec3i {
    switch side {
        case 0u: { return vec3i(0, -1, 0); }
        case 1u: { return vec3i(0, 1, 0); }
        case 2u: { return vec3i(0, 0, -1); }
        case 3u: { return vec3i(0, 0, 1); }
        case 4u: { return vec3i(-1, 0, 0); }
        default: { return vec3i(1, 0, 0); }
    }
}

// Exact light-level tables, built once per workgroup with jdiv at the start of
// mesh_cells: combine's numerator is 0..60 and the lightmap scale has 16 inputs,
// so the per-cell divisions become lookups.
var<workgroup> wg_combine: array<f32, 61>;
var<workgroup> wg_level: array<f32, 16>;
var<workgroup> wg_percent: array<f32, 8>;
var<workgroup> wg_maxl: f32;

fn combine(c0: i32, s10: i32, s20: i32, s30: i32, t0: i32, t1: i32, t2: i32, t3: i32) -> f32 {
    var c = c0;
    var s1 = s10;
    var s2 = s20;
    var s3 = s30;
    if c == 0 && t0 == 0 {
        c = max(max(s1, s2) - 1, 0);
    }
    if s1 == 0 && t1 == 0 {
        s1 = max(c - 1, 0);
    }
    if s2 == 0 && t2 == 0 {
        s2 = max(c - 1, 0);
    }
    if s3 == 0 && t3 == 0 {
        s3 = max(max(s1, s2) - 1, 0);
    }
    return wg_combine[c + s1 + s2 + s3];
}

// Positional packed light for the state stored at (lx, ly, lz). The host gate
// has already rejected modded position-sensitive hooks; this implements
// vanilla's remaining dynamic cases exactly: emitted-light maxing, slab
// fallback to the position below, liquid max-with-above, and magma's constant.
fn packed_light_as(facts: GpuFacts, lx: i32, ly: i32, lz: i32) -> u32 {
    let kind = facts.d.z;
    if kind == LIGHT_CONSTANT {
        return 15728880u;
    }
    if kind == LIGHT_LIQUID {
        let here = world_combined(lx, ly, lz);
        let up = world_combined(lx, ly + 1, lz);
        let block = max(here & 255u, up & 255u);
        let sky = max((here >> 16u) & 255u, (up >> 16u) & 255u);
        return block | (sky << 16u);
    }
    var packed = combined_with_light_at(lx, ly, lz, facts.b.x);
    if packed == 0u && (facts.b.w & CLASS_SLAB) != 0u {
        let below_facts = gfacts[world_state(lx, ly - 1, lz)];
        packed = combined_with_light_at(lx, ly - 1, lz, below_facts.b.x);
    }
    return packed;
}

fn packed_light_at(vslot: u32) -> u32 {
    let v = sec_word(SEC_LIGHT + vslot);
    return select(v >> 1u, 0u, (v & 0x80000000u) != 0u);
}

fn build_light_matrix(vslot: u32, opaque_self: bool) -> CellLight {
    var cl: CellLight;
    var t: array<i32, 27>;
    var sv: array<i32, 27>;
    var bv: array<i32, 27>;
    let hx = i32(vslot % 18u);
    let hz = i32((vslot / 18u) % 18u);
    let hy = i32(vslot / 324u);
    var li = 0u;
    for (var x = 0; x < 3; x++) {
        for (var y = 0; y < 3; y++) {
            for (var z = 0; z < 3; z++) {
                let ii = u32(hx + x - 1 + 18 * (hz + z - 1 + 18 * (hy + y - 1)));
                let vfacts = gfacts[world_state(hx + x - 2, hy + y - 2, hz + z - 2)];
                var brightness = 0u;
                if vfacts.d.z == LIGHT_CUSTOM {
                    // Old captures: host-evaluated packed light/opacity/AO.
                    let legacy = sec_word(SEC_LIGHT + ii);
                    brightness = packed_light_at(ii);
                    t[li] = i32(legacy & 1u);
                    cl.ao[li] = bf(sec_word(SEC_AO + ii));
                } else {
                    // Production gates guarantee state-only opacity/AO and a
                    // vanilla packed-light implementation for every halo state.
                    brightness = packed_light_as(vfacts, hx + x - 2, hy + y - 2, hz + z - 2);
                    t[li] = select(0, 1, vfacts.b.y < 15u);
                    cl.ao[li] = bf(vfacts.d.w);
                }
                sv[li] = i32((brightness >> 20u) & 15u);
                bv[li] = i32((brightness >> 4u) & 15u);
                li++;
            }
        }
    }
    if !opaque_self {
        for (var side = 0u; side < 6u; side++) {
            let d = face_offset_i(side);
            let x = u32(d.x + 1);
            let y = u32(d.y + 1);
            let z = u32(d.z + 1);
            let si = x * 9u + y * 3u + z;
            let ci = 13u;
            sv[si] = max(sv[si], sv[ci] - 1);
            bv[si] = max(bv[si], bv[ci] - 1);
        }
    }
    for (var x = 0u; x < 2u; x++) {
        for (var y = 0u; y < 2u; y++) {
            for (var z = 0u; z < 2u; z++) {
                let x1 = x * 2u;
                let y1 = y * 2u;
                let z1 = z * 2u;
                let xyz = x1 * 9u + y1 * 3u + z1;
                let xz1 = x1 * 9u + 3u + z1;
                let xy1 = x1 * 9u + y1 * 3u + 1u;
                let yz1 = 9u + y1 * 3u + z1;
                let x01 = x1 * 9u + 4u;
                let y01 = 9u + y1 * 3u + 1u;
                let z01 = 9u + 3u + z1;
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
                let o = x * 4u + y * 2u + z;
                cl.sky_light[o] = combine(sx, sxz, sxy,
                    select(sx, sxyz, (txz | txy) != 0), tx, txz, txy,
                    select(tx, txyz, (txz | txy) != 0));
                cl.block_light[o] = combine(bx, bxz, bxy,
                    select(bx, bxyz, (txz | txy) != 0), tx, txz, txy,
                    select(tx, txyz, (txz | txy) != 0));
                cl.sky_light[8u + o] = combine(sy, sxy, syz,
                    select(sy, sxyz, (txy | tyz) != 0), ty, txy, tyz,
                    select(ty, txyz, (txy | tyz) != 0));
                cl.block_light[8u + o] = combine(by, bxy, byz,
                    select(by, bxyz, (txy | tyz) != 0), ty, txy, tyz,
                    select(ty, txyz, (txy | tyz) != 0));
                cl.sky_light[16u + o] = combine(sz, syz, sxz,
                    select(sz, sxyz, (tyz | txz) != 0), tz, tyz, txz,
                    select(tz, txyz, (tyz | txz) != 0));
                cl.block_light[16u + o] = combine(bz, byz, bxz,
                    select(bz, bxyz, (tyz | txz) != 0), tz, tyz, txz,
                    select(tz, txyz, (tyz | txz) != 0));
            }
        }
    }
    return cl;
}

fn packed_with_light_value(lx: i32, ly: i32, lz: i32, light_value: u32) -> u32 {
    if resident() {
        let packed = world_combined(lx, ly, lz);
        let sky = packed >> 20u;
        var block = (packed >> 4u) & 0xFFFu;
        if block < light_value {
            block = light_value;
        }
        return (sky << 20u) | (block << 4u);
    }
    let raw = sec_word(SEC_COMBINED + u32((lx + 1) + 18 * ((lz + 1) + 18 * (ly + 1))));
    let packed = select(raw, 0u, (raw & 0x80000000u) != 0u);
    let sky = packed >> 20u;
    var block = (packed >> 4u) & 0xFFFu;
    if block < light_value {
        block = light_value;
    }
    return (sky << 20u) | (block << 4u);
}

fn build_flat_light(vslot: u32, mesh_facts: GpuFacts, full_cube: bool) -> CellLight {
    var cl: CellLight;
    cl.full = select(0u, 1u, full_cube);
    let lx = i32(vslot % 18u) - 1;
    let lz = i32((vslot / 18u) % 18u) - 1;
    let ly = i32(vslot / 324u) - 1;
    // Forge's flat lighter calls the meshed state's getPackedLightmapCoords at
    // the cell and at each neighbour position.
    let computed = mesh_facts.d.z != LIGHT_CUSTOM;
    if computed {
        cl.packed[0] = packed_light_as(mesh_facts, lx, ly, lz);
    } else {
        cl.packed[0] = packed_with_light_value(lx, ly, lz, mesh_facts.b.x);
    }
    for (var side = 0u; side < 6u; side++) {
        let d = face_offset_i(side);
        if computed {
            cl.packed[side + 1u] = packed_light_as(mesh_facts, lx + d.x, ly + d.y, lz + d.z);
        } else {
            cl.packed[side + 1u] = packed_with_light_value(lx + d.x, ly + d.y, lz + d.z,
                    mesh_facts.b.x);
        }
    }
    return cl;
}

fn update_lightmap_flat(cl: CellLight, nx: f32, ny: f32, nz: f32, x: f32, y: f32, z: f32) -> vec2f {
    let e1 = 1.0 - 1e-2;
    let e2 = 0.95;
    var side = -1;
    if (cl.full != 0u || y < -e1) && ny < -e2 {
        side = 0;
    } else if (cl.full != 0u || y > e1) && ny > e2 {
        side = 1;
    } else if (cl.full != 0u || z < -e1) && nz < -e2 {
        side = 2;
    } else if (cl.full != 0u || z > e1) && nz > e2 {
        side = 3;
    } else if (cl.full != 0u || x < -e1) && nx < -e2 {
        side = 4;
    } else if (cl.full != 0u || x > e1) && nx > e2 {
        side = 5;
    }
    let i = select(u32(side + 1), 0u, side < 0);
    let brightness = cl.packed[i];
    return vec2f(wg_level[(brightness >> 4u) & 15u], wg_level[(brightness >> 20u) & 15u]);
}

fn lattice_index(x: f32, y: f32, z: f32) -> i32 {
    let x2 = x * 2.0;
    let y2 = y * 2.0;
    let z2 = z * 2.0;
    if x2 < -2.0 || x2 > 2.0 || y2 < -2.0 || y2 > 2.0 || z2 < -2.0 || z2 > 2.0 {
        return -1;
    }
    let xi = i32(x2);
    let yi = i32(y2);
    let zi = i32(z2);
    if x2 != f32(xi) || y2 != f32(yi) || z2 != f32(zi) {
        return -1;
    }
    return (xi + 2) * 25 + (yi + 2) * 5 + (zi + 2);
}

fn lattice_lightmap(cl: CellLight, li: u32) -> vec2f {
    let wb = li * 32u;
    var bl = 0.0;
    var sl = 0.0;
    for (var ci = 0u; ci < 8u; ci++) {
        let bw = glw[wb + ci * 3u];
        bl += nf(bw * cl.block_light[ci]);
        sl += nf(bw * cl.sky_light[ci]);
        let yw = glw[wb + ci * 3u + 1u];
        bl += nf(yw * cl.block_light[8u + ci]);
        sl += nf(yw * cl.sky_light[8u + ci]);
        let zw = glw[wb + ci * 3u + 2u];
        bl += nf(zw * cl.block_light[16u + ci]);
        sl += nf(zw * cl.sky_light[16u + ci]);
    }
    let s = glw[wb + 24u];
    bl = jdiv(bl, s);
    sl = jdiv(sl, s);
    let maxl = wg_maxl;
    return vec2f(clampf(bl, 0.0, maxl), clampf(sl, 0.0, maxl));
}

fn lattice_ao(cl: CellLight, li: u32) -> f32 {
    let wb = li * 32u;
    let ab = li * 8u;
    let xhi = glw[wb + 25u];
    let xlo = glw[wb + 26u];
    let yhi = glw[wb + 27u];
    let ylo = glw[wb + 28u];
    let zhi = glw[wb + 29u];
    let zlo = glw[wb + 30u];
    var a = 0.0;
    for (var t = 0u; t < 8u; t++) {
        let xf = select(xlo, xhi, t >= 4u);
        let yf = select(ylo, yhi, (t & 2u) != 0u);
        let zf = select(zlo, zhi, (t & 1u) != 0u);
        a += nf(cl.ao[glwao[ab + t]] * xf * yf * zf);
    }
    return clampf(a, 0.0, 1.0);
}

fn calc_lightmap(cl: CellLight, x0: f32, y0: f32, z0: f32) -> vec2f {
    var x = x0 * 2.0;
    var y = y0 * 2.0;
    var z = z0 * 2.0;
    let l2 = (nf(x * x) + nf(y * y)) + nf(z * z);
    if l2 > 5.98 {
        let s = jsqrt(jdiv(5.98, l2));
        x *= s;
        y *= s;
        z *= s;
    }
    var ax = abs(x);
    var ay = abs(y);
    var az = abs(z);
    let e1 = 1.0001;
    if ax > 1.9999 && ay <= e1 && az <= e1 {
        x = select(1.9999, -1.9999, x < 0.0);
    } else if ay > 1.9999 && az <= e1 && ax <= e1 {
        y = select(1.9999, -1.9999, y < 0.0);
    } else if az > 1.9999 && ax <= e1 && ay <= e1 {
        z = select(1.9999, -1.9999, z < 0.0);
    }
    ax = abs(x);
    ay = abs(y);
    az = abs(z);
    if ax <= e1 && ay + az > 2.9999 {
        let s = jdiv(2.9999, ay + az);
        y *= s;
        z *= s;
    } else if ay <= e1 && az + ax > 2.9999 {
        let s = jdiv(2.9999, az + ax);
        z *= s;
        x *= s;
    } else if az <= e1 && ax + ay > 2.9999 {
        let s = jdiv(2.9999, ax + ay);
        x *= s;
        y *= s;
    } else if ax + ay + az > 3.9999 {
        let s = jdiv(3.9999, ax + ay + az);
        x *= s;
        y *= s;
        z *= s;
    }
    var bl = 0.0;
    var sl = 0.0;
    var s = 0.0;
    for (var ix = 0; ix < 2; ix++) {
        for (var iy = 0; iy < 2; iy++) {
            for (var iz = 0; iz < 2; iz++) {
                let vx = x * f32(1 - ix * 2);
                let vy = y * f32(1 - iy * 2);
                let vz = z * f32(1 - iz * 2);
                let s3 = vx + vy + vz + 4.0;
                let sx = vy + vz + 3.0;
                let sy = vz + vx + 3.0;
                let sz = vx + vy + 3.0;
                let bx = jdiv(2.0 * vx + vy + vz + 6.0, s3 * sy * sz * (vx + 2.0));
                s += bx;
                let ci = u32(ix * 4 + iy * 2 + iz);
                bl += nf(bx * cl.block_light[ci]);
                sl += nf(bx * cl.sky_light[ci]);
                let by = jdiv(2.0 * vy + vz + vx + 6.0, s3 * sz * sx * (vy + 2.0));
                s += by;
                bl += nf(by * cl.block_light[8u + ci]);
                sl += nf(by * cl.sky_light[8u + ci]);
                let bz = jdiv(2.0 * vz + vx + vy + 6.0, s3 * sx * sy * (vz + 2.0));
                s += bz;
                bl += nf(bz * cl.block_light[16u + ci]);
                sl += nf(bz * cl.sky_light[16u + ci]);
            }
        }
    }
    bl = jdiv(bl, s);
    sl = jdiv(sl, s);
    let maxl = wg_maxl;
    return vec2f(clampf(bl, 0.0, maxl), clampf(sl, 0.0, maxl));
}

fn get_ao(cl: CellLight, x0: f32, y0: f32, z0: f32) -> f32 {
    let sx = select(2u, 1u, x0 < 0.0);
    let sy = select(2u, 1u, y0 < 0.0);
    let sz = select(2u, 1u, z0 < 0.0);
    let x = select(x0, x0 + 1.0, x0 < 0.0);
    let y = select(y0, y0 + 1.0, y0 < 0.0);
    let z = select(z0, z0 + 1.0, z0 < 0.0);
    var a = 0.0;
    a += nf(cl.ao[(sx - 1u) * 9u + (sy - 1u) * 3u + (sz - 1u)] * (1.0 - x) * (1.0 - y) * (1.0 - z));
    a += nf(cl.ao[(sx - 1u) * 9u + (sy - 1u) * 3u + sz] * (1.0 - x) * (1.0 - y) * z);
    a += nf(cl.ao[(sx - 1u) * 9u + sy * 3u + (sz - 1u)] * (1.0 - x) * y * (1.0 - z));
    a += nf(cl.ao[(sx - 1u) * 9u + sy * 3u + sz] * (1.0 - x) * y * z);
    a += nf(cl.ao[sx * 9u + (sy - 1u) * 3u + (sz - 1u)] * x * (1.0 - y) * (1.0 - z));
    a += nf(cl.ao[sx * 9u + (sy - 1u) * 3u + sz] * x * (1.0 - y) * z);
    a += nf(cl.ao[sx * 9u + sy * 3u + (sz - 1u)] * x * y * (1.0 - z));
    a += nf(cl.ao[sx * 9u + sy * 3u + sz] * x * y * z);
    return clampf(a, 0.0, 1.0);
}

fn position_random_low(x: u32, y: u32, z: u32) -> u32 {
    // MathHelper.getCoordinateRandom modulo 2^32. WeightedBakedModel casts
    // the resulting long to int before shifting, so only the low word matters.
    let xi = x * 3129871u;
    var i = xi ^ (z * 116129781u) ^ y;
    i = i * i * 42317861u + i * 11u;
    return i;
}

fn select_model(model: u32, ax: u32, ay: u32, az: u32) -> u32 {
    let m = gmodels[model];
    let nv = m.info.z;
    if nv == 0u {
        return model;
    }
    let rand = position_random_low(ax, ay, az);
    let shifted = bitcast<i32>(rand) >> 16u;
    var w = abs(shifted) % i32(m.extra.x);
    var selected = nv - 1u;
    for (var i = 0u; i < nv; i++) {
        w -= i32(gmodels[m.info.w + i].extra.y);
        if w < 0 {
            selected = i;
            break;
        }
    }
    return m.info.w + selected;
}

fn model_pair(model: u32, list_index: u32) -> vec2u {
    let e = gmodels[model].qc[list_index >> 1u];
    if (list_index & 1u) == 0u {
        return e.xy;
    }
    return e.zw;
}

fn side_rendered(lx: i32, ly: i32, lz: i32, side: u32, facts: GpuFacts, raw_id: u32) -> bool {
    let class_bits = facts.b.w;
    if (class_bits & 2u) != 0u {
        return true;
    }
    let d = face_offset_i(side);
    let neighbor_id = world_state(lx + d.x, ly + d.y, lz + d.z);
    let nfacts = gfacts[neighbor_id];
    if (class_bits & 4u) != 0u {
        if side == 1u {
            return true;
        }
        if (nfacts.b.w & 4u) != 0u && nfacts.bbox_max.y >= facts.bbox_max.y {
            return false;
        }
    }
    if (class_bits & 8u) != 0u && (facts.a.y & 2u) == 0u && neighbor_id == raw_id {
        return false;
    }
    switch side {
        case 0u: {
            if facts.bbox_min.y > 0.0 { return true; }
        }
        case 1u: {
            if facts.bbox_max.y < 1.0 { return true; }
        }
        case 2u: {
            if facts.bbox_min.z > 0.0 { return true; }
        }
        case 3u: {
            if facts.bbox_max.z < 1.0 { return true; }
        }
        case 4u: {
            if facts.bbox_min.x > 0.0 { return true; }
        }
        default: {
            if facts.bbox_max.x < 1.0 { return true; }
        }
    }
    return nfacts.a.z == 0u;
}

// ----- biome colour resolvers ------------------------------------------------
// kind 1 grass, 2 foliage, 3 water. The simplex noise itself is double-precision
// Java state and is host-precomputed once per 18x18 halo column; the shader
// performs the per-cell temperature/colourmap lookup and exact 3x3 integer blend.

fn biome_slot(vx: i32, vz: i32) -> u32 {
    return u32(vx + 18 * vz);
}

fn biome_props(id: u32) -> vec4f {
    let b = LUT_BIOME_BASE + id * 4u;
    return vec4f(glw[b], glw[b + 1u], glw[b + 2u], glw[b + 3u]);
}

fn clamp01(v: f32) -> f32 {
    return min(max(v, 0.0), 1.0);
}

fn biome_grass_foliage_color(vx: i32, wy: i32, vz: i32, foliage: bool) -> u32 {
    let slot = biome_slot(vx, vz);
    let id = sec_word(SEC_BIOME + slot);
    let props = biome_props(id);
    var temp = props.x;
    if wy > 64 {
        let noise = bf(sec_word(SEC_TNOISE + slot));
        temp = props.x - jdiv(nf((noise + f32(wy) - 64.0) * 0.05), 30.0);
    }
    temp = clamp01(temp);
    let rain = clamp01(props.y);
    let humidity = rain * temp;
    let ti = u32((1.0 - temp) * 255.0);
    let hi = u32((1.0 - humidity) * 255.0);
    let index = (hi << 8u) | ti;
    if foliage {
        return bitcast<u32>(glw[LUT_FOLIAGE_BASE + index]);
    }
    return bitcast<u32>(glw[LUT_GRASS_BASE + index]);
}

fn biome_single_color(vx: i32, wy: i32, vz: i32, kind: u32) -> u32 {
    if kind == 3u {
        return bitcast<u32>(biome_props(sec_word(SEC_BIOME + biome_slot(vx, vz))).z);
    }
    return biome_grass_foliage_color(vx, wy, vz, kind == 2u);
}

fn biome_blended_color(cxvol: i32, wy: i32, czvol: i32, kind: u32) -> u32 {
    var sr = 0u;
    var sg = 0u;
    var sb = 0u;
    for (var dz = -1; dz <= 1; dz++) {
        for (var dx = -1; dx <= 1; dx++) {
            let c = biome_single_color(cxvol + dx, wy, czvol + dz, kind);
            sr += (c >> 16u) & 255u;
            sg += (c >> 8u) & 255u;
            sb += c & 255u;
        }
    }
    return (((sr / 9u) & 255u) << 16u) | (((sg / 9u) & 255u) << 8u) | ((sb / 9u) & 255u);
}

fn tint_multiplier(cx: u32, cy: u32, cz: u32, kind: u32, constant_color: u32, fallback: u32) -> u32 {
    // Production (job bit 0) resolves biome colours on the host through the
    // exact Biome/Forge methods, including biome overrides and colour events.
    if kind == 0u || ((job.reserved & 1u) != 0u && kind <= 3u) {
        return fallback;
    }
    if kind == 4u || kind == 5u || kind == 6u {
        return constant_color;
    }
    let wy = bitcast<i32>(job.origin_y) + i32(cy);
    return biome_blended_color(i32(cx) + 1, wy, i32(cz) + 1, kind);
}

// Java's (float) n / 255.0f, exactly. GPU f32 division is not guaranteed to
// be correctly rounded, so tint channels use the host-built table.
fn unorm8(n: u32) -> f32 {
    return glw[LUT_NORM_UBYTE_BASE + n];
}

fn write_word(index: u32, v: u32, word: u32, value: u32) {
    if index + v < out_cap {
        gverts[(out_base_vertex + index + v) * 7u + word] = value;
    }
}

fn block_shift(offset_type: u32, ax: u32, az: u32) -> vec3f {
    if offset_type == 0u {
        return vec3f(0.0);
    }
    let rand = position_random_low(ax, 0u, az);
    let ox = glw[LUT_OFFSET_BASE + ((rand >> 16u) & 15u)];
    let oz = glw[LUT_OFFSET_BASE + ((rand >> 24u) & 15u)];
    var oy = 0.0;
    if offset_type == 2u {
        oy = glw[LUT_OFFSET_BASE + 16u + ((rand >> 20u) & 15u)];
    }
    return vec3f(ox, oy, oz);
}

fn edesc_type(d: u32) -> u32 {
    return (d >> 8u) & 7u;
}

fn edesc_count(d: u32) -> u32 {
    return (d >> 11u) & 15u;
}

fn edesc_size(d: u32) -> u32 {
    return (d >> 15u) & 7u;
}

// Exact LightUtil.unpack component decoding for FLOAT/UBYTE/BYTE/USHORT/SHORT.
fn qdec(q: GpuQuad, vertex_start_bytes: u32, desc: u32, component: u32) -> f32 {
    let count = edesc_count(desc);
    if component >= count {
        return 0.0;
    }
    let size = edesc_size(desc);
    let pos = vertex_start_bytes + (desc & 255u) + size * component;
    let index = pos >> 2u;
    let offset = pos & 3u;
    var bits = q.data[index] >> (offset * 8u);
    if (pos + size - 1u) / 4u != index {
        bits |= q.data[index + 1u] << ((4u - offset) * 8u);
    }
    let mask = (256u << (8u * (size - 1u))) - 1u;
    bits &= mask;
    let ty = edesc_type(desc);
    if ty == 0u {
        return bitcast<f32>(bits);
    }
    if ty == 1u {
        return glw[LUT_NORM_UBYTE_BASE + bits];
    }
    if ty == 3u {
        return glw[LUT_NORM_USHORT_BASE + bits];
    }
    if ty == 2u {
        return glw[LUT_NORM_SBYTE_BASE + bits];
    }
    return glw[LUT_NORM_SSHORT_BASE + bits];
}

fn qpos(q: GpuQuad, stride: u32, v: u32) -> vec3f {
    let vs = v * stride;
    let desc = q.qmeta1.x;
    return vec3f(qdec(q, vs, desc, 0u), qdec(q, vs, desc, 1u), qdec(q, vs, desc, 2u));
}

fn emit_quad(cl: CellLight, qi: u32, cell: u32, layer: u32, cx: u32, cy: u32, cz: u32, use_smooth: bool, shift: vec3f, tint_info: vec4u, out_index: u32) {
    let q = gquads[qi];
    let stride = q.qmeta0.w;
    var pos4 = array<vec3f, 4>();
    for (var v = 0u; v < 4u; v++) {
        pos4[v] = qpos(q, stride, v);
    }

    let ndesc = q.qmeta2.x;
    var nrm = array<vec3f, 4>();
    var baked_normals = false;
    if edesc_count(ndesc) >= 3u {
        let nx0 = qdec(q, 0u, ndesc, 0u);
        let ny0 = qdec(q, 0u, ndesc, 1u);
        let nz0 = qdec(q, 0u, ndesc, 2u);
        if nx0 != -1.0 || ny0 != -1.0 || nz0 != -1.0 {
            baked_normals = true;
        }
    }
    if baked_normals {
        for (var v = 0u; v < 4u; v++) {
            let vs = v * stride;
            nrm[v] = vec3f(qdec(q, vs, ndesc, 0u), qdec(q, vs, ndesc, 1u), qdec(q, vs, ndesc, 2u));
        }
    } else {
        let gn = vec3f(bf(q.qmeta2.y), bf(q.qmeta2.z), bf(q.qmeta2.w));
        for (var v = 0u; v < 4u; v++) {
            nrm[v] = gn;
        }
    }

    let tint_signed = q.qmeta0.y;
    let has_tint = tint_signed != 0xffffffffu;
    let multiplier = tint_multiplier(cx, cy, cz, tint_info.x, tint_info.y, sec_word(SEC_TINT + cell));
    let diffuse = q.qmeta0.z != 0u;
    let uv1desc = q.qmeta1.w;
    let cdesc = q.qmeta1.y;
    let uv0desc = q.qmeta1.z;
    let out_base = out_index;
    for (var v = 0u; v < 4u; v++) {
        let vs = v * stride;
        let nx = nrm[v].x;
        let ny = nrm[v].y;
        let nz = nrm[v].z;
        let px = pos4[v].x + shift.x;
        let py = pos4[v].y + shift.y;
        let pz = pos4[v].z + shift.z;
        var x = px - 0.5;
        x += nx * 0.5;
        var y = py - 0.5;
        y += ny * 0.5;
        var z = pz - 0.5;
        z += nz * 0.5;

        var baked_lm = vec2f(0.0);
        if edesc_count(uv1desc) != 0u {
            baked_lm = vec2f(qdec(q, vs, uv1desc, 0u), qdec(q, vs, uv1desc, 1u));
        }
        var lm = vec2f(0.0);
        var aov = 1.0;
        if use_smooth {
            let li = lattice_index(x, y, z);
            if li >= 0 {
                lm = lattice_lightmap(cl, u32(li));
                aov = lattice_ao(cl, u32(li));
            } else {
                lm = calc_lightmap(cl, x, y, z);
                aov = get_ao(cl, x, y, z);
            }
        } else {
            lm = update_lightmap_flat(cl, nx, ny, nz, x, y, z);
        }
        if edesc_count(uv1desc) != 0u {
            if baked_lm.x > lm.x {
                lm.x = baked_lm.x;
            }
            if baked_lm.y > lm.y {
                lm.y = baked_lm.y;
            }
        }

        var cr = 0.0;
        var cg = 0.0;
        var cb = 0.0;
        var ca = 0.0;
        if edesc_count(cdesc) != 0u {
            cr = qdec(q, vs, cdesc, 0u);
            cg = qdec(q, vs, cdesc, 1u);
            cb = qdec(q, vs, cdesc, 2u);
            ca = qdec(q, vs, cdesc, 3u);
        }
        if has_tint {
            cr *= unorm8((multiplier >> 16u) & 255u);
            cg *= unorm8((multiplier >> 8u) & 255u);
            cb *= unorm8(multiplier & 255u);
        }
        cr *= aov;
        cg *= aov;
        cb *= aov;
        if diffuse {
            let d = min((nf(nf(nx * nx) * 0.6) + nf(nf(ny * ny) * ((3.0 + ny) * 0.25))) + nf(nf(nz * nz) * 0.8), 1.0);
            cr *= d;
            cg *= d;
            cb *= d;
        }
        // Job bit 3: EntityRenderer.anaglyphEnable. JavaMesher's per-vertex mix,
        // in Java float order: ((r*30 + g*59) + b*11) / 100, (r*3 + g*7) / 10, ...
        if (job.reserved & 8u) != 0u {
            let ar = cr;
            let ag = cg;
            let ab = cb;
            cr = jdiv((nf(ar * 30.0) + nf(ag * 59.0)) + nf(ab * 11.0), 100.0);
            cg = jdiv(nf(ar * 3.0) + nf(ag * 7.0), 10.0);
            cb = jdiv(nf(ar * 3.0) + nf(ab * 7.0), 10.0);
        }
        let fx = f32(cx) + px;
        let fy = f32(cy) + py;
        let fz = f32(cz) + pz;
        write_word(out_base, v, 0u, bitcast<u32>(fx));
        write_word(out_base, v, 1u, bitcast<u32>(fy));
        write_word(out_base, v, 2u, bitcast<u32>(fz));
        let rr = u32(jround(nf(cr * 255.0))) & 255u;
        let gg = (u32(jround(nf(cg * 255.0))) & 255u) << 8u;
        let bb = (u32(jround(nf(cb * 255.0))) & 255u) << 16u;
        let aa = (u32(jround(nf(ca * 255.0))) & 255u) << 24u;
        write_word(out_base, v, 3u, rr | gg | bb | aa);
        if edesc_count(uv0desc) != 0u {
            write_word(out_base, v, 4u, bitcast<u32>(qdec(q, vs, uv0desc, 0u)));
            write_word(out_base, v, 5u, bitcast<u32>(qdec(q, vs, uv0desc, 1u)));
        } else {
            write_word(out_base, v, 4u, 0u);
            write_word(out_base, v, 5u, 0u);
        }
        let lm0 = u32(jround(nf(lm.x * 32767.0))) & 65535u;
        let lm1 = (u32(jround(nf(lm.y * 32767.0))) & 65535u) << 16u;
        write_word(out_base, v, 6u, lm0 | lm1);
    }
}

// ----- fluid replay (BlockFluidRenderer/BlockLiquid semantics) -------------

fn facts_atv(vx: i32, vy: i32, vz: i32) -> GpuFacts {
    return gfacts[world_state(vx - 1, vy - 1, vz - 1)];
}

fn same_fluid_material(f: GpuFacts, lava: bool) -> bool {
    if lava {
        return (f.c.x & 2u) != 0u;
    }
    return (f.c.x & 1u) != 0u;
}

fn liquid_level_atv(vx: i32, vy: i32, vz: i32, lava: bool) -> i32 {
    let f = facts_atv(vx, vy, vz);
    if same_fluid_material(f, lava) {
        return bitcast<i32>(f.c.y);
    }
    return -1;
}

fn rendered_depth_at(vx: i32, vy: i32, vz: i32, lava: bool) -> i32 {
    let d = liquid_level_atv(vx, vy, vz, lava);
    return select(d, 0, d >= 8);
}

fn liquid_height_percent(fluid_meta: i32) -> f32 {
    let m = select(fluid_meta, 0, fluid_meta >= 8);
    return wg_percent[m];
}

fn fluid_height_at(vx: i32, vy: i32, vz: i32, lava: bool) -> f32 {
    var encoded = 0u;
    var digit = 1u;
    for (var j = 0; j < 4; j++) {
        let dx = -(j & 1);
        let dz = -((j >> 1) & 1);
        if liquid_level_atv(vx + dx, vy + 1, vz + dz, lava) >= 0 {
            return 1.0;
        }
        let f2 = facts_atv(vx + dx, vy, vz + dz);
        var cat = 1u;
        if same_fluid_material(f2, lava) {
            cat = 2u + (bitcast<u32>(f2.c.y) & 15u);
        } else if (f2.c.x & 4u) != 0u {
            cat = 0u;
        }
        encoded += cat * digit;
        digit *= 18u;
    }
    return glw[LUT_FLUID_HEIGHT_BASE + encoded];
}

fn is_solid_face_at(vx: i32, vy: i32, vz: i32, face_ord: u32) -> bool {
    return (facts_atv(vx, vy, vz).c.w & (1u << face_ord)) != 0u;
}

fn causes_downward_current_at(vx: i32, vy: i32, vz: i32, side_ord: u32, lava: bool) -> bool {
    let f = facts_atv(vx, vy, vz);
    if same_fluid_material(f, lava) {
        return false;
    }
    if side_ord == 1u {
        return true;
    }
    let exception = (f.b.w & 0xF0u) != 0u;
    return !exception && (f.c.w & (1u << side_ord)) != 0u;
}

fn liquid_side_rendered_at(vx: i32, vy: i32, vz: i32, side: u32, lava: bool, own: GpuFacts) -> bool {
    let d = face_offset_i(side);
    let nx = vx + d.x;
    let ny = vy + d.y;
    let nz = vz + d.z;
    let nf = facts_atv(nx, ny, nz);
    if same_fluid_material(nf, lava) {
        return false;
    }
    if side == 1u {
        return true;
    }
    switch side {
        case 0u: { if own.bbox_min.y > 0.0 { return true; } }
        case 2u: { if own.bbox_min.z > 0.0 { return true; } }
        case 3u: { if own.bbox_max.z < 1.0 { return true; } }
        case 4u: { if own.bbox_min.x > 0.0 { return true; } }
        default: { if own.bbox_max.x < 1.0 { return true; } }
    }
    return nf.a.z == 0u;
}

fn fluid_should_render_sides(vx: i32, vy: i32, vz: i32, lava: bool) -> bool {
    for (var x = -1; x <= 1; x++) {
        for (var z = -1; z <= 1; z++) {
            let f = facts_atv(vx + x, vy, vz + z);
            if !same_fluid_material(f, lava) && f.c.z == 0u {
                return true;
            }
        }
    }
    return false;
}

fn fluid_light_atv(vx: i32, vy: i32, vz: i32) -> vec2u {
    let i0 = world_combined(vx - 1, vy - 1, vz - 1);
    let i1 = world_combined(vx - 1, vy, vz - 1);
    let block = max(i0 & 255u, i1 & 255u);
    let sky = max((i0 >> 16u) & 255u, (i1 >> 16u) & 255u);
    return vec2u(sky, block);
}

fn interp_u(sp: vec4f, u: f32) -> f32 {
    return sp.x + ((sp.y - sp.x) * u / 16.0);
}

fn interp_v(sp: vec4f, v: f32) -> f32 {
    return sp.z + ((sp.w - sp.z) * v / 16.0);
}

fn sprite_rect(index: u32) -> vec4f {
    let b = LUT_SPRITE_BASE + index * 4u;
    return vec4f(glw[b], glw[b + 1u], glw[b + 2u], glw[b + 3u]);
}

fn mc_sin(v: f32) -> f32 {
    let i = i32(v * 10430.378) & 65535;
    return glw[LUT_SIN_BASE + u32(i)];
}

fn mc_cos(v: f32) -> f32 {
    let i = i32(nf(v * 10430.378) + 16384.0) & 65535;
    return glw[LUT_SIN_BASE + u32(i)];
}

fn fluid_slope_angle(vx: i32, vy: i32, vz: i32, lava: bool, level: i32) -> f32 {
    let depth = rendered_depth_at(vx, vy, vz, lava);
    var dx = 0;
    var dz = 0;
    let offs = array<vec2i, 4>(vec2i(0, -1), vec2i(0, 1), vec2i(-1, 0), vec2i(1, 0));
    for (var n = 0; n < 4; n++) {
        let off = offs[n];
        let hx = vx + off.x;
        let hz = vz + off.y;
        var j = rendered_depth_at(hx, vy, hz, lava);
        if j < 0 {
            let f = facts_atv(hx, vy, hz);
            if (f.c.x & 8u) == 0u {
                j = rendered_depth_at(hx, vy - 1, hz, lava);
                if j >= 0 {
                    let k = j - (depth - 8);
                    dx += off.x * k;
                    dz += off.y * k;
                }
            }
        } else {
            let l = j - depth;
            dx += off.x * l;
            dz += off.y * l;
        }
    }
    var downward = false;
    if level >= 8 {
        for (var n = 0; n < 4; n++) {
            let off = offs[n];
            let side_ord = 2u + u32(n);
            if causes_downward_current_at(vx + off.x, vy, vz + off.y, side_ord, lava)
                || causes_downward_current_at(vx + off.x, vy + 1, vz + off.y, side_ord, lava) {
                downward = true;
                break;
            }
        }
    }
    if dx == 0 && dz == 0 {
        return -1000.0;
    }
    let c = clamp(vec2i(dx, dz), vec2i(-60), vec2i(60));
    let index = (u32(c.x + 60) * 121u + u32(c.y + 60)) + select(0u, SLOPE_SPAN, downward);
    return glw[LUT_SLOPE_BASE + index];
}

fn fbyte(v: f32) -> u32 {
    return u32(min(max(v * 255.0, 0.0), 255.0));
}

fn write_fluid_vertex(cell: u32, layer: u32, index: u32, pos: vec3f, color: vec3f, uv: vec2f, sky: u32, block: u32) {
    if index >= out_cap {
        atomicStore(&galloc[1], 1u);
        return;
    }
    let base = (out_base_vertex + index) * 7u;
    gverts[base] = bitcast<u32>(pos.x);
    gverts[base + 1u] = bitcast<u32>(pos.y);
    gverts[base + 2u] = bitcast<u32>(pos.z);
    let rgb = (fbyte(color.x) & 255u) | ((fbyte(color.y) & 255u) << 8u) | ((fbyte(color.z) & 255u) << 16u) | (255u << 24u);
    gverts[base + 3u] = rgb;
    gverts[base + 4u] = bitcast<u32>(uv.x);
    gverts[base + 5u] = bitcast<u32>(uv.y);
    gverts[base + 6u] = (block & 65535u) | ((sky & 65535u) << 16u);
}

fn emit_fluid_cell(cell: u32, cx: u32, cy: u32, cz: u32, facts: GpuFacts, layer: u32) -> u32 {
    let lava = (facts.c.x & 2u) != 0u;
    let level = bitcast<i32>(facts.c.y);
    let sprite_base = select(0u, 2u, lava);
    let still = sprite_rect(sprite_base);
    let flowsp = sprite_rect(sprite_base + 1u);
    let overlay = sprite_rect(4u);
    let mult = tint_multiplier(cx, cy, cz, facts.d.x, facts.d.y, sec_word(SEC_TINT + cell));
    let cr = unorm8((mult >> 16u) & 255u);
    let cg = unorm8((mult >> 8u) & 255u);
    let cb = unorm8(mult & 255u);
    let vx = i32(cx) + 1;
    let vy = i32(cy) + 1;
    let vz = i32(cz) + 1;
    let up_visible = liquid_side_rendered_at(vx, vy, vz, 1u, lava, facts);
    let down_visible = liquid_side_rendered_at(vx, vy, vz, 0u, lava, facts);
    var side_visible = array<bool, 4>(false, false, false, false);
    var any_side = false;
    for (var i = 0u; i < 4u; i++) {
        side_visible[i] = liquid_side_rendered_at(vx, vy, vz, 2u + i, lava, facts);
        any_side = any_side || side_visible[i];
    }
    if !up_visible && !down_visible && !any_side {
        return 0u;
    }
    var h = array<f32, 4>(0.0, 0.0, 0.0, 0.0);
    if up_visible || any_side {
        h[0] = fluid_height_at(vx, vy, vz, lava);
        h[1] = fluid_height_at(vx, vy, vz + 1, lava);
        h[2] = fluid_height_at(vx + 1, vy, vz + 1, lava);
        h[3] = fluid_height_at(vx + 1, vy, vz, lava);
    }
    let bx = f32(cx);
    let by = f32(cy);
    let bz = f32(cz);
    var count = 0u;
    let here_light = fluid_light_atv(vx, vy, vz);
    if up_visible {
        let angle = fluid_slope_angle(vx, vy, vz, lava, level);
        let sprite = select(still, flowsp, angle > -999.0);
        h[0] -= 0.001;
        h[1] -= 0.001;
        h[2] -= 0.001;
        h[3] -= 0.001;
        var uvs = array<vec2f, 4>();
        if angle < -999.0 {
            uvs[0] = vec2f(interp_u(sprite, 0.0), interp_v(sprite, 0.0));
            uvs[1] = vec2f(interp_u(sprite, 0.0), interp_v(sprite, 16.0));
            uvs[2] = vec2f(interp_u(sprite, 16.0), interp_v(sprite, 16.0));
            uvs[3] = vec2f(interp_u(sprite, 16.0), interp_v(sprite, 0.0));
        } else {
            let sn = mc_sin(angle) * 0.25;
            let cs = mc_cos(angle) * 0.25;
            uvs[0] = vec2f(interp_u(sprite, 8.0 + (-cs - sn) * 16.0), interp_v(sprite, 8.0 + (-cs + sn) * 16.0));
            uvs[1] = vec2f(interp_u(sprite, 8.0 + (-cs + sn) * 16.0), interp_v(sprite, 8.0 + (cs + sn) * 16.0));
            uvs[2] = vec2f(interp_u(sprite, 8.0 + (cs + sn) * 16.0), interp_v(sprite, 8.0 + (cs - sn) * 16.0));
            uvs[3] = vec2f(interp_u(sprite, 8.0 + (cs - sn) * 16.0), interp_v(sprite, 8.0 + (-cs - sn) * 16.0));
        }
        let color = vec3f(cr, cg, cb);
        let pts = array<vec3f, 4>(
            vec3f(bx, by + h[0], bz),
            vec3f(bx, by + h[1], bz + 1.0),
            vec3f(bx + 1.0, by + h[2], bz + 1.0),
            vec3f(bx + 1.0, by + h[3], bz));
        for (var vi = 0u; vi < 4u; vi++) {
            write_fluid_vertex(cell, layer, count, pts[vi], color, uvs[vi], here_light.x, here_light.y);
            count++;
        }
        if fluid_should_render_sides(vx, vy + 1, vz, lava) {
            let order = array<u32, 4>(0u, 3u, 2u, 1u);
            for (var vi = 0u; vi < 4u; vi++) {
                let oi = order[vi];
                write_fluid_vertex(cell, layer, count, pts[oi], color, uvs[oi], here_light.x, here_light.y);
                count++;
            }
        }
    }
    if down_visible {
        let below_light = fluid_light_atv(vx, vy - 1, vz);
        let color = vec3f(0.5, 0.5, 0.5);
        let pts = array<vec3f, 4>(
            vec3f(bx, by, bz + 1.0),
            vec3f(bx, by, bz),
            vec3f(bx + 1.0, by, bz),
            vec3f(bx + 1.0, by, bz + 1.0));
        let uvs = array<vec2f, 4>(
            vec2f(still.x, still.w),
            vec2f(still.x, still.z),
            vec2f(still.y, still.z),
            vec2f(still.y, still.w));
        for (var vi = 0u; vi < 4u; vi++) {
            write_fluid_vertex(cell, layer, count, pts[vi], color, uvs[vi], below_light.x, below_light.y);
            count++;
        }
    }
    for (var side = 0u; side < 4u; side++) {
        if !side_visible[side] {
            continue;
        }
        var ox = 0;
        var oz = 0;
        if side == 0u { oz = -1; }
        if side == 1u { oz = 1; }
        if side == 2u { ox = -1; }
        if side == 3u { ox = 1; }
        let nvx = vx + ox;
        let nvz = vz + oz;
        let face_ord = 2u + side;
        var opp = 4u;
        if face_ord == 2u { opp = 3u; }
        if face_ord == 3u { opp = 2u; }
        if face_ord == 4u { opp = 5u; }
        let use_overlay = !lava && is_solid_face_at(nvx, vy, nvz, opp);
        let sprite = select(flowsp, overlay, use_overlay);
        var h1 = 0.0;
        var h2 = 0.0;
        var x0 = bx;
        var x1 = bx;
        var z0 = bz;
        var z1 = bz;
        if side == 0u {
            h1 = h[0]; h2 = h[3];
            x0 = bx; x1 = bx + 1.0;
            z0 = bz + 0.001; z1 = z0;
        } else if side == 1u {
            h1 = h[2]; h2 = h[1];
            x0 = bx + 1.0; x1 = bx;
            z0 = (bz + 1.0) - 0.001; z1 = z0;
        } else if side == 2u {
            h1 = h[1]; h2 = h[0];
            x0 = bx + 0.001; x1 = x0;
            z0 = bz + 1.0; z1 = bz;
        } else {
            h1 = h[3]; h2 = h[2];
            x0 = (bx + 1.0) - 0.001; x1 = x0;
            z0 = bz; z1 = bz + 1.0;
        }
        let uvs = array<vec2f, 4>(
            vec2f(interp_u(sprite, 0.0), interp_v(sprite, (1.0 - h1) * 16.0 * 0.5)),
            vec2f(interp_u(sprite, 8.0), interp_v(sprite, (1.0 - h2) * 16.0 * 0.5)),
            vec2f(interp_u(sprite, 8.0), interp_v(sprite, 8.0)),
            vec2f(interp_u(sprite, 0.0), interp_v(sprite, 8.0)));
        let pts = array<vec3f, 4>(
            vec3f(x0, by + h1, z0),
            vec3f(x1, by + h2, z1),
            vec3f(x1, by, z1),
            vec3f(x0, by, z0));
        let nl = fluid_light_atv(nvx, vy, nvz);
        let shade = select(0.6, 0.8, side < 2u);
        let color = vec3f(shade * cr, shade * cg, shade * cb);
        for (var vi = 0u; vi < 4u; vi++) {
            write_fluid_vertex(cell, layer, count, pts[vi], color, uvs[vi], nl.x, nl.y);
            count++;
        }
        if !use_overlay {
            for (var vi = 0u; vi < 4u; vi++) {
                let oi = 3u - vi;
                write_fluid_vertex(cell, layer, count, pts[oi], color, uvs[oi], nl.x, nl.y);
                count++;
            }
        }
    }
    return count;
}


// ----- dense layer compaction ---------------------------------------------
// Production cannot read back the harness's fixed 128-vertex-per-cell slots.
// This pass is the correctness-first form of the production compaction step:
// a 256-thread workgroup scans the section in exact compile order (x fastest,
// then y, then z) and copies each layer into one dense vertex stream. Layers
// 0-2 are then directly byte-comparable with BufferBuilder output. Layer 3 is
// compacted here as well, but the camera-distance sort below remains the
// authoritative translucent output ordering pass.
const DENSE_CAP: u32 = 32768u;
const DENSE_HEADER: u32 = 16u;
const DENSE_WORDS: u32 = 917520u;
var<workgroup> dense_cell_base: array<u32, 4096>;
var<workgroup> dense_thread_total: array<u32, 256>;
var<workgroup> dense_thread_base: array<u32, 256>;
var<workgroup> dense_layer_total: u32;

fn compile_order_cell(seq: u32) -> u32 {
    let cx = seq & 15u;
    let cy = (seq >> 4u) & 15u;
    let cz = (seq >> 8u) & 15u;
    return cx + 16u * (cz + 16u * cy);
}

@compute @workgroup_size(256)
fn compact_dense(@builtin(local_invocation_id) lid: vec3u, @builtin(workgroup_id) wid: vec3u) {
    begin_slot(wid.y);
    let t = lid.x;
    for (var layer = 0u; layer < 4u; layer++) {
        // Each thread owns 16 consecutive compile-order cells. First count
        // them and remember their offsets within the thread-local run.
        var local_total = 0u;
        for (var j = 0u; j < 16u; j++) {
            let seq = t * 16u + j;
            let cell = compile_order_cell(seq);
            let count = gcounts[count_index(cell, layer)];
            dense_cell_base[cell] = local_total;
            local_total += count;
        }
        dense_thread_total[t] = local_total;
        workgroupBarrier();

        if t == 0u {
            var sum = 0u;
            for (var i = 0u; i < 256u; i++) {
                dense_thread_base[i] = sum;
                sum += dense_thread_total[i];
            }
            dense_layer_total = sum;
        }
        workgroupBarrier();

        let total = dense_layer_total;
        if t == 0u {
            gdense[dense_base() + layer] = total;
            gdense[dense_base() + 4u + layer] = select(0u, 1u, total > DENSE_CAP || atomicLoad(&galloc[1]) != 0u);
        }
        let thread_shift = dense_thread_base[t];
        for (var j = 0u; j < 16u; j++) {
            let cell = compile_order_cell(t * 16u + j);
            dense_cell_base[cell] += thread_shift;
        }
        workgroupBarrier();

        // Overflow is an ineligibility condition in production. The harness
        // still writes the total/flag so the host can report it exactly.
        if total <= DENSE_CAP {
            for (var j = 0u; j < 16u; j++) {
                let cell = compile_order_cell(t * 16u + j);
                let count = gcounts[count_index(cell, layer)];
                let src = gcounts[offset_index(cell, layer)] * 7u;
                let dst = dense_base() + DENSE_HEADER + layer * DENSE_CAP * 7u + dense_cell_base[cell] * 7u;
                for (var w = 0u; w < count * 7u; w++) {
                    gdense[dst + w] = gverts[src + w];
                }
            }
        }
        workgroupBarrier();
    }
}

// ----- translucent layer compaction and stable distance sort ----------------

const SORT_CAP: u32 = 1024u;
const SORTED_WORDS: u32 = 28676u;
var<workgroup> sort_keys: array<f32, 1024>;
var<workgroup> sort_indices: array<u32, 1024>;
var<workgroup> sort_sources: array<u32, 1024>;
var<workgroup> sort_total: u32;
var<workgroup> sort_valid: u32;
var<workgroup> sort_span: u32;

fn sort_comes_before(ka: f32, ia: u32, kb: f32, ib: u32) -> bool {
    if ka == kb {
        return ia < ib;
    }
    return ka > kb;
}

fn read_sorted_input_pos(base: u32, vertex: u32, comp: u32) -> f32 {
    return bf(gdense[base + vertex * 7u + comp]);
}

@compute @workgroup_size(256)
fn sort_translucent(@builtin(local_invocation_id) lid: vec3u, @builtin(workgroup_id) wid: vec3u) {
    begin_slot(wid.y);
    let tid = lid.x;
    for (var i = tid; i < SORT_CAP; i += 256u) {
        sort_keys[i] = -1.0;
        sort_indices[i] = 0xffffffffu;
        sort_sources[i] = 0u;
    }
    workgroupBarrier();

    // compact_dense has already written layer 3 densely in compile order (x
    // fastest, then y, then z), which is exactly the stable order the sort's
    // tie-breaker needs, so every thread gathers keys from it in parallel.
    let dense_quads = gdense[dense_base() + 3u] >> 2u;
    let dense_overflow = gdense[dense_base() + 7u] != 0u;
    let gathered = select(min(dense_quads, SORT_CAP), 0u, dense_overflow);
    let camx = bf(job.camera_x);
    let camy = bf(job.camera_y);
    let camz = bf(job.camera_z);
    for (var q = tid; q < gathered; q += 256u) {
        let src = dense_base() + DENSE_HEADER + 3u * DENSE_CAP * 7u + q * 28u;
        let x0 = read_sorted_input_pos(src, 0u, 0u);
        let y0 = read_sorted_input_pos(src, 0u, 1u);
        let z0 = read_sorted_input_pos(src, 0u, 2u);
        let x1 = read_sorted_input_pos(src, 1u, 0u);
        let y1 = read_sorted_input_pos(src, 1u, 1u);
        let z1 = read_sorted_input_pos(src, 1u, 2u);
        let x2 = read_sorted_input_pos(src, 2u, 0u);
        let y2 = read_sorted_input_pos(src, 2u, 1u);
        let z2 = read_sorted_input_pos(src, 2u, 2u);
        let x3 = read_sorted_input_pos(src, 3u, 0u);
        let y3 = read_sorted_input_pos(src, 3u, 1u);
        let z3 = read_sorted_input_pos(src, 3u, 2u);
        // Force Java float intermediates through workgroup memory so
        // the GPU compiler cannot reassociate sums or contract the
        // distance multiply/add chain into fma operations.
        var sx = x0 + x1;
        sort_keys[q] = sx;
        sx = sort_keys[q] + x2;
        sort_keys[q] = sx;
        sx = sort_keys[q] + x3;
        sort_keys[q] = sx;
        sx = sort_keys[q] * 0.25 - camx;
        var sy = y0 + y1;
        sort_keys[q] = sy;
        sy = sort_keys[q] + y2;
        sort_keys[q] = sy;
        sy = sort_keys[q] + y3;
        sort_keys[q] = sy;
        sy = sort_keys[q] * 0.25 - camy;
        var sz = z0 + z1;
        sort_keys[q] = sz;
        sz = sort_keys[q] + z2;
        sort_keys[q] = sz;
        sz = sort_keys[q] + z3;
        sort_keys[q] = sz;
        sz = sort_keys[q] * 0.25 - camz;
        let mx = sx * sx;
        sort_keys[q] = mx;
        let mxr = sort_keys[q];
        let my = sy * sy;
        sort_keys[q] = my;
        let myr = sort_keys[q];
        let mz = sz * sz;
        sort_keys[q] = mz;
        let mzr = sort_keys[q];
        let xy = mxr + myr;
        sort_keys[q] = xy;
        let xyr = sort_keys[q];
        sort_keys[q] = xyr + mzr;
        sort_indices[q] = q;
        sort_sources[q] = src;
    }
    if tid == 0u {
        sort_total = dense_quads;
        sort_valid = gathered;
        var span = 1u;
        while span < gathered {
            span = span << 1u;
        }
        sort_span = span;
    }
    workgroupBarrier();

    // Bitonic sort over a total ordering: distance descending, original compile
    // index ascending. The tie-breaker exactly reproduces Java stable-sort
    // behaviour even though bitonic sort itself is not stable.
    let span = sort_span;
    var k = 2u;
    while k <= span {
        var j = k >> 1u;
        while j > 0u {
            for (var i = tid; i < SORT_CAP; i += 256u) {
                let ixj = i ^ j;
                if ixj > i {
                    let ka = sort_keys[i];
                    let ia = sort_indices[i];
                    let kb = sort_keys[ixj];
                    let ib = sort_indices[ixj];
                    var swap = false;
                    if (i & k) == 0u {
                        swap = !sort_comes_before(ka, ia, kb, ib);
                    } else {
                        swap = !sort_comes_before(kb, ib, ka, ia);
                    }
                    if swap {
                        sort_keys[i] = kb;
                        sort_indices[i] = ib;
                        sort_keys[ixj] = ka;
                        sort_indices[ixj] = ia;
                    }
                }
            }
            workgroupBarrier();
            if j == 1u {
                break;
            }
            j = j >> 1u;
        }
        k = k << 1u;
    }

    let valid = sort_valid;
    if tid == 0u {
        gsorted[sorted_base()] = valid;
        gsorted[sorted_base() + 1u] = sort_total;
        gsorted[sorted_base() + 2u] = select(0u, 1u, sort_total > SORT_CAP || dense_overflow);
        gsorted[sorted_base() + 3u] = 0u;
    }
    workgroupBarrier();
    for (var outq = tid; outq < valid; outq += 256u) {
        let original = sort_indices[outq];
        let src = sort_sources[original];
        let dst = sorted_base() + 4u + outq * 28u;
        for (var w = 0u; w < 28u; w++) {
            gsorted[dst + w] = gdense[src + w];
        }
    }
}

@compute @workgroup_size(256)
fn mesh_cells(@builtin(global_invocation_id) gid: vec3u, @builtin(local_invocation_index) lid: u32,
        @builtin(workgroup_id) wid: vec3u) {
    begin_slot(wid.y);
    if lid < 61u {
        wg_combine[lid] = jdiv(f32(lid) * 32.0, 262140.0);
    } else if lid < 77u {
        wg_level[lid - 61u] = jdiv(f32(lid - 61u) * 32.0, 65535.0);
    } else if lid < 85u {
        wg_percent[lid - 77u] = jdiv(f32(lid - 76u), 9.0);
    } else if lid == 85u {
        wg_maxl = jdiv(15.0 * 32.0, 65535.0);
    }
    workgroupBarrier();
    let cell = gid.x;
    if cell >= 4096u {
        return;
    }
    for (var clear_layer = 0u; clear_layer < 4u; clear_layer++) {
        gcounts[count_index(cell, clear_layer)] = 0u;
    }
    if (sec_word(SEC_INFO + cell) & 1u) == 0u {
        return;
    }
    let cx = cell & 15u;
    let cz = (cell >> 4u) & 15u;
    let cy = cell >> 8u;
    let vslot = (cx + 1u) + 18u * ((cz + 1u) + 18u * (cy + 1u));
    let raw_id = world_state(i32(cx), i32(cy), i32(cz));
    let facts = gfacts[raw_id];
    if facts.a.x == 1u {
        for (var layer = 0u; layer < 4u; layer++) {
            if (facts.a.y & (1u << layer)) == 0u {
                continue;
            }
            reserve_vertices(cell, layer, FLUID_VERT_CAP);
            gcounts[count_index(cell, layer)] = min(emit_fluid_cell(cell, cx, cy, cz, facts, layer), out_cap);
        }
        return;
    }
    let ax = job.origin_x + cx;
    let ay = job.origin_y + cy;
    let az = job.origin_z + cz;
    let resolved_id = sec_word(SEC_RES + cell);
    // Job bit 2: the client's smooth-lighting option is off.
    let use_smooth = (job.reserved & 4u) == 0u && facts.b.x == 0u && gmodels[resolved_id].info.x != 0u;
    let model_id = select_model(resolved_id, ax, ay, az);
    let shift = block_shift(facts.b.z, ax, az);
    var cl: CellLight;
    if use_smooth {
        cl = build_light_matrix(vslot, facts.a.z != 0u);
    } else {
        cl = build_flat_light(vslot, facts, facts.a.w != 0u);
    }
    for (var layer = 0u; layer < 4u; layer++) {
        if (facts.a.y & (1u << layer)) == 0u {
            continue;
        }
        var emitted = 0u;
        let general = model_pair(model_id, layer * 7u);
        var visible = 0u;
        var cap = general.y;
        for (var face = 0u; face < 6u; face++) {
            if side_rendered(i32(cx), i32(cy), i32(cz), face, facts, raw_id) {
                visible |= 1u << face;
                cap += model_pair(model_id, layer * 7u + face + 1u).y;
            }
        }
        reserve_vertices(cell, layer, cap * 4u);
        for (var n = 0u; n < general.y; n++) {
            emit_quad(cl, general.x + n, cell, layer, cx, cy, cz, use_smooth, shift, facts.d, emitted);
            emitted += 4u;
        }
        for (var face = 0u; face < 6u; face++) {
            if (visible & (1u << face)) == 0u {
                continue;
            }
            let range = model_pair(model_id, layer * 7u + face + 1u);
            for (var n = 0u; n < range.y; n++) {
                emit_quad(cl, range.x + n, cell, layer, cx, cy, cz, use_smooth, shift, facts.d, emitted);
                emitted += 4u;
            }
        }
        gcounts[count_index(cell, layer)] = min(emitted, out_cap);
    }
}

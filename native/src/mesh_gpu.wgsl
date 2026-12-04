// GPU port of World::mesh()'s standard + fluid cell paths (native/src/world.rs),
// including the per-cell overrides: QUADS_CUSTOM cell quad lists (gcqdefs +
// the job's 4096-entry source table), LIGHT_CUSTOM flat/matrix records
// (per-job sorted records + per-slot light-override pages), and TINT_CUSTOM
// colours (per-job sorted records). Missing records fall back exactly like
// the CPU maps' absent lookups.
//
// One workgroup (256 threads) meshes one section. Emission is deterministic:
// a count pass plus an in-workgroup exclusive scan gives every thread a write
// cursor, so quads land in the same cell/quad order as the CPU mesh — output is
// byte-comparable for golden tests. Sections claim their vertex range from a
// shared pool via atomics, so no per-job capacity guess is needed.

const F_LIQUID: u32 = 2u;
const F_OPAQUE: u32 = 4u;
const F_FULL_CUBE: u32 = 8u;
const F_SELF_CULL: u32 = 32u;
const F_OFFSET_XZ: u32 = 64u;
const F_OFFSET_XYZ: u32 = 128u;
const LAYER_SHIFT: u32 = 8u;
const LAYER_MASK: u32 = 768u;
const F_TINT_GRASS: u32 = 1024u;
const F_TINT_FOLIAGE: u32 = 2048u;
const F_TINT_WATER: u32 = 4096u;
const F_TINT_CUSTOM: u32 = 8192u;
const F_NORMAL_CUBE: u32 = 16384u;
const F_LIGHT_PASSES: u32 = 32768u;
const LIGHT_SHIFT: u32 = 16u;
const LEVEL_SHIFT: u32 = 20u;
const F_BLOCKS_MOVEMENT: u32 = 16777216u;
const F_FACE_SOLID: u32 = 33554432u;
const F_MATERIAL_SOLID: u32 = 67108864u;
const F_AMBIENT_OCCLUSION: u32 = 268435456u;
const F_QUADS_CUSTOM: u32 = 536870912u;   // 1 << 29
const F_LIGHT_CUSTOM: u32 = 1073741824u;  // 1 << 30
// GpuStateDef.fluid_bits: the `fluid:` dynamic path, and lava's overlay opt-out.
const FLUID_PATH: u32 = 1u;
const FLUID_LAVA: u32 = 2u;
const LUT_SLOPE_BASE: u32 = 65536u;

const TRANSLUCENT_LAYER: u32 = 64u;
const NO_SLOT: u32 = 0xFFFFFFFFu;
const NO_TINT: u32 = 0xFFFFFFFFu;
const OUT_OVERFLOW: u32 = 1u;
const OUT_BOUNDED: u32 = 2u;
// gcounts header: [0] opaque pool cursor, [1] translucent pool cursor, then
// per job at 8 + index*8: base_o, n_o, base_t, n_t, flags.
const GCOUNTS_HEADER: u32 = 8u;
const OPAQUE_POOL_VERTS: u32 = 524288u;
const TRANS_POOL_VERTS: u32 = 262144u;
// gextras layout (u32s) — must match gpu_mesh.rs's JX_/JSTRIDE/PAGES_BASE:
// per job [cq_index 4096 | flat records 1024*3 | tint records 2048*2], then
// the growable light-override page pool (u16 per cell per page).
const JX_CQ: u32 = 0u;
const JX_FLAT: u32 = 4096u;
const JX_TINT: u32 = 7168u;   // 4096 + 1024*3
const JSTRIDE: u32 = 11264u;  // 4096 + 3072 + 4096
const PAGES_BASE: u32 = 1081344u; // 96 * 11264

// Per-state record: `World::state` flags/tint_kinds plus the render's baked
// quad range and tint (render_for already folded in — fallback cubes included).
// model_id dedups the model string for same_fluid; sprites carry the fluid
// still/flow/overlay atlas rects.
struct GpuState {
    quad_offset: u32,
    quad_count: u32,
    flags: u32,
    tint: u32,
    tint_kinds: vec2u,
    model_id: u32,
    fluid_bits: u32,
    sprites: array<vec4f, 3>,
}

// `StateQuad` in storage layout.
struct GpuQuad {
    pos: array<vec3f, 4>,
    uv: array<vec2f, 4>,
    color: vec4u,
    cull: i32,
    face: i32,
    flags: u32, // bit0 tinted, bit1 diffuse
    tint_index: u32,
    layer: i32,
}

// ~16KiB per section: palette + u16 cells (2/word) + light nibbles (4 bytes/word).
struct GpuSlot {
    head: vec4u, // palette_len, light_present, _, _
    palette: array<u32, 1024>,
    cells: array<u32, 2048>,
    light: array<u32, 1024>,
}

struct MeshJob {
    pos: vec4i,              // section coords (xyz)
    slots: array<u32, 27>,   // halo slots, (dz+1)*9+(dy+1)*3+(dx+1); NO_SLOT absent
    tints_base: u32,         // word offset into gtints (768 per job); NO_TINT unused
    job_index: u32,          // index into gcounts records
    flat_count: u32,         // sorted flat-light records at JX_FLAT
    tint_count: u32,         // sorted custom-tint records at JX_TINT
    pad: u32,
}

struct Env {
    has_sky: u32,
    ao_enabled: u32,
}

@group(0) @binding(0) var<storage, read> gstates: array<GpuState>;
@group(0) @binding(1) var<storage, read> gquads: array<GpuQuad>;
@group(0) @binding(2) var<storage, read> gslots: array<GpuSlot>;
@group(0) @binding(3) var<storage, read> gjobs: array<MeshJob>;
@group(0) @binding(4) var<storage, read> gtints: array<u32>;
@group(0) @binding(5) var<storage, read_write> gout: array<u32>;
@group(0) @binding(6) var<storage, read_write> gcounts: array<atomic<u32>>;
@group(0) @binding(7) var<uniform> env: Env;
// [0..65536) the Java sin table; [65536..) the fluid slope LUT, (dx+60)*121+dz+60.
@group(0) @binding(8) var<storage, read> glut: array<f32>;
// Per-job extras regions then the light-override page pool — see JX_*/JSTRIDE.
@group(0) @binding(9) var<storage, read> gextras: array<u32>;
// Shared custom-quad arena; the cq index stores absolute def offsets.
@group(0) @binding(10) var<storage, read> gcqdefs: array<GpuQuad>;

var<workgroup> w_opq: array<u32, 256>;
var<workgroup> w_trn: array<u32, 256>;
var<workgroup> w_opq_base: array<u32, 256>;
var<workgroup> w_trn_base: array<u32, 256>;
var<workgroup> w_pool: vec2u;
var<workgroup> w_bounded: atomic<u32>;
var<workgroup> w_overflow: u32;

fn state_at(id: u32) -> GpuState {
    if id >= arrayLength(&gstates) {
        return GpuState(0u, 0u, 0u, 0xFFFFFFu, vec2u(0u), 0u, 0u,
            array<vec4f, 3>(vec4f(0.0), vec4f(0.0), vec4f(0.0)));
    }
    return gstates[id];
}

// Decodes one cell of a slot's section to a global state id.
fn cell_id(slot: u32, local: u32) -> u32 {
    if slot == NO_SLOT {
        return 0u;
    }
    let word = gslots[slot].cells[local >> 1u];
    let idx = (word >> ((local & 1u) * 16u)) & 0xFFFFu;
    return gslots[slot].palette[min(idx, gslots[slot].head.x - 1u)];
}

// `World::id_at`'s coordinate math: local coordinates may sit in any of the
// 27 halo sections (p in -1..=16 per axis). Returns (slot, cell index).
fn halo_at(ji: u32, p: vec3i) -> vec2u {
    var s = select(vec3i(1), vec3i(0), p < vec3i(0));
    s = select(s, vec3i(2), p > vec3i(15));
    let l = p & vec3i(15);
    let slot = gjobs[ji].slots[u32(s.z * 9 + s.y * 3 + s.x)];
    return vec2u(slot, u32((l.y * 16 + l.z) * 16 + l.x));
}

fn id_at(ji: u32, p: vec3i) -> u32 {
    let h = halo_at(ji, p);
    return cell_id(h.x, h.y);
}

// `Neighbourhood::light_pair`: block,sky nibbles; absent light defaults to
// full sky when the world has a sky.
fn light_pair(ji: u32, p: vec3i) -> vec2u {
    let h = halo_at(ji, p);
    let slot = h.x;
    if slot == NO_SLOT || gslots[slot].head.y == 0u {
        return vec2u(0u, select(0u, 15u, env.has_sky != 0u));
    }
    let i = h.y;
    let byte = (gslots[slot].light[i >> 3u] >> (((i >> 1u) & 3u) * 8u)) & 0xFFu;
    let bl = (byte >> ((i & 1u) * 4u)) & 15u;
    let byte_s = (gslots[slot].light[(2048u + i / 2u) >> 2u] >> (((2048u + i / 2u) & 3u) * 8u)) & 0xFFu;
    let sl = (byte_s >> ((i & 1u) * 4u)) & 15u;
    return vec2u(bl, sl);
}

fn dir_off(d: i32) -> vec3i {
    switch d {
        case 0: { return vec3i(0, -1, 0); }
        case 1: { return vec3i(0, 1, 0); }
        case 2: { return vec3i(0, 0, -1); }
        case 3: { return vec3i(0, 0, 1); }
        case 4: { return vec3i(-1, 0, 0); }
        default: { return vec3i(1, 0, 0); }
    }
}

// This job's extras region inside gextras.
fn jx(ji: u32) -> u32 { return gjobs[ji].job_index * JSTRIDE; }

// Binary search a sorted gextras record list (first word is the key).
// Returns the record's word offset or -1 — matching the CPU map's miss.
fn find_extra(base: u32, stride: u32, n: u32, key: u32) -> i32 {
    var lo = 0u;
    var hi = n;
    while lo < hi {
        let mid = (lo + hi) >> 1u;
        let k = gextras[base + mid * stride];
        if k == key { return i32(mid); }
        if k < key { lo = mid + 1u; } else { hi = mid; }
    }
    return -1;
}

// `Neighbourhood::light_override`: a LIGHT_CUSTOM cell's own packed coord
// lives in its slot's override page (u16/cell: `bl | sl << 4` + 1).
fn light_override(ji: u32, h: vec2u) -> vec2u {
    let pg = gslots[h.x].head.z;
    if h.x == NO_SLOT || pg == 0u {
        return vec2u(0u, 0u);
    }
    let e = (gextras[PAGES_BASE + (pg - 1u) * 2048u + (h.y >> 1u)] >> ((h.y & 1u) * 16u)) & 0xFFFFu;
    if e == 0u {
        return vec2u(0u, 0u);
    }
    let b = e - 1u;
    return vec2u((b & 15u) | 0x100u, (b >> 4u) & 15u);
}

// `World::same_fluid`: model comparison via the deduped model_id.
fn same_fluid(other: u32, s: GpuState) -> bool {
    let o = state_at(other);
    return (o.flags & F_LIQUID) != 0u && o.model_id == s.model_id;
}

// `World::hides`: opaque always hides; self-cullers hide their own state;
// liquids of the same kind hide each other whatever their level.
fn hides(other: u32, id: u32, state: GpuState) -> bool {
    if other == 0u {
        return false;
    }
    let n = state_at(other);
    if (n.flags & F_OPAQUE) != 0u || (other == id && (state.flags & F_SELF_CULL) != 0u) {
        return true;
    }
    return (n.flags & F_LIQUID) != 0u && (state.flags & F_LIQUID) != 0u && n.model_id == state.model_id;
}

// `sky::mc_sin`/`mc_cos`: the 65536-entry table indexed by (int)(a * 10430.378).
fn mc_sin(a: f32) -> f32 { return glut[u32(i32(a * 10430.378) & 0xFFFF)]; }
fn mc_cos(a: f32) -> f32 { return glut[u32(i32(a * 10430.378 + 16384.0) & 0xFFFF)]; }

fn tint_kind(state: GpuState, index: u32) -> u32 {
    var lo = state.tint_kinds.x;
    var hi = state.tint_kinds.y;
    if lo == 0u && hi == 0u {
        if (state.flags & F_TINT_GRASS) != 0u { lo = 1u; }
        else if (state.flags & F_TINT_FOLIAGE) != 0u { lo = 2u; }
        else if (state.flags & F_TINT_WATER) != 0u { lo = 3u; }
        else if (state.flags & F_TINT_CUSTOM) != 0u { lo = 4u; }
    }
    let shift = min(index, 15u) * 4u;
    return select(hi >> (shift - 32u), lo >> shift, shift < 32u) & 0xFu;
}

// `mesh`'s per_index tint resolution: biome grids, the per-cell custom-tint
// record (`cell | k << 12`, matching `tints`'s key), then the render tint.
fn resolve_tint(ji: u32, state: GpuState, k: u32, cell: u32, x: u32, z: u32) -> u32 {
    let kind = tint_kind(state, k);
    if kind >= 1u && kind <= 3u && gjobs[ji].tints_base != NO_TINT {
        let c = gtints[gjobs[ji].tints_base + (kind - 1u) * 256u + z * 16u + x];
        if c != NO_TINT {
            return c;
        }
    } else if kind == 4u {
        let rec = find_extra(jx(ji) + JX_TINT, 2u, gjobs[ji].tint_count, cell | (k << 12u));
        if rec >= 0 {
            return gextras[jx(ji) + JX_TINT + u32(rec) * 2u + 1u];
        }
    }
    return state.tint;
}

// `StateInfo::offset`: `coordinate_random` reduced mod 2^32 — only the low
// bits of the i64 result are read, so u32 wrapping mul is exact. The CPU call
// is coordinate_random(x, 0, z): the y xor term is a constant 0.
fn block_offset(state: GpuState, block: vec3i) -> vec3f {
    let xyz = (state.flags & F_OFFSET_XYZ) != 0u;
    if !xyz && (state.flags & F_OFFSET_XZ) == 0u {
        return vec3f(0.0);
    }
    let i = (u32(block.x) * 3129871u) ^ (u32(block.z) * 116129781u);
    let r = i * i * 42317861u + i * 11u;
    let nib = vec3f(f32((r >> 16u) & 15u) / 15.0, f32((r >> 20u) & 15u) / 15.0, f32((r >> 24u) & 15u) / 15.0);
    return vec3f((nib.x - 0.5) * 0.5, select(0.0, (nib.y - 1.0) * 0.2, xyz), (nib.z - 0.5) * 0.5);
}

fn layer_alpha(flags: u32) -> u32 {
    switch (flags & LAYER_MASK) >> LAYER_SHIFT {
        case 1u: { return 128u; }
        case 2u: { return 255u; }
        case 3u: { return TRANSLUCENT_LAYER; }
        default: { return 0u; }
    }
}

fn at(a: array<i32, 27>, x: i32, y: i32, z: i32) -> i32 {
    return a[x * 9 + y * 3 + z];
}

fn atb(a: array<u32, 27>, x: i32, y: i32, z: i32) -> bool {
    return a[x * 9 + y * 3 + z] != 0u;
}

// `light_matrix`'s `combine` (params shadow exactly like the Rust closure).
fn combine(c: i32, s1: i32, s2: i32, s3: i32, t0: bool, t1: bool, t2: bool, t3: bool) -> f32 {
    let cc = select(c, max(max(s1, s2) - 1, 0), c == 0 && !t0);
    let ss1 = select(s1, max(cc - 1, 0), s1 == 0 && !t1);
    let ss2 = select(s2, max(cc - 1, 0), s2 == 0 && !t2);
    let ss3 = select(s3, max(max(ss1, ss2) - 1, 0), s3 == 0 && !t3);
    return f32(cc + ss1 + ss2 + ss3) * 32.0 / (4.0 * 65535.0);
}

// One corner of the matrix: the three combine() calls, (x1,y1,z1) in {0,2}^3.
fn light_corner(src: array<i32, 27>, t: array<u32, 27>, x1: i32, y1: i32, z1: i32) -> vec3f {
    let xyz = at(src, x1, y1, z1);
    let txyz = atb(t, x1, y1, z1);
    let xz = at(src, x1, 1, z1);
    let xy = at(src, x1, y1, 1);
    let yz = at(src, 1, y1, z1);
    let txz = atb(t, x1, 1, z1);
    let txy = atb(t, x1, y1, 1);
    let tyz = atb(t, 1, y1, z1);
    let sx = at(src, x1, 1, 1);
    let sy = at(src, 1, y1, 1);
    let sz = at(src, 1, 1, z1);
    let tx = atb(t, x1, 1, 1);
    let ty = atb(t, 1, y1, 1);
    let tz = atb(t, 1, 1, z1);
    let r0 = combine(sx, xz, xy, select(sx, xyz, txz || txy), tx, txz, txy, select(tx, txyz, txz || txy));
    let r1 = combine(sy, xy, yz, select(sy, xyz, txy || tyz), ty, txy, tyz, select(ty, txyz, txy || tyz));
    let r2 = combine(sz, yz, xz, select(sz, xyz, tyz || txz), tz, tyz, txz, select(tz, txyz, tyz || txz));
    return vec3f(r0, r1, r2);
}

// Forge `BlockInfo.updateLightMatrix` — the 3x3x3 light/opacity neighbourhood.
// Sky/block matrices are indexed [axis][x][y][z] like the Rust LightMatrix.
struct LightMat {
    sky: array<array<array<array<f32, 2>, 2>, 2>, 3>,
    block: array<array<array<array<f32, 2>, 2>, 2>, 3>,
    ao: array<f32, 27>,
}

fn light_matrix(ji: u32, here: vec3i, self_state: GpuState) -> LightMat {
    var t: array<u32, 27>;
    var s: array<i32, 27>;
    var b: array<i32, 27>;
    var m: LightMat;
    for (var x = 0; x < 3; x++) {
        for (var y = 0; y < 3; y++) {
            for (var z = 0; z < 3; z++) {
                let p = here + vec3i(x - 1, y - 1, z - 1);
                let id = id_at(ji, p);
                let cs = state_at(id);
                let idx = x * 9 + y * 3 + z;
                t[idx] = u32(id == 0u || (cs.flags & F_LIGHT_PASSES) != 0u);
                let lp = light_pair(ji, p);
                var bl = lp.x;
                var sl = lp.y;
                // A LIGHT_CUSTOM cell's real getPackedLightmapCoords wins;
                // bit 8 of .x marks the record's presence.
                var overridden = false;
                if (cs.flags & F_LIGHT_CUSTOM) != 0u {
                    let ov = light_override(ji, halo_at(ji, p));
                    if (ov.x & 0x100u) != 0u {
                        bl = ov.x & 15u;
                        sl = ov.y;
                        overridden = true;
                    }
                }
                // `BlockLiquid.getPackedLightmapCoords`: the brighter of the
                // cell and the one above (skipped for overridden cells).
                if (cs.flags & F_LIQUID) != 0u && !overridden {
                    let la = light_pair(ji, p + vec3i(0, 1, 0));
                    bl = max(bl, la.x);
                    sl = max(sl, la.y);
                }
                s[idx] = i32(sl);
                b[idx] = select(i32(max(bl, (cs.flags >> LIGHT_SHIFT) & 15u)), i32(bl), overridden);
                m.ao[idx] = select(1.0, 0.2, (cs.flags & F_NORMAL_CUBE) != 0u);
            }
        }
    }
    if (self_state.flags & F_OPAQUE) == 0u {
        for (var d = 0; d < 6; d++) {
            let o = dir_off(d) + vec3i(1);
            let i = o.x * 9 + o.y * 3 + o.z;
            s[i] = max(s[13] - 1, s[i]);
            b[i] = max(b[13] - 1, b[i]);
        }
    }
    for (var x = 0; x < 2; x++) {
        for (var y = 0; y < 2; y++) {
            for (var z = 0; z < 2; z++) {
                let sc = light_corner(s, t, x * 2, y * 2, z * 2);
                m.sky[0][x][y][z] = sc.x;
                m.sky[1][x][y][z] = sc.y;
                m.sky[2][x][y][z] = sc.z;
                let bc = light_corner(b, t, x * 2, y * 2, z * 2);
                m.block[0][x][y][z] = bc.x;
                m.block[1][x][y][z] = bc.y;
                m.block[2][x][y][z] = bc.z;
            }
        }
    }
    return m;
}

// `flat_lights`: centre + the six FORGE_SIDES positions' (block,sky) pairs.
// A LIGHT_CUSTOM rendered state answers all seven from its sorted record —
// `World::flat_override` — seven `bl | sl << 4` bytes across two words.
fn flat_lights(ji: u32, here: vec3i, cell: u32, emission: u32, flags: u32) -> array<vec2u, 7> {
    var out: array<vec2u, 7>;
    if (flags & F_LIGHT_CUSTOM) != 0u {
        let rec = find_extra(jx(ji) + JX_FLAT, 3u, gjobs[ji].flat_count, cell);
        if rec >= 0 {
            let w = jx(ji) + JX_FLAT + u32(rec) * 3u;
            let lo = gextras[w + 1u];
            let hi = gextras[w + 2u];
            for (var i = 0u; i < 7u; i++) {
                let b = (select(lo, hi, i >= 4u) >> ((i & 3u) * 8u)) & 0xFFu;
                out[i] = vec2u(b & 15u, (b >> 4u) & 15u);
            }
            return out;
        }
    }
    let c = light_pair(ji, here);
    for (var i = 0; i < 7; i++) {
        out[i] = vec2u(max(c.x, emission), c.y);
    }
    for (var d = 0; d < 6; d++) {
        let lp = light_pair(ji, here + dir_off(d));
        out[d + 1] = vec2u(max(lp.x, emission), lp.y);
    }
    return out;
}

fn edge(v: f32) -> f32 {
    return select(2.0 - 1e-4, -2.0 + 1e-4, v < 0.0);
}

// Forge `VertexLighterSmoothAo.calcLightmap`.
fn calc_lightmap(m: ptr<function, LightMat>, xin: f32, yin: f32, zin: f32) -> vec2f {
    var x = xin * 2.0;
    var y = yin * 2.0;
    var z = zin * 2.0;
    let l2 = x * x + y * y + z * z;
    if l2 > 6.0 - 0.02 {
        let sc = sqrt((6.0 - 0.02) / l2);
        x *= sc;
        y *= sc;
        z *= sc;
    }
    let e1 = 1.0 + 1e-4;
    if abs(x) > 2.0 - 1e-4 && abs(y) <= e1 && abs(z) <= e1 {
        x = edge(x);
    } else if abs(y) > 2.0 - 1e-4 && abs(z) <= e1 && abs(x) <= e1 {
        y = edge(y);
    } else if abs(z) > 2.0 - 1e-4 && abs(x) <= e1 && abs(y) <= e1 {
        z = edge(z);
    }
    let ax = abs(x);
    let ay = abs(y);
    let az = abs(z);
    if ax <= e1 && ay + az > 3.0 - 1e-4 {
        let sc = (3.0 - 1e-4) / (ay + az);
        y *= sc;
        z *= sc;
    } else if ay <= e1 && az + ax > 3.0 - 1e-4 {
        let sc = (3.0 - 1e-4) / (az + ax);
        z *= sc;
        x *= sc;
    } else if az <= e1 && ax + ay > 3.0 - 1e-4 {
        let sc = (3.0 - 1e-4) / (ax + ay);
        x *= sc;
        y *= sc;
    } else if ax + ay + az > 4.0 - 1e-4 {
        let sc = (4.0 - 1e-4) / (ax + ay + az);
        x *= sc;
        y *= sc;
        z *= sc;
    }
    var bl = 0.0;
    var sl = 0.0;
    var s = 0.0;
    for (var ix = 0; ix < 2; ix++) {
        for (var iy = 0; iy < 2; iy++) {
            for (var iz = 0; iz < 2; iz++) {
                let vx = x * select(-1.0, 1.0, ix == 0);
                let vy = y * select(-1.0, 1.0, iy == 0);
                let vz = z * select(-1.0, 1.0, iz == 0);
                let s3 = vx + vy + vz + 4.0;
                let sx = vy + vz + 3.0;
                let sy = vz + vx + 3.0;
                let sz = vx + vy + 3.0;
                let bx = (2.0 * vx + vy + vz + 6.0) / (s3 * sy * sz * (vx + 2.0));
                s += bx;
                bl += bx * (*m).block[0][ix][iy][iz];
                sl += bx * (*m).sky[0][ix][iy][iz];
                let by = (2.0 * vy + vz + vx + 6.0) / (s3 * sz * sx * (vy + 2.0));
                s += by;
                bl += by * (*m).block[1][ix][iy][iz];
                sl += by * (*m).sky[1][ix][iy][iz];
                let bz = (2.0 * vz + vx + vy + 6.0) / (s3 * sx * sy * (vz + 2.0));
                s += bz;
                bl += bz * (*m).block[2][ix][iy][iz];
                sl += bz * (*m).sky[2][ix][iy][iz];
            }
        }
    }
    let maxl = 15.0 * 32.0 / 65535.0;
    return vec2f(clamp(bl / s, 0.0, maxl), clamp(sl / s, 0.0, maxl));
}

// Forge `VertexLighterSmoothAo.getAo`: trilinear blend of the 27 AO values.
fn get_ao(m: ptr<function, LightMat>, xin: f32, yin: f32, zin: f32) -> f32 {
    let sx = select(2, 1, xin < 0.0);
    let sy = select(2, 1, yin < 0.0);
    let sz = select(2, 1, zin < 0.0);
    let x = xin + select(0.0, 1.0, xin < 0.0);
    let y = yin + select(0.0, 1.0, yin < 0.0);
    let z = zin + select(0.0, 1.0, zin < 0.0);
    var a = 0.0;
    a += (*m).ao[(sx - 1) * 9 + (sy - 1) * 3 + (sz - 1)] * (1.0 - x) * (1.0 - y) * (1.0 - z);
    a += (*m).ao[(sx - 1) * 9 + (sy - 1) * 3 + sz] * (1.0 - x) * (1.0 - y) * z;
    a += (*m).ao[(sx - 1) * 9 + sy * 3 + (sz - 1)] * (1.0 - x) * y * (1.0 - z);
    a += (*m).ao[(sx - 1) * 9 + sy * 3 + sz] * (1.0 - x) * y * z;
    a += (*m).ao[sx * 9 + (sy - 1) * 3 + (sz - 1)] * x * (1.0 - y) * (1.0 - z);
    a += (*m).ao[sx * 9 + (sy - 1) * 3 + sz] * x * (1.0 - y) * z;
    a += (*m).ao[sx * 9 + sy * 3 + (sz - 1)] * x * y * (1.0 - z);
    a += (*m).ao[sx * 9 + sy * 3 + sz] * x * y * z;
    return clamp(a, 0.0, 1.0);
}

fn diffuse(n: vec3f) -> f32 {
    return min(n.x * n.x * 0.6 + n.y * n.y * ((3.0 + n.y) / 4.0) + n.z * n.z * 0.8, 1.0);
}

fn diffuse_light(dir: i32) -> f32 {
    switch dir {
        case 0: { return 0.5; }
        case 1: { return 1.0; }
        case 2, 3: { return 0.8; }
        default: { return 0.6; }
    }
}

// `quad_normal`: Forge quantizes normals to bytes (n * 127 as i8).
fn quad_normal(p: array<vec3f, 4>) -> vec3f {
    let n0 = cross(p[2] - p[0], p[3] - p[1]);
    let len = length(n0);
    let n = select(vec3f(0.0), n0 / len, len > 0.0);
    return vec3f(q127(n.x), q127(n.y), q127(n.z));
}

fn q127(v: f32) -> f32 {
    let q = i32(v * 127.0);
    let b = q & 0xFF;
    return f32(select(b, b - 256, b >= 128)) / 127.0;
}

fn flat_side(n: vec3f, x: f32, y: f32, z: f32, full: bool) -> u32 {
    let e1 = 1.0 - 0.01;
    let e2 = 0.95;
    if (full || y < -e1) && n.y < -e2 { return 1u; }
    if (full || y > e1) && n.y > e2 { return 2u; }
    if (full || z < -e1) && n.z < -e2 { return 3u; }
    if (full || z > e1) && n.z > e2 { return 4u; }
    if (full || x < -e1) && n.x < -e2 { return 5u; }
    if (full || x > e1) && n.x > e2 { return 6u; }
    return 0u;
}

// Rust's f32::round is half-away-from-zero; WGSL round() is half-to-even.
// All inputs are non-negative, so floor(x + 0.5) matches Rust exactly.
fn pack_color(c: f32) -> u32 {
    return u32(clamp(floor(c * 255.0 + 0.5), 0.0, 255.0));
}

fn pack_light(l: f32) -> u32 {
    return u32(clamp(floor(l * 32767.0 + 0.5), 0.0, 255.0));
}

fn fixed_u16(v: f32, scale: f32, bias: f32) -> u32 {
    let r = (v + bias) * scale;
    // Rust's `as u16`: NaN maps to 0; the clamp handles the saturate range.
    return select(u32(clamp(floor(r + 0.5), 0.0, 65535.0)), 0u, r != r);
}

// Writes one packed GpuVertex (4 u32) at vertex slot `v`.
fn emit_vertex(v: u32, pos: vec3f, uv: vec2f, r: u32, g: u32, b: u32, layer: u32, bl: u32, sl: u32) {
    let w = v * 4u;
    gout[w] = fixed_u16(pos.x, 2048.0, 8.0) | (fixed_u16(pos.y, 2048.0, 8.0) << 16u);
    gout[w + 1u] = fixed_u16(pos.z, 2048.0, 8.0) | (((bl << 8u) | sl) << 16u);
    gout[w + 2u] = fixed_u16(uv.x, 32768.0, 0.0) | (fixed_u16(uv.y, 32768.0, 0.0) << 16u);
    gout[w + 3u] = r | (g << 8u) | (b << 16u) | (layer << 24u);
}

// ----- `BlockFluidRenderer.renderFluid` (World::fluid and friends) -----

// `Rect::at` on a (u0,v0,u1,v1) rect; at_px takes vanilla 0..16 pixel coords.
fn rect_at(s: vec4f, u: f32, v: f32) -> vec2f {
    return vec2f(s.x + (s.z - s.x) * u, s.y + (s.w - s.y) * v);
}
fn at_px(s: vec4f, u: f32, w: f32) -> vec2f { return rect_at(s, u / 16.0, w / 16.0); }

// `byte()` truncates like Rust's `v as u8` — unlike pack_color's round.
fn fbyte(v: f32) -> u32 { return u32(clamp(v * 255.0, 0.0, 255.0)); }

fn level_of(other: u32) -> i32 { return i32((state_at(other).flags >> LEVEL_SHIFT) & 15u); }

// `World::rendered_depth`: the level (falling counts as 0), -1 for other materials.
fn rendered_depth(other: u32, s: GpuState) -> i32 {
    if !same_fluid(other, s) { return -1; }
    let l = level_of(other);
    return select(l, 0, l >= 8);
}

// `BlockFluidRenderer.getFluidHeight`: corner average of the four columns
// under p; a same-fluid cell above forces 1.0.
fn fluid_height(ji: u32, p: vec3i, s: GpuState) -> f32 {
    var sum = 0.0;
    var count = 0;
    for (var j = 0; j < 4; j++) {
        let q = p + vec3i(-(j & 1), 0, -((j >> 1) & 1));
        if same_fluid(id_at(ji, q + vec3i(0, 1, 0)), s) { return 1.0; }
        let other = id_at(ji, q);
        if same_fluid(other, s) {
            let k = level_of(other);
            // getLiquidHeightPercent: (level, falling as 0) + 1, over 9.
            let percent = f32(select(k, 0, k >= 8) + 1) / 9.0;
            if k >= 8 || k == 0 {
                sum += percent * 10.0;
                count += 10;
            }
            sum += percent;
            count += 1;
        } else if other == 0u || (state_at(other).flags & F_MATERIAL_SOLID) == 0u {
            sum += 1.0;
            count += 1;
        }
    }
    return 1.0 - sum / f32(count);
}

// `BlockLiquid.getSlopeAngle` via `getFlow`. dx/dz are bounded integer sums,
// so the f64 atan2 ships precomputed in glut.
fn slope_angle(ji: u32, p: vec3i, id: u32, s: GpuState) -> f32 {
    let depth = rendered_depth(id, s);
    var dx = 0;
    var dz = 0;
    // EnumFacing.Plane.HORIZONTAL order: north, east, south, west.
    let offs = array<vec3i, 4>(vec3i(0, 0, -1), vec3i(1, 0, 0), vec3i(0, 0, 1), vec3i(-1, 0, 0));
    for (var i = 0; i < 4; i++) {
        let off = offs[i];
        let n = p + off;
        let other = id_at(ji, n);
        var j = rendered_depth(other, s);
        if j < 0 {
            let blocks = other != 0u && (state_at(other).flags & F_BLOCKS_MOVEMENT) != 0u;
            if !blocks {
                j = rendered_depth(id_at(ji, n - vec3i(0, 1, 0)), s);
                if j >= 0 {
                    let k = j - (depth - 8);
                    dx += off.x * k;
                    dz += off.z * k;
                }
            }
        } else {
            let l = j - depth;
            dx += off.x * l;
            dz += off.z * l;
        }
    }
    if dx == 0 && dz == 0 { return -1000.0; }
    let c = clamp(vec2i(dx, dz), vec2i(-60), vec2i(60));
    return glut[LUT_SLOPE_BASE + u32((c.x + 60) * 121 + (c.y + 60))];
}

// `BlockLiquid.getPackedLightmapCoords`: the max of the cell and the one above.
fn fluid_light(ji: u32, p: vec3i) -> vec2u {
    let a = light_pair(ji, p);
    let b = light_pair(ji, p + vec3i(0, 1, 0));
    return vec2u(max(a.x, b.x) * 16u, max(a.y, b.y) * 16u);
}

// `BlockLiquid.shouldRenderSides`: any 3x3 cell at p's level is neither this
// fluid nor a full block.
fn renders_sides_above(ji: u32, p: vec3i, s: GpuState) -> bool {
    for (var x = -1; x <= 1; x++) {
        for (var z = -1; z <= 1; z++) {
            let other = id_at(ji, p + vec3i(x, 0, z));
            if !same_fluid(other, s) && (other == 0u || (state_at(other).flags & F_OPAQUE) == 0u) {
                return true;
            }
        }
    }
    return false;
}

// `side_rendered`: the face toward `off` draws when the neighbour isn't the
// same fluid and is air or non-opaque (the top face skips the opacity check).
fn side_rendered(ji: u32, here: vec3i, off: vec3i, s: GpuState) -> bool {
    let other = id_at(ji, here + off);
    return !same_fluid(other, s)
        && (all(off == vec3i(0, 1, 0)) || other == 0u || (state_at(other).flags & F_OPAQUE) == 0u);
}

// The face/overlay decisions `fluid()` makes — computed once, shared by the
// count pass and the emitter. Corner heights are computed by the emitter
// only (the counter doesn't need them).
struct FluidPlan {
    up: bool,
    down: bool,
    rsa: bool,
    sides: u32,   // bit i: side i draws (NEG_Z, Z, NEG_X, X order)
    overlay: u32, // bit i: side i uses the overlay sprite (single quad)
}

fn fluid_faces(ji: u32, here: vec3i, s: GpuState) -> FluidPlan {
    var plan: FluidPlan;
    let lava = (s.fluid_bits & FLUID_LAVA) != 0u;
    plan.up = side_rendered(ji, here, vec3i(0, 1, 0), s);
    plan.down = side_rendered(ji, here, vec3i(0, -1, 0), s);
    plan.rsa = renders_sides_above(ji, here + vec3i(0, 1, 0), s);
    let offs = array<vec3i, 4>(vec3i(0, 0, -1), vec3i(0, 0, 1), vec3i(-1, 0, 0), vec3i(1, 0, 0));
    plan.sides = 0u;
    plan.overlay = 0u;
    for (var i = 0; i < 4; i++) {
        if !side_rendered(ji, here, offs[i], s) { continue; }
        plan.sides |= 1u << u32(i);
        let nb = id_at(ji, here + offs[i]);
        if !lava && nb != 0u && (state_at(nb).flags & F_FACE_SOLID) != 0u {
            plan.overlay |= 1u << u32(i);
        }
    }
    return plan;
}

fn fluid_count(plan: FluidPlan, layer: u32) -> vec2u {
    var n = 0u;
    if plan.up { n += 1u + u32(plan.rsa); }
    if plan.down { n += 1u; }
    for (var i = 0; i < 4; i++) {
        if (plan.sides & (1u << u32(i))) == 0u { continue; }
        n += select(2u, 1u, (plan.overlay & (1u << u32(i))) != 0u);
    }
    return select(vec2u(n, 0u), vec2u(0u, n), layer == TRANSLUCENT_LAYER);
}

// One fluid quad: `Vertex { pos: o + p, uv, color: [r,g,b,layer], light }` —
// positions are already section-local so the bounded check is identical.
fn fluid_quad(p: array<vec3f, 4>, uv: array<vec2f, 4>, color: vec3u, light: vec2u, o: vec3f,
              layer: u32, co: ptr<function, u32>, ct: ptr<function, u32>, bounded: ptr<function, bool>) {
    let trn = layer == TRANSLUCENT_LAYER;
    for (var vi = 0u; vi < 4u; vi++) {
        let vpos = o + p[vi];
        if any(vpos != vpos) || any(vpos < vec3f(0.0)) || any(vpos > vec3f(16.0)) {
            *bounded = false;
        }
        emit_vertex(select(*co, OPAQUE_POOL_VERTS + *ct, trn) + vi, vpos, uv[vi],
            color.x, color.y, color.z, layer, light.x, light.y);
    }
    if trn { *ct += 4u; } else { *co += 4u; }
}

fn fluid_emit(ji: u32, here: vec3i, id: u32, s: GpuState, tint: u32, layer: u32,
              co: ptr<function, u32>, ct: ptr<function, u32>, bounded: ptr<function, bool>) {
    let still = s.sprites[0];
    let flow = s.sprites[1];
    let overlay = s.sprites[2];
    let cr = f32((tint >> 16u) & 0xFFu) / 255.0;
    let cg = f32((tint >> 8u) & 0xFFu) / 255.0;
    let cb = f32(tint & 0xFFu) / 255.0;
    let plan = fluid_faces(ji, here, s);
    var h = array<f32, 4>(
        fluid_height(ji, here, s),
        fluid_height(ji, here + vec3i(0, 0, 1), s),
        fluid_height(ji, here + vec3i(1, 0, 1), s),
        fluid_height(ji, here + vec3i(1, 0, 0), s));
    let o = vec3f(here);
    if plan.up {
        let angle = slope_angle(ji, here, id, s);
        let sprite = select(still, flow, angle > -999.0);
        for (var i = 0; i < 4; i++) { h[i] -= 0.001; }
        var uv: array<vec2f, 4>;
        if angle < -999.0 {
            uv = array<vec2f, 4>(rect_at(sprite, 0.0, 0.0), rect_at(sprite, 0.0, 1.0),
                rect_at(sprite, 1.0, 1.0), rect_at(sprite, 1.0, 0.0));
        } else {
            let sn = mc_sin(angle) * 0.25;
            let cs = mc_cos(angle) * 0.25;
            uv = array<vec2f, 4>(
                rect_at(sprite, (8.0 + (-cs - sn) * 16.0) / 16.0, (8.0 + (-cs + sn) * 16.0) / 16.0),
                rect_at(sprite, (8.0 + (-cs + sn) * 16.0) / 16.0, (8.0 + (cs + sn) * 16.0) / 16.0),
                rect_at(sprite, (8.0 + (cs + sn) * 16.0) / 16.0, (8.0 + (cs - sn) * 16.0) / 16.0),
                rect_at(sprite, (8.0 + (cs - sn) * 16.0) / 16.0, (8.0 + (-cs - sn) * 16.0) / 16.0));
        }
        let light = fluid_light(ji, here);
        let color = vec3u(fbyte(cr), fbyte(cg), fbyte(cb));
        let top = array<vec3f, 4>(vec3f(0.0, h[0], 0.0), vec3f(0.0, h[1], 1.0),
            vec3f(1.0, h[2], 1.0), vec3f(1.0, h[3], 0.0));
        fluid_quad(top, uv, color, light, o, layer, co, ct, bounded);
        if plan.rsa {
            fluid_quad(array<vec3f, 4>(top[0], top[3], top[2], top[1]),
                array<vec2f, 4>(uv[0], uv[3], uv[2], uv[1]), color, light, o, layer, co, ct, bounded);
        }
    }
    if plan.down {
        let light = fluid_light(ji, here - vec3i(0, 1, 0));
        let c = fbyte(0.5);
        let uv = array<vec2f, 4>(vec2f(still.x, still.w), vec2f(still.x, still.y),
            vec2f(still.z, still.y), vec2f(still.z, still.w));
        fluid_quad(array<vec3f, 4>(vec3f(0.0, 0.0, 1.0), vec3f(0.0, 0.0, 0.0),
            vec3f(1.0, 0.0, 0.0), vec3f(1.0, 0.0, 1.0)), uv, vec3u(c), light, o, layer, co, ct, bounded);
    }
    let e = 0.001;
    let offs = array<vec3i, 4>(vec3i(0, 0, -1), vec3i(0, 0, 1), vec3i(-1, 0, 0), vec3i(1, 0, 0));
    for (var i = 0; i < 4; i++) {
        if (plan.sides & (1u << u32(i))) == 0u { continue; }
        let use_overlay = (plan.overlay & (1u << u32(i))) != 0u;
        let sprite = select(flow, overlay, use_overlay);
        var h1 = 0.0;
        var h2 = 0.0;
        var a: vec3f;
        var b: vec3f;
        if i == 0 {
            h1 = h[0]; h2 = h[3]; a = vec3f(0.0, 0.0, e); b = vec3f(1.0, 0.0, e);
        } else if i == 1 {
            h1 = h[2]; h2 = h[1]; a = vec3f(1.0, 0.0, 1.0 - e); b = vec3f(0.0, 0.0, 1.0 - e);
        } else if i == 2 {
            h1 = h[1]; h2 = h[0]; a = vec3f(e, 0.0, 1.0); b = vec3f(e, 0.0, 0.0);
        } else {
            h1 = h[3]; h2 = h[2]; a = vec3f(1.0 - e, 0.0, 0.0); b = vec3f(1.0 - e, 0.0, 1.0);
        }
        let uvs = array<vec2f, 4>(
            at_px(sprite, 0.0, (1.0 - h1) * 16.0 * 0.5),
            at_px(sprite, 8.0, (1.0 - h2) * 16.0 * 0.5),
            at_px(sprite, 8.0, 8.0),
            at_px(sprite, 0.0, 8.0));
        let light = fluid_light(ji, here + offs[i]);
        let shade = select(0.6, 0.8, i < 2);
        let color = vec3u(fbyte(shade * cr), fbyte(shade * cg), fbyte(shade * cb));
        let pts = array<vec3f, 4>(a + vec3f(0.0, h1, 0.0), b + vec3f(0.0, h2, 0.0), b, a);
        fluid_quad(pts, uvs, color, light, o, layer, co, ct, bounded);
        if !use_overlay {
            fluid_quad(array<vec3f, 4>(pts[3], pts[2], pts[1], pts[0]),
                array<vec2f, 4>(uvs[3], uvs[2], uvs[1], uvs[0]), color, light, o, layer, co, ct, bounded);
        }
    }
}

// Phase-1 counter: surviving quads per stream for this thread's 16 cells.
fn count_quads(ji: u32, cell_lo: u32) -> vec2u {
    var opq = 0u;
    var trn = 0u;
    for (var i = cell_lo; i < cell_lo + 16u; i++) {
        let id = cell_id(gjobs[ji].slots[13u], i);
        let state = state_at(id);
        let x = i % 16u;
        let z = (i % 256u) / 16u;
        let y = i / 256u;
        let here = vec3i(i32(x), i32(y), i32(z));
        if (state.fluid_bits & FLUID_PATH) != 0u {
            let c = fluid_count(fluid_faces(ji, here, state), layer_alpha(state.flags));
            opq += c.x;
            trn += c.y;
            continue;
        }
        // QUADS_CUSTOM cells take their per-cell list when one was sent —
        // including a present-but-empty one, which draws nothing.
        var q_base = state.quad_offset;
        var q_n = state.quad_count;
        var from_cq = false;
        if (state.flags & F_QUADS_CUSTOM) != 0u {
            let e = gextras[jx(ji) + JX_CQ + i];
            if e != 0u {
                q_base = (e >> 8u) - 1u;
                q_n = e & 0xFFu;
                from_cq = true;
            }
        }
        if q_n == 0u {
            continue;
        }
        let cutout = layer_alpha(state.flags);
        for (var q = 0u; q < q_n; q++) {
            var quad: GpuQuad;
            if from_cq { quad = gcqdefs[q_base + q]; } else { quad = gquads[q_base + q]; }
            if quad.cull >= 0 && hides(id_at(ji, here + dir_off(quad.cull)), id, state) {
                continue;
            }
            let layer = u32(select(quad.layer, i32(cutout), quad.layer < 0));
            if layer == TRANSLUCENT_LAYER {
                trn += 1u;
            } else {
                opq += 1u;
            }
        }
    }
    return vec2u(opq, trn);
}

@compute @workgroup_size(256)
fn mesh_section(@builtin(workgroup_id) wg: vec3u, @builtin(local_invocation_id) lid: vec3u) {
    let job_idx = wg.x;
    let t = lid.x;
    let cell_lo = t * 16u;

    if t == 0u {
        atomicStore(&w_bounded, 1u);
        w_overflow = 0u;
    }
    let cnt = count_quads(job_idx, cell_lo);
    w_opq[t] = cnt.x;
    w_trn[t] = cnt.y;
    workgroupBarrier();
    var so = 0u;
    var st = 0u;
    if t == 0u {
        for (var i = 0u; i < 256u; i++) {
            w_opq_base[i] = so;
            w_trn_base[i] = st;
            so += w_opq[i];
            st += w_trn[i];
        }
        let job = gjobs[job_idx];
        let rec = GCOUNTS_HEADER + job.job_index * 8u;
        let ob = atomicAdd(&gcounts[0u], so * 4u);
        let tb = atomicAdd(&gcounts[1u], st * 4u);
        atomicStore(&gcounts[rec], ob);
        atomicStore(&gcounts[rec + 1u], so * 4u);
        atomicStore(&gcounts[rec + 2u], tb);
        atomicStore(&gcounts[rec + 3u], st * 4u);
        w_pool = vec2u(ob, tb);
        if ob + so * 4u > OPAQUE_POOL_VERTS || tb + st * 4u > TRANS_POOL_VERTS {
            w_overflow = 1u;
            atomicStore(&gcounts[rec + 4u], OUT_OVERFLOW);
        }
    }
    workgroupBarrier();
    if w_overflow != 0u {
        return;
    }

    let job = gjobs[job_idx];
    var cur_opq = w_pool.x + w_opq_base[t] * 4u;
    var cur_trn = w_pool.y + w_trn_base[t] * 4u;
    var bounded = true;
    for (var i = cell_lo; i < cell_lo + 16u; i++) {
        let id = cell_id(job.slots[13u], i);
        let state = state_at(id);
        let x = i % 16u;
        let z = (i % 256u) / 16u;
        let y = i / 256u;
        let here = vec3i(i32(x), i32(y), i32(z));
        let cutout = layer_alpha(state.flags);
        let tint0 = resolve_tint(job_idx, state, 0u, i, x, z);
        if (state.fluid_bits & FLUID_PATH) != 0u {
            let ftint = select(0xFFFFFFu, tint0, (state.flags & F_TINT_WATER) != 0u);
            fluid_emit(job_idx, here, id, state, ftint, cutout, &cur_opq, &cur_trn, &bounded);
            continue;
        }
        // QUADS_CUSTOM cells take their per-cell list when one was sent.
        var q_base = state.quad_offset;
        var q_n = state.quad_count;
        var from_cq = false;
        if (state.flags & F_QUADS_CUSTOM) != 0u {
            let e = gextras[jx(job_idx) + JX_CQ + i];
            if e != 0u {
                q_base = (e >> 8u) - 1u;
                q_n = e & 0xFFu;
                from_cq = true;
            }
        }
        if q_n == 0u {
            continue;
        }
        let shift = block_offset(state, job.pos.xyz * 16 + here);
        let origin = vec3f(here) + shift;
        let emission = (state.flags >> LIGHT_SHIFT) & 15u;
        let use_smooth = env.ao_enabled != 0u && (state.flags & F_AMBIENT_OCCLUSION) != 0u && emission == 0u;
        let full = (state.flags & F_FULL_CUBE) != 0u;
        var have_matrix = false;
        var m: LightMat;
        var flat: array<vec2u, 7>;
        var have_flat = false;
        for (var q = 0u; q < q_n; q++) {
            var quad: GpuQuad;
            if from_cq { quad = gcqdefs[q_base + q]; } else { quad = gquads[q_base + q]; }
            if quad.cull >= 0 && hides(id_at(job_idx, here + dir_off(quad.cull)), id, state) {
                continue;
            }
            if use_smooth && !have_matrix {
                m = light_matrix(job_idx, here, state);
                have_matrix = true;
            }
            if !use_smooth && !have_flat {
                flat = flat_lights(job_idx, here, i, emission, state.flags);
                have_flat = true;
            }
            let n = quad_normal(quad.pos);
            var tint_rgb = vec3f(1.0);
            if (quad.flags & 1u) != 0u {
                let rgb = select(resolve_tint(job_idx, state, quad.tint_index, i, x, z), tint0, quad.tint_index == 0u);
                tint_rgb = vec3f(f32((rgb >> 16u) & 0xFFu) / 255.0, f32((rgb >> 8u) & 0xFFu) / 255.0, f32(rgb & 0xFFu) / 255.0);
            }
            let d = select(select(diffuse(n), diffuse_light(quad.face), quad.face >= 0), 1.0, (quad.flags & 2u) == 0u);
            let layer = u32(select(quad.layer, i32(cutout), quad.layer < 0));
            for (var vi = 0u; vi < 4u; vi++) {
                let p = quad.pos[vi] + shift - vec3f(0.5) + n * 0.5;
                var lm = vec2u(0u);
                var aov = 1.0;
                if have_matrix {
                    let l = calc_lightmap(&m, p.x, p.y, p.z);
                    lm = vec2u(pack_light(l.x), pack_light(l.y));
                    aov = get_ao(&m, p.x, p.y, p.z);
                } else {
                    let f = flat[flat_side(n, p.x, p.y, p.z, full)];
                    lm = vec2u(pack_light(f32(f.x) * 32.0 / 65535.0), pack_light(f32(f.y) * 32.0 / 65535.0));
                }
                // `quad.color[vi]` is the vertex's ABGR word; RGB are the low bytes.
                let cw = quad.color[vi];
                let vcol = vec3f(f32(cw & 0xFFu), f32((cw >> 8u) & 0xFFu), f32((cw >> 16u) & 0xFFu)) / 255.0;
                let c = tint_rgb * vcol * aov * d;
                let vpos = origin + quad.pos[vi];
                if any(vpos != vpos) || any(vpos < vec3f(0.0)) || any(vpos > vec3f(16.0)) {
                    bounded = false;
                }
                emit_vertex(select(cur_opq, OPAQUE_POOL_VERTS + cur_trn, layer == TRANSLUCENT_LAYER) + vi,
                    vpos, quad.uv[vi], pack_color(c.x), pack_color(c.y), pack_color(c.z), layer, lm.x, lm.y);
            }
            if layer == TRANSLUCENT_LAYER {
                cur_trn += 4u;
            } else {
                cur_opq += 4u;
            }
        }
    }
    if !bounded {
        atomicAnd(&w_bounded, 0u);
    }
    workgroupBarrier();
    if t == 0u {
        let rec = GCOUNTS_HEADER + job.job_index * 8u;
        atomicStore(&gcounts[rec + 4u], select(0u, OUT_BOUNDED, atomicLoad(&w_bounded) != 0u));
    }
}

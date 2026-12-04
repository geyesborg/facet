//! Software OpenGL for GL-less mode: LWJGL binds these entry points instead of
//! the driver's (`rv_gl_proc_address` is its `FunctionProvider`), so no GL
//! context exists at all. Everything visible is drawn by the Vulkan renderer from
//! captured records; this module only has to keep Java's view of GL consistent.
//!
//! - Draws and state the renderer doesn't need are one shared no-op: on x86-64
//!   (Win64 and SysV) the caller cleans the stack, so a function returning 0 is a
//!   valid body for every GL signature.
//! - Queries are answered from a small per-thread state machine (enables,
//!   bindings, matrix stacks, blend/depth/raster state, pixel store, push/pop
//!   attrib) — the parts Java code outside the GL mirror still reads back.
//! - Objects (names, texture pixels, buffer storage, programs) are shared by all
//!   threads, as with shared contexts. Level-0 texture pixels are kept as RGBA8
//!   so `glGetTexImage` returns what was uploaded.
//! - Shader compiles, links and framebuffer completeness always succeed; syncs
//!   are signalled; queries report visible.

use std::cell::{RefCell, UnsafeCell};
use std::collections::{HashMap, HashSet};
use std::ffi::{CStr, CString, c_char, c_void};
use std::sync::{LazyLock, Mutex};

use crate::lock;

const MAX_TEXTURE_SIZE: i32 = 16384;

const EXTENSIONS: &[&CStr] = &[
    c"GL_ARB_compatibility",
    c"GL_ARB_multitexture",
    c"GL_ARB_texture_env_combine",
    c"GL_ARB_texture_env_crossbar",
    c"GL_ARB_texture_env_dot3",
    c"GL_ARB_texture_non_power_of_two",
    c"GL_ARB_vertex_buffer_object",
    c"GL_ARB_map_buffer_range",
    c"GL_ARB_buffer_storage",
    c"GL_ARB_copy_buffer",
    c"GL_ARB_vertex_array_object",
    c"GL_ARB_framebuffer_object",
    c"GL_EXT_framebuffer_object",
    c"GL_EXT_framebuffer_blit",
    c"GL_EXT_framebuffer_multisample",
    c"GL_EXT_packed_depth_stencil",
    c"GL_ARB_depth_texture",
    c"GL_ARB_shader_objects",
    c"GL_ARB_vertex_shader",
    c"GL_ARB_fragment_shader",
    c"GL_ARB_shading_language_100",
    c"GL_ARB_vertex_program",
    c"GL_ARB_fragment_program",
    c"GL_EXT_blend_func_separate",
    c"GL_EXT_blend_equation_separate",
    c"GL_EXT_blend_color",
    c"GL_EXT_blend_minmax",
    c"GL_EXT_blend_subtract",
    c"GL_EXT_texture_filter_anisotropic",
    c"GL_EXT_texture_lod_bias",
    c"GL_EXT_bgra",
    c"GL_EXT_abgr",
    c"GL_EXT_packed_pixels",
    c"GL_EXT_texture_edge_clamp",
    c"GL_ARB_texture_border_clamp",
    c"GL_ARB_texture_mirrored_repeat",
    c"GL_ARB_texture_float",
    c"GL_ARB_texture_rg",
    c"GL_ARB_occlusion_query",
    c"GL_ARB_occlusion_query2",
    c"GL_ARB_timer_query",
    c"GL_ARB_sync",
    c"GL_ARB_draw_instanced",
    c"GL_ARB_instanced_arrays",
    c"GL_ARB_base_instance",
    c"GL_ARB_draw_elements_base_vertex",
    c"GL_ARB_multi_draw_indirect",
    c"GL_ARB_uniform_buffer_object",
    c"GL_ARB_texture_storage",
    c"GL_ARB_sampler_objects",
    c"GL_ARB_explicit_attrib_location",
    c"GL_ARB_separate_shader_objects",
    c"GL_ARB_debug_output",
    c"GL_KHR_debug",
    c"GL_NV_fog_distance",
];

static EXTENSION_STRING: LazyLock<CString> = LazyLock::new(|| {
    let joined = EXTENSIONS.iter().map(|e| e.to_str().unwrap_or_default()).collect::<Vec<_>>().join(" ");
    CString::new(joined).unwrap_or_default()
});

// ---- per-thread state ----------------------------------------------------------

/// Raster/blend/depth state that `glPushAttrib` saves; one value per context.
#[derive(Clone)]
struct Attrib {
    /// Enabled capabilities; unit-scoped ones (texture targets, texgen) carry the unit in bits 32+.
    enables: HashSet<u64>,
    alpha_func: u32,
    alpha_ref: f32,
    blend: [u32; 4],
    blend_eq: [u32; 2],
    blend_color: [f32; 4],
    color_mask: [bool; 4],
    clear_color: [f32; 4],
    logic_op: u32,
    depth_func: u32,
    depth_mask: bool,
    clear_depth: f64,
    cull_mode: u32,
    front_face: u32,
    polygon_mode: [u32; 2],
    polygon_offset: [f32; 2],
    viewport: [i32; 4],
    depth_range: [f64; 2],
    scissor: [i32; 4],
    fog_mode: u32,
    fog: [f32; 3],
    fog_color: [f32; 4],
    shade_model: u32,
    color: [f32; 4],
    line_width: f32,
    point_size: f32,
    matrix_mode: u32,
    active_unit: u32,
    /// `(unit, target) -> texture`.
    textures: HashMap<(u32, u32), u32>,
    /// `glTexEnv` values set per `(unit, pname)`; unset ones answer GL's initial value.
    tex_env: HashMap<(u32, u32), [f32; 4]>,
    /// `glLight` values per `(light, pname)` (positions/directions in eye space).
    lights: HashMap<(u32, u32), [f32; 4]>,
    light_model_ambient: [f32; 4],
    /// `glMaterial` values per `(face: 0 front / 1 back, pname)`.
    materials: HashMap<(u32, u32), [f32; 4]>,
    /// Stencil func, ref, value mask, write mask, fail, depth-fail, pass — front then back.
    stencil: [[i32; 7]; 2],
    /// Current texture coordinates per unit (the lightmap unit carries lightmap coords).
    tex_coords: HashMap<u32, [f32; 4]>,
}

impl Default for Attrib {
    fn default() -> Self {
        Self {
            enables: HashSet::from([0x0BD0, 0x809D]), // GL_DITHER, GL_MULTISAMPLE
            alpha_func: 0x0207,
            alpha_ref: 0.0,
            blend: [1, 0, 1, 0],
            blend_eq: [0x8006; 2],
            blend_color: [0.0; 4],
            color_mask: [true; 4],
            clear_color: [0.0; 4],
            logic_op: 0x1503,
            depth_func: 0x0201,
            depth_mask: true,
            clear_depth: 1.0,
            cull_mode: 0x0405,
            front_face: 0x0901,
            polygon_mode: [0x1B02; 2],
            polygon_offset: [0.0; 2],
            viewport: [0; 4],
            depth_range: [0.0, 1.0],
            scissor: [0; 4],
            fog_mode: 0x0800,
            fog: [1.0, 0.0, 1.0],
            fog_color: [0.0; 4],
            shade_model: 0x1D01,
            color: [1.0; 4],
            line_width: 1.0,
            point_size: 1.0,
            matrix_mode: 0x1700,
            active_unit: 0,
            textures: HashMap::new(),
            tex_env: HashMap::new(),
            lights: HashMap::new(),
            light_model_ambient: [0.2, 0.2, 0.2, 1.0],
            materials: HashMap::new(),
            stencil: [[0x0207, 0, -1, -1, 0x1E00, 0x1E00, 0x1E00]; 2],
            tex_coords: HashMap::new(),
        }
    }
}

type Mat = [f32; 16];
const IDENTITY: Mat = [1., 0., 0., 0., 0., 1., 0., 0., 0., 0., 1., 0., 0., 0., 0., 1.];

struct Ctx {
    attrib: Attrib,
    attrib_stack: Vec<(u32, Attrib)>,
    modelview: Vec<Mat>,
    projection: Vec<Mat>,
    texture: HashMap<u32, Vec<Mat>>,
    client_unit: u32,
    /// Buffer bindings by target (array, element, pixel pack/unpack, ...).
    buffers: HashMap<u32, u32>,
    draw_fbo: u32,
    read_fbo: u32,
    renderbuffer: u32,
    program: u32,
    vertex_array: u32,
    /// Pixel store parameters by pname (alignment defaults to 4).
    pixel_store: HashMap<u32, i32>,
    /// Set when Java bound this thread's {@link GL_BLOCK} — the client thread
    /// then publishes every mutation so the block replaces Java's GL mirror.
    publish: bool,
}

impl Default for Ctx {
    fn default() -> Self {
        Self {
            attrib: Attrib::default(),
            attrib_stack: Vec::new(),
            modelview: vec![IDENTITY],
            projection: vec![IDENTITY],
            texture: HashMap::new(),
            client_unit: 0,
            buffers: HashMap::new(),
            draw_fbo: 0,
            read_fbo: 0,
            renderbuffer: 0,
            program: 0,
            vertex_array: 0,
            pixel_store: HashMap::new(),
            publish: false,
        }
    }
}

thread_local! {
    static CTX: RefCell<Ctx> = RefCell::new(Ctx::default());
}

fn with<R>(f: impl FnOnce(&mut Ctx) -> R) -> R {
    CTX.with(|c| f(&mut c.borrow_mut()))
}

// ---- Java-visible state block -----------------------------------------------------
// GL-less mode makes this the only GL state tracker: Java's GlMirror used to
// duplicate every tracked field per call, so the stub publishes the values the
// capture paths read into this shared block instead (Unsafe reads on the Java
// side, same cost as the mirror's fields were). Layout must match
// `NativeRender.GLSTATE_LAYOUT` — change both together. Only the owning
// thread's Ctx publishes (`Ctx.publish`, set when Java takes the pointer), so
// splash/loader threads keep their own un-mirrored state like before.

#[repr(C)]
struct GlBlock {
    /// Tag-19/40 draw-state block: flags, depthFunc, blend[6], alphaFunc,
    /// alphaRef, blendColor[4], polygonOffset[2] — packed exactly like
    /// `GlMirror.STATE` (incl. the inverted colour-mask bits and the
    /// OR_REVERSE blend-factor substitution).
    state: [i32; 16],
    /// scissor, stencil, normalize, rescale-normal, colour-material, logic-op enables.
    hot_caps: [i32; 6],
    hot_tex2d: [i32; 4],
    hot_lights: [i32; 8],
    /// GlMirror version counters: version bumps on every mutation, state_version
    /// on non-matrix mutations, matrix_version on non-modelview matrix ops,
    /// cold_version on transform-free non-hot mutations. The per-stack counters
    /// gate Java's cached matrix arrays (a modelview op must not invalidate the
    /// projection cache, and a state op invalidates neither).
    version: i64,
    state_version: i64,
    matrix_version: i64,
    cold_version: i64,
    mv_version: i64,
    pj_version: i64,
    tex_version: [i64; 4],
    active_unit: i32,
    matrix_mode: i32,
    program: i32,
    draw_fbo: i32,
    read_fbo: i32,
    bound_array: i32,
    bound_element: i32,
    shade_model: i32,
    logic_op: i32,
    stack_underflow: i32,
    _pad: i32,
    mv_top: [f32; 16],
    pj_top: [f32; 16],
    tex_top: [[f32; 16]; 4],
    bound_tex: [i32; 4],
    tex_env_mode: [i32; 4],
    tex_env_combine: [i32; 4],
    tex_env_mask: [i32; 4],
    tex_coord: [[f32; 4]; 4],
    tex_env_color: [[f32; 4]; 4],
    tex_env_dense: [[i32; 27]; 4],
    scissor_box: [i32; 4],
    viewport: [i32; 4],
    depth_range: [f32; 2],
    _pad1: [i32; 2],
    /// Front then back: func, ref, value_mask, write_mask, fail, zfail, zpass.
    stencil: [i32; 14],
    _pad2: [i32; 2],
    light_pos: [[f32; 4]; 2],
    light_diff: [[f32; 4]; 2],
    light_amb: [[f32; 4]; 2],
    light_model_amb: [f32; 4],
    emission: [f32; 4],
}

/// `UnsafeCell` so the mutators can take `&mut` off a `static`; Java maps the
/// address once and reads fields by offset.
struct GlBlockCell(UnsafeCell<GlBlock>);

// SAFETY: the client thread publishes through `Ctx.publish` and Java reads the
// same fields from that same thread — the GL mirror's ownership model.
unsafe impl Sync for GlBlockCell {}

static GL_BLOCK: GlBlockCell = GlBlockCell(UnsafeCell::new(GlBlock {
    state: [0; 16],
    hot_caps: [0; 6],
    hot_tex2d: [0; 4],
    hot_lights: [0; 8],
    version: 0,
    state_version: 0,
    matrix_version: 0,
    cold_version: 0,
    mv_version: 0,
    pj_version: 0,
    tex_version: [0; 4],
    active_unit: 0,
    matrix_mode: 0x1700,
    program: 0,
    draw_fbo: 0,
    read_fbo: 0,
    bound_array: 0,
    bound_element: 0,
    shade_model: 0x1D01,
    logic_op: 0x1503,
    stack_underflow: 0,
    _pad: 0,
    mv_top: IDENTITY,
    pj_top: IDENTITY,
    tex_top: [IDENTITY; 4],
    bound_tex: [0; 4],
    tex_env_mode: [0x2100; 4], // GL_MODULATE
    tex_env_combine: [0; 4],
    tex_env_mask: [0; 4],
    tex_coord: [[0.0, 0.0, 0.0, 1.0]; 4],
    tex_env_color: [[0.0; 4]; 4],
    tex_env_dense: [[0; 27]; 4],
    scissor_box: [0; 4],
    viewport: [0; 4],
    depth_range: [0.0, 1.0],
    _pad1: [0; 2],
    stencil: [
        0x0207, 0, -1, -1, 0x1E00, 0x1E00, 0x1E00,
        0x0207, 0, -1, -1, 0x1E00, 0x1E00, 0x1E00,
    ],
    _pad2: [0; 2],
    light_pos: [[0.0; 4]; 2],
    light_diff: [[0.0; 4]; 2],
    light_amb: [[0.0; 4]; 2],
    light_model_amb: [0.2, 0.2, 0.2, 1.0],
    emission: [0.0; 4],
}));

/// Exported for `NativeRender`: the block Java reads. Also marks this thread's
/// context as the publisher — other threads keep an un-mirrored Ctx.
#[unsafe(no_mangle)]
pub extern "C" fn rv_gl_state_block() -> *mut c_void {
    with(|c| {
        c.publish = true;
        let b = unsafe { &mut *GL_BLOCK.0.get() };
        // Prime the block with this context's current state.
        pub_attrib(b, c);
        b.mv_top = top_of(&c.modelview);
        b.pj_top = top_of(&c.projection);
        b
    }) as *mut GlBlock as *mut c_void
}

#[unsafe(no_mangle)]
pub extern "C" fn rv_gl_state_block_size() -> usize {
    std::mem::size_of::<GlBlock>()
}

/// The block when this thread owns publishing — a plain flag read since
/// `Ctx.publish` is only ever set on the install thread.
#[inline]
fn blk(c: &Ctx) -> Option<&'static mut GlBlock> {
    if c.publish { Some(unsafe { &mut *GL_BLOCK.0.get() }) } else { None }
}

#[inline]
fn top_of(stack: &Vec<Mat>) -> Mat {
    stack.last().copied().unwrap_or(IDENTITY)
}

/// Bumps shared with every publish: hot setters (enables, blend/depth/alpha/
/// cull/colour-mask/logic) add state_version only; cold fields add cold_version.
#[inline]
fn bump(b: &mut GlBlock, cold: bool) {
    b.version += 1;
    b.state_version += 1;
    if cold {
        b.cold_version += 1;
    }
}

/// Matrix ops bump version plus the stack's own counter (and matrix_version
/// off the modelview stack), so Java can cache each top matrix independently.
#[inline]
fn bump_matrix(b: &mut GlBlock, c: &Ctx) {
    b.version += 1;
    match c.attrib.matrix_mode {
        0x1701 => {
            b.matrix_version += 1;
            b.pj_version += 1;
        }
        0x1702 => {
            b.matrix_version += 1;
            let u = c.attrib.active_unit;
            if u < 4 {
                b.tex_version[u as usize] += 1;
            }
        }
        _ => b.mv_version += 1,
    }
}

/// Mirrors `GlMirror`'s packed STATE[0..16] plus the hot capability slots —
/// recomputed whole from the raw fields so no mutator can miss a derived word.
fn pack_state(b: &mut GlBlock, a: &Attrib) {
    let en = |cap: u32| a.enables.contains(&u64::from(cap));
    let mut flags: i32 = 0;
    if en(0x0B44) { flags |= 1; }        // GL_CULL_FACE
    if en(0x0B71) { flags |= 2; }        // GL_DEPTH_TEST
    if a.depth_mask { flags |= 4; }
    if en(0x0BE2) { flags |= 8; }        // GL_BLEND
    if en(0x0B50) { flags |= 16; }       // GL_LIGHTING
    if en(0x0BC0) { flags |= 32; }       // GL_ALPHA_TEST
    if a.front_face == 0x0900 { flags |= 64; }  // GL_CW
    if a.cull_mode == 0x0404 { flags |= 128; }  // GL_FRONT
    if a.cull_mode == 0x0406 { flags |= 256; }  // GL_FRONT_AND_BACK
    for i in 0..4 {
        if !a.color_mask[i] {
            flags |= 1 << (9 + i);
        }
    }
    if en(0x0B60) { flags |= 1 << 13; }  // GL_FOG
    if en(0x8037) { flags |= 1 << 14; }  // GL_POLYGON_OFFSET_FILL
    if en(0x2A02) { flags |= 1 << 15; }  // GL_POLYGON_OFFSET_LINE
    if en(0x2A03) { flags |= 1 << 16; }  // GL_POLYGON_OFFSET_POINT
    b.state[0] = flags;
    b.state[1] = a.depth_func as i32;
    // OR_REVERSE substitutes ONE_MINUS_DST_COLOR/ZERO factors while live.
    let invert = en(0x0BF1) && a.logic_op == 0x150B;
    b.state[2] = if invert { 0x0307 } else { a.blend[0] as i32 };
    b.state[3] = if invert { 0 } else { a.blend[1] as i32 };
    b.state[4] = if invert { 0x0307 } else { a.blend[2] as i32 };
    b.state[5] = if invert { 0 } else { a.blend[3] as i32 };
    b.state[6] = a.blend_eq[0] as i32;
    b.state[7] = a.blend_eq[1] as i32;
    b.state[8] = a.alpha_func as i32;
    b.state[9] = a.alpha_ref.to_bits() as i32;
    for i in 0..4 {
        b.state[10 + i] = a.blend_color[i].to_bits() as i32;
    }
    b.state[14] = a.polygon_offset[0].to_bits() as i32;
    b.state[15] = a.polygon_offset[1].to_bits() as i32;
    b.hot_caps = [
        i32::from(en(0x0C11)), // GL_SCISSOR_TEST
        i32::from(en(0x0B90)), // GL_STENCIL_TEST
        i32::from(en(0x0BA1)), // GL_NORMALIZE
        i32::from(en(0x803A)), // GL_RESCALE_NORMAL
        i32::from(en(0x0B57)), // GL_COLOR_MATERIAL
        i32::from(en(0x0BF1)), // GL_COLOR_LOGIC_OP
    ];
    for u in 0..4 {
        b.hot_tex2d[u] = i32::from(a.enables.contains(&(0x0DE1 | ((u as u64) << 32))));
        b.bound_tex[u] = a.textures.get(&(u as u32, 0x0DE1)).copied().unwrap_or(0) as i32;
    }
    for l in 0..8 {
        b.hot_lights[l] = i32::from(en(0x4000 + l as u32));
    }
    b.active_unit = a.active_unit as i32;
    b.shade_model = a.shade_model as i32;
    b.logic_op = a.logic_op as i32;
}

/// Dense texenv slot for the pname set Java probes per draw, mirroring
/// `GlMirror.texEnvSlot`: -1 keeps the pname out of the block (Java's
/// texEnvParams map covers exotic pnames).
fn tex_slot(pname: u32) -> Option<usize> {
    match pname {
        0x8580..=0x858A => Some((pname - 0x8580) as usize),
        0x8590..=0x859A => Some(11 + (pname - 0x8590) as usize),
        0x2200 => Some(22), // GL_TEXTURE_ENV_MODE
        0x8571 => Some(23), // GL_COMBINE_RGB
        0x8572 => Some(24), // GL_COMBINE_ALPHA
        0x8573 => Some(25), // GL_RGB_SCALE
        0x0D1C => Some(26), // GL_ALPHA_SCALE
        _ => None,
    }
}

/// Everything `pop_attrib` (or the initial bind) can change at once: the packed
/// state block plus every cold Attrib-derived slot.
fn pub_attrib(b: &mut GlBlock, c: &Ctx) {
    let a = &c.attrib;
    pack_state(b, a);
    b.scissor_box = a.scissor;
    b.viewport = a.viewport;
    b.depth_range = [a.depth_range[0] as f32, a.depth_range[1] as f32];
    for i in 0..2 {
        for j in 0..7 {
            b.stencil[i * 7 + j] = a.stencil[i][j];
        }
    }
    for u in 0..4usize {
        let uu = u as u32;
        b.tex_coord[u] = a.tex_coords.get(&uu).copied().unwrap_or([0.0, 0.0, 0.0, 1.0]);
        b.tex_env_mode[u] = a.tex_env.get(&(uu, 0x2200)).map(|v| v[0] as i32).unwrap_or(0x2100);
        b.tex_env_combine[u] = a.tex_env.get(&(uu, 0x8571)).map(|v| v[0] as i32).unwrap_or(0x2100);
        b.tex_env_color[u] = a.tex_env.get(&(uu, 0x2201)).copied().unwrap_or([0.0; 4]);
        b.tex_env_mask[u] = 0;
        for (&(u2, pname), v) in a.tex_env.iter() {
            if u2 == uu {
                if let Some(slot) = tex_slot(pname) {
                    b.tex_env_dense[u][slot] = pname_bits(pname, v);
                    b.tex_env_mask[u] |= 1 << slot;
                }
            }
        }
    }
    for l in 0..2usize {
        let key = 0x4000 + l as u32;
        let def = |pname: u32| padded(light_default(key, pname));
        b.light_pos[l] = a.lights.get(&(key, 0x1203)).copied().unwrap_or_else(|| def(0x1203));
        b.light_diff[l] = a.lights.get(&(key, 0x1201)).copied().unwrap_or_else(|| def(0x1201));
        b.light_amb[l] = a.lights.get(&(key, 0x1200)).copied().unwrap_or_else(|| def(0x1200));
    }
    b.light_model_amb = a.light_model_ambient;
    // front GL_EMISSION — same default get_materialfv answers for an unset slot.
    b.emission = a.materials.get(&(0, 0x1600)).copied().unwrap_or([0.0, 0.0, 0.0, 1.0]);
    b.program = c.program as i32;
    b.draw_fbo = c.draw_fbo as i32;
    b.read_fbo = c.read_fbo as i32;
    b.bound_array = c.buffers.get(&0x8892).copied().unwrap_or(0) as i32;
    b.bound_element = c.buffers.get(&0x8893).copied().unwrap_or(0) as i32;
}

/// Int pnames carry the int; float pnames carry float bits — matching Java's
/// dense table. The map keeps no call kind, so the two scale pnames always
/// republish as float bits: `glTexEnvi(GL_RGB_SCALE)` is the only divergence
/// from Java's per-call encoding, and only after a pop_attrib re-publish.
fn pname_bits(pname: u32, v: &[f32; 4]) -> i32 {
    if matches!(pname, 0x8573 | 0x0D1C) {
        v[0].to_bits() as i32
    } else {
        v[0] as i32
    }
}

/// The current top of whichever stack `matrix_mode` targets.
fn pub_matrix_top(b: &mut GlBlock, c: &Ctx) {
    let a = &c.attrib;
    match a.matrix_mode {
        0x1701 => b.pj_top = top_of(&c.projection),
        0x1702 => {
            if a.active_unit < 4 {
                let top = c.texture.get(&a.active_unit)
                    .map(|s| top_of(s)).unwrap_or(IDENTITY);
                b.tex_top[a.active_unit as usize] = top;
            }
        }
        _ => b.mv_top = top_of(&c.modelview),
    }
}

/// Texture targets and texgen coordinates are per texture unit.
fn cap_key(cap: u32, unit: u32) -> u64 {
    let unit_scoped = matches!(cap, 0x0DE0 | 0x0DE1 | 0x806F | 0x8513 | 0x0C60..=0x0C63);
    if unit_scoped { u64::from(cap) | (u64::from(unit) << 32) } else { u64::from(cap) }
}

fn texture_target_for_binding(pname: u32) -> Option<u32> {
    Some(match pname {
        0x8068 => 0x0DE0, // 1D
        0x8069 => 0x0DE1, // 2D
        0x806A => 0x806F, // 3D
        0x8514 => 0x8513, // cube map
        0x8C1D => 0x8C1A, // 2D array
        _ => return None,
    })
}

fn pixel_store_default(pname: u32) -> i32 {
    if matches!(pname, 0x0CF5 | 0x0D05) { 4 } else { 0 }
}

impl Ctx {
    fn stack(&mut self) -> &mut Vec<Mat> {
        match self.attrib.matrix_mode {
            0x1701 => &mut self.projection,
            0x1702 => self.texture.entry(self.attrib.active_unit).or_insert_with(|| vec![IDENTITY]),
            _ => &mut self.modelview,
        }
    }

    fn top(&mut self) -> &mut Mat {
        let stack = self.stack();
        if stack.is_empty() {
            stack.push(IDENTITY);
        }
        stack.last_mut().unwrap()
    }

    fn mult(&mut self, rhs: &Mat) {
        let top = self.top();
        *top = mul(top, rhs);
    }

    /// glTexCoord* sets the coordinates of texture unit 0.
    fn client_unit_for_immediate(&self) -> u32 {
        0
    }

    fn bound_texture(&self, target: u32) -> u32 {
        self.attrib.textures.get(&(self.attrib.active_unit, target)).copied().unwrap_or(0)
    }

    fn pixel(&self, pname: u32) -> i32 {
        self.pixel_store.get(&pname).copied().unwrap_or_else(|| pixel_store_default(pname))
    }

    /// The value(s) of a `glGet*` pname, or `None` for one zero.
    fn get(&mut self, pname: u32) -> Option<Vec<f64>> {
        let a = &self.attrib;
        let one = |v: f64| Some(vec![v]);
        let mat = |m: &Mat| Some(m.iter().map(|&v| f64::from(v)).collect());
        match pname {
            0x821B => one(4.0),                             // GL_MAJOR_VERSION
            0x821C => one(6.0),                             // GL_MINOR_VERSION
            0x821D => one(EXTENSIONS.len() as f64),         // GL_NUM_EXTENSIONS
            0x821E => one(0.0),                             // GL_CONTEXT_FLAGS
            0x9126 => one(2.0),                             // GL_CONTEXT_PROFILE_MASK: compatibility
            0x0D33 | 0x84E8 => one(f64::from(MAX_TEXTURE_SIZE)), // max texture / renderbuffer size
            0x0D3A => Some(vec![f64::from(MAX_TEXTURE_SIZE); 2]), // GL_MAX_VIEWPORT_DIMS
            0x8073 | 0x88FF => one(2048.0),                 // max 3D size / array layers
            0x851C => one(16384.0),                         // GL_MAX_CUBE_MAP_TEXTURE_SIZE
            0x84E2 => one(8.0),                             // GL_MAX_TEXTURE_UNITS
            0x8871 => one(8.0),                             // GL_MAX_TEXTURE_COORDS
            0x8872 | 0x8B4C => one(32.0),                   // fragment / vertex image units
            0x8B4D => one(192.0),                           // combined image units
            0x8869 => one(16.0),                            // GL_MAX_VERTEX_ATTRIBS
            0x8824 | 0x8CDF => one(8.0),                    // draw buffers / color attachments
            0x8D57 => one(8.0),                             // GL_MAX_SAMPLES
            0x80E8 | 0x80E9 => one(1_048_576.0),            // max elements vertices / indices
            0x0D31 | 0x0D32 => one(8.0),                    // max lights / clip planes
            0x0D35 => one(16.0),                            // GL_MAX_ATTRIB_STACK_DEPTH
            0x0D36 => one(32.0),                            // GL_MAX_MODELVIEW_STACK_DEPTH
            0x0D38 => one(4.0),                             // GL_MAX_PROJECTION_STACK_DEPTH
            0x0D39 => one(10.0),                            // GL_MAX_TEXTURE_STACK_DEPTH
            0x0B31 => one(64.0),                            // GL_MAX_LIST_NESTING
            0x84FF => one(16.0),                            // GL_MAX_TEXTURE_MAX_ANISOTROPY
            0x84FD => one(15.0),                            // GL_MAX_TEXTURE_LOD_BIAS
            0x8B49 | 0x8B4A => one(4096.0),                 // max fragment / vertex uniform components
            0x8A2F => one(84.0),                            // GL_MAX_UNIFORM_BUFFER_BINDINGS
            0x8A30 => one(65536.0),                         // GL_MAX_UNIFORM_BLOCK_SIZE
            0x0D50 => one(0.0),                             // GL_SUBPIXEL_BITS
            0x0D52..=0x0D55 => one(8.0),                    // red/green/blue/alpha bits
            0x0D56 => one(24.0),                            // GL_DEPTH_BITS
            0x0D57 => one(8.0),                             // GL_STENCIL_BITS
            0x0C32 => one(1.0),                             // GL_DOUBLEBUFFER
            0x84E0 => one(f64::from(0x84C0 + a.active_unit)), // GL_ACTIVE_TEXTURE
            0x84E1 => one(f64::from(0x84C0 + self.client_unit)),
            0x8894 => one(f64::from(*self.buffers.get(&0x8892).unwrap_or(&0))),
            0x8895 => one(f64::from(*self.buffers.get(&0x8893).unwrap_or(&0))),
            0x88ED => one(f64::from(*self.buffers.get(&0x88EB).unwrap_or(&0))),
            0x88EF => one(f64::from(*self.buffers.get(&0x88EC).unwrap_or(&0))),
            0x8F36 | 0x8F37 => one(0.0),                    // copy read/write buffer bindings
            0x8CA6 => one(f64::from(self.draw_fbo)),        // GL_(DRAW_)FRAMEBUFFER_BINDING
            0x8CAA => one(f64::from(self.read_fbo)),        // GL_READ_FRAMEBUFFER_BINDING
            0x8CA7 => one(f64::from(self.renderbuffer)),
            0x8B8D => one(f64::from(self.program)),         // GL_CURRENT_PROGRAM
            0x85B5 => one(f64::from(self.vertex_array)),    // GL_VERTEX_ARRAY_BINDING
            0x0BA0 => one(f64::from(a.matrix_mode)),
            0x0BA3 => one(self.modelview.len() as f64),
            0x0BA4 => one(self.projection.len() as f64),
            0x0BA5 => one(self.texture.get(&a.active_unit).map_or(1, Vec::len) as f64),
            0x0BB0 => one(self.attrib_stack.len() as f64),  // GL_ATTRIB_STACK_DEPTH
            0x0BA6 => mat(self.modelview.last().unwrap_or(&IDENTITY)),
            0x0BA7 => mat(self.projection.last().unwrap_or(&IDENTITY)),
            0x0BA8 => mat(self.texture.get(&a.active_unit).and_then(|s| s.last()).unwrap_or(&IDENTITY)),
            0x80B1 => mat(&IDENTITY),                       // GL_COLOR_MATRIX
            0x0BA2 => Some(a.viewport.iter().map(|&v| f64::from(v)).collect()),
            0x0C10 => Some(a.scissor.iter().map(|&v| f64::from(v)).collect()),
            0x0B70 => Some(a.depth_range.to_vec()),
            0x0C22 => Some(a.clear_color.iter().map(|&v| f64::from(v)).collect()),
            0x0B00 => Some(a.color.iter().map(|&v| f64::from(v)).collect()),
            0x0C23 => Some(a.color_mask.iter().map(|&v| f64::from(u8::from(v))).collect()),
            0x0B72 => one(f64::from(u8::from(a.depth_mask))),
            0x0B73 => one(a.clear_depth),
            0x0B74 => one(f64::from(a.depth_func)),
            0x0BC1 => one(f64::from(a.alpha_func)),
            0x0BC2 => one(f64::from(a.alpha_ref)),
            0x0BE1 | 0x80C9 => one(f64::from(a.blend[0])),  // GL_BLEND_SRC(_RGB)
            0x0BE0 | 0x80C8 => one(f64::from(a.blend[1])),  // GL_BLEND_DST(_RGB)
            0x80CB => one(f64::from(a.blend[2])),
            0x80CA => one(f64::from(a.blend[3])),
            0x8009 => one(f64::from(a.blend_eq[0])),
            0x883D => one(f64::from(a.blend_eq[1])),
            0x8005 => Some(a.blend_color.iter().map(|&v| f64::from(v)).collect()),
            0x0BF0 => one(f64::from(a.logic_op)),
            0x0B45 => one(f64::from(a.cull_mode)),
            0x0B46 => one(f64::from(a.front_face)),
            0x0B54 => one(f64::from(a.shade_model)),
            0x0B40 => Some(a.polygon_mode.iter().map(|&v| f64::from(v)).collect()),
            0x8038 => one(f64::from(a.polygon_offset[0])),
            0x2A00 => one(f64::from(a.polygon_offset[1])),
            0x0B21 => one(f64::from(a.line_width)),
            0x0B11 => one(f64::from(a.point_size)),
            0x0B65 => one(f64::from(a.fog_mode)),
            0x0B62 => one(f64::from(a.fog[0])),
            0x0B63 => one(f64::from(a.fog[1])),
            0x0B64 => one(f64::from(a.fog[2])),
            0x0B66 => Some(a.fog_color.iter().map(|&v| f64::from(v)).collect()),
            // Pixel transfer scales are 1 and biases 0 (never changed here).
            0x0D14 | 0x0D18 | 0x0D1A | 0x0D1C | 0x0D1E | 0x801C..=0x801F | 0x80B4..=0x80B7 => one(1.0),
            0x0B53 => Some(a.light_model_ambient.iter().map(|&v| f64::from(v)).collect()),
            0x0B03 => Some(a.tex_coords.get(&a.active_unit).unwrap_or(&[0.0, 0.0, 0.0, 1.0]).iter().map(|&v| f64::from(v)).collect()),
            // Stencil, front then back: func, ref, value mask, write mask, fail, depth-fail, pass.
            0x0B92 => one(f64::from(a.stencil[0][0])),
            0x0B97 => one(f64::from(a.stencil[0][1])),
            0x0B93 => one(f64::from(a.stencil[0][2])),
            0x0B98 => one(f64::from(a.stencil[0][3])),
            0x0B94 => one(f64::from(a.stencil[0][4])),
            0x0B95 => one(f64::from(a.stencil[0][5])),
            0x0B96 => one(f64::from(a.stencil[0][6])),
            0x8800 => one(f64::from(a.stencil[1][0])),
            0x8CA3 => one(f64::from(a.stencil[1][1])),
            0x8CA4 => one(f64::from(a.stencil[1][2])),
            0x8CA5 => one(f64::from(a.stencil[1][3])),
            0x8801 => one(f64::from(a.stencil[1][4])),
            0x8802 => one(f64::from(a.stencil[1][5])),
            0x8803 => one(f64::from(a.stencil[1][6])),
            0x0CF0..=0x0CF5 | 0x0D00..=0x0D05 | 0x806B..=0x806E => one(f64::from(self.pixel(pname))),
            _ => {
                if let Some(target) = texture_target_for_binding(pname) {
                    return one(f64::from(self.bound_texture(target)));
                }
                // Enable caps are legal pnames too (0/1 answers).
                let key = cap_key(pname, a.active_unit);
                if a.enables.contains(&key) { one(1.0) } else { None }
            }
        }
    }
}

fn mul(a: &Mat, b: &Mat) -> Mat {
    let mut out = [0.0f32; 16];
    for col in 0..4 {
        for row in 0..4 {
            out[col * 4 + row] = (0..4).map(|k| a[k * 4 + row] * b[col * 4 + k]).sum();
        }
    }
    out
}

fn rotation(angle_deg: f32, x: f32, y: f32, z: f32) -> Mat {
    let len = (x * x + y * y + z * z).sqrt();
    if len == 0.0 {
        return IDENTITY;
    }
    let (x, y, z) = (x / len, y / len, z / len);
    let (s, c) = angle_deg.to_radians().sin_cos();
    let t = 1.0 - c;
    [
        x * x * t + c, y * x * t + z * s, x * z * t - y * s, 0.0,
        x * y * t - z * s, y * y * t + c, y * z * t + x * s, 0.0,
        x * z * t + y * s, y * z * t - x * s, z * z * t + c, 0.0,
        0.0, 0.0, 0.0, 1.0,
    ]
}

// ---- shared objects --------------------------------------------------------------

#[derive(Default)]
struct Texture {
    width: i32,
    height: i32,
    internal: i32,
    /// Level-0 RGBA8, once anything was uploaded.
    pixels: Option<Vec<u8>>,
    params: HashMap<u32, f32>,
}

#[derive(Default)]
struct Objects {
    next_name: u32,
    next_list: u32,
    textures: HashMap<u32, Texture>,
    buffers: HashMap<u32, Vec<u8>>,
    lists: HashSet<u32>,
    shader_types: HashMap<u32, u32>,
    uniforms: HashMap<(u32, String), i32>,
    proxy: (i32, i32),
}

impl Objects {
    fn name(&mut self) -> u32 {
        self.next_name += 1;
        self.next_name
    }
}

static OBJECTS: LazyLock<Mutex<Objects>> = LazyLock::new(Default::default);

fn bound_buffer(target: u32) -> u32 {
    with(|c| c.buffers.get(&target).copied().unwrap_or(0))
}

// ---- pixel formats ----------------------------------------------------------------

/// Bytes per pixel for a supported `(format, type)`.
fn pixel_size(format: u32, ty: u32) -> Option<usize> {
    Some(match (format, ty) {
        (0x1908 | 0x80E1, 0x1401 | 0x8367 | 0x8035) => 4, // RGBA/BGRA ubyte or packed 8888
        (0x1907 | 0x80E0, 0x1401) => 3,                   // RGB/BGR
        (0x190A | 0x8227, 0x1401) => 2,                   // luminance-alpha / RG
        (0x1906 | 0x1909 | 0x1903, 0x1401) => 1,          // alpha / luminance / red
        _ => return None,
    })
}

/// One source pixel as RGBA8 (little-endian packed types).
fn to_rgba(format: u32, ty: u32, p: &[u8]) -> [u8; 4] {
    match (format, ty) {
        (0x1908, 0x8035) => [p[3], p[2], p[1], p[0]],
        (0x1908, _) => [p[0], p[1], p[2], p[3]],
        (0x80E1, 0x8035) => [p[1], p[2], p[3], p[0]],
        (0x80E1, _) => [p[2], p[1], p[0], p[3]],
        (0x1907, _) => [p[0], p[1], p[2], 255],
        (0x80E0, _) => [p[2], p[1], p[0], 255],
        (0x190A, _) => [p[0], p[0], p[0], p[1]],
        (0x8227, _) => [p[0], p[1], 0, 255],
        (0x1906, _) => [0, 0, 0, p[0]],
        (0x1909, _) => [p[0], p[0], p[0], 255],
        _ => [p[0], 0, 0, 255],
    }
}

/// An RGBA8 pixel in a supported readback `(format, type)`.
fn from_rgba(format: u32, ty: u32, c: [u8; 4], out: &mut [u8]) {
    let bytes: [u8; 4] = match (format, ty) {
        (0x1908, 0x8035) => [c[3], c[2], c[1], c[0]],
        (0x80E1, 0x8035) => [c[3], c[0], c[1], c[2]],
        (0x80E1, _) => [c[2], c[1], c[0], c[3]],
        (0x1907, _) => [c[0], c[1], c[2], 0],
        (0x80E0, _) => [c[2], c[1], c[0], 0],
        (0x190A, _) => [c[0], c[3], 0, 0],
        (0x8227, _) => [c[0], c[1], 0, 0],
        (0x1906, _) => [c[3], 0, 0, 0],
        (0x1909 | 0x1903, _) => [c[0], 0, 0, 0],
        _ => c,
    };
    out.copy_from_slice(&bytes[..out.len()]);
}

/// Row layout of client memory under the current pack/unpack parameters:
/// `(first pixel offset, row stride)`.
fn layout(width: i32, bpp: usize, row_length: i32, skip_rows: i32, skip_pixels: i32, alignment: i32) -> (usize, usize) {
    let pixels_per_row = if row_length > 0 { row_length } else { width }.max(0) as usize;
    let align = alignment.max(1) as usize;
    let stride = (pixels_per_row * bpp).div_ceil(align) * align;
    (skip_rows.max(0) as usize * stride + skip_pixels.max(0) as usize * bpp, stride)
}

/// Resolves client memory or, with a pixel buffer bound to `target`, an offset into it.
/// # Safety
/// `data` must be valid for the transfer it describes when no buffer is bound.
unsafe fn client_bytes<R>(target: u32, data: *const c_void, len: usize, f: impl FnOnce(Option<&[u8]>) -> R) -> R {
    let buffer = bound_buffer(target);
    if buffer != 0 {
        let objects = lock(&OBJECTS);
        let slice = objects.buffers.get(&buffer).and_then(|b| b.get(data as usize..data as usize + len));
        return f(slice);
    }
    if data.is_null() {
        return f(None);
    }
    // SAFETY: the caller hands GL a pointer covering this transfer.
    f(Some(unsafe { std::slice::from_raw_parts(data.cast::<u8>(), len) }))
}

/// Unpacks a `width x height` client image into RGBA8 rows, or `None` if absent/unsupported.
/// # Safety
/// See [`client_bytes`].
unsafe fn unpack(width: i32, height: i32, format: u32, ty: u32, data: *const c_void) -> Option<Vec<u8>> {
    let bpp = pixel_size(format, ty)?;
    if width <= 0 || height <= 0 {
        return None;
    }
    let (row_length, skip_rows, skip_pixels, alignment) =
        with(|c| (c.pixel(0x0CF2), c.pixel(0x0CF3), c.pixel(0x0CF4), c.pixel(0x0CF5)));
    let (start, stride) = layout(width, bpp, row_length, skip_rows, skip_pixels, alignment);
    let (w, h) = (width as usize, height as usize);
    let len = start + stride * (h - 1) + w * bpp;
    // SAFETY: forwarded caller contract.
    unsafe {
        client_bytes(0x88EC, data, len, |src| {
            let src = src?;
            let mut out = vec![0u8; w * h * 4];
            for y in 0..h {
                let row = &src[start + y * stride..];
                for x in 0..w {
                    let px = to_rgba(format, ty, &row[x * bpp..x * bpp + bpp]);
                    out[(y * w + x) * 4..(y * w + x) * 4 + 4].copy_from_slice(&px);
                }
            }
            Some(out)
        })
    }
}

// ---- entry points -------------------------------------------------------------------

/// The shared body of every entry point without its own: returns 0.
unsafe extern "system" fn noop() -> usize {
    0
}

unsafe extern "system" fn get_error() -> u32 {
    0
}

unsafe extern "system" fn get_string(name: u32) -> *const u8 {
    let s: &CStr = match name {
        0x1F00 => c"Rust Vulkan",
        0x1F01 => c"Rust Vulkan (GL-less)",
        0x1F02 => c"4.6.0 Compatibility Profile Context (Rust Vulkan GL-less)",
        0x8B8C => c"4.60",
        0x1F03 => EXTENSION_STRING.as_c_str(),
        _ => return std::ptr::null(),
    };
    s.as_ptr().cast()
}

unsafe extern "system" fn get_stringi(name: u32, index: u32) -> *const u8 {
    match (name, EXTENSIONS.get(index as usize)) {
        (0x1F03, Some(ext)) => ext.as_ptr().cast(),
        _ => std::ptr::null(),
    }
}

/// Writes a `glGet*` answer: every value of a vector pname, else one zero.
/// # Safety
/// `out` must hold as many values as the pname has.
unsafe fn write_get<T: Copy>(pname: u32, out: *mut T, convert: impl Fn(f64) -> T) {
    if out.is_null() {
        return;
    }
    let values = with(|c| c.get(pname)).unwrap_or_else(|| vec![0.0]);
    for (i, v) in values.into_iter().enumerate() {
        // SAFETY: caller contract — GL writes the pname's full arity.
        unsafe { out.add(i).write(convert(v)) };
    }
}

unsafe extern "system" fn get_integerv(pname: u32, out: *mut i32) {
    unsafe { write_get(pname, out, |v| v as i32) }
}

unsafe extern "system" fn get_integer64v(pname: u32, out: *mut i64) {
    unsafe { write_get(pname, out, |v| v as i64) }
}

unsafe extern "system" fn get_floatv(pname: u32, out: *mut f32) {
    unsafe { write_get(pname, out, |v| v as f32) }
}

unsafe extern "system" fn get_doublev(pname: u32, out: *mut f64) {
    unsafe { write_get(pname, out, |v| v) }
}

unsafe extern "system" fn get_booleanv(pname: u32, out: *mut u8) {
    unsafe { write_get(pname, out, |v| u8::from(v != 0.0)) }
}

unsafe extern "system" fn is_enabled(cap: u32) -> u8 {
    with(|c| u8::from(c.attrib.enables.contains(&cap_key(cap, c.attrib.active_unit))))
}

unsafe extern "system" fn enable(cap: u32) {
    with(|c| {
        let key = cap_key(cap, c.attrib.active_unit);
        c.attrib.enables.insert(key);
        if let Some(b) = blk(c) {
            pack_state(b, &c.attrib);
            bump(b, false);
        }
    });
}

unsafe extern "system" fn disable(cap: u32) {
    with(|c| {
        let key = cap_key(cap, c.attrib.active_unit);
        c.attrib.enables.remove(&key);
        if let Some(b) = blk(c) {
            pack_state(b, &c.attrib);
            bump(b, false);
        }
    });
}

unsafe extern "system" fn active_texture(texture: u32) {
    with(|c| {
        c.attrib.active_unit = texture.saturating_sub(0x84C0);
        if let Some(b) = blk(c) {
            b.active_unit = c.attrib.active_unit as i32;
            bump(b, true);
        }
    });
}

unsafe extern "system" fn client_active_texture(texture: u32) {
    with(|c| c.client_unit = texture.saturating_sub(0x84C0));
}

unsafe extern "system" fn bind_texture(target: u32, id: u32) {
    with(|c| {
        let unit = c.attrib.active_unit;
        c.attrib.textures.insert((unit, target), id);
        if target == 0x0DE1 && unit < 4 {
            if let Some(b) = blk(c) {
                b.bound_tex[unit as usize] = id as i32;
                bump(b, true);
            }
        }
    });
    if id != 0 {
        lock(&OBJECTS).textures.entry(id).or_default();
    }
}

unsafe extern "system" fn bind_buffer(target: u32, id: u32) {
    with(|c| {
        c.buffers.insert(target, id);
        let slot = match target {
            0x8892 => 0, // GL_ARRAY_BUFFER
            0x8893 => 1, // GL_ELEMENT_ARRAY_BUFFER
            _ => return,
        };
        if let Some(b) = blk(c) {
            if slot == 0 { b.bound_array = id as i32 } else { b.bound_element = id as i32 }
            bump(b, true);
        }
    });
}

unsafe extern "system" fn bind_framebuffer(target: u32, id: u32) {
    with(|c| {
        match target {
            0x8CA8 => c.read_fbo = id,
            0x8CA9 => c.draw_fbo = id,
            _ => (c.read_fbo, c.draw_fbo) = (id, id),
        }
        if let Some(b) = blk(c) {
            (b.read_fbo, b.draw_fbo) = (c.read_fbo as i32, c.draw_fbo as i32);
            bump(b, true);
        }
    });
}

unsafe extern "system" fn delete_framebuffers(n: i32, ids: *const u32) {
    if ids.is_null() || n <= 0 {
        return;
    }
    // SAFETY: GL's delete functions read n names.
    let ids = unsafe { std::slice::from_raw_parts(ids, n as usize) };
    with(|c| {
        let changed = ids.contains(&c.draw_fbo) || ids.contains(&c.read_fbo);
        if ids.contains(&c.draw_fbo) {
            c.draw_fbo = 0;
        }
        if ids.contains(&c.read_fbo) {
            c.read_fbo = 0;
        }
        if changed {
            if let Some(b) = blk(c) {
                (b.read_fbo, b.draw_fbo) = (c.read_fbo as i32, c.draw_fbo as i32);
                bump(b, true);
            }
        }
    });
}

unsafe extern "system" fn bind_renderbuffer(_target: u32, id: u32) {
    with(|c| c.renderbuffer = id);
}

unsafe extern "system" fn use_program(id: u32) {
    with(|c| {
        c.program = id;
        if let Some(b) = blk(c) {
            b.program = id as i32;
            bump(b, true);
        }
    });
}

unsafe extern "system" fn bind_vertex_array(id: u32) {
    with(|c| c.vertex_array = id);
}

unsafe extern "system" fn blend_func(src: u32, dst: u32) {
    with(|c| {
        c.attrib.blend = [src, dst, src, dst];
        if let Some(b) = blk(c) { pack_state(b, &c.attrib); bump(b, false); }
    });
}

unsafe extern "system" fn blend_func_separate(sr: u32, dr: u32, sa: u32, da: u32) {
    with(|c| {
        c.attrib.blend = [sr, dr, sa, da];
        if let Some(b) = blk(c) { pack_state(b, &c.attrib); bump(b, false); }
    });
}

unsafe extern "system" fn blend_equation(mode: u32) {
    with(|c| {
        c.attrib.blend_eq = [mode, mode];
        if let Some(b) = blk(c) { pack_state(b, &c.attrib); bump(b, false); }
    });
}

unsafe extern "system" fn blend_equation_separate(rgb: u32, alpha: u32) {
    with(|c| {
        c.attrib.blend_eq = [rgb, alpha];
        if let Some(b) = blk(c) { pack_state(b, &c.attrib); bump(b, false); }
    });
}

unsafe extern "system" fn blend_color(r: f32, g: f32, b: f32, a: f32) {
    with(|c| {
        c.attrib.blend_color = [r, g, b, a];
        if let Some(b) = blk(c) { pack_state(b, &c.attrib); bump(b, true); }
    });
}

unsafe extern "system" fn depth_func(func: u32) {
    with(|c| {
        c.attrib.depth_func = func;
        if let Some(b) = blk(c) { pack_state(b, &c.attrib); bump(b, false); }
    });
}

unsafe extern "system" fn depth_mask(flag: u8) {
    with(|c| {
        c.attrib.depth_mask = flag != 0;
        if let Some(b) = blk(c) { pack_state(b, &c.attrib); bump(b, false); }
    });
}

unsafe extern "system" fn color_mask(r: u8, g: u8, b: u8, a: u8) {
    with(|c| {
        c.attrib.color_mask = [r != 0, g != 0, b != 0, a != 0];
        if let Some(b) = blk(c) { pack_state(b, &c.attrib); bump(b, false); }
    });
}

unsafe extern "system" fn alpha_func(func: u32, reference: f32) {
    with(|c| {
        (c.attrib.alpha_func, c.attrib.alpha_ref) = (func, reference);
        if let Some(b) = blk(c) { pack_state(b, &c.attrib); bump(b, false); }
    });
}

unsafe extern "system" fn cull_face(mode: u32) {
    with(|c| {
        c.attrib.cull_mode = mode;
        if let Some(b) = blk(c) { pack_state(b, &c.attrib); bump(b, false); }
    });
}

unsafe extern "system" fn front_face(mode: u32) {
    with(|c| {
        c.attrib.front_face = mode;
        if let Some(b) = blk(c) { pack_state(b, &c.attrib); bump(b, false); }
    });
}

unsafe extern "system" fn shade_model(mode: u32) {
    with(|c| {
        c.attrib.shade_model = mode;
        if let Some(b) = blk(c) {
            b.shade_model = mode as i32;
            bump(b, true);
        }
    });
}

unsafe extern "system" fn logic_op(op: u32) {
    with(|c| {
        c.attrib.logic_op = op;
        if let Some(b) = blk(c) { pack_state(b, &c.attrib); bump(b, false); }
    });
}

unsafe extern "system" fn polygon_mode(face: u32, mode: u32) {
    with(|c| match face {
        0x0404 => c.attrib.polygon_mode[0] = mode,
        0x0405 => c.attrib.polygon_mode[1] = mode,
        _ => c.attrib.polygon_mode = [mode, mode],
    });
}

unsafe extern "system" fn polygon_offset(factor: f32, units: f32) {
    with(|c| {
        c.attrib.polygon_offset = [factor, units];
        if let Some(b) = blk(c) { pack_state(b, &c.attrib); bump(b, true); }
    });
}

unsafe extern "system" fn line_width(width: f32) {
    with(|c| c.attrib.line_width = width);
}

unsafe extern "system" fn point_size(size: f32) {
    with(|c| c.attrib.point_size = size);
}

unsafe extern "system" fn viewport(x: i32, y: i32, w: i32, h: i32) {
    with(|c| {
        c.attrib.viewport = [x, y, w, h];
        if let Some(b) = blk(c) {
            b.viewport = c.attrib.viewport;
            bump(b, true);
        }
    });
}

unsafe extern "system" fn scissor(x: i32, y: i32, w: i32, h: i32) {
    with(|c| {
        c.attrib.scissor = [x, y, w, h];
        if let Some(b) = blk(c) {
            b.scissor_box = c.attrib.scissor;
            bump(b, true);
        }
    });
}

unsafe extern "system" fn depth_range(near: f64, far: f64) {
    with(|c| {
        c.attrib.depth_range = [near, far];
        if let Some(b) = blk(c) {
            b.depth_range = [near as f32, far as f32];
            bump(b, true);
        }
    });
}

unsafe extern "system" fn clear_color(r: f32, g: f32, b: f32, a: f32) {
    with(|c| c.attrib.clear_color = [r, g, b, a]);
}

unsafe extern "system" fn clear_depth(depth: f64) {
    with(|c| c.attrib.clear_depth = depth);
}

unsafe extern "system" fn color4f(r: f32, g: f32, b: f32, a: f32) {
    with(|c| c.attrib.color = [r, g, b, a]);
}

unsafe extern "system" fn color3f(r: f32, g: f32, b: f32) {
    with(|c| c.attrib.color = [r, g, b, 1.0]);
}

unsafe extern "system" fn color4ub(r: u8, g: u8, b: u8, a: u8) {
    with(|c| c.attrib.color = [r, g, b, a].map(|v| f32::from(v) / 255.0));
}

unsafe extern "system" fn fogf(pname: u32, value: f32) {
    with(|c| match pname {
        0x0B62 => c.attrib.fog[0] = value,
        0x0B63 => c.attrib.fog[1] = value,
        0x0B64 => c.attrib.fog[2] = value,
        0x0B65 => c.attrib.fog_mode = value as u32,
        _ => {}
    });
}

unsafe extern "system" fn fogi(pname: u32, value: i32) {
    unsafe { fogf(pname, value as f32) }
}

unsafe extern "system" fn fogfv(pname: u32, values: *const f32) {
    if values.is_null() {
        return;
    }
    if pname == 0x0B66 {
        // SAFETY: GL_FOG_COLOR takes four floats.
        let color = unsafe { std::slice::from_raw_parts(values, 4) };
        with(|c| c.attrib.fog_color.copy_from_slice(color));
    } else {
        // SAFETY: every other fog pname takes one value.
        unsafe { fogf(pname, *values) }
    }
}

unsafe extern "system" fn pixel_storei(pname: u32, value: i32) {
    with(|c| c.pixel_store.insert(pname, value));
}

unsafe extern "system" fn pixel_storef(pname: u32, value: f32) {
    unsafe { pixel_storei(pname, value as i32) }
}

unsafe extern "system" fn matrix_mode(mode: u32) {
    with(|c| {
        c.attrib.matrix_mode = mode;
        if let Some(b) = blk(c) {
            b.matrix_mode = mode as i32;
            b.version += 1; // mode switches bump version only, like GlMirror
        }
    });
}

unsafe extern "system" fn load_identity() {
    with(|c| {
        *c.top() = IDENTITY;
        if let Some(b) = blk(c) {
            pub_matrix_top(b, c);
            bump_matrix(b, c);
        }
    });
}

unsafe extern "system" fn push_matrix() {
    with(|c| {
        let top = *c.top();
        c.stack().push(top);
        if let Some(b) = blk(c) {
            bump_matrix(b, c);
        }
    });
}

unsafe extern "system" fn pop_matrix() {
    with(|c| {
        let stack = c.stack();
        let underflow = stack.len() <= 1;
        if !underflow {
            stack.pop();
        }
        if let Some(b) = blk(c) {
            if underflow {
                b.stack_underflow = 1;
            }
            pub_matrix_top(b, c);
            bump_matrix(b, c);
        }
    });
}

unsafe fn read_mat<T: Copy + Into<f64>>(m: *const T) -> Option<Mat> {
    if m.is_null() {
        return None;
    }
    // SAFETY: matrix entry points take 16 values.
    let src = unsafe { std::slice::from_raw_parts(m, 16) };
    Some(std::array::from_fn(|i| src[i].into() as f32))
}

/// Shared publish for the matrix mutators below: update the current mode's
/// top slot and apply the mirror's version bump.
#[inline]
fn pub_matrix_op(c: &mut Ctx) {
    if let Some(b) = blk(c) {
        pub_matrix_top(b, c);
        bump_matrix(b, c);
    }
}

unsafe extern "system" fn load_matrixf(m: *const f32) {
    if let Some(m) = unsafe { read_mat(m) } {
        with(|c| { *c.top() = m; pub_matrix_op(c); });
    }
}

unsafe extern "system" fn load_matrixd(m: *const f64) {
    if let Some(m) = unsafe { read_mat(m) } {
        with(|c| { *c.top() = m; pub_matrix_op(c); });
    }
}

unsafe extern "system" fn mult_matrixf(m: *const f32) {
    if let Some(m) = unsafe { read_mat(m) } {
        with(|c| { c.mult(&m); pub_matrix_op(c); });
    }
}

unsafe extern "system" fn mult_matrixd(m: *const f64) {
    if let Some(m) = unsafe { read_mat(m) } {
        with(|c| { c.mult(&m); pub_matrix_op(c); });
    }
}

fn translation(x: f32, y: f32, z: f32) -> Mat {
    let mut m = IDENTITY;
    m[12..15].copy_from_slice(&[x, y, z]);
    m
}

fn scaling(x: f32, y: f32, z: f32) -> Mat {
    let mut m = IDENTITY;
    (m[0], m[5], m[10]) = (x, y, z);
    m
}

unsafe extern "system" fn translatef(x: f32, y: f32, z: f32) {
    with(|c| { c.mult(&translation(x, y, z)); pub_matrix_op(c); });
}

unsafe extern "system" fn translated(x: f64, y: f64, z: f64) {
    with(|c| { c.mult(&translation(x as f32, y as f32, z as f32)); pub_matrix_op(c); });
}

unsafe extern "system" fn scalef(x: f32, y: f32, z: f32) {
    with(|c| { c.mult(&scaling(x, y, z)); pub_matrix_op(c); });
}

unsafe extern "system" fn scaled(x: f64, y: f64, z: f64) {
    with(|c| { c.mult(&scaling(x as f32, y as f32, z as f32)); pub_matrix_op(c); });
}

unsafe extern "system" fn rotatef(angle: f32, x: f32, y: f32, z: f32) {
    with(|c| { c.mult(&rotation(angle, x, y, z)); pub_matrix_op(c); });
}

unsafe extern "system" fn rotated(angle: f64, x: f64, y: f64, z: f64) {
    with(|c| { c.mult(&rotation(angle as f32, x as f32, y as f32, z as f32)); pub_matrix_op(c); });
}

unsafe extern "system" fn ortho(l: f64, r: f64, b: f64, t: f64, n: f64, f: f64) {
    let m = [
        2.0 / (r - l), 0.0, 0.0, 0.0,
        0.0, 2.0 / (t - b), 0.0, 0.0,
        0.0, 0.0, -2.0 / (f - n), 0.0,
        -(r + l) / (r - l), -(t + b) / (t - b), -(f + n) / (f - n), 1.0,
    ]
    .map(|v: f64| v as f32);
    with(|c| { c.mult(&m); pub_matrix_op(c); });
}

unsafe extern "system" fn frustum(l: f64, r: f64, b: f64, t: f64, n: f64, f: f64) {
    let m = [
        2.0 * n / (r - l), 0.0, 0.0, 0.0,
        0.0, 2.0 * n / (t - b), 0.0, 0.0,
        (r + l) / (r - l), (t + b) / (t - b), -(f + n) / (f - n), -1.0,
        0.0, 0.0, -2.0 * f * n / (f - n), 0.0,
    ]
    .map(|v: f64| v as f32);
    with(|c| { c.mult(&m); pub_matrix_op(c); });
}

unsafe extern "system" fn push_attrib(mask: u32) {
    with(|c| {
        let saved = c.attrib.clone();
        c.attrib_stack.push((mask, saved));
        if let Some(b) = blk(c) {
            bump(b, true);
        }
    });
}

unsafe extern "system" fn pop_attrib() {
    with(|c| {
        if c.attrib_stack.is_empty() {
            if let Some(b) = blk(c) {
                bump(b, true);
            }
            return;
        }
        let (mask, saved) = c.attrib_stack.pop().unwrap();
        let a = &mut c.attrib;
        let caps = |list: &[u32], a: &mut Attrib| {
            for &cap in list {
                if saved.enables.contains(&u64::from(cap)) {
                    a.enables.insert(u64::from(cap));
                } else {
                    a.enables.remove(&u64::from(cap));
                }
            }
        };
        if mask & 0x2000 != 0 {
            a.enables = saved.enables.clone(); // GL_ENABLE_BIT
        }
        if mask & 0x4000 != 0 {
            // GL_COLOR_BUFFER_BIT
            (a.alpha_func, a.alpha_ref, a.blend, a.blend_eq) = (saved.alpha_func, saved.alpha_ref, saved.blend, saved.blend_eq);
            (a.blend_color, a.color_mask, a.clear_color, a.logic_op) = (saved.blend_color, saved.color_mask, saved.clear_color, saved.logic_op);
            caps(&[0x0BC0, 0x0BE2, 0x0BD0, 0x0BF2], a);
        }
        if mask & 0x0100 != 0 {
            // GL_DEPTH_BUFFER_BIT
            (a.depth_func, a.depth_mask, a.clear_depth) = (saved.depth_func, saved.depth_mask, saved.clear_depth);
            caps(&[0x0B71], a);
        }
        if mask & 0x0008 != 0 {
            // GL_POLYGON_BIT
            (a.cull_mode, a.front_face, a.polygon_mode, a.polygon_offset) = (saved.cull_mode, saved.front_face, saved.polygon_mode, saved.polygon_offset);
            caps(&[0x0B44, 0x8037, 0x2A02, 0x2A01, 0x0B41, 0x0B42], a);
        }
        if mask & 0x0800 != 0 {
            (a.viewport, a.depth_range) = (saved.viewport, saved.depth_range); // GL_VIEWPORT_BIT
        }
        if mask & 0x0008_0000 != 0 {
            a.scissor = saved.scissor; // GL_SCISSOR_BIT
            caps(&[0x0C11], a);
        }
        if mask & 0x0080 != 0 {
            (a.fog_mode, a.fog, a.fog_color) = (saved.fog_mode, saved.fog, saved.fog_color); // GL_FOG_BIT
            caps(&[0x0B60], a);
        }
        if mask & 0x0040 != 0 {
            a.shade_model = saved.shade_model; // GL_LIGHTING_BIT
            (a.lights, a.materials, a.light_model_ambient) = (saved.lights.clone(), saved.materials.clone(), saved.light_model_ambient);
            caps(&[0x0B50, 0x0B57, 0x4000, 0x4001, 0x4002, 0x4003, 0x4004, 0x4005, 0x4006, 0x4007], a);
        }
        if mask & 0x0001 != 0 {
            (a.color, a.tex_coords) = (saved.color, saved.tex_coords.clone()); // GL_CURRENT_BIT
        }
        if mask & 0x0400 != 0 {
            a.stencil = saved.stencil; // GL_STENCIL_BUFFER_BIT
            caps(&[0x0B90], a);
        }
        if mask & 0x0004 != 0 {
            a.line_width = saved.line_width; // GL_LINE_BIT
            caps(&[0x0B20], a);
        }
        if mask & 0x0002 != 0 {
            a.point_size = saved.point_size; // GL_POINT_BIT
        }
        if mask & 0x0004_0000 != 0 {
            (a.active_unit, a.textures, a.tex_env) = (saved.active_unit, saved.textures.clone(), saved.tex_env.clone()); // GL_TEXTURE_BIT
        }
        if mask & 0x1000 != 0 {
            a.matrix_mode = saved.matrix_mode; // GL_TRANSFORM_BIT
            caps(&[0x0BA1, 0x803A, 0x3000, 0x3001, 0x3002, 0x3003, 0x3004, 0x3005], a);
        }
        if let Some(b) = blk(c) {
            pub_attrib(b, c);
            bump(b, true);
        }
    });
}

unsafe fn gen_names(n: i32, out: *mut u32) {
    if out.is_null() || n <= 0 {
        return;
    }
    let mut objects = lock(&OBJECTS);
    for i in 0..n as usize {
        // SAFETY: GL's gen functions write n names.
        unsafe { out.add(i).write(objects.name()) };
    }
}

unsafe extern "system" fn gen_names_entry(n: i32, out: *mut u32) {
    unsafe { gen_names(n, out) }
}

unsafe extern "system" fn gen_textures(n: i32, out: *mut u32) {
    unsafe { gen_names(n, out) };
    if out.is_null() || n <= 0 {
        return;
    }
    let mut objects = lock(&OBJECTS);
    for i in 0..n as usize {
        // SAFETY: just written above.
        let id = unsafe { *out.add(i) };
        objects.textures.entry(id).or_default();
    }
}

unsafe extern "system" fn delete_textures(n: i32, ids: *const u32) {
    if ids.is_null() || n <= 0 {
        return;
    }
    // SAFETY: GL's delete functions read n names.
    let ids = unsafe { std::slice::from_raw_parts(ids, n as usize) };
    let mut objects = lock(&OBJECTS);
    for id in ids {
        objects.textures.remove(id);
    }
    drop(objects);
    with(|c| {
        c.attrib.textures.retain(|_, bound| !ids.contains(bound));
        if let Some(b) = blk(c) {
            for u in 0..4 {
                b.bound_tex[u] = c.attrib.textures.get(&(u as u32, 0x0DE1)).copied().unwrap_or(0) as i32;
            }
            bump(b, true);
        }
    });
}

unsafe extern "system" fn is_texture(id: u32) -> u8 {
    u8::from(lock(&OBJECTS).textures.contains_key(&id))
}

unsafe extern "system" fn gen_buffers(n: i32, out: *mut u32) {
    unsafe { gen_names(n, out) }
}

unsafe extern "system" fn delete_buffers(n: i32, ids: *const u32) {
    if ids.is_null() || n <= 0 {
        return;
    }
    // SAFETY: GL's delete functions read n names.
    let ids = unsafe { std::slice::from_raw_parts(ids, n as usize) };
    let mut objects = lock(&OBJECTS);
    for id in ids {
        objects.buffers.remove(id);
    }
    drop(objects);
    // GL unbinds deleted names; keep the block's binding slots faithful.
    with(|c| {
        c.buffers.retain(|_, bound| !ids.contains(bound));
        if let Some(b) = blk(c) {
            b.bound_array = c.buffers.get(&0x8892).copied().unwrap_or(0) as i32;
            b.bound_element = c.buffers.get(&0x8893).copied().unwrap_or(0) as i32;
            bump(b, true);
        }
    });
}

unsafe extern "system" fn is_true(_id: u32) -> u8 {
    1
}

unsafe extern "system" fn gen_lists(range: i32) -> u32 {
    if range <= 0 {
        return 0;
    }
    let mut objects = lock(&OBJECTS);
    let first = objects.next_list + 1;
    objects.next_list += range as u32;
    objects.lists.extend(first..first + range as u32);
    first
}

unsafe extern "system" fn is_list(id: u32) -> u8 {
    u8::from(lock(&OBJECTS).lists.contains(&id))
}

unsafe extern "system" fn delete_lists(first: u32, range: i32) {
    let mut objects = lock(&OBJECTS);
    for id in first..first.saturating_add(range.max(0) as u32) {
        objects.lists.remove(&id);
    }
}

unsafe extern "system" fn create_shader(ty: u32) -> u32 {
    let mut objects = lock(&OBJECTS);
    let id = objects.name();
    objects.shader_types.insert(id, ty);
    id
}

unsafe extern "system" fn create_program() -> u32 {
    lock(&OBJECTS).name()
}

/// Compile, link and validate status are always true; logs are empty.
unsafe extern "system" fn get_object_iv(id: u32, pname: u32, out: *mut i32) {
    if out.is_null() {
        return;
    }
    let value = match pname {
        0x8B81..=0x8B83 => 1, // compile / link / validate status
        0x8B4F => lock(&OBJECTS).shader_types.get(&id).copied().unwrap_or(0) as i32,
        0x8B4E => if lock(&OBJECTS).shader_types.contains_key(&id) { 0x8B48 } else { 0x8B40 }, // object type
        _ => 0,
    };
    // SAFETY: one value for these pnames.
    unsafe { out.write(value) };
}

unsafe extern "system" fn get_object_fv(id: u32, pname: u32, out: *mut f32) {
    let mut value = 0i32;
    unsafe { get_object_iv(id, pname, &mut value) };
    if !out.is_null() {
        // SAFETY: one value for these pnames.
        unsafe { out.write(value as f32) };
    }
}

unsafe extern "system" fn get_info_log(_id: u32, max: i32, length: *mut i32, log: *mut u8) {
    if !length.is_null() {
        // SAFETY: optional length out-parameter.
        unsafe { length.write(0) };
    }
    if !log.is_null() && max > 0 {
        // SAFETY: the log buffer holds at least max bytes.
        unsafe { log.write(0) };
    }
}

unsafe extern "system" fn get_location(program: u32, name: *const c_char) -> i32 {
    if name.is_null() {
        return -1;
    }
    // SAFETY: GL names are NUL-terminated.
    let name = unsafe { CStr::from_ptr(name) }.to_string_lossy().into_owned();
    let mut objects = lock(&OBJECTS);
    let next = objects.uniforms.keys().filter(|(p, _)| *p == program).count() as i32;
    *objects.uniforms.entry((program, name)).or_insert(next)
}

unsafe extern "system" fn check_framebuffer_status(_target: u32) -> u32 {
    0x8CD5 // GL_FRAMEBUFFER_COMPLETE
}

unsafe extern "system" fn fence_sync(_condition: u32, _flags: u32) -> *const c_void {
    std::ptr::dangling() // any non-null handle; nothing to wait for
}

unsafe extern "system" fn client_wait_sync(_sync: *const c_void, _flags: u32, _timeout: u64) -> u32 {
    0x911A // GL_ALREADY_SIGNALED
}

unsafe extern "system" fn get_synciv(_sync: *const c_void, pname: u32, size: i32, length: *mut i32, values: *mut i32) {
    if !length.is_null() {
        // SAFETY: optional length out-parameter.
        unsafe { length.write(1) };
    }
    if !values.is_null() && size > 0 {
        let value = match pname {
            0x9112 => 0x9116, // GL_OBJECT_TYPE: GL_SYNC_FENCE
            0x9113 => 0x9117, // GL_SYNC_CONDITION: GL_SYNC_GPU_COMMANDS_COMPLETE
            0x9114 => 0x9119, // GL_SYNC_STATUS: GL_SIGNALED
            _ => 0,
        };
        // SAFETY: values holds at least `size` entries.
        unsafe { values.write(value) };
    }
}

/// Query results are available at once and report one sample: content is "visible".
unsafe extern "system" fn get_query_objectiv(_id: u32, _pname: u32, out: *mut i32) {
    if !out.is_null() {
        // SAFETY: one value.
        unsafe { out.write(1) };
    }
}

unsafe extern "system" fn get_query_object64v(_id: u32, _pname: u32, out: *mut i64) {
    if !out.is_null() {
        // SAFETY: one value.
        unsafe { out.write(1) };
    }
}

unsafe extern "system" fn buffer_data(target: u32, size: isize, data: *const c_void, _usage: u32) {
    let id = bound_buffer(target);
    if id == 0 || size < 0 {
        return;
    }
    let bytes = if data.is_null() {
        vec![0u8; size as usize]
    } else {
        // SAFETY: data covers `size` bytes.
        unsafe { std::slice::from_raw_parts(data.cast::<u8>(), size as usize) }.to_vec()
    };
    lock(&OBJECTS).buffers.insert(id, bytes);
    with(|c| {
        if let Some(b) = blk(c) {
            bump(b, true);
        }
    });
}

unsafe extern "system" fn buffer_storage(target: u32, size: isize, data: *const c_void, _flags: u32) {
    unsafe { buffer_data(target, size, data, 0) }
}

unsafe extern "system" fn buffer_sub_data(target: u32, offset: isize, size: isize, data: *const c_void) {
    let id = bound_buffer(target);
    if id == 0 || data.is_null() || offset < 0 || size <= 0 {
        return;
    }
    let mut objects = lock(&OBJECTS);
    if let Some(dst) = objects.buffers.get_mut(&id).and_then(|b| b.get_mut(offset as usize..(offset + size) as usize)) {
        // SAFETY: data covers `size` bytes.
        dst.copy_from_slice(unsafe { std::slice::from_raw_parts(data.cast::<u8>(), size as usize) });
    }
    drop(objects);
    with(|c| {
        if let Some(b) = blk(c) {
            bump(b, true);
        }
    });
}

unsafe extern "system" fn get_buffer_sub_data(target: u32, offset: isize, size: isize, out: *mut c_void) {
    let id = bound_buffer(target);
    if id == 0 || out.is_null() || offset < 0 || size <= 0 {
        return;
    }
    let objects = lock(&OBJECTS);
    if let Some(src) = objects.buffers.get(&id).and_then(|b| b.get(offset as usize..(offset + size) as usize)) {
        // SAFETY: out holds `size` bytes.
        unsafe { std::ptr::copy_nonoverlapping(src.as_ptr(), out.cast::<u8>(), src.len()) };
    }
}

/// The buffer's own storage: it isn't reallocated until the next `glBufferData`.
unsafe extern "system" fn map_buffer_range(target: u32, offset: isize, _length: isize, _access: u32) -> *mut c_void {
    let id = bound_buffer(target);
    let mut objects = lock(&OBJECTS);
    match objects.buffers.get_mut(&id) {
        Some(b) if offset >= 0 && (offset as usize) <= b.len() => b[offset as usize..].as_mut_ptr().cast(),
        _ => std::ptr::null_mut(),
    }
}

unsafe extern "system" fn map_buffer(target: u32, access: u32) -> *mut c_void {
    unsafe { map_buffer_range(target, 0, 0, access) }
}

unsafe extern "system" fn unmap_buffer(_target: u32) -> u8 {
    1
}

unsafe extern "system" fn get_buffer_parameteriv(target: u32, pname: u32, out: *mut i32) {
    if out.is_null() {
        return;
    }
    let id = bound_buffer(target);
    let value = match pname {
        0x8764 => lock(&OBJECTS).buffers.get(&id).map_or(0, Vec::len) as i32, // GL_BUFFER_SIZE
        0x8765 => 0x88E4,                                                       // GL_BUFFER_USAGE: STATIC_DRAW
        _ => 0,
    };
    // SAFETY: one value.
    unsafe { out.write(value) };
}

unsafe extern "system" fn tex_image_2d(
    target: u32, level: i32, internal: i32, width: i32, height: i32, _border: i32, format: u32, ty: u32, data: *const c_void,
) {
    if target == 0x8064 {
        // GL_PROXY_TEXTURE_2D: answers whether the size would fit.
        let fits = (1..=MAX_TEXTURE_SIZE).contains(&width) && (1..=MAX_TEXTURE_SIZE).contains(&height);
        lock(&OBJECTS).proxy = if fits { (width, height) } else { (0, 0) };
        return;
    }
    if target != 0x0DE1 || level != 0 {
        return;
    }
    let id = with(|c| c.bound_texture(target));
    // SAFETY: GL's own contract for the client pointer.
    let pixels = unsafe { unpack(width, height, format, ty, data) };
    let mut objects = lock(&OBJECTS);
    let tex = objects.textures.entry(id).or_default();
    (tex.width, tex.height, tex.internal) = (width, height, internal);
    tex.pixels = pixels;
}

unsafe extern "system" fn tex_sub_image_2d(
    target: u32, level: i32, x: i32, y: i32, width: i32, height: i32, format: u32, ty: u32, data: *const c_void,
) {
    if target != 0x0DE1 || level != 0 || x < 0 || y < 0 {
        return;
    }
    let id = with(|c| c.bound_texture(target));
    // SAFETY: GL's own contract for the client pointer.
    let Some(src) = (unsafe { unpack(width, height, format, ty, data) }) else {
        return;
    };
    let mut objects = lock(&OBJECTS);
    let Some(tex) = objects.textures.get_mut(&id) else {
        return;
    };
    let (tw, th) = (tex.width.max(0) as usize, tex.height.max(0) as usize);
    let dst = tex.pixels.get_or_insert_with(|| vec![0u8; tw * th * 4]);
    let (x, y, w) = (x as usize, y as usize, width as usize);
    for row in 0..height as usize {
        if y + row >= th || x >= tw {
            break;
        }
        let n = w.min(tw - x) * 4;
        let at = ((y + row) * tw + x) * 4;
        dst[at..at + n].copy_from_slice(&src[row * w * 4..row * w * 4 + n]);
    }
}

unsafe extern "system" fn get_tex_image(target: u32, level: i32, format: u32, ty: u32, out: *mut c_void) {
    let Some(bpp) = pixel_size(format, ty) else {
        return;
    };
    if target != 0x0DE1 || level != 0 {
        return;
    }
    let id = with(|c| c.bound_texture(target));
    let (row_length, skip_rows, skip_pixels, alignment, pack_buffer) =
        with(|c| (c.pixel(0x0D02), c.pixel(0x0D03), c.pixel(0x0D04), c.pixel(0x0D05), c.buffers.get(&0x88EB).copied().unwrap_or(0)));
    let mut objects = lock(&OBJECTS);
    let Some(tex) = objects.textures.get(&id) else {
        return;
    };
    let (w, h) = (tex.width.max(0) as usize, tex.height.max(0) as usize);
    if w == 0 || h == 0 {
        return;
    }
    let (start, stride) = layout(w as i32, bpp, row_length, skip_rows, skip_pixels, alignment);
    let len = start + stride * (h - 1) + w * bpp;
    let pixels = tex.pixels.clone();
    let mut image = vec![0u8; len];
    for y in 0..h {
        for x in 0..w {
            let c = pixels.as_ref().map_or([0; 4], |p| p[(y * w + x) * 4..(y * w + x) * 4 + 4].try_into().unwrap_or([0; 4]));
            let at = start + y * stride + x * bpp;
            from_rgba(format, ty, c, &mut image[at..at + bpp]);
        }
    }
    if pack_buffer != 0 {
        let offset = out as usize;
        if let Some(dst) = objects.buffers.get_mut(&pack_buffer).and_then(|b| b.get_mut(offset..offset + len)) {
            dst.copy_from_slice(&image);
        }
    } else if !out.is_null() {
        // SAFETY: the caller's buffer covers the packed image.
        unsafe { std::ptr::copy_nonoverlapping(image.as_ptr(), out.cast::<u8>(), len) };
    }
}

/// There is no framebuffer to read: transparent black, in the requested layout.
unsafe extern "system" fn read_pixels(_x: i32, _y: i32, width: i32, height: i32, format: u32, ty: u32, out: *mut c_void) {
    let bpp = pixel_size(format, ty).unwrap_or(4);
    if out.is_null() || width <= 0 || height <= 0 || bound_buffer(0x88EB) != 0 {
        return;
    }
    let (row_length, skip_rows, skip_pixels, alignment) = with(|c| (c.pixel(0x0D02), c.pixel(0x0D03), c.pixel(0x0D04), c.pixel(0x0D05)));
    let (start, stride) = layout(width, bpp, row_length, skip_rows, skip_pixels, alignment);
    for y in 0..height as usize {
        // SAFETY: the caller's buffer covers the packed image.
        unsafe { std::ptr::write_bytes(out.cast::<u8>().add(start + y * stride), 0, width as usize * bpp) };
    }
}

unsafe extern "system" fn get_tex_level_parameteriv(target: u32, level: i32, pname: u32, out: *mut i32) {
    if out.is_null() {
        return;
    }
    let objects = lock(&OBJECTS);
    let (w, h, internal) = if target == 0x8064 {
        (objects.proxy.0, objects.proxy.1, 0x8058)
    } else {
        let id = with(|c| c.bound_texture(target));
        objects.textures.get(&id).map_or((0, 0, 0), |t| (t.width, t.height, t.internal))
    };
    let shift = level.clamp(0, 31);
    let depth = matches!(internal, 0x1902 | 0x81A5..=0x81A7 | 0x8CAC | 0x88F0);
    let value = match pname {
        0x1000 => (w >> shift).max(i32::from(w > 0)), // GL_TEXTURE_WIDTH
        0x1001 => (h >> shift).max(i32::from(h > 0)), // GL_TEXTURE_HEIGHT
        0x1003 => internal,                            // GL_TEXTURE_INTERNAL_FORMAT
        0x805C..=0x805E => if depth || w == 0 { 0 } else { 8 }, // red/green/blue size
        0x805F => if depth || w == 0 || matches!(internal, 0x1907 | 0x8051 | 3) { 0 } else { 8 }, // alpha size
        0x884A if depth => 24,                         // GL_TEXTURE_DEPTH_SIZE
        _ => 0,
    };
    // SAFETY: one value.
    unsafe { out.write(value) };
}

unsafe extern "system" fn get_tex_level_parameterfv(target: u32, level: i32, pname: u32, out: *mut f32) {
    let mut value = 0i32;
    unsafe { get_tex_level_parameteriv(target, level, pname, &mut value) };
    if !out.is_null() {
        // SAFETY: one value.
        unsafe { out.write(value as f32) };
    }
}

fn tex_param_default(pname: u32) -> f32 {
    match pname {
        0x2801 => 0x2702 as f32,        // MIN_FILTER: NEAREST_MIPMAP_LINEAR
        0x2800 => 0x2601 as f32,        // MAG_FILTER: LINEAR
        0x2802..=0x2803 | 0x8072 => 0x2901 as f32, // WRAP_*: REPEAT
        0x813D | 0x813B => 1000.0,      // MAX_LEVEL / MAX_LOD
        0x813A => -1000.0,              // MIN_LOD
        0x84FE => 1.0,                  // MAX_ANISOTROPY
        _ => 0.0,
    }
}

fn set_tex_param(target: u32, pname: u32, value: f32) {
    let id = with(|c| c.bound_texture(target));
    lock(&OBJECTS).textures.entry(id).or_default().params.insert(pname, value);
}

fn tex_param(target: u32, pname: u32) -> f32 {
    let id = with(|c| c.bound_texture(target));
    lock(&OBJECTS).textures.get(&id).and_then(|t| t.params.get(&pname).copied()).unwrap_or_else(|| tex_param_default(pname))
}

unsafe extern "system" fn tex_parameteri(target: u32, pname: u32, value: i32) {
    set_tex_param(target, pname, value as f32);
}

unsafe extern "system" fn tex_parameterf(target: u32, pname: u32, value: f32) {
    set_tex_param(target, pname, value);
}

unsafe extern "system" fn tex_parameteriv(target: u32, pname: u32, values: *const i32) {
    if !values.is_null() {
        // SAFETY: at least one value.
        set_tex_param(target, pname, unsafe { *values } as f32);
    }
}

unsafe extern "system" fn tex_parameterfv(target: u32, pname: u32, values: *const f32) {
    if !values.is_null() {
        // SAFETY: at least one value.
        set_tex_param(target, pname, unsafe { *values });
    }
}

unsafe extern "system" fn get_tex_parameteriv(target: u32, pname: u32, out: *mut i32) {
    if !out.is_null() {
        // SAFETY: one value.
        unsafe { out.write(tex_param(target, pname) as i32) };
    }
}

unsafe extern "system" fn get_tex_parameterfv(target: u32, pname: u32, out: *mut f32) {
    if !out.is_null() {
        // SAFETY: one value.
        unsafe { out.write(tex_param(target, pname)) };
    }
}

/// GL's initial `GL_TEXTURE_ENV` values (MODULATE combiner, texture/previous/constant sources).
fn tex_env_default(pname: u32) -> [f32; 4] {
    let one = |v: u32| [v as f32, 0.0, 0.0, 0.0];
    match pname {
        0x2200 | 0x8571 | 0x8572 => one(0x2100),     // mode, combine rgb/alpha: MODULATE
        0x8580 | 0x8588 => one(0x1702),              // source0: TEXTURE
        0x8581 | 0x8589 => one(0x8578),              // source1: PREVIOUS
        0x8582 | 0x858A => one(0x8576),              // source2: CONSTANT
        0x8590 | 0x8591 => one(0x0300),              // operand0/1 rgb: SRC_COLOR
        0x8592 | 0x8598..=0x859A => one(0x0302),     // operand2 rgb, operands alpha: SRC_ALPHA
        0x8573 | 0x0D1C => [1.0, 0.0, 0.0, 0.0],     // RGB_SCALE / ALPHA_SCALE
        _ => [0.0; 4],                               // TEXTURE_ENV_COLOR and the rest
    }
}

fn tex_env_value(pname: u32) -> [f32; 4] {
    with(|c| c.attrib.tex_env.get(&(c.attrib.active_unit, pname)).copied()).unwrap_or_else(|| tex_env_default(pname))
}

/// `bits` is the dense-slot encoding Java's mirror would store: raw int for
/// the *i entry points, float bits for the *f ones.
fn set_tex_env(pname: u32, value: [f32; 4], bits: i32) {
    with(|c| {
        let unit = c.attrib.active_unit;
        c.attrib.tex_env.insert((unit, pname), value);
        if let Some(b) = blk(c) {
            if unit < 4 {
                let u = unit as usize;
                match pname {
                    0x2200 => b.tex_env_mode[u] = bits,
                    0x8571 => b.tex_env_combine[u] = bits,
                    0x2201 => b.tex_env_color[u] = value,
                    _ => {}
                }
                if let Some(slot) = tex_slot(pname) {
                    b.tex_env_dense[u][slot] = bits;
                    b.tex_env_mask[u] |= 1 << slot;
                }
            }
            bump(b, true);
        }
    });
}

unsafe extern "system" fn tex_envi(_target: u32, pname: u32, value: i32) {
    set_tex_env(pname, [value as f32, 0.0, 0.0, 0.0], value);
}

unsafe extern "system" fn tex_envf(_target: u32, pname: u32, value: f32) {
    set_tex_env(pname, [value, 0.0, 0.0, 0.0], value.to_bits() as i32);
}

unsafe extern "system" fn tex_envfv(_target: u32, pname: u32, values: *const f32) {
    if values.is_null() {
        return;
    }
    let n = if pname == 0x2201 { 4 } else { 1 };
    // SAFETY: GL_TEXTURE_ENV_COLOR takes four floats, everything else one.
    let src = unsafe { std::slice::from_raw_parts(values, n) };
    let mut v = [0.0; 4];
    v[..n].copy_from_slice(src);
    set_tex_env(pname, v, v[0].to_bits() as i32);
}

unsafe extern "system" fn tex_enviv(_target: u32, pname: u32, values: *const i32) {
    if values.is_null() {
        return;
    }
    let n = if pname == 0x2201 { 4 } else { 1 };
    // SAFETY: as for glTexEnvfv.
    let src = unsafe { std::slice::from_raw_parts(values, n) };
    let mut v = [0.0; 4];
    for (d, s) in v.iter_mut().zip(src) {
        *d = *s as f32;
    }
    set_tex_env(pname, v, src[0]);
}

unsafe extern "system" fn get_tex_envfv(_target: u32, pname: u32, out: *mut f32) {
    if out.is_null() {
        return;
    }
    let v = tex_env_value(pname);
    let n = if pname == 0x2201 { 4 } else { 1 };
    // SAFETY: the pname's arity.
    unsafe { std::ptr::copy_nonoverlapping(v.as_ptr(), out, n) };
}

unsafe extern "system" fn get_tex_enviv(_target: u32, pname: u32, out: *mut i32) {
    if out.is_null() {
        return;
    }
    let v = tex_env_value(pname);
    let n = if pname == 0x2201 { 4 } else { 1 };
    for (i, value) in v.iter().take(n).enumerate() {
        // SAFETY: the pname's arity.
        unsafe { out.add(i).write(*value as i32) };
    }
}

/// GL's initial light parameters: light 0 is white, the others black.
fn light_default(light: u32, pname: u32) -> &'static [f32] {
    match pname {
        0x1200 => &[0.0, 0.0, 0.0, 1.0],                                   // AMBIENT
        0x1201 | 0x1202 if light == 0x4000 => &[1.0, 1.0, 1.0, 1.0],       // DIFFUSE/SPECULAR of light 0
        0x1201 | 0x1202 => &[0.0, 0.0, 0.0, 1.0],
        0x1203 => &[0.0, 0.0, 1.0, 0.0],                                   // POSITION
        0x1204 => &[0.0, 0.0, -1.0],                                       // SPOT_DIRECTION
        0x1206 => &[180.0],                                                // SPOT_CUTOFF
        0x1207 => &[1.0],                                                  // CONSTANT_ATTENUATION
        _ => &[0.0],
    }
}

/// Values per pname of glLight/glMaterial (the rest of a 4-vector is padding).
fn arity(pname: u32) -> usize {
    match pname {
        0x1200..=0x1203 | 0x1600 | 0x1602 => 4, // ambient, diffuse, specular, position, emission, ambient+diffuse
        0x1204 => 3,                             // spot direction
        0x1603 => 3,                             // color indexes
        _ => 1,
    }
}

fn padded(src: &[f32]) -> [f32; 4] {
    let mut v = [0.0; 4];
    v[..src.len().min(4)].copy_from_slice(&src[..src.len().min(4)]);
    v
}

/// Sets a light parameter; position and spot direction are stored in eye space,
/// transformed by the modelview matrix at call time (as GL does).
fn set_light(light: u32, pname: u32, value: [f32; 4]) {
    with(|c| {
        let mv = *c.modelview.last().unwrap_or(&IDENTITY);
        let value = match pname {
            0x1203 => std::array::from_fn(|r| (0..4).map(|k| mv[k * 4 + r] * value[k]).sum()),
            0x1204 => {
                let d: [f32; 3] = std::array::from_fn(|r| (0..3).map(|k| mv[k * 4 + r] * value[k]).sum());
                [d[0], d[1], d[2], 0.0]
            }
            _ => value,
        };
        c.attrib.lights.insert((light, pname), value);
        if let Some(b) = blk(c) {
            let idx = light.wrapping_sub(0x4000);
            if idx < 2 {
                match pname {
                    0x1203 => b.light_pos[idx as usize] = value, // GL_POSITION
                    0x1201 => b.light_diff[idx as usize] = value,
                    0x1200 => b.light_amb[idx as usize] = value,
                    _ => {}
                }
            }
            bump(b, true);
        }
    });
}

unsafe extern "system" fn lightfv(light: u32, pname: u32, values: *const f32) {
    if !values.is_null() {
        // SAFETY: the pname's arity.
        set_light(light, pname, padded(unsafe { std::slice::from_raw_parts(values, arity(pname)) }));
    }
}

unsafe extern "system" fn lightf(light: u32, pname: u32, value: f32) {
    set_light(light, pname, [value, 0.0, 0.0, 0.0]);
}

unsafe extern "system" fn lighti(light: u32, pname: u32, value: i32) {
    set_light(light, pname, [value as f32, 0.0, 0.0, 0.0]);
}

unsafe extern "system" fn get_lightfv(light: u32, pname: u32, out: *mut f32) {
    if out.is_null() {
        return;
    }
    let value = with(|c| c.attrib.lights.get(&(light, pname)).copied()).unwrap_or_else(|| padded(light_default(light, pname)));
    // SAFETY: the pname's arity.
    unsafe { std::ptr::copy_nonoverlapping(value.as_ptr(), out, arity(pname)) };
}

unsafe extern "system" fn light_modelfv(pname: u32, values: *const f32) {
    if pname == 0x0B53 && !values.is_null() {
        // SAFETY: GL_LIGHT_MODEL_AMBIENT takes four floats.
        let v = padded(unsafe { std::slice::from_raw_parts(values, 4) });
        with(|c| {
            c.attrib.light_model_ambient = v;
            if let Some(b) = blk(c) {
                b.light_model_amb = v;
                bump(b, true);
            }
        });
    }
}

fn material_faces(face: u32) -> &'static [u32] {
    match face {
        0x0404 => &[0],
        0x0405 => &[1],
        _ => &[0, 1],
    }
}

fn set_material(face: u32, pname: u32, value: [f32; 4]) {
    with(|c| {
        let faces = material_faces(face);
        for &f in faces {
            if pname == 0x1602 {
                // GL_AMBIENT_AND_DIFFUSE sets both.
                c.attrib.materials.insert((f, 0x1200), value);
                c.attrib.materials.insert((f, 0x1201), value);
            } else {
                c.attrib.materials.insert((f, pname), value);
            }
        }
        if let Some(b) = blk(c) {
            // Java's emission slot is the FRONT face's GL_EMISSION.
            if pname == 0x1600 && faces.contains(&0) {
                b.emission = value;
            }
            bump(b, true);
        }
    });
}

unsafe extern "system" fn materialfv(face: u32, pname: u32, values: *const f32) {
    if !values.is_null() {
        // SAFETY: the pname's arity.
        set_material(face, pname, padded(unsafe { std::slice::from_raw_parts(values, arity(pname)) }));
    }
}

unsafe extern "system" fn materialf(face: u32, pname: u32, value: f32) {
    set_material(face, pname, [value, 0.0, 0.0, 0.0]);
}

unsafe extern "system" fn get_materialfv(face: u32, pname: u32, out: *mut f32) {
    if out.is_null() {
        return;
    }
    let f = u32::from(face == 0x0405);
    let value = with(|c| c.attrib.materials.get(&(f, pname)).copied()).unwrap_or(match pname {
        0x1200 => [0.2, 0.2, 0.2, 1.0],
        0x1201 => [0.8, 0.8, 0.8, 1.0],
        0x1202 | 0x1600 => [0.0, 0.0, 0.0, 1.0],
        _ => [0.0; 4],
    });
    // SAFETY: the pname's arity.
    unsafe { std::ptr::copy_nonoverlapping(value.as_ptr(), out, arity(pname)) };
}

fn stencil_faces(face: u32) -> &'static [usize] {
    match face {
        0x0404 => &[0],
        0x0405 => &[1],
        _ => &[0, 1],
    }
}

#[inline]
fn pub_stencil(b: &mut GlBlock, c: &Ctx) {
    for f in 0..2 {
        b.stencil[f * 7..f * 7 + 7].copy_from_slice(&c.attrib.stencil[f]);
    }
    bump(b, true);
}

unsafe extern "system" fn stencil_func_separate(face: u32, func: u32, reference: i32, mask: u32) {
    with(|c| {
        for &f in stencil_faces(face) {
            let s = &mut c.attrib.stencil[f];
            (s[0], s[1], s[2]) = (func as i32, reference, mask as i32);
        }
        if let Some(b) = blk(c) {
            pub_stencil(b, c);
        }
    });
}

unsafe extern "system" fn stencil_func(func: u32, reference: i32, mask: u32) {
    unsafe { stencil_func_separate(0x0408, func, reference, mask) }
}

unsafe extern "system" fn stencil_op_separate(face: u32, fail: u32, zfail: u32, zpass: u32) {
    with(|c| {
        for &f in stencil_faces(face) {
            let s = &mut c.attrib.stencil[f];
            (s[4], s[5], s[6]) = (fail as i32, zfail as i32, zpass as i32);
        }
        if let Some(b) = blk(c) {
            pub_stencil(b, c);
        }
    });
}

unsafe extern "system" fn stencil_op(fail: u32, zfail: u32, zpass: u32) {
    unsafe { stencil_op_separate(0x0408, fail, zfail, zpass) }
}

unsafe extern "system" fn stencil_mask_separate(face: u32, mask: u32) {
    with(|c| {
        for &f in stencil_faces(face) {
            c.attrib.stencil[f][3] = mask as i32;
        }
        if let Some(b) = blk(c) {
            pub_stencil(b, c);
        }
    });
}

unsafe extern "system" fn stencil_mask(mask: u32) {
    unsafe { stencil_mask_separate(0x0408, mask) }
}

fn set_tex_coord(unit: Option<u32>, value: [f32; 4]) {
    with(|c| {
        let unit = unit.unwrap_or(c.client_unit_for_immediate());
        c.attrib.tex_coords.insert(unit, value);
        if let Some(b) = blk(c) {
            if unit < 4 {
                b.tex_coord[unit as usize] = value;
            }
            bump(b, true);
        }
    });
}

unsafe extern "system" fn tex_coord2f(s: f32, t: f32) {
    set_tex_coord(None, [s, t, 0.0, 1.0]);
}

unsafe extern "system" fn tex_coord2d(s: f64, t: f64) {
    set_tex_coord(None, [s as f32, t as f32, 0.0, 1.0]);
}

unsafe extern "system" fn tex_coord4f(s: f32, t: f32, r: f32, q: f32) {
    set_tex_coord(None, [s, t, r, q]);
}

unsafe extern "system" fn multi_tex_coord2f(target: u32, s: f32, t: f32) {
    set_tex_coord(Some(target.saturating_sub(0x84C0)), [s, t, 0.0, 1.0]);
}

unsafe extern "system" fn multi_tex_coord2d(target: u32, s: f64, t: f64) {
    set_tex_coord(Some(target.saturating_sub(0x84C0)), [s as f32, t as f32, 0.0, 1.0]);
}

unsafe extern "system" fn multi_tex_coord3f(target: u32, s: f32, t: f32, r: f32) {
    set_tex_coord(Some(target.saturating_sub(0x84C0)), [s, t, r, 1.0]);
}

unsafe extern "system" fn multi_tex_coord4f(target: u32, s: f32, t: f32, r: f32, q: f32) {
    set_tex_coord(Some(target.saturating_sub(0x84C0)), [s, t, r, q]);
}

macro_rules! entry {
    ($f:expr) => {
        $f as *const c_void
    };
}

/// The implementation of one GL entry point (vendor suffixes already stripped).
fn lookup(name: &str) -> Option<*const c_void> {
    Some(match name {
        "glGetError" => entry!(get_error),
        "glGetString" => entry!(get_string),
        "glGetStringi" => entry!(get_stringi),
        "glGetIntegerv" => entry!(get_integerv),
        "glGetInteger64v" => entry!(get_integer64v),
        "glGetFloatv" => entry!(get_floatv),
        "glGetDoublev" => entry!(get_doublev),
        "glGetBooleanv" => entry!(get_booleanv),
        "glIsEnabled" => entry!(is_enabled),
        "glEnable" => entry!(enable),
        "glDisable" => entry!(disable),
        "glActiveTexture" => entry!(active_texture),
        "glClientActiveTexture" => entry!(client_active_texture),
        "glBindTexture" => entry!(bind_texture),
        "glBindBuffer" => entry!(bind_buffer),
        "glBindFramebuffer" => entry!(bind_framebuffer),
        "glDeleteFramebuffers" | "glDeleteFramebuffersEXT" => entry!(delete_framebuffers),
        "glBindRenderbuffer" => entry!(bind_renderbuffer),
        "glUseProgram" | "glUseProgramObject" | "glUseProgramObjectARB" => entry!(use_program),
        "glBindVertexArray" => entry!(bind_vertex_array),
        "glBlendFunc" => entry!(blend_func),
        "glBlendFuncSeparate" => entry!(blend_func_separate),
        "glBlendEquation" => entry!(blend_equation),
        "glBlendEquationSeparate" => entry!(blend_equation_separate),
        "glBlendColor" => entry!(blend_color),
        "glDepthFunc" => entry!(depth_func),
        "glDepthMask" => entry!(depth_mask),
        "glColorMask" => entry!(color_mask),
        "glAlphaFunc" => entry!(alpha_func),
        "glCullFace" => entry!(cull_face),
        "glFrontFace" => entry!(front_face),
        "glShadeModel" => entry!(shade_model),
        "glLogicOp" => entry!(logic_op),
        "glPolygonMode" => entry!(polygon_mode),
        "glPolygonOffset" => entry!(polygon_offset),
        "glLineWidth" => entry!(line_width),
        "glPointSize" => entry!(point_size),
        "glViewport" => entry!(viewport),
        "glScissor" => entry!(scissor),
        "glDepthRange" => entry!(depth_range),
        "glClearColor" => entry!(clear_color),
        "glClearDepth" => entry!(clear_depth),
        "glColor4f" => entry!(color4f),
        "glColor3f" => entry!(color3f),
        "glColor4ub" => entry!(color4ub),
        "glFogf" => entry!(fogf),
        "glFogi" => entry!(fogi),
        "glFogfv" => entry!(fogfv),
        "glTexEnvi" => entry!(tex_envi),
        "glTexEnvf" => entry!(tex_envf),
        "glTexEnvfv" => entry!(tex_envfv),
        "glTexEnviv" => entry!(tex_enviv),
        "glGetTexEnvfv" => entry!(get_tex_envfv),
        "glGetTexEnviv" => entry!(get_tex_enviv),
        "glGetLightfv" => entry!(get_lightfv),
        "glGetMaterialfv" => entry!(get_materialfv),
        "glLightfv" => entry!(lightfv),
        "glLightf" => entry!(lightf),
        "glLighti" => entry!(lighti),
        "glLightModelfv" => entry!(light_modelfv),
        "glMaterialfv" => entry!(materialfv),
        "glMaterialf" => entry!(materialf),
        "glStencilFunc" => entry!(stencil_func),
        "glStencilFuncSeparate" => entry!(stencil_func_separate),
        "glStencilOp" => entry!(stencil_op),
        "glStencilOpSeparate" => entry!(stencil_op_separate),
        "glStencilMask" => entry!(stencil_mask),
        "glStencilMaskSeparate" => entry!(stencil_mask_separate),
        "glTexCoord2f" => entry!(tex_coord2f),
        "glTexCoord2d" => entry!(tex_coord2d),
        "glTexCoord4f" => entry!(tex_coord4f),
        "glMultiTexCoord2f" => entry!(multi_tex_coord2f),
        "glMultiTexCoord2d" => entry!(multi_tex_coord2d),
        "glMultiTexCoord3f" => entry!(multi_tex_coord3f),
        "glMultiTexCoord4f" => entry!(multi_tex_coord4f),
        "glPixelStorei" => entry!(pixel_storei),
        "glPixelStoref" => entry!(pixel_storef),
        "glMatrixMode" => entry!(matrix_mode),
        "glLoadIdentity" => entry!(load_identity),
        "glPushMatrix" => entry!(push_matrix),
        "glPopMatrix" => entry!(pop_matrix),
        "glLoadMatrixf" => entry!(load_matrixf),
        "glLoadMatrixd" => entry!(load_matrixd),
        "glMultMatrixf" => entry!(mult_matrixf),
        "glMultMatrixd" => entry!(mult_matrixd),
        "glTranslatef" => entry!(translatef),
        "glTranslated" => entry!(translated),
        "glScalef" => entry!(scalef),
        "glScaled" => entry!(scaled),
        "glRotatef" => entry!(rotatef),
        "glRotated" => entry!(rotated),
        "glOrtho" => entry!(ortho),
        "glFrustum" => entry!(frustum),
        "glPushAttrib" => entry!(push_attrib),
        "glPopAttrib" => entry!(pop_attrib),
        "glGenTextures" => entry!(gen_textures),
        "glDeleteTextures" => entry!(delete_textures),
        "glIsTexture" => entry!(is_texture),
        "glGenBuffers" => entry!(gen_buffers),
        "glDeleteBuffers" => entry!(delete_buffers),
        "glGenFramebuffers" | "glGenRenderbuffers" | "glGenQueries" | "glGenVertexArrays" | "glGenSamplers"
        | "glGenProgramPipelines" | "glGenTransformFeedbacks" | "glGenPrograms" => entry!(gen_names_entry),
        "glIsBuffer" | "glIsFramebuffer" | "glIsRenderbuffer" | "glIsProgram" | "glIsShader" | "glIsVertexArray"
        | "glIsQuery" | "glIsSync" => entry!(is_true),
        "glGenLists" => entry!(gen_lists),
        "glIsList" => entry!(is_list),
        "glDeleteLists" => entry!(delete_lists),
        "glCreateShader" | "glCreateShaderObject" => entry!(create_shader),
        "glCreateProgram" | "glCreateProgramObject" => entry!(create_program),
        "glGetShaderiv" | "glGetProgramiv" | "glGetObjectParameteriv" => entry!(get_object_iv),
        "glGetObjectParameterfv" => entry!(get_object_fv),
        "glGetShaderInfoLog" | "glGetProgramInfoLog" | "glGetInfoLog" => entry!(get_info_log),
        "glGetUniformLocation" | "glGetAttribLocation" => entry!(get_location),
        "glCheckFramebufferStatus" | "glCheckNamedFramebufferStatus" => entry!(check_framebuffer_status),
        "glFenceSync" => entry!(fence_sync),
        "glClientWaitSync" => entry!(client_wait_sync),
        "glGetSynciv" => entry!(get_synciv),
        "glGetQueryObjectiv" | "glGetQueryObjectuiv" | "glGetQueryiv" => entry!(get_query_objectiv),
        "glGetQueryObjecti64v" | "glGetQueryObjectui64v" => entry!(get_query_object64v),
        "glBufferData" => entry!(buffer_data),
        "glBufferStorage" => entry!(buffer_storage),
        "glBufferSubData" => entry!(buffer_sub_data),
        "glGetBufferSubData" => entry!(get_buffer_sub_data),
        "glMapBuffer" => entry!(map_buffer),
        "glMapBufferRange" => entry!(map_buffer_range),
        "glUnmapBuffer" => entry!(unmap_buffer),
        "glGetBufferParameteriv" => entry!(get_buffer_parameteriv),
        "glTexImage2D" => entry!(tex_image_2d),
        "glTexSubImage2D" => entry!(tex_sub_image_2d),
        "glGetTexImage" => entry!(get_tex_image),
        "glReadPixels" => entry!(read_pixels),
        "glGetTexLevelParameteriv" => entry!(get_tex_level_parameteriv),
        "glGetTexLevelParameterfv" => entry!(get_tex_level_parameterfv),
        "glTexParameteri" => entry!(tex_parameteri),
        "glTexParameterf" => entry!(tex_parameterf),
        "glTexParameteriv" => entry!(tex_parameteriv),
        "glTexParameterfv" => entry!(tex_parameterfv),
        "glGetTexParameteriv" => entry!(get_tex_parameteriv),
        "glGetTexParameterfv" => entry!(get_tex_parameterfv),
        _ => return None,
    })
}

/// `FunctionProvider.getFunctionAddress` for GL-less mode: every name resolves —
/// to its own implementation (vendor suffix stripped) or to the shared no-op.
///
/// # Safety
/// `name` must be a NUL-terminated string.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn rv_gl_proc_address(name: *const c_char) -> *const c_void {
    if name.is_null() {
        return std::ptr::null();
    }
    // SAFETY: caller contract.
    let Ok(name) = unsafe { CStr::from_ptr(name) }.to_str() else {
        return entry!(noop);
    };
    let base = ["ARB", "EXT", "KHR", "OES"].iter().find_map(|s| name.strip_suffix(s)).unwrap_or(name);
    lookup(name).or_else(|| lookup(base)).unwrap_or(entry!(noop))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn proc(name: &CStr) -> *const c_void {
        unsafe { rv_gl_proc_address(name.as_ptr()) }
    }

    #[test]
    fn every_name_resolves_and_suffixes_strip() {
        assert_eq!(proc(c"glBindFramebufferEXT"), proc(c"glBindFramebuffer"));
        assert_eq!(proc(c"glActiveTextureARB"), proc(c"glActiveTexture"));
        assert_eq!(proc(c"glSomethingNobodyImplements"), entry!(noop));
        assert!(!proc(c"glDrawArrays").is_null());
    }

    #[test]
    fn version_queries_report_compatibility_4_6() {
        let mut v = [0i32; 2];
        unsafe {
            get_integerv(0x821B, &mut v[0]);
            get_integerv(0x821C, &mut v[1]);
        }
        assert_eq!(v, [4, 6]);
        let mut mask = 0;
        unsafe { get_integerv(0x9126, &mut mask) };
        assert_eq!(mask, 2);
        let mut flags = -1;
        unsafe { get_integerv(0x821E, &mut flags) };
        assert_eq!(flags, 0);
    }

    #[test]
    fn matrix_stack_tracks_modelview() {
        unsafe {
            matrix_mode(0x1700);
            load_identity();
            push_matrix();
            translatef(1.0, 2.0, 3.0);
            scalef(2.0, 2.0, 2.0);
        }
        let mut m = [0f32; 16];
        unsafe { get_floatv(0x0BA6, m.as_mut_ptr()) };
        assert_eq!(&m[12..15], &[1.0, 2.0, 3.0]);
        assert_eq!(m[0], 2.0);
        let mut depth = 0;
        unsafe { get_integerv(0x0BA3, &mut depth) };
        assert_eq!(depth, 2);
        unsafe { pop_matrix() };
        unsafe { get_floatv(0x0BA6, m.as_mut_ptr()) };
        assert_eq!(m, IDENTITY);
    }

    #[test]
    fn rotation_matches_gl() {
        let r = rotation(90.0, 0.0, 0.0, 1.0);
        // Rotating +x by 90 degrees about z gives +y.
        assert!((r[0]).abs() < 1e-6 && (r[1] - 1.0).abs() < 1e-6);
    }

    #[test]
    fn enables_are_per_unit_for_textures_and_pop_attrib_restores() {
        unsafe {
            active_texture(0x84C1);
            enable(0x0DE1);
            active_texture(0x84C0);
            assert_eq!(is_enabled(0x0DE1), 0);
            push_attrib(0x2000);
            enable(0x0BE2);
            assert_eq!(is_enabled(0x0BE2), 1);
            pop_attrib();
            assert_eq!(is_enabled(0x0BE2), 0);
            active_texture(0x84C1);
            assert_eq!(is_enabled(0x0DE1), 1);
            active_texture(0x84C0);
        }
    }

    #[test]
    fn texture_upload_reads_back_as_rgba() {
        let mut id = 0u32;
        unsafe {
            gen_textures(1, &mut id);
            bind_texture(0x0DE1, id);
            // 2x1 BGRA ints (ARGB): red, then half-transparent blue.
            let src: [u32; 2] = [0xFFFF_0000, 0x8000_00FF];
            tex_image_2d(0x0DE1, 0, 0x8058, 2, 1, 0, 0x80E1, 0x8367, src.as_ptr().cast());
            let mut out = [0u8; 8];
            get_tex_image(0x0DE1, 0, 0x1908, 0x1401, out.as_mut_ptr().cast());
            assert_eq!(out, [255, 0, 0, 255, 0, 0, 255, 128]);
            let mut w = 0;
            get_tex_level_parameteriv(0x0DE1, 0, 0x1000, &mut w);
            assert_eq!(w, 2);
            // Sub-image over the second pixel, RGBA bytes.
            let green = [0u8, 255, 0, 255];
            tex_sub_image_2d(0x0DE1, 0, 1, 0, 1, 1, 0x1908, 0x1401, green.as_ptr().cast());
            get_tex_image(0x0DE1, 0, 0x1908, 0x1401, out.as_mut_ptr().cast());
            assert_eq!(&out[4..], &green);
        }
    }

    #[test]
    fn unpack_honours_row_length_and_skips() {
        let mut id = 0u32;
        unsafe {
            gen_textures(1, &mut id);
            bind_texture(0x0DE1, id);
            // A 3x2 luminance image with 4-byte row alignment (one padding byte per
            // row); upload the right 2x1 corner of the bottom row.
            let src = [1u8, 2, 3, 0, 4, 5, 6, 0];
            pixel_storei(0x0CF2, 3);
            pixel_storei(0x0CF3, 1);
            pixel_storei(0x0CF4, 1);
            tex_image_2d(0x0DE1, 0, 0x8058, 2, 1, 0, 0x1909, 0x1401, src.as_ptr().cast());
            for p in [0x0CF2, 0x0CF3, 0x0CF4] {
                pixel_storei(p, 0);
            }
            let mut out = [0u8; 8];
            get_tex_image(0x0DE1, 0, 0x1908, 0x1401, out.as_mut_ptr().cast());
            assert_eq!(out, [5, 5, 5, 255, 6, 6, 6, 255]);
        }
    }

    #[test]
    fn proxy_texture_answers_fit() {
        let mut w = -1;
        unsafe {
            tex_image_2d(0x8064, 0, 0x8058, 8192, 8192, 0, 0x1908, 0x1401, std::ptr::null());
            get_tex_level_parameteriv(0x8064, 0, 0x1000, &mut w);
            assert_eq!(w, 8192);
            tex_image_2d(0x8064, 0, 0x8058, 65536, 65536, 0, 0x1908, 0x1401, std::ptr::null());
            get_tex_level_parameteriv(0x8064, 0, 0x1000, &mut w);
            assert_eq!(w, 0);
        }
    }

    #[test]
    fn buffers_map_and_shaders_succeed() {
        let mut id = 0u32;
        unsafe {
            gen_buffers(1, &mut id);
            bind_buffer(0x8892, id);
            buffer_data(0x8892, 4, [1u8, 2, 3, 4].as_ptr().cast(), 0x88E4);
            let p = map_buffer(0x8892, 0x88B8).cast::<u8>();
            assert_eq!(*p.add(2), 3);
            assert_eq!(unmap_buffer(0x8892), 1);
            let shader = create_shader(0x8B30);
            let mut status = 0;
            get_object_iv(shader, 0x8B81, &mut status);
            assert_eq!(status, 1);
            assert_eq!(check_framebuffer_status(0x8D40), 0x8CD5);
        }
    }

    #[test]
    fn pixel_transfer_scales_are_one() {
        let mut v = 0f32;
        unsafe { get_floatv(0x0D14, &mut v) };
        assert_eq!(v, 1.0);
    }
}

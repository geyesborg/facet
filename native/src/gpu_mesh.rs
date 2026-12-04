//! GPU-side section meshing: `World` packs sections into a fixed slot layout,
//! `mesh_gpu.wgsl` re-emits the same packed vertices `pack_quads` produces, and
//! the renderer turns results into the same `Pending`/`Individual` mesh layers
//! a CPU mesh would. Sections whose 27-neighbour halo contains fluids or
//! per-cell overrides stay on the CPU mesher (`World::gpu_eligible`).
//!
//! Ordering/lifetime: slot contents mirror the world thread's applied updates
//! in channel order, so a dispatched job reads a consistent — possibly newer —
//! snapshot; re-dirtied sections simply get a second job whose result wins.
//! Results resolve one or two frames after submission (counts map first, then
//! a sized vertex copy) — the transition gate makes that latency invisible.

use std::sync::mpsc;
use std::sync::Arc;

use bytemuck::{Pod, Zeroable};
use glam::IVec3;
use rustc_hash::FxHashMap;

use crate::occlusion::Metadata;
use crate::world::{Blocks, GpuVertex, StateQuad, World};

/// Per-slot palette bound; `gpu_eligible` rejects deeper palettes.
pub const PALETTE_CAP: usize = 1024;
/// `GpuSlot` words: 4 head + palette + packed u16 cells + packed light bytes.
pub const SLOT_U32S: usize = 4 + PALETTE_CAP + 2048 + 1024;
pub const SLOT_BYTES: u64 = (SLOT_U32S * 4) as u64;
/// Sections meshed per dispatch.
pub const MAX_JOBS: usize = 96;
/// Shared vertex pools the shader bump-allocates per-section ranges from.
pub const OPAQUE_POOL_VERTS: u64 = 524_288;
pub const TRANS_POOL_VERTS: u64 = 262_144;
const OPAQUE_POOL_BYTES: u64 = OPAQUE_POOL_VERTS * 16;
const OUT_BYTES: u64 = OPAQUE_POOL_BYTES + TRANS_POOL_VERTS * 16;
/// gcounts header holds the two pool cursors; jobs read/write at `8 + i*8`.
const GCOUNTS_HEADER: usize = 8;
const GCOUNTS_STRIDE: usize = 8;
const GCOUNTS_U32: usize = GCOUNTS_HEADER + MAX_JOBS * GCOUNTS_STRIDE;
const OUT_OVERFLOW: u32 = 1;
const OUT_BOUNDED: u32 = 2;
const NO_SLOT: u32 = u32::MAX;
const NO_TINT: u32 = u32::MAX;
// Per-job extras region inside `gextras` (u32s): the 4096-cell quad-source
// table, then flat-light records (3 words: cell, bytes 0-3, bytes 4-7) and
// custom-tint records (2 words: key, rgb), both sorted for binary search.
const JX_CQ: usize = 0;
const FLAT_CAP: usize = 1024;
const JX_FLAT: usize = JX_CQ + 4096;
const TINT_CAP: usize = 2048;
const JX_TINT: usize = JX_FLAT + FLAT_CAP * 3;
const JSTRIDE: usize = JX_TINT + TINT_CAP * 2;
/// `gextras` words before the light-override pages — the job regions are
/// fixed-size, so the growable page pool can extend the tail without moving
/// per-job addressing.
const PAGES_BASE: usize = MAX_JOBS * JSTRIDE;
/// One override page per section: `u16` per cell holding `bl | sl << 4` + 1.
const PAGE_U32S: usize = 2048;
const PAGES_INIT: usize = 1024;
/// Shared custom-quad arena across the dispatch's jobs (`GpuQuadDef` records);
/// the cq index stores absolute entries, so growth never invalidates them.
const CQ_INIT: usize = 16384;

#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
pub struct GpuStateDef {
    pub quad_offset: u32,
    pub quad_count: u32,
    pub flags: u32,
    /// The *render* tint (tint_or_white / fallback_color), not `StateInfo::tint`.
    pub tint: u32,
    pub tint_kinds: u64,
    /// Dedup index of `StateInfo::model` — the shader's `same_fluid` compares it
    /// instead of the model string.
    pub model_id: u32,
    /// bit0 = the `fluid:` dynamic render path, bit1 = the still name contains "lava".
    pub fluid_bits: u32,
    /// still, flow, overlay sprite rects (u0,v0,u1,v1 each); zero without sprites.
    pub sprites: [[f32; 4]; 3],
}

#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
pub struct GpuQuadDef {
    pub pos: [[f32; 4]; 4],
    pub uv: [[f32; 2]; 4],
    pub color: [u32; 4],
    pub cull: i32,
    pub face: i32,
    /// bit0 tinted, bit1 diffuse.
    pub flags: u32,
    pub tint_index: u32,
    pub layer: i32,
    pub _pad: [u32; 3],
}

pub(crate) fn pack_quad(q: &StateQuad) -> GpuQuadDef {
    GpuQuadDef {
        pos: q.pos.map(|p| [p.x, p.y, p.z, 0.0]),
        uv: q.uv,
        color: q.color,
        cull: q.cull.map_or(-1, |d| d as i32),
        face: q.face.map_or(-1, |d| d as i32),
        flags: u32::from(q.tinted) | u32::from(q.diffuse) << 1,
        tint_index: u32::from(q.tint_index),
        layer: q.layer.map_or(-1, i32::from),
        _pad: [0; 3],
    }
}

/// `World::gpu_extras`: a section's per-cell overrides for `QUADS_CUSTOM`,
/// `LIGHT_CUSTOM` and `TINT_CUSTOM` states, packed for the GPU store. `None`
/// sections send nothing — the common case allocates no page and no records.
#[derive(Default)]
pub struct GpuSectionExtras {
    /// `u16` per cell: the `[0]` `getPackedLightmapCoords` record's
    /// `block | sky << 4` + 1 (0 = no override — matches the CPU map's miss).
    /// Filled only when `cell_lights` has entries; `head.z` indexes the page.
    pub light_page: Vec<u16>,
    /// (`cell`, `bl | sl << 4` × 7) flat-light records, sorted by cell.
    pub flat: Vec<(u16, [u8; 7])>,
    /// (`cell | tintIndex << 12`, `0xRRGGBB`) custom tints, sorted by key.
    pub tints: Vec<(u16, u32)>,
    /// (`cell`, defs) per-cell quad lists, sorted by cell; a present-but-empty
    /// list draws nothing, distinct from no record (shared def quads).
    pub cell_quads: Vec<(u16, Vec<GpuQuadDef>)>,
}

/// The shader's whole state+quad table; rebuilt and resent when definitions change.
#[derive(Default)]
pub struct StateTable {
    pub states: Vec<GpuStateDef>,
    pub quads: Vec<GpuQuadDef>,
}

impl StateTable {
    pub fn build(world: &World) -> Self {
        let mut table = Self::default();
        table.states.reserve(world.state_count());
        // `same_fluid` on the GPU compares dedup indices, not model strings.
        let mut models: FxHashMap<&str, u32> = FxHashMap::default();
        for id in 0..world.state_count() as u32 {
            let info = world.state(id);
            let (quad_offset, quad_count, tint) = match world.render(id) {
                Some(render) => {
                    let offset = table.quads.len() as u32;
                    table.quads.extend(render.quads.iter().map(pack_quad));
                    (offset, render.quads.len() as u32, render.tint)
                }
                None => (0, 0, 0xFF_FFFF),
            };
            let next = models.len() as u32;
            let model_id = *models.entry(info.model.as_str()).or_insert(next);
            let still = info.model.strip_prefix(crate::world::FLUID_PREFIX).unwrap_or_default();
            let fluid_bits = u32::from(info.flags & crate::world::flags::LIQUID != 0
                && info.model.starts_with(crate::world::FLUID_PREFIX))
                | u32::from(still.contains("lava")) << 1;
            let mut sprites = [[0.0f32; 4]; 3];
            for (i, s) in sprites.iter_mut().enumerate() {
                if let Some(&r) = info.sprites.get(i) {
                    *s = r;
                }
            }
            table.states.push(GpuStateDef {
                quad_offset, quad_count, flags: info.flags, tint, tint_kinds: info.tint_kinds,
                model_id, fluid_bits, sprites,
            });
        }
        table
    }
}

/// One section in shader layout, widened to u16 cells.
#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
pub struct GpuSlot {
    /// [palette_len, light_present, _, _].
    pub head: [u32; 4],
    pub palette: [u32; PALETTE_CAP],
    /// Two u16 palette indices per word.
    pub cells: [u32; 2048],
    /// Light nibbles as packed little-endian words.
    pub light: [u32; 1024],
}

/// Packs a section's blocks + light for `put_section`; `None` when the palette
/// exceeds the slot capacity (the caller frees any stale slot instead).
pub fn pack_slot(blocks: &Blocks, light: Option<&[u8; 4096]>) -> Option<Box<GpuSlot>> {
    let palette: &[u32] = match blocks {
        Blocks::Uniform(id) => std::slice::from_ref(id),
        Blocks::Small { palette, .. } | Blocks::Large { palette, .. } => palette,
    };
    if palette.len() > PALETTE_CAP {
        return None;
    }
    let mut slot = Box::new(GpuSlot {
        head: [palette.len() as u32, u32::from(light.is_some()), 0, 0],
        palette: [0; PALETTE_CAP],
        cells: [0; 2048],
        light: [0; 1024],
    });
    slot.palette[..palette.len()].copy_from_slice(palette);
    match blocks {
        Blocks::Uniform(_) => {}
        Blocks::Small { cells, .. } => {
            for (i, &c) in cells.iter().enumerate() {
                slot.cells[i >> 1] |= u32::from(c) << ((i & 1) * 16);
            }
        }
        Blocks::Large { cells, .. } => {
            for (i, &c) in cells.iter().enumerate() {
                slot.cells[i >> 1] |= u32::from(c) << ((i & 1) * 16);
            }
        }
    }
    if let Some(light) = light {
        for (w, &bytes) in slot.light.iter_mut().zip(light.as_chunks::<4>().0) {
            *w = u32::from_le_bytes(bytes);
        }
    }
    Some(slot)
}

#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
struct GpuJob {
    pos: [i32; 4],
    slots: [u32; 27],
    tints_base: u32,
    job_index: u32,
    /// `gextras` record counts for this job's section (sorted, binary-searched).
    flat_count: u32,
    tint_count: u32,
    _pad: u32,
}

#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
struct GpuEnv {
    has_sky: u32,
    ao_enabled: u32,
    _pad: [u32; 2],
}

struct PendingJob {
    pos: IVec3,
    occlusion: Metadata,
    tints: Option<Arc<[u32; 768]>>,
    /// The renderer's mesh generation at enqueue; results for a superseded
    /// generation are dropped instead of overwriting a newer mesh.
    epoch: u64,
}

/// A finished section, identical in shape to what `gpu.upload` consumes.
pub struct MeshOut {
    pub pos: IVec3,
    pub occlusion: Metadata,
    pub opaque: Vec<[GpuVertex; 4]>,
    pub translucent: Vec<[GpuVertex; 4]>,
    pub epoch: u64,
}

/// Sections the GPU declined (no slot, pool overflow): the world re-meshes on CPU.
#[derive(Default)]
pub struct FrameOut {
    pub meshes: Vec<MeshOut>,
    pub remesh: Vec<IVec3>,
}

enum Stage {
    /// Dispatch submitted; counts copy mapped.
    Counts(mpsc::Receiver<Result<(), wgpu::BufferAsyncError>>),
    /// Counts read; vertex copy mapped.
    Verts(mpsc::Receiver<Result<(), wgpu::BufferAsyncError>>),
}

struct Inflight {
    jobs: Vec<PendingJob>,
    remesh: Vec<IVec3>,
    stage: Stage,
    generation: u64,
}

/// The compute pipeline, slot store and readback staging for one device.
pub struct GpuMesher {
    pipeline: wgpu::ComputePipeline,
    layout: wgpu::BindGroupLayout,
    states: wgpu::Buffer,
    states_cap: u64,
    quads: wgpu::Buffer,
    quads_cap: u64,
    slots: wgpu::Buffer,
    slot_cap: u64,
    slot_pos: FxHashMap<IVec3, u32>,
    slot_free: Vec<u32>,
    slot_next: u32,
    /// Per-slot light-override page index+1 into `extras`'s page region.
    slot_pages: Vec<u32>,
    page_free: Vec<u32>,
    page_next: u32,
    /// Slot words staged by `put_section`, merged into contiguous runs and
    /// written once per drain batch — a join flood otherwise makes one tiny
    /// `write_buffer` call per section.
    pending_slots: Vec<(u32, GpuSlot)>,
    /// Per-section override payloads (flat lights, tints, cell quads) —
    /// consumed at submit for the job's own section.
    extras: FxHashMap<IVec3, Arc<GpuSectionExtras>>,
    /// Job extras regions + growable light-override page pool (binding 9).
    gextras: wgpu::Buffer,
    gextras_cap: u64,
    /// Shared custom-quad arena (binding 10), `GpuQuadDef` records.
    cqdefs: wgpu::Buffer,
    cq_cap: u64,
    jobs: wgpu::Buffer,
    tints: wgpu::Buffer,
    /// The Java sin table (65536 f32) followed by the fluid-slope LUT (121² f32):
    /// f64 atan2 in the shader would only approximate the CPU, so both are baked.
    lut: wgpu::Buffer,
    out: wgpu::Buffer,
    counts: wgpu::Buffer,
    counts_staging: wgpu::Buffer,
    verts_staging: wgpu::Buffer,
    env: wgpu::Buffer,
    pending: Vec<PendingJob>,
    inflight: Option<Inflight>,
    counts_scratch: Vec<u32>,
    bind: Option<wgpu::BindGroup>,
    generation: u64,
    remesh_pending: Vec<IVec3>,
    logged: bool,
}

fn buffer(device: &wgpu::Device, label: &str, bytes: u64, usage: wgpu::BufferUsages) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor { label: Some(label), size: bytes, usage, mapped_at_creation: false })
}

/// Binding-8 table: `sky::mc_sin`/`mc_cos`'s 65536-entry Java sin table, then the
/// fluid `slope_angle` LUT at `LUT_SLOPE_BASE` — dx,dz each span -60..=60 (four
/// neighbours contribute level deltas), so `atan2` is precomputed exactly in f64.
pub const LUT_SLOPE_BASE: u32 = 65536;
const SLOPE_HALF: i32 = 60;

fn lookup_table() -> Vec<f32> {
    let mut t = Vec::with_capacity(LUT_SLOPE_BASE as usize + (2 * SLOPE_HALF + 1).pow(2) as usize);
    for i in 0..LUT_SLOPE_BASE {
        t.push((f64::from(i) * std::f64::consts::TAU / 65536.0).sin() as f32);
    }
    for dx in -SLOPE_HALF..=SLOPE_HALF {
        for dz in -SLOPE_HALF..=SLOPE_HALF {
            let a = if dx == 0 && dz == 0 {
                -1000.0
            } else {
                (dz as f64).atan2(dx as f64) - std::f64::consts::FRAC_PI_2
            };
            t.push(a as f32);
        }
    }
    t
}

fn layout_entry(binding: u32, write: bool) -> wgpu::BindGroupLayoutEntry {
    wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::COMPUTE,
        ty: wgpu::BindingType::Buffer {
            ty: wgpu::BufferBindingType::Storage { read_only: !write },
            has_dynamic_offset: false,
            min_binding_size: None,
        },
        count: None,
    }
}

impl GpuMesher {
    /// `None` when the storage binding limit can't fit a worthwhile slot store.
    pub fn new(device: &wgpu::Device) -> Option<Self> {
        let limit = device.limits().max_storage_buffer_binding_size;
        // Room for ~6k sections minimum; the usual path takes ~800MB for 48k.
        const MIN_SLOTS: u64 = 6144;
        const MAX_SLOTS: u64 = 49_152;
        let slot_cap = (limit / SLOT_BYTES).min(MAX_SLOTS);
        if slot_cap < MIN_SLOTS {
            log::warn!(target: "rustvulkan", "GPU meshing off: storage binding limit {} can't fit {} slots", limit, MIN_SLOTS);
            return None;
        }
        // 9 storage buffers + 1 uniform; default limits cap the stage at 8, so
        // the device request must raise `max_storage_buffers_per_stage`.
        if device.limits().max_storage_buffers_per_shader_stage < 11 {
            log::warn!(target: "rustvulkan", "GPU meshing off: storage buffers per stage {} < 11", device.limits().max_storage_buffers_per_shader_stage);
            return None;
        }
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("mesh_gpu"), source: wgpu::ShaderSource::Wgsl(include_str!("mesh_gpu.wgsl").into()),
        });
        let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("mesh_gpu"),
            entries: &[
                layout_entry(0, false), layout_entry(1, false), layout_entry(2, false),
                layout_entry(3, false), layout_entry(4, false), layout_entry(5, true),
                layout_entry(6, true), layout_entry(8, false), layout_entry(9, false),
                layout_entry(10, false),
                wgpu::BindGroupLayoutEntry {
                    binding: 7, visibility: wgpu::ShaderStages::COMPUTE, count: None,
                    ty: wgpu::BindingType::Buffer { ty: wgpu::BufferBindingType::Uniform, has_dynamic_offset: false, min_binding_size: None },
                },
            ],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("mesh_gpu"), bind_group_layouts: &[Some(&layout)], immediate_size: 0,
        });
        let pipeline = device.create_compute_pipeline(&wgpu::ComputePipelineDescriptor {
            label: Some("mesh_gpu"), layout: Some(&pipeline_layout),
            module: &shader, entry_point: Some("mesh_section"),
            compilation_options: Default::default(), cache: None,
        });
        let storage = wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::COPY_SRC;
        log::info!(target: "rustvulkan", "GPU meshing on: {} section slots ({:.0} MiB store)", slot_cap, (slot_cap * SLOT_BYTES) as f64 / (1024.0 * 1024.0));
        Some(Self {
            pipeline, layout,
            states: buffer(device, "mesh states", 4096, storage),
            states_cap: 4096,
            quads: buffer(device, "mesh quads", 4096, storage),
            quads_cap: 4096,
            slots: buffer(device, "mesh sections", slot_cap * SLOT_BYTES, storage),
            slot_cap,
            slot_pos: FxHashMap::default(),
            slot_free: Vec::new(),
            slot_next: 0,
            slot_pages: Vec::new(),
            page_free: Vec::new(),
            page_next: 0,
            pending_slots: Vec::new(),
            extras: FxHashMap::default(),
            gextras: buffer(device, "mesh extras", ((PAGES_BASE + PAGES_INIT * PAGE_U32S) * 4) as u64, storage),
            gextras_cap: ((PAGES_BASE + PAGES_INIT * PAGE_U32S) * 4) as u64,
            cqdefs: buffer(device, "mesh custom quads", (CQ_INIT * size_of::<GpuQuadDef>()) as u64, storage),
            cq_cap: CQ_INIT as u64,
            jobs: buffer(device, "mesh jobs", (MAX_JOBS * size_of::<GpuJob>()) as u64, storage),
            tints: buffer(device, "mesh tints", (MAX_JOBS * 768 * 4) as u64, storage),
            lut: wgpu::util::DeviceExt::create_buffer_init(device, &wgpu::util::BufferInitDescriptor {
                label: Some("mesh lut"), contents: bytemuck::cast_slice(&lookup_table()),
                usage: wgpu::BufferUsages::STORAGE,
            }),
            out: buffer(device, "mesh out", OUT_BYTES, storage),
            counts: buffer(device, "mesh counts", (GCOUNTS_U32 * 4) as u64, storage),
            counts_staging: buffer(device, "mesh counts staging", (GCOUNTS_U32 * 4) as u64,
                wgpu::BufferUsages::MAP_READ | wgpu::BufferUsages::COPY_DST),
            verts_staging: buffer(device, "mesh verts staging", OUT_BYTES,
                wgpu::BufferUsages::MAP_READ | wgpu::BufferUsages::COPY_DST),
            env: buffer(device, "mesh env", size_of::<GpuEnv>() as u64,
                wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST),
            pending: Vec::new(),
            inflight: None,
            counts_scratch: Vec::new(),
            bind: None,
            generation: 0,
            remesh_pending: Vec::new(),
            logged: false,
        })
    }

    fn grow(device: &wgpu::Device, queue: &wgpu::Queue, old: &wgpu::Buffer, label: &str, cap: &mut u64, need: u64) -> wgpu::Buffer {
        let new_cap = (*cap).max(need).next_power_of_two();
        let new = buffer(device, label, new_cap,
            wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::COPY_SRC);
        let mut encoder = device.create_command_encoder(&Default::default());
        encoder.copy_buffer_to_buffer(old, 0, &new, 0, *cap);
        queue.submit([encoder.finish()]);
        *cap = new_cap;
        new
    }

    /// Uploads the rebuilt state/quad table. Buffers regrow geometrically; the
    /// bind group is rebuilt lazily at the next dispatch.
    pub fn set_states(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, table: &StateTable) {
        let sbytes = (table.states.len() * size_of::<GpuStateDef>()) as u64;
        let qbytes = (table.quads.len() * size_of::<GpuQuadDef>()) as u64;
        if sbytes > self.states_cap {
            self.states = Self::grow(device, queue, &self.states, "mesh states", &mut self.states_cap, sbytes);
        }
        if qbytes > self.quads_cap {
            self.quads = Self::grow(device, queue, &self.quads, "mesh quads", &mut self.quads_cap, qbytes);
        }
        queue.write_buffer(&self.states, 0, bytemuck::cast_slice(&table.states));
        queue.write_buffer(&self.quads, 0, bytemuck::cast_slice(&table.quads));
        self.bind = None;
    }

    pub fn set_env(&mut self, queue: &wgpu::Queue, has_sky: bool, ambient_occlusion: bool) {
        queue.write_buffer(&self.env, 0, bytemuck::bytes_of(&GpuEnv {
            has_sky: u32::from(has_sky), ao_enabled: u32::from(ambient_occlusion), _pad: [0; 2],
        }));
    }

    /// The slot's light-override page index+1 (`GpuSlot.head.z`), allocated
    /// lazily — a section without `LIGHT_CUSTOM` records never takes a page.
    /// Pages index the `gextras` tail, which grows geometrically.
    fn alloc_page(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, slot: u32) -> u32 {
        self.free_page(slot);
        if let Some(page) = self.page_free.pop() {
            return page;
        }
        let page = self.page_next;
        self.page_next += 1;
        let need = ((PAGES_BASE + self.page_next as usize * PAGE_U32S) * 4) as u64;
        if need > self.gextras_cap {
            self.gextras = Self::grow(device, queue, &self.gextras, "mesh extras", &mut self.gextras_cap, need);
            self.bind = None;
        }
        page
    }

    fn free_page(&mut self, slot: u32) {
        if let Some(old) = self.slot_pages.get_mut(slot as usize) {
            let page = std::mem::take(old);
            if page != 0 {
                self.page_free.push(page - 1);
            }
        }
    }

    /// Stores or replaces a section's slot and override payload; `None` frees it.
    pub fn put_section(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, pos: IVec3,
                       slot: Option<&GpuSlot>, extras: Option<Arc<GpuSectionExtras>>) {
        let Some(slot) = slot else {
            self.remove_section(pos);
            return;
        };
        let index = match self.slot_pos.get(&pos).copied() {
            Some(index) => index,
            None => match self.slot_free.pop() {
                Some(index) => index,
                None if u64::from(self.slot_next) < self.slot_cap => {
                    let index = self.slot_next;
                    self.slot_next += 1;
                    index
                }
                None => {
                    if !self.logged {
                        self.logged = true;
                        log::warn!(target: "rustvulkan", "GPU section store full ({} slots); extra sections stay CPU-meshed", self.slot_cap);
                    }
                    return;
                }
            },
        };
        let page = match &extras {
            Some(ex) if !ex.light_page.is_empty() => {
                debug_assert_eq!(ex.light_page.len(), 4096);
                let page = self.alloc_page(device, queue, index);
                let base = PAGES_BASE + page as usize * PAGE_U32S;
                queue.write_buffer(&self.gextras, (base * 4) as u64, bytemuck::cast_slice(&ex.light_page));
                page + 1
            }
            _ => {
                self.free_page(index);
                0
            }
        };
        if self.slot_pages.len() <= index as usize {
            self.slot_pages.resize(index as usize + 1, 0);
        }
        self.slot_pages[index as usize] = page;
        let mut slot = *slot;
        slot.head[2] = page;
        self.slot_pos.insert(pos, index);
        match extras {
            Some(ex) => {
                self.extras.insert(pos, ex);
            }
            None => {
                self.extras.remove(&pos);
            }
        }
        self.pending_slots.push((index, slot));
    }

    /// Writes the staged slot words: sections are allocated mostly in
    /// sequence, so sorting by index and coalescing adjacent runs turns a
    /// flood of per-section `write_buffer` calls into a few ranged writes.
    pub fn flush_slots(&mut self, queue: &wgpu::Queue) {
        if self.pending_slots.is_empty() {
            return;
        }
        let mut pending = std::mem::take(&mut self.pending_slots);
        // A slot freed and reused within one batch appears twice — the stable
        // sort keeps the newer word last, so deduping by index keeps it.
        pending.sort_by_key(|(index, _)| *index);
        pending.dedup_by(|next, prev| {
            if prev.0 == next.0 {
                *prev = *next;
            }
            prev.0 == next.0
        });
        let mut run: Vec<GpuSlot> = Vec::new();
        let mut run_start = 0u32;
        for (index, slot) in pending {
            if run.last().is_some_and(|_| index != run_start + run.len() as u32) {
                queue.write_buffer(&self.slots, u64::from(run_start) * SLOT_BYTES, bytemuck::cast_slice(&run));
                run.clear();
            }
            if run.is_empty() {
                run_start = index;
            }
            run.push(slot);
        }
        if !run.is_empty() {
            queue.write_buffer(&self.slots, u64::from(run_start) * SLOT_BYTES, bytemuck::cast_slice(&run));
        }
    }

    pub fn remove_section(&mut self, pos: IVec3) {
        if let Some(index) = self.slot_pos.remove(&pos) {
            self.free_page(index);
            self.slot_free.push(index);
        }
        self.extras.remove(&pos);
    }

    /// World reset: drop every slot and any results still in flight.
    pub fn clear(&mut self) {
        self.pending_slots.clear();
        self.slot_pos.clear();
        self.slot_free.clear();
        self.slot_next = 0;
        for page in self.slot_pages.drain(..) {
            if page != 0 {
                self.page_free.push(page - 1);
            }
        }
        self.extras.clear();
        self.pending.clear();
        self.generation += 1;
        self.remesh_pending.clear();
    }

    /// Queues a section for the next dispatch; halo slots resolve at submit.
    /// `epoch` is the renderer's per-section mesh generation — see `MeshOut`.
    pub fn enqueue(&mut self, pos: IVec3, occlusion: Metadata, tints: Option<Arc<[u32; 768]>>, epoch: u64) {
        self.pending.push(PendingJob { pos, occlusion, tints, epoch });
    }

    fn bind_group(&mut self, device: &wgpu::Device) -> &wgpu::BindGroup {
        if self.bind.is_none() {
            self.bind = Some(device.create_bind_group(&wgpu::BindGroupDescriptor {
                label: Some("mesh_gpu"),
                layout: &self.layout,
                entries: &[
                    wgpu::BindGroupEntry { binding: 0, resource: self.states.as_entire_binding() },
                    wgpu::BindGroupEntry { binding: 1, resource: self.quads.as_entire_binding() },
                    wgpu::BindGroupEntry { binding: 2, resource: self.slots.as_entire_binding() },
                    wgpu::BindGroupEntry { binding: 3, resource: self.jobs.as_entire_binding() },
                    wgpu::BindGroupEntry { binding: 4, resource: self.tints.as_entire_binding() },
                    wgpu::BindGroupEntry { binding: 5, resource: self.out.as_entire_binding() },
                    wgpu::BindGroupEntry { binding: 6, resource: self.counts.as_entire_binding() },
                    wgpu::BindGroupEntry { binding: 7, resource: self.env.as_entire_binding() },
                    wgpu::BindGroupEntry { binding: 8, resource: self.lut.as_entire_binding() },
                    wgpu::BindGroupEntry { binding: 9, resource: self.gextras.as_entire_binding() },
                    wgpu::BindGroupEntry { binding: 10, resource: self.cqdefs.as_entire_binding() },
                ],
            }));
        }
        self.bind.as_ref().unwrap()
    }

    /// Drives the two-phase readback and launches pending jobs. Returns finished
    /// meshes plus the sections that must fall back to the CPU mesher.
    pub fn frame(&mut self, device: &wgpu::Device, queue: &wgpu::Queue) -> FrameOut {
        let _ = device.poll(wgpu::PollType::Poll);
        let mut out = FrameOut::default();
        out.remesh.append(&mut self.remesh_pending);
        self.collect(device, queue, &mut out);
        self.submit(device, queue);
        out
    }

    fn collect(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, out: &mut FrameOut) {
        // Phase 1: the counts map resolved → size and submit the vertex copy.
        let counts_ready = matches!(
            self.inflight.as_ref().map(|i| &i.stage),
            Some(Stage::Counts(rx)) if matches!(rx.try_recv(), Ok(Ok(())))
        );
        if counts_ready {
            self.collect_counts(device, queue);
        }
        // Phase 2: the vertex map resolved → build output meshes.
        let verts_ready = matches!(
            self.inflight.as_ref().map(|i| &i.stage),
            Some(Stage::Verts(rx)) if matches!(rx.try_recv(), Ok(Ok(())))
        );
        if verts_ready {
            self.collect_verts(out);
        }
    }

    fn collect_counts(&mut self, device: &wgpu::Device, queue: &wgpu::Queue) {
        let counts: Vec<u32> = {
            let view = self.counts_staging.slice(..).get_mapped_range().unwrap();
            bytemuck::cast_slice::<u8, u32>(&view[..GCOUNTS_U32 * 4]).to_vec()
        };
        self.counts_staging.unmap();
        let Some(inflight) = self.inflight.as_mut() else { return };
        if inflight.generation != self.generation {
            self.inflight = None;
            return;
        }
        let (mut o_bytes, mut t_bytes) = (0u64, 0u64);
        let mut drops = Vec::new();
        for (k, job) in inflight.jobs.iter().enumerate() {
            let rec = &counts[GCOUNTS_HEADER + k * GCOUNTS_STRIDE..][..GCOUNTS_STRIDE];
            if rec[4] & OUT_OVERFLOW != 0 {
                drops.push(job.pos);
            } else {
                o_bytes = o_bytes.max(u64::from(rec[0] + rec[1]) * 16);
                t_bytes = t_bytes.max(u64::from(rec[2] + rec[3]) * 16);
            }
        }
        inflight.remesh.extend(drops);
        self.counts_scratch = counts[GCOUNTS_HEADER..].to_vec();
        let mut encoder = device.create_command_encoder(&Default::default());
        if o_bytes > 0 {
            encoder.copy_buffer_to_buffer(&self.out, 0, &self.verts_staging, 0, o_bytes);
        }
        if t_bytes > 0 {
            encoder.copy_buffer_to_buffer(&self.out, OPAQUE_POOL_BYTES, &self.verts_staging, OPAQUE_POOL_BYTES, t_bytes);
        }
        queue.submit([encoder.finish()]);
        let (tx, rx) = mpsc::channel();
        self.verts_staging.slice(..).map_async(wgpu::MapMode::Read, move |r| { let _ = tx.send(r); });
        if let Some(inflight) = self.inflight.as_mut() {
            inflight.stage = Stage::Verts(rx);
        }
    }

    fn collect_verts(&mut self, out: &mut FrameOut) {
        let Some(mut inflight) = self.inflight.take() else { return };
        {
            let view = self.verts_staging.slice(..).get_mapped_range().unwrap();
            if inflight.generation == self.generation {
                for (k, job) in inflight.jobs.drain(..).enumerate() {
                    let rec = &self.counts_scratch[k * GCOUNTS_STRIDE..][..GCOUNTS_STRIDE];
                    if rec[4] & OUT_OVERFLOW != 0 {
                        continue;
                    }
                    let read = |base: u64, len: u32, off: u64| {
                        let s = (off + base * 16) as usize;
                        let e = s + len as usize * 16;
                        bytemuck::cast_slice::<u8, [GpuVertex; 4]>(&view[s..e]).to_vec()
                    };
                    let opaque = read(u64::from(rec[0]), rec[1], 0);
                    let translucent = read(u64::from(rec[2]), rec[3], OPAQUE_POOL_BYTES);
                    let mut occlusion = job.occlusion;
                    occlusion.bounded = rec[4] & OUT_BOUNDED != 0;
                    out.meshes.push(MeshOut { pos: job.pos, occlusion, opaque, translucent, epoch: job.epoch });
                }
            }
        }
        self.verts_staging.unmap();
        out.remesh.append(&mut inflight.remesh);
    }

    fn submit(&mut self, device: &wgpu::Device, queue: &wgpu::Queue) {
        if self.inflight.is_some() || self.pending.is_empty() {
            return;
        }
        let mut jobs: Vec<GpuJob> = Vec::new();
        let mut metas: Vec<PendingJob> = Vec::new();
        let mut tint_words: Vec<u32> = Vec::new();
        // Per-dispatch extras: every job's JSTRIDE region (cq index + flat +
        // tint records) and the shared custom-quad arena appended job by job.
        let mut extras_words: Vec<u32> = Vec::new();
        let mut cq_words: Vec<GpuQuadDef> = Vec::new();
        let mut declined: Vec<IVec3> = Vec::new();
        let take = self.pending.len().min(MAX_JOBS);
        for pending in self.pending.drain(..take) {
            let Some(_) = self.slot_pos.get(&pending.pos) else {
                self.remesh_pending.push(pending.pos);
                continue;
            };
            let mut slots = [NO_SLOT; 27];
            for dz in -1..=1i32 {
                for dy in -1..=1i32 {
                    for dx in -1..=1i32 {
                        let p = pending.pos + IVec3::new(dx, dy, dz);
                        slots[((dz + 1) * 9 + (dy + 1) * 3 + (dx + 1)) as usize] =
                            self.slot_pos.get(&p).copied().unwrap_or(NO_SLOT);
                    }
                }
            }
            // Job extras region: quad-source table, flat-light and tint
            // records. Per-job caps overflow to the CPU mesher.
            let extras = self.extras.get(&pending.pos);
            let jx = extras_words.len();
            extras_words.resize(jx + JSTRIDE, 0);
            let mut flat_count = 0u32;
            let mut tint_count = 0u32;
            if let Some(ex) = extras {
                if ex.flat.len() > FLAT_CAP || ex.tints.len() > TINT_CAP
                    || ex.cell_quads.iter().any(|(_, q)| q.len() > 255)
                {
                    extras_words.truncate(jx);
                    declined.push(pending.pos);
                    continue;
                }
                for (cell, defs) in &ex.cell_quads {
                    // `(def + 1) << 8 | count`: zero marks "no record", so the
                    // def index is biased; count is bounded by the check above.
                    extras_words[jx + JX_CQ + *cell as usize] =
                        ((cq_words.len() as u32 + 1) << 8) | defs.len() as u32;
                    cq_words.extend_from_slice(defs);
                }
                for (i, (cell, rec)) in ex.flat.iter().enumerate() {
                    let w = jx + JX_FLAT + i * 3;
                    extras_words[w] = u32::from(*cell);
                    extras_words[w + 1] = u32::from_le_bytes([rec[0], rec[1], rec[2], rec[3]]);
                    extras_words[w + 2] = u32::from_le_bytes([rec[4], rec[5], rec[6], 0]);
                }
                flat_count = ex.flat.len() as u32;
                for (i, (key, rgb)) in ex.tints.iter().enumerate() {
                    let w = jx + JX_TINT + i * 2;
                    extras_words[w] = u32::from(*key);
                    extras_words[w + 1] = *rgb;
                }
                tint_count = ex.tints.len() as u32;
            }
            let index = jobs.len() as u32;
            let tints_base = tint_words.len() as u32;
            match &pending.tints {
                Some(tints) => tint_words.extend_from_slice(&tints[..]),
                None => tint_words.extend_from_slice(&[NO_TINT; 768]),
            }
            jobs.push(GpuJob {
                pos: [pending.pos.x, pending.pos.y, pending.pos.z, 0],
                slots, tints_base, job_index: index, flat_count, tint_count, _pad: 0,
            });
            metas.push(pending);
        }
        self.remesh_pending.extend(declined);
        if jobs.is_empty() {
            return;
        }
        // gcounts cursors restart at zero each dispatch.
        queue.write_buffer(&self.counts, 0, &[0u8; 8]);
        queue.write_buffer(&self.jobs, 0, bytemuck::cast_slice(&jobs));
        queue.write_buffer(&self.tints, 0, bytemuck::cast_slice(&tint_words));
        if !extras_words.is_empty() {
            queue.write_buffer(&self.gextras, 0, bytemuck::cast_slice(&extras_words));
        }
        let cq_bytes = (cq_words.len() * size_of::<GpuQuadDef>()) as u64;
        if cq_bytes > 0 {
            if cq_bytes > self.cq_cap {
                self.cqdefs = Self::grow(device, queue, &self.cqdefs, "mesh custom quads", &mut self.cq_cap, cq_bytes);
                self.bind = None;
            }
            queue.write_buffer(&self.cqdefs, 0, bytemuck::cast_slice(&cq_words));
        }
        let mut encoder = device.create_command_encoder(&Default::default());
        {
            let mut pass = encoder.begin_compute_pass(&wgpu::ComputePassDescriptor {
                label: Some("mesh sections"), timestamp_writes: None,
            });
            pass.set_pipeline(&self.pipeline);
            pass.set_bind_group(0, self.bind_group(device), &[]);
            pass.dispatch_workgroups(jobs.len() as u32, 1, 1);
        }
        encoder.copy_buffer_to_buffer(&self.counts, 0, &self.counts_staging, 0, (GCOUNTS_U32 * 4) as u64);
        queue.submit([encoder.finish()]);
        let (tx, rx) = mpsc::channel();
        self.counts_staging.slice(..).map_async(wgpu::MapMode::Read, move |r| { let _ = tx.send(r); });
        self.inflight = Some(Inflight {
            jobs: metas, remesh: Vec::new(), stage: Stage::Counts(rx), generation: self.generation,
        });
    }

    /// Synchronous variant of `frame` for tests: submits pending jobs and waits
    /// for both readback phases.
    #[cfg(test)]
    pub fn run_sync(&mut self, device: &wgpu::Device, queue: &wgpu::Queue) -> FrameOut {
        self.submit(device, queue);
        let mut out = FrameOut::default();
        out.remesh.append(&mut self.remesh_pending);
        for _ in 0..1000 {
            self.collect(device, queue, &mut out);
            if self.inflight.is_none() {
                break;
            }
            let _ = device.poll(wgpu::PollType::wait_indefinitely());
        }
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::world::{flags, pack_quads, index, tint_kind, Blocks, Dir, StateInfo, StateQuad};
    use crate::Update;
    use glam::Vec3;
    use rustc_hash::FxHashSet;

    const AIR: u32 = 1;
    const STONE: u32 = 2;
    const GLASS: u32 = 6;
    const LEAVES: u32 = 7;
    const GRASS: u32 = 8;
    const WATER_GLASS: u32 = 9;
    const FLUID: u32 = 10;
    const FENCE: u32 = 11;
    const WATER: u32 = 12;
    const WATER_MID: u32 = 13;
    const WATER_FALL: u32 = 14;
    const LAVA: u32 = 15;
    const CUSTOM: u32 = 16;
    const LAMP: u32 = 17;
    const TINTCELL: u32 = 18;

    fn world() -> World {
        let mut w = World::default();
        let (mut d, mut r) = (FxHashSet::default(), Vec::new());
        let def = |flags, map_color| StateInfo { flags, map_color, tint: u32::MAX, ..Default::default() };
        let sprites: Arc<[[f32; 4]]> = Arc::from(vec![[0.0, 0.0, 0.25, 0.25], [0.25, 0.0, 0.5, 0.25], [0.0, 0.25, 0.25, 0.5]]);
        let fluid = |level: u32, model: &str, extra: u32| StateInfo {
            flags: flags::LIQUID | flags::LIGHT_PASSES | (3 << flags::LAYER_SHIFT)
                | (level << flags::LEVEL_SHIFT) | extra,
            map_color: 0x4040FF, tint: u32::MAX, model: model.into(),
            sprites: sprites.clone(), ..Default::default()
        };
        for (id, info) in [
            (AIR, def(flags::INVISIBLE | flags::LIGHT_PASSES, 0)),
            (STONE, def(flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES | flags::NORMAL_CUBE | flags::AMBIENT_OCCLUSION, 0x707070)),
            (GLASS, def(flags::FULL_CUBE | flags::COLLIDES | flags::SELF_CULL, 0)),
            (LEAVES, def(flags::FULL_CUBE | flags::COLLIDES | (1 << flags::LAYER_SHIFT), 0x48B518)),
            (GRASS, StateInfo {
                flags: flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES | flags::TINT_GRASS | flags::AMBIENT_OCCLUSION,
                map_color: 0x7FB238, tint: 0x112233, model: String::new(), ..Default::default()
            }),
            // Translucent cube: translucent quads take the second output stream.
            (WATER_GLASS, def(flags::FULL_CUBE | flags::COLLIDES | (3 << flags::LAYER_SHIFT), 0x4040FF)),
            (FLUID, def(flags::LIQUID, 0x4040FF)),
            // Face-solid but not opaque: fluid side faces use the overlay sprite.
            (FENCE, def(flags::FACE_SOLID | flags::COLLIDES, 0x885533)),
            (WATER, fluid(0, "fluid:minecraft:blocks/water_still", flags::TINT_WATER)),
            (WATER_MID, fluid(4, "fluid:minecraft:blocks/water_still", flags::TINT_WATER)),
            (WATER_FALL, fluid(9, "fluid:minecraft:blocks/water_still", flags::TINT_WATER)),
            (LAVA, fluid(0, "fluid:minecraft:blocks/lava_still", 0)),
            (CUSTOM, def(flags::QUADS_CUSTOM | flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES, 0xFF00FF)),
            // Java-lit lamp: no AO flag of its own so `flat_lights` reads the
            // seven-entry record; as a light-matrix neighbour it answers the
            // override page.
            (LAMP, def(flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES | flags::LIGHT_CUSTOM, 0xFFAA00)),
            // Two tinted quads at different tint indices, both Java-evaluated.
            (TINTCELL, StateInfo {
                flags: flags::OPAQUE | flags::COLLIDES | flags::TINT_CUSTOM,
                tint_kinds: tint_kind::CUSTOM as u64 | (tint_kind::CUSTOM as u64) << 4,
                map_color: 0x7FB238, tint: 0x112233,
                quads: Arc::new(vec![
                    StateQuad {
                        pos: [Vec3::new(0.0, 1.0, 0.0), Vec3::new(1.0, 1.0, 0.0), Vec3::new(1.0, 1.0, 1.0), Vec3::new(0.0, 1.0, 1.0)],
                        uv: [[0.0; 2]; 4], color: [u32::MAX; 4], cull: None,
                        face: Some(Dir::Up), diffuse: false, opaque: true,
                        tinted: true, tint_index: 0, layer: None,
                    },
                    StateQuad {
                        pos: [Vec3::new(0.0, 0.0, 0.0), Vec3::new(1.0, 0.0, 0.0), Vec3::new(1.0, 0.0, 1.0), Vec3::new(0.0, 0.0, 1.0)],
                        uv: [[0.0; 2]; 4], color: [u32::MAX; 4], cull: None,
                        face: Some(Dir::Down), diffuse: false, opaque: true,
                        tinted: true, tint_index: 1, layer: None,
                    },
                ]),
                ..Default::default()
            }),
        ] {
            w.apply(Update::StateDef(id, info), &mut d, &mut r);
        }
        w
    }

    fn put(w: &mut World, pos: IVec3, blocks: &[(i32, i32, i32, u32)]) {
        let mut ids = vec![AIR; crate::world::SECTION_VOLUME];
        for &(x, y, z, id) in blocks {
            ids[index(x, y, z)] = id;
        }
        w.apply(Update::Section(pos, Blocks::from_ids(&ids)), &mut FxHashSet::default(), &mut Vec::new());
    }

    /// The CPU `world.mesh()` output in the same packed form `MeshOut` carries.
    fn cpu_packed(w: &World, pos: IVec3) -> (Vec<[GpuVertex; 4]>, Vec<[GpuVertex; 4]>, Metadata) {
        let mesh = w.mesh(pos);
        let translucent: Vec<[GpuVertex; 4]> = mesh
            .translucent
            .as_chunks::<4>().0
            .iter()
            .map(|c| std::array::from_fn(|i| c[i].packed()))
            .collect();
        (pack_quads(&mesh.opaque), translucent, mesh.occlusion)
    }

    /// Uploads every section the world has plus the state table, then meshes
    /// `jobs` on the GPU and returns the results keyed on position.
    fn gpu_packed(
        mesher: &mut GpuMesher, device: &wgpu::Device, queue: &wgpu::Queue, w: &World, jobs: &[IVec3],
    ) -> FrameOut {
        mesher.set_states(device, queue, &StateTable::build(w));
        mesher.set_env(queue, w.gpu_has_sky(), w.gpu_ao());
        for pos in w.gpu_sections().collect::<Vec<_>>() {
            let slot = w.gpu_slot(pos);
            mesher.put_section(device, queue, pos, slot.as_deref(), w.gpu_extras(pos).map(Arc::new));
        }
        mesher.flush_slots(queue);
        for (epoch, &pos) in jobs.iter().enumerate() {
            mesher.enqueue(pos, w.gpu_occlusion(pos), w.gpu_tints(pos).map(Into::into), epoch as u64 + 1);
        }
        mesher.run_sync(device, queue)
    }

    fn assert_match(w: &World, got: &MeshOut) {
        let (opaque, translucent, occlusion) = cpu_packed(w, got.pos);
        assert_eq!(
            bytemuck::cast_slice::<_, u8>(&got.opaque), bytemuck::cast_slice::<_, u8>(&opaque),
            "opaque stream differs at {:?}", got.pos,
        );
        assert_eq!(
            bytemuck::cast_slice::<_, u8>(&got.translucent), bytemuck::cast_slice::<_, u8>(&translucent),
            "translucent stream differs at {:?}", got.pos,
        );
        assert_eq!(got.occlusion.trusted, occlusion.trusted);
        assert_eq!(got.occlusion.connectivity, occlusion.connectivity);
        assert_eq!(got.occlusion.bounded, occlusion.bounded);
    }

    #[test]
    fn eligibility_allows_customs_and_fluids() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, STONE)]);
        assert!(w.gpu_eligible(IVec3::ZERO));
        put(&mut w, IVec3::X, &[(0, 0, 0, WATER)]);
        assert!(w.gpu_eligible(IVec3::ZERO), "fluids take the GPU path");
        put(&mut w, IVec3::X, &[(0, 0, 0, CUSTOM)]);
        assert!(w.gpu_eligible(IVec3::ZERO), "custom quads take the GPU path now");
        assert!(w.gpu_eligible(IVec3::X));
    }

    #[test]
    #[ignore = "requires a GPU adapter"]
    fn gpu_mesh_matches_cpu_mesh() {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let limits = wgpu::DeviceDescriptor {
            required_limits: wgpu::Limits {
                max_buffer_size: adapter.limits().max_buffer_size,
                max_storage_buffer_binding_size: adapter.limits().max_storage_buffer_binding_size,
                max_storage_buffers_per_shader_stage: adapter.limits().max_storage_buffers_per_shader_stage,
                ..wgpu::Limits::default()
            },
            ..Default::default()
        };
        let (device, queue) = pollster::block_on(adapter.request_device(&limits)).unwrap();
        let Some(mut mesher) = GpuMesher::new(&device) else {
            panic!("adapter storage limit too small for the section store");
        };
        let mut w = world();
        // Centre fixture: opaque + self-cull + cutout + translucent + tinted cells,
        // plus borders against neighbours for cross-section culling.
        put(&mut w, IVec3::ZERO, &[
            (5, 5, 5, STONE), (6, 5, 5, STONE), (8, 8, 8, GLASS), (9, 8, 8, GLASS),
            (3, 3, 3, LEAVES), (4, 3, 3, LEAVES), (10, 10, 10, WATER_GLASS),
            (11, 10, 10, WATER_GLASS), (1, 0, 1, GRASS), (7, 7, 12, GRASS),
            (15, 0, 0, STONE), (0, 15, 15, GLASS),
            // Fluids: a lone source, a level pair (flow), falling water, lava,
            // an overlay side against the face-solid fence, and water at the
            // section border for cross-section same-fluid hiding.
            (2, 2, 2, WATER), (6, 2, 2, WATER_MID), (7, 2, 2, WATER),
            (10, 2, 2, WATER_FALL), (12, 2, 2, LAVA), (12, 4, 2, WATER),
            (12, 4, 3, FENCE), (15, 5, 5, WATER),
            // Custom paths: a Java-lit lamp beside AO-lit stone (flat records
            // + the matrix override), per-cell quads in present, present-empty
            // and absent forms, and a per-cell tinted pair.
            (4, 4, 4, LAMP), (4, 5, 4, STONE), (15, 6, 5, STONE),
            (14, 5, 5, CUSTOM), (13, 5, 5, CUSTOM), (14, 6, 5, CUSTOM),
            (9, 9, 9, TINTCELL),
        ]);
        put(&mut w, IVec3::X, &[(0, 0, 0, STONE), (2, 2, 2, LEAVES), (0, 5, 5, WATER), (1, 5, 5, WATER_MID), (0, 6, 5, LAMP)]);
        put(&mut w, IVec3::Y, &[(0, 15, 15, STONE), (5, 0, 5, WATER), (6, 0, 5, WATER_FALL)]);
        put(&mut w, IVec3::new(-1, 0, 0), &[(15, 0, 0, GLASS), (15, 5, 5, WATER)]);
        let (mut d, mut r) = (FxHashSet::default(), Vec::new());
        w.apply(Update::Light(IVec3::ZERO, Box::new([7u8; 4096])), &mut d, &mut r);
        w.apply(Update::Light(IVec3::X, Box::new([9u8; 4096])), &mut d, &mut r);
        w.apply(Update::Biome(1, [0x000000, 0, 0], 0), &mut d, &mut r);
        w.apply(Update::Biome(2, [0x909090, 0, 0], 0), &mut d, &mut r);
        let mut ids = Box::new([1u32; 256]);
        ids[0] = 2;
        w.apply(Update::ChunkBiomes(0, 0, ids), &mut d, &mut r);
        // The override records: the lamp's seven flat answers + own cell, the
        // section-X lamp feeding the (15,6,5) stone's matrix through the halo
        // page, per-cell quad lists (one replaced, one emptied), and the two
        // per-cell tint colours.
        let packed = |b: u32, s: u32| s << 20 | b << 4;
        let lamp_rec = [packed(15, 15), packed(1, 0), packed(2, 0), packed(3, 0), packed(4, 0), packed(5, 0), packed(6, 0)];
        w.apply(Update::LightOverrides(IVec3::ZERO, vec![(index(4, 4, 4) as u16, lamp_rec)]), &mut d, &mut r);
        w.apply(Update::LightOverrides(IVec3::X, vec![(index(0, 6, 5) as u16, lamp_rec)]), &mut d, &mut r);
        w.apply(Update::CellQuads(IVec3::ZERO, vec![
            (index(14, 5, 5) as u16, vec![StateQuad {
                pos: [Vec3::new(0.0, 0.875, 0.0), Vec3::new(1.0, 0.875, 0.0), Vec3::new(1.0, 0.875, 1.0), Vec3::new(0.0, 0.875, 1.0)],
                uv: [[0.0; 2]; 4], color: [u32::MAX; 4], cull: None,
                face: Some(Dir::Up), diffuse: true, opaque: true,
                tinted: false, tint_index: 0, layer: None,
            }]),
            (index(14, 6, 5) as u16, vec![]),
        ]), &mut d, &mut r);
        w.apply(Update::Tints(IVec3::ZERO, vec![
            (index(9, 9, 9) as u16, 0x0000FF),
            (index(9, 9, 9) as u16 | (1 << 12), 0xFF0000),
        ]), &mut d, &mut r);

        let jobs = [IVec3::ZERO, IVec3::X, IVec3::Y, IVec3::new(-1, 0, 0)];
        let out = gpu_packed(&mut mesher, &device, &queue, &w, &jobs);
        assert!(out.remesh.is_empty(), "unexpected CPU fallback: {:?}", out.remesh);
        assert_eq!(out.meshes.len(), jobs.len());
        for got in &out.meshes {
            assert_match(&w, got);
        }
    }

    /// A per-cell quad list over the shader's 255-entry cap declines to the
    /// CPU mesher rather than truncating.
    #[test]
    #[ignore = "requires a GPU adapter"]
    fn gpu_mesh_declines_oversized_extras() {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let limits = wgpu::DeviceDescriptor {
            required_limits: wgpu::Limits {
                max_buffer_size: adapter.limits().max_buffer_size,
                max_storage_buffer_binding_size: adapter.limits().max_storage_buffer_binding_size,
                max_storage_buffers_per_shader_stage: adapter.limits().max_storage_buffers_per_shader_stage,
                ..wgpu::Limits::default()
            },
            ..Default::default()
        };
        let (device, queue) = pollster::block_on(adapter.request_device(&limits)).unwrap();
        let Some(mut mesher) = GpuMesher::new(&device) else {
            panic!("adapter storage limit too small for the section store");
        };
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, CUSTOM)]);
        let (mut d, mut r) = (FxHashSet::default(), Vec::new());
        let quad = StateQuad {
            pos: [Vec3::ZERO; 4], uv: [[0.0; 2]; 4], color: [u32::MAX; 4], cull: None,
            face: None, diffuse: false, opaque: true, tinted: false, tint_index: 0, layer: None,
        };
        w.apply(Update::CellQuads(IVec3::ZERO, vec![(index(5, 5, 5) as u16, vec![quad; 256])]), &mut d, &mut r);
        let out = gpu_packed(&mut mesher, &device, &queue, &w, &[IVec3::ZERO]);
        assert!(out.meshes.is_empty());
        assert_eq!(out.remesh, vec![IVec3::ZERO]);
    }
}

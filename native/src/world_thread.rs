//! Dedicated world thread: owns the `World` mirror, applies terrain updates,
//! meshes dirty sections in parallel and hands finished meshes back. The render
//! thread forwards updates and uploads results, so it never waits for meshing.
//!
//! Ordering: both channels are FIFO. A mesh for a section re-dirtied later is
//! simply superseded by the newer mesh that follows it; `Removed`/`Reset` follow
//! every mesh produced before them.

use rustc_hash::{FxHashMap, FxHashSet};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::mpsc::{self, Receiver, RecvTimeoutError, Sender};
use std::time::{Duration, Instant};

use glam::{DVec3, IVec3, Vec3};

use crate::Update;
use crate::atlas::Image;
use crate::world::{Mesh, World};

/// Meshes sent but not yet consumed by the render thread before meshing pauses:
/// bounds memory when uploads (budgeted per frame) fall behind.
const MAX_OUTSTANDING: usize = 2048;

/// Neighbour-complete meshing. A section arriving marks itself and its six
/// neighbours dirty, so during a join every section was re-meshed as each
/// neighbour streamed in (~5-7 jobs per section). A dirty section now waits
/// until all six face neighbours have arrived (cleared sections count; the
/// world's top and bottom always do). Unlike a chunk-ring tracker, nothing is
/// hidden for good: sections near the eye mesh at once so the reveal is not
/// delayed, and the render-distance rim (neighbours that never come) meshes
/// once it has waited `SETTLE` and section arrivals have been `QUIET` that
/// long — the server paces chunks out, so a fixed timeout fired mid-stream on
/// sections whose neighbour chunk was simply still queued. `SETTLE_MAX` caps
/// the wait while the stream never pauses (flying into new terrain).
const NEAR_SQ: f32 = 3.0 * 3.0;
const SETTLE: Duration = Duration::from_millis(1500);
const QUIET: Duration = Duration::from_millis(500);
const SETTLE_MAX: Duration = Duration::from_secs(8);
const SWEEP: Duration = Duration::from_millis(100);
/// How often light-marked sections promote into the mesh queue. The queue
/// drains one pass per loop; a 200 ms window turns a relight burst into one
/// mark per section instead of one remesh per record.
const LIGHT_SWEEP: Duration = Duration::from_millis(200);

fn settled(since: Instant, last_section: Instant, now: Instant) -> bool {
    let waited = now.saturating_duration_since(since);
    waited >= SETTLE_MAX || waited >= SETTLE && now.saturating_duration_since(last_section) >= QUIET
}

/// Sections received per chunk column (bit `y`), whether air or not.
type Received = FxHashMap<(i32, i32), u16>;

const FACES: [IVec3; 6] = [IVec3::NEG_X, IVec3::X, IVec3::NEG_Y, IVec3::Y, IVec3::NEG_Z, IVec3::Z];

fn neighbours_received(received: &Received, pos: IVec3) -> bool {
    FACES.iter().all(|&d| {
        let p = pos + d;
        !(0..16).contains(&p.y) || received.get(&(p.x, p.z)).is_some_and(|m| m >> p.y & 1 != 0)
    })
}


/// Content-keyed mesh cache ceiling. A section's mesh is a pure function of
/// `World::mesh_key`, so finished meshes keep: rejoins, reloads and identical
/// resends replay as hits, and identical neighbourhoods share one `Arc<Mesh>`.
/// ~10-25k sections depending on density — roughly a full 32-chunk view —
/// evicted oldest-first.
const MESH_CACHE_MAX: usize = 384 * 1024 * 1024;

struct MeshCache {
    map: FxHashMap<u64, Arc<Mesh>>,
    order: std::collections::VecDeque<u64>,
    bytes: usize,
}

fn mesh_bytes(mesh: &Mesh) -> usize {
    std::mem::size_of::<Mesh>()
        + mesh.opaque.capacity() * std::mem::size_of::<[crate::world::Vertex; 4]>()
        + mesh.translucent.capacity() * std::mem::size_of::<crate::world::Vertex>()
}

impl MeshCache {
    fn get(&self, key: u64) -> Option<Arc<Mesh>> {
        self.map.get(&key).cloned()
    }

    fn insert(&mut self, key: u64, mesh: Arc<Mesh>) {
        self.bytes += mesh_bytes(&mesh);
        match self.map.insert(key, mesh) {
            // Same-key re-entry in one batch (identical sections miss and build
            // together): replace the payload's charge without double-counting
            // or queuing a second eviction entry that can't be reclaimed.
            Some(old) => self.bytes -= mesh_bytes(&old),
            None => self.order.push_back(key),
        }
        while self.bytes > MESH_CACHE_MAX {
            let Some(old) = self.order.pop_front() else { break };
            if let Some(m) = self.map.remove(&old) {
                self.bytes -= mesh_bytes(&m);
            }
        }
    }
}

pub enum ToWorld {
    Update(Update),
    /// Camera position in sections (nearest-first order), plus an occlusion
    /// safety query answered with `OcclusionSafe`.
    Eye { eye: Vec3, occlusion: Option<(DVec3, DVec3)> },
    /// The compute mesher declined this section (no slot, pool overflow):
    /// it is CPU-meshed from then on.
    Remesh(IVec3),
    /// The renderer has no compute mesher (storage binding too small): slot
    /// payloads and mesh jobs stop, every section takes the CPU path.
    GpuOff,
}

pub enum FromWorld {
    /// `Arc` because cache hits share one mesh across positions.
    Mesh(IVec3, Arc<Mesh>),
    Removed(IVec3),
    /// The world was reset: drop every mesh received so far.
    Reset,
    /// Environment textures (sun, moon phases, clouds) after an asset reload.
    Env([Option<Arc<Image>>; 3], u64),
    Samplers([Option<crate::terrain_sampling::SamplerState>; 4]),
    OcclusionSafe(bool),
    /// Sections still waiting to be meshed — open-queue count, parked
    /// (neighbour-incomplete) count — and the world's section total (the
    /// render thread's own mirror stays empty in threaded mode, so this is
    /// the only place that count exists).
    Pending(usize, usize, usize),
    /// The compute mesher's state/quad table and lighting environment, resent
    /// whenever state defs, sky presence or the AO flag change.
    GpuDefs(Arc<crate::gpu_mesh::StateTable>, bool, bool),
    /// One section's slot payload for the GPU store, plus its per-cell
    /// overrides (custom lights/tints/quads); sent for every section the mesh
    /// pass touches so neighbouring jobs always see current halo data.
    GpuSection(IVec3, Arc<crate::gpu_mesh::GpuSlot>, Option<Arc<crate::gpu_mesh::GpuSectionExtras>>),
    /// A compute-mesh job: occlusion metadata plus the flattened biome grids.
    GpuMesh(IVec3, crate::occlusion::Metadata, Option<Arc<[u32; 768]>>),
}

pub struct WorldThread {
    tx: Sender<ToWorld>,
    rx: Receiver<FromWorld>,
    outstanding: Arc<AtomicUsize>,
    dead: AtomicBool,
}

impl WorldThread {
    pub fn spawn() -> std::io::Result<Self> {
        let (to_tx, to_rx) = mpsc::channel();
        let (from_tx, from_rx) = mpsc::channel();
        let outstanding = Arc::new(AtomicUsize::new(0));
        let counter = outstanding.clone();
        std::thread::Builder::new().name("rustvulkan-world".into())
            .spawn(move || run(&to_rx, &from_tx, &counter))?;
        Ok(Self { tx: to_tx, rx: from_rx, outstanding, dead: AtomicBool::new(false) })
    }

    pub fn send(&self, message: ToWorld) {
        if self.tx.send(message).is_err() && !self.dead.swap(true, Ordering::Relaxed) {
            log::error!(target: "rustvulkan", "world thread stopped receiving updates");
        }
    }

    pub fn try_recv(&self) -> Option<FromWorld> {
        self.rx.try_recv().ok()
    }

    /// The render thread consumed (uploaded or dropped) `count` meshes.
    pub fn consumed(&self, count: usize) {
        self.outstanding.fetch_sub(count.min(self.outstanding.load(Ordering::Acquire)), Ordering::AcqRel);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::world::{Blocks, StateInfo, flags};

    fn next(thread: &WorldThread, want: impl Fn(&FromWorld) -> bool) -> FromWorld {
        let deadline = std::time::Instant::now() + Duration::from_secs(10);
        while std::time::Instant::now() < deadline {
            if let Some(message) = thread.try_recv()
                && want(&message)
            {
                return message;
            }
            std::thread::sleep(Duration::from_millis(1));
        }
        panic!("world thread did not answer");
    }

    #[test]
    fn meshes_sections_asynchronously_and_reports_removals_and_resets() {
        let thread = WorldThread::spawn().unwrap();
        thread.send(ToWorld::Update(Update::StateDef(1, StateInfo {
            model: "minecraft:block/stone".into(), flags: flags::FULL_CUBE, ..Default::default()
        })));
        thread.send(ToWorld::Update(Update::Section(IVec3::ZERO, Blocks::Uniform(1))));
        let FromWorld::Mesh(pos, mesh) = next(&thread, |m| matches!(m, FromWorld::Mesh(..))) else { unreachable!() };
        assert_eq!(pos, IVec3::ZERO);
        assert!(!mesh.opaque.is_empty(), "a lone solid section shows all six faces");
        thread.consumed(1);
        thread.send(ToWorld::Update(Update::UnloadChunk(0, 0)));
        assert!(matches!(next(&thread, |m| matches!(m, FromWorld::Removed(_))), FromWorld::Removed(p) if p == IVec3::ZERO));
        thread.send(ToWorld::Update(Update::Reset));
        next(&thread, |m| matches!(m, FromWorld::Reset));
    }

    fn stone_thread() -> WorldThread {
        let thread = WorldThread::spawn().unwrap();
        thread.send(ToWorld::Update(Update::StateDef(1, StateInfo {
            model: "minecraft:block/stone".into(), flags: flags::FULL_CUBE, ..Default::default()
        })));
        thread
    }

    fn meshes_within(thread: &WorldThread, pos: IVec3, wait: Duration) -> usize {
        let deadline = Instant::now() + wait;
        let mut count = 0;
        while Instant::now() < deadline {
            if let Some(FromWorld::Mesh(p, _)) = thread.try_recv()
                && p == pos
            {
                count += 1;
                thread.consumed(1);
            }
            std::thread::sleep(Duration::from_millis(1));
        }
        count
    }

    #[test]
    fn far_sections_wait_for_their_neighbourhood_and_mesh_once() {
        let thread = stone_thread();
        let far = IVec3::new(20, 4, 0);
        thread.send(ToWorld::Update(Update::Section(far, Blocks::Uniform(1))));
        assert_eq!(meshes_within(&thread, far, Duration::from_millis(300)), 0, "parked until neighbours arrive");
        // Neighbours stream in one by one: solid ones re-mark `far`, air ones
        // only wake it; either way it meshes once, when the last one lands.
        for (i, d) in FACES.iter().enumerate() {
            let blocks = if i % 2 == 0 { Blocks::Uniform(1) } else { Blocks::Uniform(0) };
            thread.send(ToWorld::Update(Update::Section(far + *d, blocks)));
        }
        assert_eq!(meshes_within(&thread, far, Duration::from_millis(500)), 1);
    }

    #[test]
    fn rim_sections_mesh_after_settling() {
        let thread = stone_thread();
        let rim = IVec3::new(-30, 2, 7);
        thread.send(ToWorld::Update(Update::Section(rim, Blocks::Uniform(1))));
        assert_eq!(meshes_within(&thread, rim, SETTLE - Duration::from_millis(300)), 0);
        assert_eq!(meshes_within(&thread, rim, Duration::from_millis(1500)), 1, "never hidden for good");
    }
}

fn run(rx: &Receiver<ToWorld>, tx: &Sender<FromWorld>, outstanding: &AtomicUsize) {
    let mut world = World::default();
    let mut dirty = FxHashSet::default();
    let mut removed = Vec::new();
    let mut eye = Vec3::ZERO;
    let mut atlas_version = None;
    let mut samplers = None;
    let mut reported = (usize::MAX, usize::MAX, usize::MAX);
    // Reused work buffers: a 20k-section join re-collects `order` every pass —
    // retaining capacity avoids ~280KB of churn per pass.
    let mut order = Vec::new();
    let mut present = Vec::new();
    let mut gone = Vec::new();
    let mut cache = MeshCache { map: FxHashMap::default(), order: std::collections::VecDeque::new(), bytes: 0 };
    let mut miss = Vec::new();
    // GPU meshing: `nogpumesh` keeps every section on the CPU path; `defs_dirty`
    // resends the state table/env after def or lighting-flag changes; `force_cpu`
    // pins sections the renderer declined (slot store full, output overflow).
    // `nogpumesh` keeps every section on the CPU path; the threaded unit tests
    // assert on CPU `Mesh` messages, so the compute path is disabled there too.
    let mut gpu_mesh = !crate::renderer::debug_enabled("nogpumesh") && !cfg!(test);
    let mut defs_dirty = gpu_mesh;
    let mut force_cpu = FxHashSet::default();
    let mut cpu_only = Vec::new();
    let mut miss_pos = Vec::new();
    let mut results = Vec::new();
    let mut received = Received::default();
    // Waiting sections and when they first waited; parked ones are out of `dirty`.
    let mut deferred: FxHashMap<IVec3, Instant> = FxHashMap::default();
    let mut last_sweep = Instant::now();
    let mut last_section = Instant::now();
    // Light-only marks batch on a slow sweep: block changes remesh instantly
    // and read the latest light either way, so pure relight traffic (the
    // Nether's continuous lava relighting) doesn't need per-record remeshes.
    let mut light_dirty: FxHashSet<IVec3> = FxHashSet::default();
    let mut halo: FxHashSet<IVec3> = FxHashSet::default();
    let mut last_light = Instant::now();
    loop {
        // Block while idle; poll briefly while there is meshing to do.
        let first = if dirty.is_empty() || outstanding.load(Ordering::Acquire) >= MAX_OUTSTANDING {
            match rx.recv_timeout(Duration::from_millis(if dirty.is_empty() { 100 } else { 1 })) {
                Ok(message) => Some(message),
                Err(RecvTimeoutError::Timeout) => None,
                Err(RecvTimeoutError::Disconnected) => return,
            }
        } else {
            None
        };
        for message in first.into_iter().chain(rx.try_iter()) {
            match message {
                ToWorld::Update(update) => {
                    match &update {
                        Update::Section(pos, _) if (0..16).contains(&pos.y) => {
                            let mask = received.entry((pos.x, pos.z)).or_default();
                            // Only a first receipt means a neighbour chunk was
                            // still queued: resends are churn, not stream
                            // progress. Refreshing `last_section` on resends
                            // held parked sections at SETTLE_MAX under steady
                            // resend traffic instead of settling on QUIET.
                            if *mask >> pos.y & 1 == 0 {
                                *mask |= 1 << pos.y;
                                last_section = Instant::now();
                            }
                            // An air neighbour marks nothing in `apply` (it was
                            // never present): wake parked neighbours explicitly.
                            for d in FACES {
                                if deferred.contains_key(&(*pos + d)) {
                                    dirty.insert(*pos + d);
                                }
                            }
                        }
                        Update::UnloadChunk(cx, cz) => {
                            received.remove(&(*cx, *cz));
                        }
                        Update::Reset | Update::UnloadWorld => {
                            received.clear();
                            deferred.clear();
                            light_dirty.clear();
                        }
                        _ => {}
                    }
                    let reset = matches!(update, Update::Reset | Update::UnloadWorld);
                    defs_dirty |= matches!(update, Update::StateDef(..) | Update::WorldFlags(..) | Update::AmbientOcclusion(..));
                    // Light updates batch in `light_dirty`; `self.light` still
                    // updates inside `apply`, so an instant block-driven remesh
                    // always reads current light.
                    if matches!(&update, Update::Light(..)) {
                        world.apply(update, &mut light_dirty, &mut removed);
                    } else {
                        world.apply(update, &mut dirty, &mut removed);
                    }
                    for pos in removed.drain(..) {
                        dirty.remove(&pos);
                        deferred.remove(&pos);
                        light_dirty.remove(&pos);
                        // Declines pin by position, not by section content —
                        // a freed position must not stay CPU-only forever.
                        force_cpu.remove(&pos);
                        let _ = tx.send(FromWorld::Removed(pos));
                    }
                    if reset {
                        force_cpu.clear();
                        defs_dirty = gpu_mesh;
                        let _ = tx.send(FromWorld::Reset);
                    }
                }
                ToWorld::Remesh(pos) => {
                    force_cpu.insert(pos);
                    dirty.insert(pos);
                }
                ToWorld::GpuOff => gpu_mesh = false,
                ToWorld::Eye { eye: at, occlusion } => {
                    eye = at;
                    if let Some((min, max)) = occlusion {
                        let _ = tx.send(FromWorld::OcclusionSafe(world.occlusion_camera_safe(min, max)));
                    }
                }
            }
        }
        let (env, version) = world.env_snapshot();
        if atlas_version != Some(version) {
            atlas_version = Some(version);
            let _ = tx.send(FromWorld::Env(env, version));
        }
        let current = world.terrain_samplers();
        if samplers != Some(current) {
            samplers = Some(current);
            let _ = tx.send(FromWorld::Samplers(current));
        }
        if defs_dirty {
            defs_dirty = false;
            let _ = tx.send(FromWorld::GpuDefs(
                Arc::new(crate::gpu_mesh::StateTable::build(&world)),
                world.gpu_has_sky(),
                world.gpu_ao(),
            ));
        }
        if !deferred.is_empty() && last_sweep.elapsed() >= SWEEP {
            last_sweep = Instant::now();
            for (&pos, &since) in &deferred {
                // Sections parked while far promote immediately once the eye
                // reaches them — a missing-neighbour hole near the player is
                // worse than the stale-halo remesh when the neighbour lands.
                if settled(since, last_section, last_sweep)
                    || pos.as_vec3().distance_squared(eye) <= NEAR_SQ
                {
                    dirty.insert(pos);
                }
            }
        }
        if !light_dirty.is_empty() && last_light.elapsed() >= LIGHT_SWEEP {
            last_light = Instant::now();
            // Sections already queued (or parked for neighbours) remesh with
            // current light anyway.
            light_dirty.retain(|p| !dirty.contains(p) && !deferred.contains_key(p));
            dirty.extend(light_dirty.drain());
        }
        if !dirty.is_empty() && outstanding.load(Ordering::Acquire) < MAX_OUTSTANDING {
            // Nearest-first without a full sort: a 20k-section join queue ran an
            // O(n log n) sort per loop pass to pick ~28 sections; a partition
            // finds the nearest N in O(n). Order *within* the batch doesn't
            // matter — the workers pull them concurrently anyway.
            order.clear();
            order.extend(dirty.iter().copied());
            let take = (crate::renderer::mesh_workers() * 4).min(order.len());
            if take > 0 {
                order.select_nth_unstable_by(take - 1, |a, b| {
                    a.as_vec3().distance_squared(eye).total_cmp(&b.as_vec3().distance_squared(eye))
                });
                order.truncate(take);
            }
            present.clear();
            gone.clear();
            for &pos in &order {
                if world.contains(pos) { present.push(pos) } else { gone.push(pos) }
            }
            for pos in gone.drain(..) {
                dirty.remove(&pos);
                deferred.remove(&pos);
                light_dirty.remove(&pos);
                force_cpu.remove(&pos);
                let _ = tx.send(FromWorld::Removed(pos));
            }
            cpu_only.clear();
            if gpu_mesh {
                // Every touched section ships its slot payload first: halo reads
                // by neighbouring jobs need it whether or not this section
                // itself takes the compute path.
                for &pos in &present {
                    if let Some(slot) = world.gpu_slot(pos) {
                        let _ = tx.send(FromWorld::GpuSection(
                            pos, slot.into(), world.gpu_extras(pos).map(Arc::new),
                        ));
                    }
                }
                // A dispatched job also reads all 26 neighbours' slots (the
                // mesher samples a ±1 cube for culling, AO and light) — one
                // left dirty outside this batch (`order` truncates to `take`)
                // would bake stale border cells into the job's mesh for good.
                halo.clear();
                for &pos in &present {
                    for dz in -1..=1 {
                        for dy in -1..=1 {
                            for dx in -1..=1 {
                                let n = pos + IVec3::new(dx, dy, dz);
                                if n != pos && !present.contains(&n) && dirty.contains(&n) && world.contains(n) {
                                    halo.insert(n);
                                }
                            }
                        }
                    }
                }
                for &pos in &halo {
                    if let Some(slot) = world.gpu_slot(pos) {
                        let _ = tx.send(FromWorld::GpuSection(
                            pos, slot.into(), world.gpu_extras(pos).map(Arc::new),
                        ));
                    }
                }
            }
            // After the slot payloads (neighbours' halo reads need them now),
            // before any job: park sections whose neighbourhood is incomplete.
            let now = Instant::now();
            present.retain(|&pos| {
                let ready = pos.as_vec3().distance_squared(eye) <= NEAR_SQ
                    || neighbours_received(&received, pos)
                    || deferred.get(&pos).is_some_and(|&since| settled(since, last_section, now));
                if ready {
                    deferred.remove(&pos);
                    // The job reads current light; a batched light mark left
                    // behind would only re-mesh this section a second time.
                    light_dirty.remove(&pos);
                } else {
                    dirty.remove(&pos);
                    deferred.entry(pos).or_insert(now);
                }
                ready
            });
            if gpu_mesh {
                // The compute mesher owns the standard path; previously
                // declined sections stay on the CPU.
                for &pos in &present {
                    if force_cpu.contains(&pos) || !world.gpu_eligible(pos) {
                        cpu_only.push(pos);
                    } else {
                        dirty.remove(&pos);
                        light_dirty.remove(&pos);
                        outstanding.fetch_add(1, Ordering::AcqRel);
                        let _ = tx.send(FromWorld::GpuMesh(
                            pos, world.gpu_occlusion(pos), world.gpu_tints(pos).map(Into::into),
                        ));
                    }
                }
            } else {
                cpu_only.extend(present.iter().copied());
            }
            // Probe the content cache before spending workers: hits replay
            // instantly, misses mesh in parallel then insert.
            miss.clear();
            miss_pos.clear();
            results.clear();
            results.resize_with(cpu_only.len(), || None);
            for (i, &pos) in cpu_only.iter().enumerate() {
                let key = world.mesh_key(pos);
                match cache.get(key) {
                    Some(mesh) => results[i] = Some(mesh),
                    None => {
                        miss.push((i, key));
                        miss_pos.push(pos);
                    }
                }
            }
            let built = crate::renderer::mesh_parallel(&world, &miss_pos);
            for ((i, key), mesh) in miss.iter().copied().zip(built) {
                let mesh = Arc::new(mesh);
                cache.insert(key, mesh.clone());
                results[i] = Some(mesh);
            }
            for (pos, mesh) in cpu_only.iter().copied().zip(results.iter_mut()) {
                dirty.remove(&pos);
                light_dirty.remove(&pos);
                outstanding.fetch_add(1, Ordering::AcqRel);
                let _ = tx.send(FromWorld::Mesh(pos, mesh.take().unwrap()));
            }
        }
        // Parked sections are still owed meshes (the overlap with `dirty` —
        // re-marked parked sections not yet re-checked — is transient).
        let counts = (dirty.len() + light_dirty.len() + deferred.len(), deferred.len(), world.section_count());
        if counts != reported {
            reported = counts;
            let _ = tx.send(FromWorld::Pending(counts.0, counts.1, counts.2));
        }
    }
}

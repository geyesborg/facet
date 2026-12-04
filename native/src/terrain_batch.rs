use std::ops::Range;
use std::sync::{Arc, Mutex};

use crate::lock;
/// The arena holds packed GPU vertices (`world::GpuVertex`, 16 bytes).
use crate::world::GpuVertex as Vertex;

pub const FEATURES: wgpu::Features = wgpu::Features::INDIRECT_FIRST_INSTANCE;
const MAX_VERTICES_BYTES: u64 = 1024 * 1024 * 1024;
const INITIAL_VERTICES: u64 = 1024 * size_of::<Vertex>() as u64;
const MAX_DRAWS: usize = 65_536;

pub fn supported(features: wgpu::Features, flags: wgpu::DownlevelFlags) -> bool {
    features.contains(FEATURES) && flags.contains(wgpu::DownlevelFlags::INDIRECT_EXECUTION)
}

#[derive(Clone, Default, Debug)]
pub(crate) struct Ranges {
    end: u32,
    free: Vec<Range<u32>>,
}

impl Ranges {
    /// Highest unit offset ever handed out: what the backing buffer must cover.
    pub(crate) fn end(&self) -> u32 {
        self.end
    }

    fn live(&self) -> u32 {
        self.end - self.free.iter().map(|r| r.end - r.start).sum::<u32>()
    }

    fn largest_fit(&self, limit: u32) -> u32 {
        self.free.iter().map(|r| r.end - r.start).max().unwrap_or(0).max(limit - self.end)
    }

    fn fits(&self, count: u32, limit: u32, previous: Option<&Range<u32>>) -> bool {
        if count == 0 || count > limit {
            return false;
        }
        if previous.is_some_and(|r| r.end - r.start >= count) || self.largest_fit(limit) >= count {
            return true;
        }
        let Some(previous) = previous else { return false };
        let i = self.free.partition_point(|r| r.start < previous.start);
        let start = if i > 0 && self.free[i - 1].end == previous.start { self.free[i - 1].start } else { previous.start };
        let end = if previous.end == self.end {
            limit
        } else {
            self.free.get(i).filter(|r| r.start == previous.end).map_or(previous.end, |r| r.end)
        };
        end - start >= count
    }

    fn allocate(&mut self, count: u32, limit: u32) -> Option<Range<u32>> {
        if count == 0 {
            return None;
        }
        if let Some(i) = self.free.iter().position(|r| r.end - r.start >= count) {
            let start = self.free[i].start;
            self.free[i].start += count;
            if self.free[i].is_empty() {
                self.free.remove(i);
            }
            return Some(start..start + count);
        }
        let end = self.end.checked_add(count).filter(|&end| end <= limit)?;
        let range = self.end..end;
        self.end = end;
        Some(range)
    }

    fn resize(&mut self, range: &mut Range<u32>, count: u32, limit: u32) -> bool {
        let Some(end) = range.start.checked_add(count).filter(|&end| count != 0 && end <= limit) else {
            return false;
        };
        if end <= range.end {
            if end < range.end {
                self.release(end..range.end);
            }
        } else if range.end == self.end {
            self.end = end;
        } else {
            let i = self.free.partition_point(|r| r.start < range.end);
            if i == self.free.len() || self.free[i].start != range.end || self.free[i].end < end {
                return false;
            }
            self.free[i].start = end;
            if self.free[i].is_empty() {
                self.free.remove(i);
            }
        }
        range.end = end;
        true
    }

    fn release(&mut self, mut range: Range<u32>) {
        let i = self.free.partition_point(|r| r.start < range.start);
        if i < self.free.len() && range.end == self.free[i].start {
            range.end = self.free.remove(i).end;
        }
        let i = if i > 0 && self.free[i - 1].end == range.start {
            range.start = self.free.remove(i - 1).start;
            i - 1
        } else {
            i
        };
        if range.end == self.end {
            self.end = range.start;
        } else {
            self.free.insert(i, range);
        }
    }
}

pub struct Allocation {
    space: Arc<Mutex<Ranges>>,
    vertices: Range<u32>,
}

impl Allocation {
    fn index_count(&self) -> u32 {
        (self.vertices.end - self.vertices.start) / 4 * 6
    }

    pub(crate) fn reserve(space: &Arc<Mutex<Ranges>>, count: u32, limit: u32, previous: Option<Self>) -> Option<Self> {
        if count == 0 {
            return None;
        }
        if let Some(mut a) = previous {
            if Arc::ptr_eq(&a.space, space) && lock(space).resize(&mut a.vertices, count, limit) {
                return Some(a);
            }
            drop(a);
        }
        let vertices = lock(space).allocate(count, limit)?;
        Some(Self { space: space.clone(), vertices })
    }

    /// The leased unit range (vertices for terrain, whatever the caller tracked for other arenas).
    pub(crate) fn range(&self) -> Range<u32> {
        self.vertices.clone()
    }
}

impl Drop for Allocation {
    fn drop(&mut self) {
        lock(&self.space).release(self.vertices.clone());
    }
}

#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, bytemuck::Pod, bytemuck::Zeroable)]
pub(crate) struct Command {
    pub(crate) index_count: u32,
    pub(crate) instance_count: u32,
    pub(crate) first_index: u32,
    pub(crate) base_vertex: i32,
    pub(crate) first_instance: u32,
}

impl Command {
    fn new(allocation: Option<&Allocation>, instance: u32) -> Self {
        match allocation {
            Some(a) => Self {
                index_count: a.index_count(), instance_count: 1,
                first_index: 0, base_vertex: a.vertices.start as i32,
                first_instance: instance,
            },
            None => Self {
                index_count: 0, instance_count: 0, first_index: 0, base_vertex: 0,
                first_instance: instance,
            },
        }
    }
}

#[derive(Default)]
struct DrawData {
    commands: Vec<Command>,
    offsets: Vec<[f32; 4]>,
    pooled_ends: Vec<usize>,
}

impl DrawData {
    fn update<'a>(&mut self, draws: impl ExactSizeIterator<Item = (Option<&'a Allocation>, [f32; 4])>) -> [Option<Range<usize>>; 2] {
        let previous_len = self.commands.len();
        let mut changed: [Option<Range<usize>>; 2] = [None, None];
        self.commands.resize(draws.len(), Command::new(None, 0));
        self.offsets.resize(draws.len(), [0.0; 4]);
        self.pooled_ends.clear();
        self.pooled_ends.resize(draws.len(), 0);
        let mut run_start = None;
        for (i, (allocation, offset)) in draws.enumerate() {
            let command = Command::new(allocation, i as u32);
            if i >= previous_len || self.commands[i] != command {
                changed[0].get_or_insert(i..i).end = i + 1;
            }
            if i >= previous_len || self.offsets[i] != offset {
                changed[1].get_or_insert(i..i).end = i + 1;
            }
            if allocation.is_some() {
                self.pooled_ends[*run_start.get_or_insert(i)] = i + 1;
            } else {
                run_start = None;
            }
            self.commands[i] = command;
            self.offsets[i] = offset;
        }
        changed
    }
}

struct FrameBuffers {
    offsets: wgpu::Buffer,
    commands: wgpu::Buffer,
    capacity: usize,
}

/// One indirect draw list over the shared arena: commands, per-instance section
/// offsets, and their GPU buffers. Opaque and translucent each keep one so the
/// translucent list can order its commands farthest-first.
#[derive(Default)]
struct IndirectDraws {
    data: DrawData,
    frame_buffers: Option<FrameBuffers>,
    command_uploads: u64,
    offset_uploads: u64,
    command_bytes: u64,
    offset_bytes: u64,
}

impl IndirectDraws {
    fn prepare<'a>(
        &mut self, device: &wgpu::Device, queue: &wgpu::Queue,
        draws: impl ExactSizeIterator<Item = (Option<&'a Allocation>, [f32; 4])>,
        indirect_supported: bool, max_draws: usize,
    ) -> bool {
        if !indirect_supported || draws.len() == 0 || draws.len() > max_draws {
            return false;
        }
        let grew = self.frame_buffers.as_ref().is_none_or(|buffers| draws.len() > buffers.capacity);
        if grew {
            self.frame_buffers = Some(frame_buffers(device, draws.len().max(16).next_power_of_two().min(max_draws)));
        }
        let buffers = self.frame_buffers.as_ref().unwrap();
        let [commands, offsets] = self.data.update(draws);
        if let Some(range) = grew.then_some(0..self.data.commands.len()).or(commands) {
            let bytes = bytemuck::cast_slice(&self.data.commands[range.clone()]);
            queue.write_buffer(&buffers.commands, (range.start * size_of::<Command>()) as u64, bytes);
            self.command_uploads += 1;
            self.command_bytes += bytes.len() as u64;
        }
        if let Some(range) = grew.then_some(0..self.data.offsets.len()).or(offsets) {
            let bytes = bytemuck::cast_slice(&self.data.offsets[range.clone()]);
            queue.write_buffer(&buffers.offsets, (range.start * size_of::<[f32; 4]>()) as u64, bytes);
            self.offset_uploads += 1;
            self.offset_bytes += bytes.len() as u64;
        }
        true
    }

    fn pooled_end(&self, start: usize) -> Option<usize> {
        self.data.pooled_ends.get(start).copied().filter(|&end| end != 0)
    }

    fn draw(&self, batch: &TerrainBatch, pass: &mut wgpu::RenderPass<'_>, range: Range<u32>) {
        let buffers = self.frame_buffers.as_ref().unwrap();
        batch.bind(pass);
        pass.set_vertex_buffer(1, buffers.offsets.slice(..self.data.offsets.len() as u64 * 16));
        pass.multi_draw_indexed_indirect(&buffers.commands,
            u64::from(range.start) * size_of::<Command>() as u64, range.end - range.start);
    }

    fn diagnostics(&self) -> String {
        format!("command/offset uploads {}/{}, bytes {}/{}",
            self.command_uploads, self.offset_uploads, self.command_bytes, self.offset_bytes)
    }
}

pub struct TerrainBatch {
    transfers: crate::terrain_upload::Uploads,
    space: Arc<Mutex<Ranges>>,
    limit: u32,
    pub vertices: wgpu::Buffer,
    pub indices: wgpu::Buffer,
    indirect_supported: bool,
    opaque: IndirectDraws,
    translucent: IndirectDraws,
    max_draws: usize,
    uploads: u64,
    reuses: u64,
    growths: u64,
    fallbacks: u64,
    index_capacity: u32,
    index_growths: u64,
    fragmented: u64,
    copied_bytes: u64,
    trims: u64,
}

impl TerrainBatch {
    pub fn new(device: &wgpu::Device, indirect_supported: bool) -> Self {
        let limits = device.limits();
        Self {
            transfers: crate::terrain_upload::Uploads::default(),
            space: Arc::new(Mutex::new(Ranges::default())),
            limit: (limits.max_buffer_size.min(MAX_VERTICES_BYTES) / (4 * size_of::<Vertex>()) as u64) as u32 * 4,
            vertices: buffer(device, "terrain arena vertices", INITIAL_VERTICES,
                wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_SRC),
            indices: buffer(device, "shared quad indices", 4, wgpu::BufferUsages::INDEX),
            indirect_supported: indirect_supported && device.features().contains(FEATURES),
            opaque: IndirectDraws::default(), translucent: IndirectDraws::default(),
            max_draws: MAX_DRAWS.min((limits.max_buffer_size / size_of::<Command>() as u64) as usize),
            uploads: 0, reuses: 0, growths: 0, fallbacks: 0,
            index_capacity: 0, index_growths: 0, fragmented: 0, copied_bytes: 0, trims: 0,
        }
    }

    pub fn upload(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, quads: &[[Vertex; 4]], previous: Option<Allocation>) -> Option<Allocation> {
        if !self.can_upload(quads.len(), previous.as_ref()) {
            return None;
        }
        let count = u32::try_from(quads.len()).ok()?.checked_mul(4)?;
        let old_start = previous.as_ref().filter(|a| Arc::ptr_eq(&a.space, &self.space)).map(|a| a.vertices.start);
        let previous_end = lock(&self.space).end;
        self.uploads += 1;
        let Some(allocation) = Allocation::reserve(&self.space, count, self.limit, previous) else {
            self.fallbacks += 1;
            self.fragmented += u64::from(count != 0 && count <= self.limit - lock(&self.space).live());
            return None;
        };
        self.reuses += u64::from(old_start == Some(allocation.vertices.start));
        let copy_vertices = previous_end.min(allocation.vertices.start);
        if u64::from(allocation.vertices.end) * size_of::<Vertex>() as u64 > self.vertices.size() {
            assert_eq!(allocation.vertices.end, lock(&self.space).end);
        }
        if grow(device, &mut self.transfers, &mut self.vertices, allocation.vertices.end, self.limit, copy_vertices) {
            self.growths += 1;
            self.copied_bytes += u64::from(copy_vertices) * size_of::<Vertex>() as u64;
        }
        if count / 4 > self.index_capacity {
            self.index_capacity = (count / 4).next_power_of_two().min(self.limit / 4);
            let indices = quad_indices(self.index_capacity);
            self.indices = buffer(device, "shared quad indices", indices.len() as u64 * 4, wgpu::BufferUsages::INDEX);
            queue.write_buffer(&self.indices, 0, bytemuck::cast_slice(&indices));
            self.index_growths += 1;
        }
        self.transfers.write(device, queue, &self.vertices,
            u64::from(allocation.vertices.start) * size_of::<Vertex>() as u64, bytemuck::cast_slice(quads)).then_some(allocation)
    }

    /// Whether `quad_count` quads (packed on upload) can be staged now. False
    /// only means "staging is busy right now" — callers that can retry should
    /// keep the mesh pending instead of degrading to dedicated buffers.
    pub fn can_upload(&self, quad_count: usize, previous: Option<&Allocation>) -> bool {
        if self.transfers.can_upload((quad_count * size_of::<[Vertex; 4]>()) as u64) {
            return true;
        }
        let Some(count) = u32::try_from(quad_count).ok().and_then(|n| n.checked_mul(4)) else { return true };
        let previous = previous.filter(|a| Arc::ptr_eq(&a.space, &self.space)).map(|a| &a.vertices);
        !lock(&self.space).fits(count, self.limit, previous)
    }

    /// The staging stream failed permanently; deferring uploads is pointless.
    pub fn staging_failed(&self) -> bool {
        self.transfers.failed()
    }

    pub fn poll_uploads(&mut self, device: &wgpu::Device) {
        self.transfers.poll(device);
    }

    pub fn finish_uploads(&mut self) -> Option<wgpu::CommandBuffer> {
        self.transfers.finish()
    }

    pub fn trim(&mut self, device: &wgpu::Device, queue: &wgpu::Queue) -> bool {
        if lock(&self.space).end != 0 || self.index_capacity == 0 && self.opaque.frame_buffers.is_none() && self.translucent.frame_buffers.is_none() && self.vertices.size() == INITIAL_VERTICES {
            return false;
        }
        queue.submit(self.finish_uploads());
        self.transfers.trim();
        self.vertices = buffer(device, "terrain arena vertices", INITIAL_VERTICES, wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_SRC);
        self.indices = buffer(device, "shared quad indices", 4, wgpu::BufferUsages::INDEX);
        self.index_capacity = 0;
        self.opaque = IndirectDraws::default();
        self.translucent = IndirectDraws::default();
        *lock(&self.space) = Ranges::default();
        self.trims += 1;
        true
    }

    pub fn prepare<'a>(
        &mut self, device: &wgpu::Device, queue: &wgpu::Queue,
        draws: impl ExactSizeIterator<Item = (Option<&'a Allocation>, [f32; 4])>,
    ) -> bool {
        self.opaque.prepare(device, queue, draws, self.indirect_supported, self.max_draws)
    }

    /// Rebuilds the translucent command list, in the caller's farthest-first
    /// draw order. Runs every frame: the order changes with the camera even
    /// when the section set doesn't.
    pub fn prepare_translucent<'a>(
        &mut self, device: &wgpu::Device, queue: &wgpu::Queue,
        draws: impl ExactSizeIterator<Item = (Option<&'a Allocation>, [f32; 4])>,
    ) -> bool {
        self.translucent.prepare(device, queue, draws, self.indirect_supported, self.max_draws)
    }

    /// Stages a rewrite of `allocation`'s quads in a new order, sequenced after
    /// any in-flight upload to the same range. Translucent resorts use this:
    /// the canonical shared index buffer stays valid because the vertex order
    /// itself carries the sort.
    pub fn write_vertices(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, allocation: &Allocation, quads: &[[Vertex; 4]]) -> bool {
        self.transfers.write(device, queue, &self.vertices,
            u64::from(allocation.vertices.start) * size_of::<Vertex>() as u64, bytemuck::cast_slice(quads))
    }

    pub fn pooled_end(&self, start: usize) -> Option<usize> {
        self.opaque.pooled_end(start)
    }

    pub fn pooled_end_translucent(&self, start: usize) -> Option<usize> {
        self.translucent.pooled_end(start)
    }

    pub fn draw(&self, pass: &mut wgpu::RenderPass<'_>, range: Range<u32>) {
        self.opaque.draw(self, pass, range);
    }

    pub fn draw_translucent(&self, pass: &mut wgpu::RenderPass<'_>, range: Range<u32>) {
        self.translucent.draw(self, pass, range);
    }

    pub fn bind(&self, pass: &mut wgpu::RenderPass<'_>) {
        pass.set_vertex_buffer(0, self.vertices.slice(..u64::from(lock(&self.space).end) * size_of::<Vertex>() as u64));
        pass.set_index_buffer(self.indices.slice(..), wgpu::IndexFormat::Uint32);
    }

    pub fn draw_direct(&self, pass: &mut wgpu::RenderPass<'_>, allocation: &Allocation) {
        pass.draw_indexed(0..allocation.index_count(), allocation.vertices.start as i32, 0..1);
    }

    pub fn diagnostics(&self) -> String {
        let space = lock(&self.space);
        let used = u64::from(space.live()) * size_of::<Vertex>() as u64;
        let reserved = self.vertices.size() + self.indices.size()
            + [&self.opaque, &self.translucent].iter()
                .map(|d| d.frame_buffers.as_ref().map_or(0, |b| b.offsets.size() + b.commands.size())).sum::<u64>();
        format!("arena live vertices/reserved {:.1}/{:.1} MiB, shared indices {:.2} MiB; holes {}, largest fit {:.1} MiB; total uploads/reuses/vertex grows/index grows {}/{}/{}/{}, fallbacks capacity/fragmentation {}/{}, copied {:.1} MiB, trims {}; {}; translucent {}; {}",
            used as f64 / 1_048_576.0, reserved as f64 / 1_048_576.0, self.indices.size() as f64 / 1_048_576.0,
            space.free.len(), f64::from(space.largest_fit(self.limit)) * size_of::<Vertex>() as f64 / 1_048_576.0,
            self.uploads, self.reuses, self.growths, self.index_growths, self.fallbacks - self.fragmented, self.fragmented,
            self.copied_bytes as f64 / 1_048_576.0, self.trims, self.opaque.diagnostics(), self.translucent.diagnostics(),
            self.transfers.diagnostics())
    }
}

fn buffer(device: &wgpu::Device, label: &str, size: u64, usage: wgpu::BufferUsages) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some(label), size, usage: usage | wgpu::BufferUsages::COPY_DST, mapped_at_creation: false,
    })
}

pub fn quad_indices(count: u32) -> Vec<u32> {
    (0..count).flat_map(|q| {
        let b = q * 4;
        [b, b + 1, b + 2, b, b + 2, b + 3]
    }).collect()
}

fn vertex_capacity(needed: u32, limit: u32) -> u32 {
    let rounded = needed.checked_next_power_of_two().unwrap_or(limit).min(limit);
    if rounded >= limit - limit / 4 { limit } else { rounded }
}

fn grow(device: &wgpu::Device, uploads: &mut crate::terrain_upload::Uploads, current: &mut wgpu::Buffer, needed: u32, limit: u32, previous_end: u32) -> bool {
    let stride = size_of::<Vertex>() as u64;
    if u64::from(needed) * stride <= current.size() {
        return false;
    }
    let replacement = buffer(device, "grown terrain arena", u64::from(vertex_capacity(needed, limit)) * stride, current.usage());
    uploads.copy(device, current, &replacement, u64::from(previous_end) * stride);
    *current = replacement;
    true
}

fn frame_buffers(device: &wgpu::Device, capacity: usize) -> FrameBuffers {
    let offsets = buffer(device, "terrain offsets", capacity as u64 * 16, wgpu::BufferUsages::VERTEX);
    let commands = buffer(device, "terrain commands", capacity as u64 * size_of::<Command>() as u64, wgpu::BufferUsages::INDIRECT);
    FrameBuffers { offsets, commands, capacity }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn allocation_prediction_matches_resize_or_relocate_without_mutating_ranges() {
        let mut ranges = Ranges::default();
        let mut live = Vec::new();
        let mut seed = 17u32;
        for _ in 0..500 {
            seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
            if seed & 1 == 0 && !live.is_empty() {
                ranges.release(live.swap_remove(seed as usize % live.len()));
            } else if let Some(range) = ranges.allocate(seed % 19 + 1, 64) {
                live.push(range);
            }
            let before = (ranges.end, ranges.free.clone());
            for previous in std::iter::once(None).chain(live.iter().map(Some)) {
                for count in [0, 1, 4, 13, 32, 64, 65] {
                    let predicted = ranges.fits(count, 64, previous);
                    let mut actual = ranges.clone();
                    let resized = previous.is_some_and(|r| {
                        let mut range = r.clone();
                        if actual.resize(&mut range, count, 64) {
                            true
                        } else {
                            actual.release(range);
                            false
                        }
                    });
                    assert_eq!(predicted, resized || actual.allocate(count, 64).is_some(),
                        "count {count}, previous {previous:?}, ranges {ranges:?}");
                }
            }
            assert_eq!((ranges.end, ranges.free.clone()), before);
        }
    }

    #[test]
    fn growth_skips_the_small_final_step_without_exceeding_the_quad_aligned_limit() {
        let limit = (MAX_VERTICES_BYTES / 112) as u32 * 4;
        assert_eq!(vertex_capacity(30_000_004, limit), limit);
        assert_eq!(vertex_capacity(1028, limit), 2048);
        for needed in [4, 1028, 30_000_004, limit] {
            let capacity = vertex_capacity(needed, limit);
            assert!(capacity >= needed && capacity <= limit && capacity.is_multiple_of(4));
        }
    }

    #[test]
    fn replacement_reuses_its_lease_and_frees_it_before_resizing_at_capacity() {
        let space = Arc::new(Mutex::new(Ranges::default()));
        let a = Allocation::reserve(&space, 4, 4, None).unwrap();
        let a = Allocation::reserve(&space, 4, 4, Some(a)).unwrap();
        assert_eq!(a.vertices, 0..4);
        let a = Allocation::reserve(&space, 8, 8, Some(a)).unwrap();
        assert_eq!(a.vertices, 0..8);
        assert_eq!(a.index_count(), 12);
        assert!(Allocation::reserve(&space, 12, 8, Some(a)).is_none());
        assert_eq!(lock(&space).end, 0);
    }

    #[test]
    fn a_lease_from_another_arena_is_not_reused() {
        let a = Arc::new(Mutex::new(Ranges::default()));
        let b = Arc::new(Mutex::new(Ranges::default()));
        let old = Allocation::reserve(&a, 4, 4, None).unwrap();
        assert!(Allocation::reserve(&b, 4, 0, Some(old)).is_none());
        assert_eq!(lock(&a).end, 0);
    }

    #[test]
    fn unchanged_draw_data_skips_uploads_and_offsets_change_independently() {
        let space = Arc::new(Mutex::new(Ranges::default()));
        let a = Allocation::reserve(&space, 4, 100, None).unwrap();
        let b = Allocation::reserve(&space, 4, 100, None).unwrap();
        let mut data = DrawData::default();
        let offset = [1.0, 2.0, 3.0, 0.0];
        assert_eq!(data.update([(Some(&a), offset)].into_iter()), [Some(0..1), Some(0..1)]);
        assert_eq!(data.update([(Some(&a), offset)].into_iter()), [None, None]);
        assert_eq!(data.update([(Some(&b), offset)].into_iter()), [Some(0..1), None]);
        assert_eq!(data.update([(Some(&b), [0.0; 4])].into_iter()), [None, Some(0..1)]);
        assert_eq!(data.update([(Some(&b), [0.0; 4]), (Some(&a), offset)].into_iter()), [Some(1..2), Some(1..2)]);
        assert_eq!(data.update([(Some(&b), [0.0; 4])].into_iter()), [None, None]);
        assert_eq!(data.commands.len(), 1);
        assert_eq!(data.offsets.len(), 1);
        let b = Allocation::reserve(&space, 8, 100, Some(b)).unwrap();
        assert_eq!(data.update([(Some(&b), [0.0; 4])].into_iter()), [Some(0..1), None]);
        assert_eq!(data.commands[0].index_count, 12);
        let b = Allocation::reserve(&space, 4, 100, Some(b)).unwrap();
        assert_eq!(data.update([(Some(&b), [0.0; 4])].into_iter()), [Some(0..1), None]);
        assert_eq!(data.commands[0].index_count, 6);
    }

    #[test]
    fn quad_indices_preserve_the_original_diagonal_and_winding() {
        assert!(quad_indices(0).is_empty());
        assert_eq!(quad_indices(2), [0, 1, 2, 0, 2, 3, 4, 5, 6, 4, 6, 7]);
        assert_eq!(size_of::<Vertex>(), 16, "packed GPU terrain vertex");
    }

    #[test]
    fn dirty_ranges_bound_changes_and_reupload_appended_zero_slots() {
        let mut data = DrawData::default();
        let mut draws = [(None, [0.0; 4]); 6];
        assert_eq!(data.update(draws.into_iter()), [Some(0..6), Some(0..6)]);
        draws[2].1 = [2.0; 4];
        draws[4].1 = [4.0; 4];
        assert_eq!(data.update(draws.into_iter()), [None, Some(2..5)]);
        assert_eq!(data.update(draws[..2].iter().copied()), [None, None]);
        assert_eq!(data.update(draws.into_iter()), [Some(2..6), Some(2..6)]);
        assert_eq!(data.update(std::iter::empty()), [None, None]);
        assert_eq!(data.update(draws[..1].iter().copied()), [Some(0..1), Some(0..1)]);
    }

    #[test]
    fn cached_pooled_runs_preserve_fallback_boundaries_and_rebuild_after_changes() {
        let space = Arc::new(Mutex::new(Ranges::default()));
        let a = Allocation::reserve(&space, 4, 100, None).unwrap();
        let mut data = DrawData::default();
        data.update([None, Some(&a), Some(&a), None, None, Some(&a)].map(|a| (a, [0.0; 4])).into_iter());
        assert_eq!(data.pooled_ends, [0, 3, 0, 0, 0, 6]);
        data.update([Some(&a), Some(&a), Some(&a)].map(|a| (a, [0.0; 4])).into_iter());
        assert_eq!(data.pooled_ends, [3, 0, 0]);
        data.update([(None, [0.0; 4]); 3].into_iter());
        assert_eq!(data.pooled_ends, [0; 3]);
        data.update(std::iter::empty());
        assert!(data.pooled_ends.is_empty());
    }

    #[test]
    fn resize_consumes_adjacent_space_releases_shrinkage_and_relocates_only_when_blocked() {
        let space = Arc::new(Mutex::new(Ranges::default()));
        let a = Allocation::reserve(&space, 4, 32, None).unwrap();
        let b = Allocation::reserve(&space, 8, 32, None).unwrap();
        let c = Allocation::reserve(&space, 4, 32, None).unwrap();
        drop(b);
        let a = Allocation::reserve(&space, 8, 32, Some(a)).unwrap();
        assert_eq!(a.vertices, 0..8);
        assert_eq!(lock(&space).free.len(), 1);
        assert_eq!(lock(&space).free[0], 8..12);
        let a = Allocation::reserve(&space, 4, 32, Some(a)).unwrap();
        assert_eq!(a.vertices, 0..4);
        assert_eq!(lock(&space).free.len(), 1);
        assert_eq!(lock(&space).free[0], 4..12);
        let a = Allocation::reserve(&space, 12, 32, Some(a)).unwrap();
        assert_eq!(a.vertices, 0..12);
        let a = Allocation::reserve(&space, 16, 32, Some(a)).unwrap();
        assert_eq!(a.vertices, 16..32);
        assert_eq!(c.vertices, 12..16);
        drop((a, c));
        assert_eq!(lock(&space).end, 0);
    }

    #[test]
    fn failed_resize_is_transactional_and_fragmentation_is_distinct_from_capacity() {
        let mut ranges = Ranges::default();
        let a = ranges.allocate(4, 16).unwrap();
        let mut b = ranges.allocate(4, 16).unwrap();
        let c = ranges.allocate(4, 16).unwrap();
        let _d = ranges.allocate(4, 16).unwrap();
        ranges.release(a);
        ranges.release(c);
        assert_eq!(ranges.live(), 8);
        assert_eq!(ranges.largest_fit(16), 4);
        assert!(ranges.allocate(8, 16).is_none());
        for count in [0, 9, u32::MAX] {
            assert!(!ranges.resize(&mut b, count, 16));
            assert_eq!(b, 4..8);
            assert_eq!(ranges.free, [0..4, 8..12]);
        }
    }

    #[test]
    fn ranges_reuse_coalesce_and_release_the_tail() {
        let mut ranges = Ranges::default();
        let a = ranges.allocate(3, 12).unwrap();
        let b = ranges.allocate(4, 12).unwrap();
        let c = ranges.allocate(5, 12).unwrap();
        assert!(ranges.allocate(1, 12).is_none());
        ranges.release(b);
        assert_eq!(ranges.allocate(2, 12), Some(3..5));
        ranges.release(a);
        ranges.release(c);
        assert_eq!(ranges.end, 5);
        ranges.release(3..5);
        assert_eq!(ranges.end, 0);
        assert!(ranges.free.is_empty());
        assert!(ranges.allocate(0, 12).is_none());
        assert!(ranges.allocate(u32::MAX, 12).is_none());
    }

    #[test]
    fn allocations_require_valid_counts_and_drop_reclaims_vertices() {
        let space = Arc::new(Mutex::new(Ranges::default()));
        for count in [0, 12, u32::MAX] {
            assert!(Allocation::reserve(&space, count, 8, None).is_none());
            assert_eq!(lock(&space).end, 0);
        }
        // Counts are units, not quads: 3 vertices is a legal lease (entity meshes
        // share this allocator); whole-quad enforcement is upload's [[Vertex; 4]] input.
        let a = Allocation::reserve(&space, 4, 8, None).unwrap();
        assert_eq!(Command::new(Some(&a), 3), Command {
            index_count: 6, instance_count: 1, first_index: 0, base_vertex: 0, first_instance: 3,
        });
        assert_eq!(size_of::<Command>(), 20);
        drop(a);
        assert_eq!(lock(&space).end, 0);
    }

    #[test]
    fn batching_requires_indirect_execution_and_first_instance_not_gpu_draw_counts() {
        let flags = wgpu::DownlevelFlags::INDIRECT_EXECUTION;
        assert!(supported(FEATURES, flags));
        assert!(!FEATURES.contains(wgpu::Features::MULTI_DRAW_INDIRECT_COUNT));
        assert!(!supported(wgpu::Features::empty(), flags));
        assert!(!supported(wgpu::Features::MULTI_DRAW_INDIRECT_COUNT, flags));
        assert!(!supported(FEATURES, wgpu::DownlevelFlags::empty()));
    }

    #[test]
    fn allocator_churn_never_overlaps_live_allocations() {
        let mut ranges = Ranges::default();
        let mut live = Vec::<Range<u32>>::new();
        let mut seed = 7u32;
        for _ in 0..10_000 {
            seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
            if seed & 3 == 0 && !live.is_empty() {
                let i = seed as usize % live.len();
                ranges.release(live.swap_remove(i));
            } else if seed & 3 == 1 && !live.is_empty() {
                let i = seed as usize % live.len();
                ranges.resize(&mut live[i], seed % 31 + 1, 256);
                let r = &live[i];
                assert!(live.iter().enumerate().all(|(j, v)| i == j || r.end <= v.start || r.start >= v.end));
            } else if let Some(r) = ranges.allocate(seed % 17 + 1, 256) {
                assert!(live.iter().all(|v| r.end <= v.start || r.start >= v.end));
                live.push(r);
            }
            assert_eq!(ranges.live(), live.iter().map(|r| r.end - r.start).sum::<u32>());
        }
        for r in live {
            ranges.release(r);
        }
        assert_eq!(ranges.end, 0);
        assert!(ranges.free.is_empty());
    }

    #[test]
    fn commands_preserve_order_offsets_and_fallback_holes() {
        let space = Arc::new(Mutex::new(Ranges::default()));
        let allocate = || Allocation::reserve(&space, 4, 100, None).unwrap();
        let a = allocate();
        let b = allocate();
        let c = allocate();
        let commands: Vec<_> = [Some(&c), None, Some(&a), Some(&b)].into_iter()
            .enumerate().map(|(i, a)| Command::new(a, i as u32)).collect();
        assert_eq!(commands.iter().map(|c| c.first_instance).collect::<Vec<_>>(), [0, 1, 2, 3]);
        assert_eq!(commands.iter().map(|c| c.base_vertex).collect::<Vec<_>>(), [8, 0, 0, 4]);
        assert_eq!(commands.iter().map(|c| c.first_index).collect::<Vec<_>>(), [0, 0, 0, 0]);
        assert_eq!(commands[1].index_count, 0);
        drop(a);
        let replacement = allocate();
        assert_eq!(replacement.vertices, 0..4);
        assert_eq!(replacement.index_count(), 6);
    }

    #[test]
    #[ignore = "requires a GPU adapter supporting indirect terrain drawing"]
    fn gpu_terrain_batch_matches_direct_across_growth_reuse_and_order_changes() {
        compare_terrain_paths(true);
    }

    #[test]
    #[ignore = "requires a GPU adapter supporting immediates"]
    fn gpu_direct_arena_works_without_indirect_features_or_metadata_buffers() {
        compare_terrain_paths(false);
    }

    fn compare_terrain_paths(indirect: bool) {
        use wgpu::util::DeviceExt;
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        assert!(!indirect || supported(adapter.features(), adapter.get_downlevel_capabilities().flags));
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            required_features: wgpu::Features::IMMEDIATES | if indirect { FEATURES } else { wgpu::Features::empty() },
            required_limits: wgpu::Limits { max_immediate_size: 16, ..Default::default() },
            ..Default::default()
        })).unwrap();
        assert!(!device.features().contains(wgpu::Features::MULTI_DRAW_INDIRECT_COUNT));
        assert_eq!(device.features().contains(FEATURES), indirect);
        let mut batch = TerrainBatch::new(&device, indirect);
        assert!(batch.opaque.frame_buffers.is_none());
        let layout = crate::renderer::terrain_bind_layout(&device);
        let mut globals = crate::renderer::Globals {
            view_proj: glam::Mat4::IDENTITY.to_cols_array_2d(),
            view: glam::Mat4::IDENTITY.to_cols_array_2d(),
            fog: crate::fog::Fog::linear(75.0, 100.0, [0.0; 3]),
            batch_camera: [0.0; 4], lod_bias: [0.0; 4],
        };
        let uniform = device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
            label: None, contents: bytemuck::bytes_of(&globals), usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
        });
        let texture = device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 },
            mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST, view_formats: &[],
        });
        queue.write_texture(texture.as_image_copy(), &[255; 4], wgpu::TexelCopyBufferLayout {
            offset: 0, bytes_per_row: Some(4), rows_per_image: Some(1),
        }, texture.size());
        let view = texture.create_view(&Default::default());
        let sampler = device.create_sampler(&Default::default());
        let samplers: [_; 4] = std::array::from_fn(|_| sampler.clone());
        let group = crate::renderer::create_bind_group(&device, &layout, &uniform, &view, &samplers, &view, &sampler);
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: None, source: wgpu::ShaderSource::Wgsl(crate::renderer::SHADER.into()),
        });
        let pipelines: Vec<_> = [false, true].into_iter().map(|indirect| {
            let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                label: None, bind_group_layouts: &[Some(&layout)], immediate_size: 16,
            });
            device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
                label: None, layout: Some(&pipeline_layout),
                vertex: wgpu::VertexState {
                    module: &shader, entry_point: Some(if indirect { "vs_batched" } else { "vs_main" }),
                    compilation_options: Default::default(),
                    buffers: &[Some(wgpu::VertexBufferLayout {
                        array_stride: size_of::<crate::world::GpuVertex>() as u64, step_mode: wgpu::VertexStepMode::Vertex,
                        attributes: &crate::world::GPU_VERTEX_ATTRIBUTES,
                    }), indirect.then_some(wgpu::VertexBufferLayout {
                        array_stride: 16, step_mode: wgpu::VertexStepMode::Instance,
                        attributes: &wgpu::vertex_attr_array![4 => Float32x4],
                    })],
                },
                primitive: wgpu::PrimitiveState { cull_mode: Some(wgpu::Face::Back), ..Default::default() },
                depth_stencil: Some(wgpu::DepthStencilState {
                    format: wgpu::TextureFormat::Depth32Float, depth_write_enabled: Some(true),
                    depth_compare: Some(wgpu::CompareFunction::GreaterEqual),
                    stencil: Default::default(), bias: Default::default(),
                }),
                multisample: Default::default(),
                fragment: Some(wgpu::FragmentState {
                    module: &shader, entry_point: Some("fs_main"), compilation_options: Default::default(),
                    targets: &[Some(wgpu::ColorTargetState {
                        format: wgpu::TextureFormat::Rgba8Unorm, blend: None, write_mask: wgpu::ColorWrites::ALL,
                    })],
                }),
                multiview_mask: None, cache: None,
            })
        }).collect();
        let quad = |color| {
            [[-0.2, -0.4, 0.5], [0.2, -0.4, 0.5], [0.2, 0.4, 0.5], [-0.2, 0.4, 0.5]]
                .map(|pos| crate::world::Vertex { pos, uv: [0.5; 2], color, light: [240, 240, 0, 0] }.packed())
        };
        let mut left_quads = vec![quad([255, 0, 0, 0])];
        let mut right_quads = vec![quad([0, 255, 0, 0])];
        let overlay_quads = [quad([0, 0, 255, 0])];
        let mut left = batch.upload(&device, &queue, &left_quads, None).unwrap();
        let mut right = batch.upload(&device, &queue, &right_quads, None).unwrap();
        assert_eq!(batch.indices.size(), 24);
        assert_eq!(batch.index_growths, 1);
        let mut padding = None;
        let mut overlay = None;
        let mut blocker = None;
        let mut growth_padding = None;
        let mut targets = Vec::new();
        for phase in 0..13 {
            batch.poll_uploads(&device);
            if phase == 1 {
                let old = left.vertices.clone();
                left_quads[0] = quad([255, 255, 0, 0]);
                left = batch.upload(&device, &queue, &left_quads, Some(left)).unwrap();
                assert_eq!(left.vertices, old);
                assert_eq!(batch.reuses, 1);
                padding = batch.upload(&device, &queue, &vec![quad([0, 0, 0, 0]); 1024], None);
                overlay = batch.upload(&device, &queue, &overlay_quads, None);
                assert_eq!(batch.copied_bytes, 8 * size_of::<Vertex>() as u64);
                assert_eq!(batch.index_capacity, 1024);
                assert_eq!(batch.index_growths, 2);
                let before = batch.growths;
                growth_padding = batch.upload(&device, &queue, &vec![quad([0, 0, 0, 0]); 2048], None);
                assert_eq!(batch.growths, before + 1);
            }
            if phase == 2 {
                let old = left.vertices.clone();
                drop(left);
                left = batch.upload(&device, &queue, &left_quads, None).unwrap();
                assert_eq!(left.vertices, old);
            }
            if phase == 3 || phase == 5 {
                if phase == 3 {
                    drop(overlay.take());
                }
                let old = left.vertices.start;
                let mut upper = quad([255, 0, 255, 0]);
                for v in &mut upper {
                    v.pos[1] += 1536; // +0.75 blocks in packed units (x2048)
                }
                left_quads.push(upper);
                left = batch.upload(&device, &queue, &left_quads, Some(left)).unwrap();
                if phase == 3 {
                    assert_ne!(left.vertices.start, old);
                    blocker = batch.upload(&device, &queue, &[quad([0, 0, 0, 0]); 2], None);
                } else {
                    assert_eq!(left.vertices.start, old);
                }
            }
            if phase == 4 {
                let old = left.vertices.start;
                left_quads.truncate(1);
                left = batch.upload(&device, &queue, &left_quads, Some(left)).unwrap();
                assert_eq!(left.vertices.start, old);
                assert_eq!(left.index_count(), 6);
                assert_eq!(lock(&batch.space).free.last(), Some(&(left.vertices.end..blocker.as_ref().unwrap().vertices.start)));
            }
            if phase == 6 {
                drop((left, right, padding.take(), blocker.take(), overlay.take(), growth_padding.take()));
                assert_eq!(lock(&batch.space).end, 0);
                assert!(batch.trim(&device, &queue));
                assert_eq!(batch.vertices.size(), INITIAL_VERTICES);
                assert_eq!(batch.indices.size(), 4);
                assert!(!batch.trim(&device, &queue));
                left_quads = vec![quad([0, 255, 255, 0])];
                left = batch.upload(&device, &queue, &left_quads, None).unwrap();
                right = batch.upload(&device, &queue, &right_quads, None).unwrap();
                assert_eq!(left.vertices.start, 0);
                assert_eq!(batch.indices.size(), 24);
            }
            if phase == 7 {
                let old = right.vertices.start;
                let copied = batch.copied_bytes;
                let mut degenerate = quad([0, 0, 0, 0]);
                for v in &mut degenerate {
                    v.pos = [18 * 2048, 18 * 2048, 8 * 2048 + 1024, v.pos[3]]; // (10, 10, 0.5) packed
                }
                let mut upper = quad([255, 255, 255, 0]);
                for v in &mut upper {
                    v.pos[1] += 1536; // +0.75 blocks in packed units (x2048)
                }
                right_quads.push(upper);
                right_quads.resize(300, degenerate);
                right = batch.upload(&device, &queue, &right_quads, Some(right)).unwrap();
                blocker = batch.upload(&device, &queue, &[quad([0, 0, 0, 0]); 2], None);
                assert_eq!(right.vertices.start, old);
                assert_eq!(batch.copied_bytes - copied, 4 * size_of::<Vertex>() as u64);
            }
            if phase == 8 {
                right_quads.truncate(1);
                right = batch.upload(&device, &queue, &right_quads, Some(right)).unwrap();
            }
            assert!(!batch.trim(&device, &queue));
            let right_x = if phase >= 9 { 0.35 } else { 0.5 };
            let mut draws = vec![
                (&left, [-0.5, 0.0, 0.0, 0.0], left_quads.as_slice()),
                (&right, [right_x, 0.0, 0.0, 0.0], right_quads.as_slice()),
            ];
            if let Some(overlay) = &overlay {
                draws.push((overlay, [-0.5, 0.0, 0.0, 0.0], overlay_quads.as_slice()));
            }
            if phase == 2 {
                draws.reverse();
            }
            if phase == 1 {
                draws.swap(1, 2);
            }
            let mut commands: Vec<_> = draws.iter().map(|(a, o, _)| (Some(*a), *o)).collect();
            if phase == 1 {
                commands[1].0 = None;
                commands.resize(20, (None, [0.0; 4]));
            }
            if phase >= 7 {
                commands[0].0 = None;
            }
            let camera_x = match phase { 10 => 0.125, 11 | 12 => -0.125, _ => 0.0 };
            let anchor_x = if phase == 12 { 16.0 } else { 0.0 };
            for (_, offset) in &mut commands {
                offset[0] -= anchor_x;
            }
            for (_, offset, _) in &mut draws {
                offset[0] -= camera_x;
            }
            globals.batch_camera[0] = camera_x - anchor_x;
            queue.write_buffer(&uniform, 0, bytemuck::bytes_of(&globals));
            let bytes_before = (batch.opaque.command_bytes, batch.opaque.offset_bytes);
            assert_eq!(batch.prepare(&device, &queue, commands.iter().copied()), indirect);
            assert_eq!(batch.opaque.frame_buffers.is_some(), indirect);
            if indirect && phase == 1 {
                assert_eq!((batch.opaque.command_bytes - bytes_before.0, batch.opaque.offset_bytes - bytes_before.1), (400, 320));
            }
            if indirect && phase == 8 {
                assert_eq!((batch.opaque.command_bytes - bytes_before.0, batch.opaque.offset_bytes - bytes_before.1), (20, 0));
            }
            if indirect && phase == 9 {
                assert_eq!((batch.opaque.command_bytes - bytes_before.0, batch.opaque.offset_bytes - bytes_before.1), (0, 16));
            }
            if indirect && (phase == 10 || phase == 11) {
                assert_eq!((batch.opaque.command_bytes - bytes_before.0, batch.opaque.offset_bytes - bytes_before.1), (0, 0));
            }
            if indirect && phase == 12 {
                assert_eq!((batch.opaque.command_bytes - bytes_before.0, batch.opaque.offset_bytes - bytes_before.1), (0, 32));
            }
            let uploads = (batch.opaque.command_uploads, batch.opaque.offset_uploads);
            assert_eq!(batch.prepare(&device, &queue, commands.iter().copied()), indirect);
            assert_eq!((batch.opaque.command_uploads, batch.opaque.offset_uploads), uploads);
            let references: Vec<_> = draws.iter().map(|(_, _, quads)| {
                let indices: Vec<u32> = (0..quads.len() as u32)
                    .flat_map(|q| [0, 1, 2, 0, 2, 3].map(|i| q * 4 + i)).collect();
                let vertices = device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
                    label: None, contents: bytemuck::cast_slice(quads), usage: wgpu::BufferUsages::VERTEX,
                });
                let buffer = device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
                    label: None, contents: bytemuck::cast_slice(&indices), usage: wgpu::BufferUsages::INDEX,
                });
                (vertices, buffer, indices.len() as u32)
            }).collect();
            let mut encoder = device.create_command_encoder(&Default::default());
            for path in 0..3 {
                let target = device.create_texture(&wgpu::TextureDescriptor {
                    label: None, size: wgpu::Extent3d { width: 64, height: 16, depth_or_array_layers: 1 },
                    mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
                    format: wgpu::TextureFormat::Rgba8Unorm,
                    usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC, view_formats: &[],
                });
                let depth = device.create_texture(&wgpu::TextureDescriptor {
                    label: None, size: target.size(), mip_level_count: 1, sample_count: 1,
                    dimension: wgpu::TextureDimension::D2, format: wgpu::TextureFormat::Depth32Float,
                    usage: wgpu::TextureUsages::RENDER_ATTACHMENT, view_formats: &[],
                }).create_view(&Default::default());
                let target_view = target.create_view(&Default::default());
                {
                    let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                        color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                            view: &target_view, resolve_target: None, depth_slice: None,
                            ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::BLACK), store: wgpu::StoreOp::Store },
                        })],
                        depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                            view: &depth, depth_ops: Some(wgpu::Operations {
                                load: wgpu::LoadOp::Clear(0.0), store: wgpu::StoreOp::Discard,
                            }), stencil_ops: None,
                        }),
                        ..Default::default()
                    });
                    pass.set_pipeline(&pipelines[usize::from(path == 1 && indirect)]);
                    pass.set_bind_group(0, &group, &[]);
                    if path == 0 {
                        for ((_, offset, _), (vertices, indices, count)) in draws.iter().zip(&references) {
                            pass.set_immediates(0, bytemuck::bytes_of(offset));
                            pass.set_vertex_buffer(0, vertices.slice(..));
                            pass.set_index_buffer(indices.slice(..), wgpu::IndexFormat::Uint32);
                            pass.draw_indexed(0..*count, 0, 0..1);
                        }
                    } else if path == 1 {
                        let mut i = 0;
                        while i < draws.len() {
                            if indirect && let Some(end) = batch.pooled_end(i) {
                                assert!(end > i && end <= draws.len());
                                pass.set_pipeline(&pipelines[1]);
                                batch.draw(&mut pass, i as u32..end as u32);
                                i = end;
                            } else if let Some(allocation) = commands[i].0 {
                                assert!(!indirect);
                                pass.set_pipeline(&pipelines[0]);
                                pass.set_immediates(0, bytemuck::bytes_of(&draws[i].1));
                                batch.bind(&mut pass);
                                batch.draw_direct(&mut pass, allocation);
                                i += 1;
                            } else {
                                assert!(commands[i].0.is_none());
                                let (vertices, indices, count) = &references[i];
                                pass.set_pipeline(&pipelines[0]);
                                pass.set_immediates(0, bytemuck::bytes_of(&draws[i].1));
                                pass.set_vertex_buffer(0, vertices.slice(..));
                                pass.set_index_buffer(indices.slice(..), wgpu::IndexFormat::Uint32);
                                pass.draw_indexed(0..*count, 0, 0..1);
                                i += 1;
                            }
                        }
                    } else {
                        batch.bind(&mut pass);
                        for (allocation, offset, _) in &draws {
                            pass.set_immediates(0, bytemuck::bytes_of(offset));
                            batch.draw_direct(&mut pass, allocation);
                        }
                    }
                }
                targets.push(target);
            }
            queue.submit(batch.finish_uploads().into_iter().chain([encoder.finish()]));
        }
        drop((left, right, padding, overlay, blocker, growth_padding));
        assert_eq!(lock(&batch.space).end, 0);
        assert!(batch.trim(&device, &queue));
        assert!(batch.opaque.frame_buffers.is_none());
        if !indirect {
            assert_eq!((batch.opaque.command_bytes, batch.opaque.offset_bytes), (0, 0));
        }
        assert!(!batch.prepare(&device, &queue, std::iter::empty()));
        assert!(!batch.prepare(&device, &queue, vec![(None, [0.0; 4]); MAX_DRAWS + 1].into_iter()));
        let readback = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: 4096 * targets.len() as u64,
            usage: wgpu::BufferUsages::MAP_READ | wgpu::BufferUsages::COPY_DST, mapped_at_creation: false,
        });
        let mut encoder = device.create_command_encoder(&Default::default());
        for (i, target) in targets.iter().enumerate() {
            encoder.copy_texture_to_buffer(target.as_image_copy(), wgpu::TexelCopyBufferInfo {
                buffer: &readback, layout: wgpu::TexelCopyBufferLayout {
                    offset: i as u64 * 4096, bytes_per_row: Some(256), rows_per_image: Some(16),
                },
            }, target.size());
        }
        queue.submit([encoder.finish()]);
        let (tx, rx) = std::sync::mpsc::channel();
        readback.map_async(wgpu::MapMode::Read, .., move |r| tx.send(r).unwrap());
        device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
        rx.recv().unwrap().unwrap();
        let bytes = readback.get_mapped_range(..).unwrap();
        let expected = [
            [255, 0, 0, 255], [0, 0, 255, 255], [255, 255, 0, 255], [255, 255, 0, 255],
            [255, 255, 0, 255], [255, 255, 0, 255], [0, 255, 255, 255], [0, 255, 255, 255],
            [0, 255, 255, 255], [0, 255, 255, 255],
            [0, 255, 255, 255], [0, 255, 255, 255], [0, 255, 255, 255],
        ];
        for (phase, color) in expected.iter().enumerate() {
            let base = phase * 3 * 4096;
            let direct = &bytes[base..base + 4096];
            let indirect = &bytes[base + 4096..base + 8192];
            assert_eq!(direct, indirect, "phase {phase}");
            assert_eq!(direct, &bytes[base + 8192..base + 12288], "direct arena phase {phase}");
            if phase >= 10 {
                assert!(direct.as_chunks::<4>().0.contains(&[0, 255, 0, 255]));
                continue;
            }
            assert_eq!(&direct[8 * 256 + 16 * 4..8 * 256 + 16 * 4 + 4], color);
            assert_eq!(&direct[8 * 256 + 48 * 4..8 * 256 + 48 * 4 + 4], &[0, 255, 0, 255]);
            let upper = if phase == 3 || phase == 5 { [255, 0, 255, 255] } else { [0, 0, 0, 255] };
            assert_eq!(&direct[256 + 16 * 4..256 + 16 * 4 + 4], &upper);
            let upper_right = if phase == 7 { [255; 4] } else { [0, 0, 0, 255] };
            assert_eq!(&direct[256 + 48 * 4..256 + 48 * 4 + 4], &upper_right);
        }
        batch.limit = 16;
        let a = batch.upload(&device, &queue, &overlay_quads, None).unwrap();
        let b = batch.upload(&device, &queue, &overlay_quads, None).unwrap();
        let c = batch.upload(&device, &queue, &overlay_quads, None).unwrap();
        let d = batch.upload(&device, &queue, &overlay_quads, None).unwrap();
        drop((a, c));
        let failures = batch.fallbacks;
        let fragmented = batch.fragmented;
        assert!(batch.upload(&device, &queue, &[overlay_quads[0]; 2], None).is_none());
        assert_eq!(batch.fragmented, fragmented + 1);
        assert!(batch.upload(&device, &queue, &[overlay_quads[0]; 3], None).is_none());
        assert_eq!(batch.fragmented, fragmented + 1);
        assert_eq!(batch.fallbacks, failures + 2);
        assert!(!batch.trim(&device, &queue));
        drop((b, d));
        assert!(batch.trim(&device, &queue));
    }

    #[test]
    #[ignore = "requires a GPU adapter"]
    fn gpu_staging_pressure_does_not_block_dedicated_fallback() {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let (device, queue) = pollster::block_on(adapter.request_device(&Default::default())).unwrap();
        let mut batch = TerrainBatch::new(&device, false);
        batch.limit = 4;
        let quads = [[crate::world::Vertex { pos: [0.0; 3], uv: [0.0; 2], color: [0; 4], light: [0; 4] }.packed(); 4]];
        let previous = batch.upload(&device, &queue, &quads, None).unwrap();
        queue.submit(batch.finish_uploads());
        device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
        batch.poll_uploads(&device);
        let scratch = buffer(&device, "staging pressure test", 16 * 1024 * 1024, wgpu::BufferUsages::COPY_DST);
        assert!(batch.transfers.write(&device, &queue, &scratch, 0, &vec![0; 16 * 1024 * 1024]));
        assert!(!batch.transfers.can_upload(size_of_val(&quads) as u64));
        assert!(batch.can_upload(quads.len(), None));
        assert!(!batch.can_upload(quads.len(), Some(&previous)));
        assert!(batch.upload(&device, &queue, &quads, None).is_none());
        assert_eq!(previous.vertices, 0..4);
        assert_eq!(lock(&batch.space).end, 4);
        batch.limit = 12;
        let middle = Allocation::reserve(&batch.space, 4, batch.limit, None).unwrap();
        let last = Allocation::reserve(&batch.space, 4, batch.limit, None).unwrap();
        drop(last);
        drop(previous);
        let larger = [quads[0]; 2];
        assert!(batch.can_upload(larger.len(), None));
        assert!(!batch.can_upload(larger.len(), Some(&middle)));
        assert!(batch.upload(&device, &queue, &larger, None).is_none());
        assert_eq!(batch.fragmented, 1);
        assert!(batch.can_upload(4, Some(&middle)));
        queue.submit(batch.finish_uploads());
        device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
        batch.poll_uploads(&device);
        assert!(batch.can_upload(quads.len(), Some(&middle)));
        let replacement = batch.upload(&device, &queue, &quads, Some(middle)).unwrap();
        assert_eq!(replacement.vertices, 4..8);
        queue.submit(batch.finish_uploads());
        device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
    }
}

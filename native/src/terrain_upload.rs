use std::sync::Arc;
use std::sync::atomic::{AtomicU8, Ordering};

const READY: u8 = 0;
const PENDING: u8 = 1;
const FAILED: u8 = 2;
const FRAME_BYTES: u64 = 8 * 1024 * 1024;

pub struct MeshBudget {
    used: u64,
    limit: u64,
}

impl MeshBudget {
    /// Transition frames have nothing else to draw: the whole frame can go to
    /// uploads instead of metering by the per-frame byte cap.
    pub fn unlimited() -> Self {
        Self { used: 0, limit: u64::MAX }
    }

    pub fn bytes(&self) -> u64 {
        self.used
    }

    pub fn admit(&mut self, bytes: u64) -> bool {
        if self.used != 0 && bytes > self.limit.saturating_sub(self.used) {
            return false;
        }
        self.used += bytes;
        true
    }
}

impl Default for MeshBudget {
    fn default() -> Self {
        Self { used: 0, limit: FRAME_BYTES }
    }
}

struct Chunk {
    buffer: wgpu::Buffer,
    offset: u64,
    state: Arc<AtomicU8>,
}

impl Chunk {
    fn start(&self) -> u64 {
        self.offset.next_multiple_of(wgpu::MAP_ALIGNMENT)
    }

    fn available(&self) -> u64 {
        if self.state.load(Ordering::Acquire) == READY {
            self.buffer.size().saturating_sub(self.start())
        } else {
            0
        }
    }
}

pub struct Uploads {
    chunks: Vec<Chunk>,
    chunk_bytes: u64,
    max_chunks: usize,
    encoder: Option<wgpu::CommandEncoder>,
    failed: bool,
    reclaim: bool,
    bytes: u64,
    pending: u64,
    peak_pending: u64,
    peak_inflight: u64,
    batches: u64,
    waits: u64,
}

impl Default for Uploads {
    fn default() -> Self {
        Self {
            chunks: Vec::new(), chunk_bytes: 1024 * 1024, max_chunks: 16,
            encoder: None, failed: false, reclaim: false,
            bytes: 0, pending: 0, peak_pending: 0, peak_inflight: 0, batches: 0, waits: 0,
        }
    }
}

fn allowed(bytes: u64, available: u64, capacity: u64) -> bool {
    bytes <= available || bytes > capacity && available == capacity
}

impl Uploads {
    fn available(&self) -> u64 {
        (self.max_chunks - self.chunks.len()) as u64 * self.chunk_bytes
            + self.chunks.iter().map(Chunk::available).sum::<u64>()
    }

    pub fn can_upload(&self, bytes: u64) -> bool {
        bytes == 0 || !self.failed && allowed(bytes, self.available(), self.max_chunks as u64 * self.chunk_bytes)
    }

    /// Staging stream is broken: no upload will ever be accepted again.
    pub fn failed(&self) -> bool {
        self.failed
    }

    pub fn poll(&mut self, device: &wgpu::Device) {
        if self.chunks.iter().any(|c| c.state.load(Ordering::Acquire) == PENDING)
            && let Err(error) = device.poll(wgpu::PollType::Poll)
        {
            self.failed = true;
            crate::set_error(format!("terrain staging poll failed: {error}"));
        }
        self.check();
        if self.reclaim {
            self.chunks.retain(|c| c.state.load(Ordering::Acquire) != READY || c.offset != 0);
        }
    }

    fn check(&mut self) -> bool {
        if !self.failed && self.chunks.iter().any(|c| c.state.load(Ordering::Acquire) == FAILED) {
            self.failed = true;
            crate::set_error("terrain staging remap failed".into());
        }
        !self.failed
    }

    fn encoder(&mut self, device: &wgpu::Device) -> &mut wgpu::CommandEncoder {
        self.encoder.get_or_insert_with(|| device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
            label: Some("terrain transfers"),
        }))
    }

    pub fn copy(&mut self, device: &wgpu::Device, source: &wgpu::Buffer, target: &wgpu::Buffer, bytes: u64) {
        if bytes != 0 {
            self.encoder(device).copy_buffer_to_buffer(source, 0, target, 0, bytes);
        }
    }

    pub fn write(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, target: &wgpu::Buffer, offset: u64, data: &[u8]) -> bool {
        if !self.can_upload(data.len() as u64) {
            return false;
        }
        self.reclaim = false;
        let mut copied = 0;
        while copied < data.len() {
            let index = self.chunks.iter().position(|c| c.available() != 0).or_else(|| {
                if self.chunks.len() == self.max_chunks {
                    return None;
                }
                self.chunks.push(Chunk {
                    buffer: device.create_buffer(&wgpu::BufferDescriptor {
                        label: Some("terrain staging chunk"), size: self.chunk_bytes,
                        usage: wgpu::BufferUsages::MAP_WRITE | wgpu::BufferUsages::COPY_SRC, mapped_at_creation: true,
                    }),
                    offset: 0, state: Arc::new(AtomicU8::new(READY)),
                });
                Some(self.chunks.len() - 1)
            });
            let Some(index) = index else {
                queue.submit(self.finish());
                self.waits += 1;
                if let Err(error) = device.poll(wgpu::PollType::wait_indefinitely()) {
                    self.failed = true;
                    crate::set_error(format!("terrain streaming wait failed: {error}"));
                    return false;
                }
                if !self.check() {
                    return false;
                }
                continue;
            };
            let chunk = &mut self.chunks[index];
            let start = chunk.start();
            let size = chunk.available().min((data.len() - copied) as u64);
            chunk.buffer.get_mapped_range_mut(start..start + size).unwrap()
                .copy_from_slice(&data[copied..copied + size as usize]);
            chunk.offset = start + size;
            let source = chunk.buffer.clone();
            self.encoder(device).copy_buffer_to_buffer(&source, start, target, offset + copied as u64, size);
            copied += size as usize;
            self.bytes += size;
            self.pending += size;
            self.peak_pending = self.peak_pending.max(self.pending);
        }
        true
    }

    pub fn finish(&mut self) -> Option<wgpu::CommandBuffer> {
        let encoder = self.encoder.take()?;
        for chunk in &mut self.chunks {
            if chunk.offset == 0 {
                continue;
            }
            chunk.buffer.unmap();
            chunk.offset = 0;
            chunk.state.store(PENDING, Ordering::Release);
            let state = chunk.state.clone();
            encoder.map_buffer_on_submit(&chunk.buffer, wgpu::MapMode::Write, .., move |result| {
                state.store(if result.is_ok() { READY } else { FAILED }, Ordering::Release);
            });
        }
        self.peak_inflight = self.peak_inflight.max(self.inflight());
        self.pending = 0;
        self.batches += 1;
        Some(encoder.finish())
    }

    fn inflight(&self) -> u64 {
        self.chunks.iter().filter(|c| c.state.load(Ordering::Acquire) == PENDING).count() as u64 * self.chunk_bytes
    }

    pub fn trim(&mut self) {
        self.reclaim = true;
        self.chunks.retain(|c| c.state.load(Ordering::Acquire) != READY || c.offset != 0);
    }

    pub fn diagnostics(&self) -> String {
        format!("staging reserved/pending/inflight {}/{}/{} KiB, peaks pending/inflight {}/{} KiB, uploaded {} KiB, transfer batches/waits {}/{}, failed {}",
            self.chunks.len() as u64 * self.chunk_bytes / 1024, self.pending / 1024, self.inflight() / 1024,
            self.peak_pending / 1024, self.peak_inflight / 1024, self.bytes / 1024, self.batches, self.waits, self.failed)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn admission_defers_busy_uploads_but_allows_one_idle_oversized_mesh() {
        assert!(allowed(0, 0, 64));
        assert!(allowed(32, 32, 64));
        assert!(!allowed(40, 32, 64));
        assert!(!allowed(80, 63, 64));
        assert!(allowed(80, 64, 64));
        let mut budget = MeshBudget::default();
        assert!(budget.admit(FRAME_BYTES));
        assert!(!budget.admit(4));
        let mut budget = MeshBudget::default();
        assert!(budget.admit(FRAME_BYTES + 4));
        assert!(!budget.admit(4));
    }

    #[test]
    #[ignore = "requires a GPU adapter"]
    fn gpu_staging_is_bounded_reused_and_streams_oversized_uploads() {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let (device, queue) = pollster::block_on(adapter.request_device(&Default::default())).unwrap();
        let target = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: 192, usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::COPY_SRC, mapped_at_creation: false,
        });
        let mut uploads = Uploads { chunk_bytes: 32, max_chunks: 2, ..Default::default() };
        let data: Vec<u8> = (0..192).map(|i| i as u8).collect();
        assert!(uploads.write(&device, &queue, &target, 0, &data[..64]));
        assert_eq!(uploads.chunks.len(), 2);
        assert!(!uploads.can_upload(8));
        assert!(!uploads.write(&device, &queue, &target, 64, &data[..8]));
        let commands = uploads.finish();
        assert!(!uploads.can_upload(8));
        queue.submit(commands);
        device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
        uploads.poll(&device);
        assert_eq!(uploads.waits, 0);
        assert!(uploads.can_upload(192));
        assert!(uploads.write(&device, &queue, &target, 0, &data));
        queue.submit(uploads.finish());
        assert_eq!(uploads.chunks.len(), 2);
        assert_eq!(uploads.waits, 2);
        assert!(uploads.peak_inflight <= 64 && uploads.peak_pending <= 64);
        let readback = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: 192, usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ, mapped_at_creation: false,
        });
        let mut encoder = device.create_command_encoder(&Default::default());
        encoder.copy_buffer_to_buffer(&target, 0, &readback, 0, 192);
        queue.submit([encoder.finish()]);
        let (tx, rx) = std::sync::mpsc::channel();
        readback.map_async(wgpu::MapMode::Read, .., move |result| tx.send(result).unwrap());
        device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
        rx.recv().unwrap().unwrap();
        assert_eq!(&*readback.get_mapped_range(..).unwrap(), data);
        uploads.poll(&device);
        uploads.trim();
        assert!(uploads.chunks.is_empty());
        assert!(uploads.write(&device, &queue, &target, 0, &data[..4]));
        assert!(uploads.write(&device, &queue, &target, 4, &data[4..12]));
        assert_eq!(uploads.chunks.len(), 1);
        let commands = uploads.finish();
        uploads.trim();
        assert_eq!(uploads.chunks.len(), 1);
        queue.submit(commands);
        device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
        uploads.poll(&device);
        assert!(uploads.chunks.is_empty());
    }
}

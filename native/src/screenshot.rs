//! F2 screenshots from the image Rust presents. Java asks once
//! (`rv_screenshot`, blocking with a timeout); the render thread copies the next
//! presented swapchain image into a mappable buffer before presenting it, maps
//! it after the submit and hands the RGBA pixels back. Nothing runs per frame
//! beyond one atomic load while no screenshot is pending.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Condvar, Mutex};
use std::time::{Duration, Instant};

use crate::lock;

static REQUESTED: AtomicBool = AtomicBool::new(false);
static RESULT: Mutex<Option<Image>> = Mutex::new(None);
static READY: Condvar = Condvar::new();

struct Image {
    width: u32,
    height: u32,
    rgba: Vec<u8>,
}

/// A copy recorded into this frame's encoder, resolved by [`finish`].
pub struct Pending {
    buffer: wgpu::Buffer,
    width: u32,
    height: u32,
    padded_row: u32,
}

/// A screenshot is waiting: the render loop presents even without new Java data
/// (the client thread is blocked in rv_screenshot and publishes nothing).
pub fn pending() -> bool {
    REQUESTED.load(Ordering::Acquire)
}

/// Records a copy of the presented image when a screenshot is pending.
pub fn encode(device: &wgpu::Device, encoder: &mut wgpu::CommandEncoder, texture: &wgpu::Texture) -> Option<Pending> {
    if !REQUESTED.swap(false, Ordering::AcqRel) {
        return None;
    }
    let (width, height) = (texture.width(), texture.height());
    let padded_row = (width * 4).div_ceil(wgpu::COPY_BYTES_PER_ROW_ALIGNMENT) * wgpu::COPY_BYTES_PER_ROW_ALIGNMENT;
    let buffer = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("screenshot readback"),
        size: u64::from(padded_row) * u64::from(height),
        usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
        mapped_at_creation: false,
    });
    encoder.copy_texture_to_buffer(texture.as_image_copy(), wgpu::TexelCopyBufferInfo {
        buffer: &buffer,
        layout: wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(padded_row), rows_per_image: Some(height) },
    }, texture.size());
    Some(Pending { buffer, width, height, padded_row })
}

/// Maps the copy (after its submit) and publishes tightly packed RGBA8.
pub fn finish(device: &wgpu::Device, pending: Pending, format: wgpu::TextureFormat) {
    let slice = pending.buffer.slice(..);
    let (send, receive) = std::sync::mpsc::channel();
    slice.map_async(wgpu::MapMode::Read, move |result| {
        let _ = send.send(result);
    });
    let _ = device.poll(wgpu::PollType::wait_indefinitely());
    if !matches!(receive.recv(), Ok(Ok(()))) {
        return;
    }
    let bgra = matches!(format, wgpu::TextureFormat::Bgra8Unorm | wgpu::TextureFormat::Bgra8UnormSrgb);
    let (w, h) = (pending.width as usize, pending.height as usize);
    let mut rgba = vec![0u8; w * h * 4];
    if let Ok(data) = slice.get_mapped_range() {
        for y in 0..h {
            let row = &data[y * pending.padded_row as usize..][..w * 4];
            let out = &mut rgba[y * w * 4..][..w * 4];
            for (src, dst) in row.as_chunks::<4>().0.iter().zip(out.as_chunks_mut::<4>().0.iter_mut()) {
                dst.copy_from_slice(&if bgra { [src[2], src[1], src[0], 255] } else { [src[0], src[1], src[2], 255] });
            }
        }
    }
    pending.buffer.unmap();
    *lock(&RESULT) = Some(Image { width: pending.width, height: pending.height, rgba });
    READY.notify_all();
}

/// Captures the next presented frame. `size` receives `[width, height]`; the
/// pixels (RGBA8, top row first) go to `out` when they fit in `capacity`.
/// Returns 0 on success, 1 on timeout (nothing presented in time), 2 when
/// `out` is too small (`size` still holds the needed dimensions).
///
/// # Safety
/// `out` must be valid for `capacity` bytes and `size` for two `u32`s.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn rv_screenshot(out: *mut u8, capacity: usize, size: *mut u32, timeout_ms: u32) -> i32 {
    let mut result = lock(&RESULT);
    if result.is_none() {
        REQUESTED.store(true, Ordering::Release);
    }
    let deadline = Instant::now() + Duration::from_millis(u64::from(timeout_ms));
    while result.is_none() {
        let now = Instant::now();
        if now >= deadline {
            REQUESTED.store(false, Ordering::Release);
            return 1;
        }
        result = READY.wait_timeout(result, deadline - now).map(|(g, _)| g).unwrap_or_else(|e| e.into_inner().0);
    }
    let image = result.as_ref().unwrap();
    if !size.is_null() {
        // SAFETY: caller contract.
        unsafe {
            size.write(image.width);
            size.add(1).write(image.height);
        }
    }
    if out.is_null() || image.rgba.len() > capacity {
        return 2; // kept: a retry with a large enough buffer gets this image
    }
    // SAFETY: caller contract; length checked above.
    unsafe { std::ptr::copy_nonoverlapping(image.rgba.as_ptr(), out, image.rgba.len()) };
    *result = None;
    0
}

//! Rust + Vulkan renderer for the Cleanroom mod shim.
//!
//! M1 scope: create a Vulkan surface on Cleanroom's SDL window (via its platform
//! handle, currently Win32-only), and clear the swapchain to a cycling color every
//! frame. The Java side calls `rv_frame` once per frame in place of SDL_GL_SwapWindow;
//! when it returns nonzero, the GL swap is suppressed and Vulkan owns the window.

use std::num::NonZeroIsize;
use std::sync::Mutex;

use raw_window_handle::{
    RawDisplayHandle, RawWindowHandle, Win32WindowHandle, WindowsDisplayHandle,
};
use wgpu::{
    Adapter, Device, Instance, Queue, Surface, SurfaceConfiguration,
};

struct Renderer {
    surface: Surface<'static>,
    device: Device,
    queue: Queue,
    config: SurfaceConfiguration,
    frames: u64,
}

static RENDERER: Mutex<Option<Renderer>> = Mutex::new(None);
static INIT_DONE: Mutex<()> = Mutex::new(());

/// Attaches the renderer to a platform window.
///
/// `hwnd` is the platform window handle (HWND on Win32). `hinstance` may be 0, in
/// which case the current process's instance is used. Returns 0 on success.
#[no_mangle]
pub extern "C" fn rv_init(hwnd: isize, hinstance: isize, width: i32, height: i32) -> i32 {
    let _guard = INIT_DONE.lock().unwrap();
    if RENDERER.lock().unwrap().is_some() {
        return 0;
    }
    match create(hwnd, hinstance, width.max(1) as u32, height.max(1) as u32) {
        Ok(renderer) => {
            *RENDERER.lock().unwrap() = Some(renderer);
            0
        }
        Err(err) => {
            eprintln!("[rustvulkan] init failed: {err}");
            1
        }
    }
}

/// Presents one cleared frame. Returns nonzero when a frame was presented.
#[no_mangle]
pub extern "C" fn rv_frame(width: i32, height: i32) -> i32 {
    let mut guard = RENDERER.lock().unwrap();
    let Some(r) = guard.as_mut() else {
        return 0;
    };
    let w = width.max(1) as u32;
    let h = height.max(1) as u32;
    if w != r.config.width || h != r.config.height {
        r.config.width = w;
        r.config.height = h;
        r.surface.configure(&r.device, &r.config);
    }
    let frame = match r.surface.get_current_texture() {
        Ok(frame) => frame,
        Err(wgpu::SurfaceError::Lost | wgpu::SurfaceError::Outdated) => {
            r.surface.configure(&r.device, &r.config);
            match r.surface.get_current_texture() {
                Ok(frame) => frame,
                Err(err) => {
                    eprintln!("[rustvulkan] swapchain retry failed: {err}");
                    return 0;
                }
            }
        }
        Err(wgpu::SurfaceError::Timeout) => return 0,
        Err(err) => {
            eprintln!("[rustvulkan] get_current_texture failed: {err}");
            return 0;
        }
    };
    let view = frame.texture.create_view(&Default::default());
    let mut encoder = r
        .device
        .create_command_encoder(&wgpu::CommandEncoderDescriptor {
            label: Some("rustvulkan frame"),
        });
    // Cycling hue so it's obvious Vulkan, not GL, owns the window.
    let phase = (r.frames % 240) as f64 / 240.0;
    let color = wgpu::Color {
        r: phase,
        g: 0.15,
        b: 1.0 - phase,
        a: 1.0,
    };
    {
        let _pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("clear"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: &view,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Clear(color),
                    store: wgpu::StoreOp::Store,
                },
            })],
            depth_stencil_attachment: None,
            ..Default::default()
        });
    }
    r.queue.submit([encoder.finish()]);
    frame.present();
    r.frames += 1;
    1
}

/// Drops the renderer. Called by the Java shim on shutdown.
#[no_mangle]
pub extern "C" fn rv_shutdown() {
    *RENDERER.lock().unwrap() = None;
}

fn create(hwnd: isize, hinstance: isize, width: u32, height: u32) -> Result<Renderer, String> {
    let hwnd = NonZeroIsize::new(hwnd).ok_or("null window handle")?;
    let mut window = Win32WindowHandle::new(hwnd);
    window.hinstance = NonZeroIsize::new(hinstance).or_else(process_hinstance);

    let instance = Instance::new(&wgpu::InstanceDescriptor {
        backends: wgpu::Backends::VULKAN,
        ..Default::default()
    });
    let surface = unsafe {
        instance.create_surface_unsafe(wgpu::SurfaceTargetUnsafe::RawHandle {
            raw_display_handle: RawDisplayHandle::Windows(WindowsDisplayHandle::new()),
            raw_window_handle: RawWindowHandle::Win32(window),
        })
    }
    .map_err(|e| format!("create_surface: {e}"))?;

    let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
        power_preference: wgpu::PowerPreference::HighPerformance,
        compatible_surface: Some(&surface),
        force_fallback_adapter: false,
    }))
    .map_err(|e| format!("request_adapter: {e}"))?;
    eprintln!("[rustvulkan] adapter: {}", adapter_name(&adapter));

    let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
        label: Some("rustvulkan"),
        ..Default::default()
    }))
    .map_err(|e| format!("request_device: {e}"))?;

    let mut config = surface
        .get_default_config(&adapter, width, height)
        .ok_or("no default surface config")?;
    config.present_mode = wgpu::PresentMode::Fifo;
    surface.configure(&device, &config);

    Ok(Renderer {
        surface,
        device,
        queue,
        config,
        frames: 0,
    })
}

fn adapter_name(adapter: &Adapter) -> String {
    let info = adapter.get_info();
    format!("{} ({:?})", info.name, info.backend)
}

/// The HWND's owning process is this one, so the process instance handle works
/// when the caller didn't pass one. Win32-only; elsewhere returns None.
#[cfg(windows)]
fn process_hinstance() -> Option<NonZeroIsize> {
    extern "system" {
        fn GetModuleHandleW(name: *const u16) -> isize;
    }
    NonZeroIsize::new(unsafe { GetModuleHandleW(std::ptr::null()) })
}

#[cfg(not(windows))]
fn process_hinstance() -> Option<NonZeroIsize> {
    None
}

//! Render thread: owns the debug window, the GPU, the world mirror and the section meshes.
//!
//! Terrain is drawn camera-relative: vertices are section-local, and each draw gets its
//! section's offset from the camera as immediate data, so precision doesn't degrade far
//! from the origin. Depth is reverse-Z with an infinite far plane.

use std::collections::{HashMap, HashSet};
use std::sync::Arc;
use std::sync::atomic::Ordering;
use std::time::{Duration, Instant};

use glam::camera::rh;
use glam::{DVec3, IVec3, Mat4, Vec3, Vec4};
use wgpu::util::DeviceExt;
use winit::application::ApplicationHandler;
use winit::dpi::PhysicalSize;
use winit::event::WindowEvent;
use winit::event_loop::{ActiveEventLoop, EventLoop};
use winit::window::{Window, WindowAttributes, WindowId};

use crate::atlas::{Atlas, Image};
use crate::sky::SkyRenderer;
use crate::entities::EntityRenderer;
use crate::camera::CAMERA;
use crate::world::{Vertex, World};
use crate::{BATCHES, Camera, SHUTDOWN, Update, lock, protocol, set_error};

const DEPTH_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Depth32Float;
/// Time per frame spent remeshing before the rest of the dirty set waits for the next frame.
const MESH_BUDGET: Duration = Duration::from_millis(6);
/// Radius of a section's bounding sphere (half the diagonal of a 16³ cube).
const SECTION_RADIUS: f32 = 13.86;
const FEED_LOG_INTERVAL: Duration = Duration::from_secs(10);

const SHADER: &str = r#"
// Mirrors vanilla's fixed-function terrain path: texture x vertex colour (shade x tint x AO,
// baked exactly like BlockModelRenderer) x lightmap texel, then linear fog. All values are the
// raw 0..1 numbers GL works with (no sRGB conversion), so colours match the game's.
struct Globals {
    view_proj: mat4x4<f32>,
    // rgb = vanilla's fog colour, w = fog end (render distance in blocks)
    fog: vec4<f32>,
}
struct Section {
    // xyz = section origin minus camera position
    offset: vec4<f32>,
}

@group(0) @binding(0) var<uniform> globals: Globals;
@group(0) @binding(1) var atlas: texture_2d<f32>;
@group(0) @binding(2) var atlas_sampler: sampler;
@group(0) @binding(3) var lightmap: texture_2d<f32>;
@group(0) @binding(4) var lightmap_sampler: sampler;
var<immediate> section: Section;

struct VsOut {
    @builtin(position) clip: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) color: vec3<f32>,
    @location(2) distance: f32,
    @location(3) cutout: f32,
    // vanilla lightmap coordinates (block, sky), already in texture space
    @location(4) light_uv: vec2<f32>,
}

@vertex
fn vs_main(@location(0) pos: vec3<f32>, @location(1) uv: vec2<f32>, @location(2) color: vec4<f32>, @location(3) light: vec4<f32>) -> VsOut {
    let rel = pos + section.offset.xyz;
    var out: VsOut;
    out.clip = globals.view_proj * vec4<f32>(rel, 1.0);
    out.uv = uv;
    out.color = color.rgb;
    // GL_NV_fog_distance radial fog, which vanilla enables where available.
    out.distance = length(rel);
    out.cutout = color.a;
    // Packed lightmap coords (0..240) through vanilla's texture matrix: (c + 8) / 256.
    out.light_uv = (light.xy * 255.0 + 8.0) / 256.0;
    return out;
}

@fragment
fn fs_main(in: VsOut) -> @location(0) vec4<f32> {
    // Layer in vertex alpha: 0 solid, 0.5 cutout-mipped (and translucent, drawn as cutout for
    // now), 1 cutout. Vanilla draws the CUTOUT layer with mipmapping off (base level only).
    let mipped = textureSample(atlas, atlas_sampler, in.uv);
    let base = textureSampleLevel(atlas, atlas_sampler, in.uv, 0.0);
    let texel = select(mipped, base, in.cutout > 0.75);
    // alphaFunc(GL_GREATER, ref): 0.5 for the cutout layers, 0.1 for translucent (code 0.25);
    // the solid layer ignores texture alpha.
    let translucent = abs(in.cutout - 0.251) < 0.05;
    let alpha_ref = select(0.5, 0.1, translucent);
    if in.cutout > 0.2 && texel.a <= alpha_ref {
        discard;
    }
    let lit = textureSample(lightmap, lightmap_sampler, in.light_uv).rgb;
    let end = globals.fog.w;
    let fog = clamp((in.distance - end * 0.75) / (end * 0.25), 0.0, 1.0);
    let alpha = select(1.0, texel.a, translucent);
    return vec4<f32>(mix(texel.rgb * in.color * lit, globals.fog.rgb, fog), alpha);
}
"#;

#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
struct Globals {
    view_proj: [[f32; 4]; 4],
    fog: [f32; 4],
}

/// Captured entity rendering: compiled model-part lists and the latest frame's list calls.
#[derive(Default)]
struct Entities {
    lists: HashMap<u32, crate::GlList>,
    /// Calls of the frame being received.
    pending: Vec<crate::ListCall>,
    /// Calls of the last complete frame.
    frame: Vec<crate::ListCall>,
}

struct GpuMesh {
    /// Solid and cutout layers (`None` when the section has none).
    opaque: Option<(wgpu::Buffer, wgpu::Buffer, u32)>,
    translucent: Option<TranslucentMesh>,
}

/// Translucent quads of one section and the state of their back-to-front order.
struct TranslucentMesh {
    vertices: wgpu::Buffer,
    indices: wgpu::Buffer,
    count: u32,
    /// Quad centres, section-local.
    centers: Vec<Vec3>,
    /// Camera position the index order was last sorted for.
    sorted_for: Option<DVec3>,
}

struct Gpu {
    window: Arc<Window>,
    surface: wgpu::Surface<'static>,
    device: wgpu::Device,
    queue: wgpu::Queue,
    config: wgpu::SurfaceConfiguration,
    depth: wgpu::TextureView,
    pipeline: wgpu::RenderPipeline,
    translucent: wgpu::RenderPipeline,
    globals: wgpu::Buffer,
    bind_layout: wgpu::BindGroupLayout,
    bind_group: wgpu::BindGroup,
    sampler: wgpu::Sampler,
    /// Vanilla's 16x16 lightmap (sky x block), re-uploaded every frame from the shared camera block.
    lightmap: wgpu::Texture,
    lightmap_view: wgpu::TextureView,
    lightmap_sampler: wgpu::Sampler,
    sky: SkyRenderer,
    entities: EntityRenderer,
    /// `World` atlas version currently on the GPU; `None` until the first upload.
    atlas_version: Option<u64>,
    atlas_texture: Option<wgpu::Texture>,
    /// Per animation: the (frame, next, position) last uploaded.
    animation_state: Vec<Option<(usize, usize, u32)>>,
}

#[derive(Default)]
struct Stats {
    since: Option<Instant>,
    frames: u32,
    drawn: usize,
    feed: FeedCounts,
    feed_logged: Option<Instant>,
    /// Lightmap entries (block 0 / sky 0, block 0 / sky 15, block 15 / sky 15) and fog, for the log.
    lightmap_probe: [u32; 3],
    fog: [f32; 3],

}

/// Records received since the last feed log line.
#[derive(Default, PartialEq)]
struct FeedCounts {
    sections: u32,
    overrides: u32,
    set_blocks: u32,
    states: u32,
    unloads: u32,
    resets: u32,
    asset_roots: usize,
    /// Entity capture records (lists, frames, list calls) this period.
    entity_records: u32,
}

impl FeedCounts {
    fn count(&mut self, update: &Update) {
        match update {
            Update::Section(..) => self.sections += 1,
            Update::Overrides(_, cells) => self.overrides += cells.len() as u32,
            Update::SetBlock(..) => self.set_blocks += 1,
            Update::StateDef(..) => self.states += 1,
            Update::UnloadChunk(..) => self.unloads += 1,
            Update::Reset => self.resets += 1,
            Update::AssetRoots(roots) => self.asset_roots = roots.len(),
            Update::Biome(..) | Update::ChunkBiomes(..) | Update::ColumnColors(..) | Update::Tints(..) | Update::Light(..) | Update::Probe(..) => {}
                Update::GlList(..) | Update::FrameBegin(..) | Update::ListCall(..) => self.entity_records += 1,
        }
    }
}

#[derive(Default)]
struct App {
    gpu: Option<Gpu>,
    world: World,
    meshes: HashMap<IVec3, GpuMesh>,
    entities: Entities,
    dirty: HashSet<IVec3>,
    stats: Stats,
    failed: bool,
}

/// Runs the debug window's event loop until it is closed or `rv_shutdown` is called.
pub fn run() {
    let mut builder = EventLoop::builder();
    #[cfg(windows)]
    {
        use winit::platform::windows::EventLoopBuilderExtWindows;
        builder.with_any_thread(true);
    }
    let event_loop = match builder.build() {
        Ok(event_loop) => event_loop,
        Err(err) => return set_error(format!("event loop: {err}")),
    };
    let mut app = App::default();
    if let Err(err) = event_loop.run_app(&mut app) {
        set_error(format!("event loop stopped with an error: {err}"));
    }
}

impl ApplicationHandler for App {
    fn resumed(&mut self, event_loop: &ActiveEventLoop) {
        if self.gpu.is_some() || self.failed {
            return;
        }
        let attributes = WindowAttributes::default()
            .with_title("Rust Vulkan (debug view)")
            .with_inner_size(PhysicalSize::new(1280, 720))
            .with_active(false);
        let created = event_loop
            .create_window(attributes)
            .map_err(|e| format!("create_window: {e}"))
            .and_then(|window| Gpu::new(Arc::new(window)));
        match created {
            Ok(gpu) => {
                log::info!(target: "rustvulkan", "debug window up: {}", gpu.adapter_name());
                self.gpu = Some(gpu);
            }
            Err(err) => {
                self.failed = true;
                set_error(format!("renderer init failed: {err}"));
                event_loop.exit();
            }
        }
    }

    fn window_event(&mut self, event_loop: &ActiveEventLoop, _id: WindowId, event: WindowEvent) {
        match event {
            WindowEvent::CloseRequested => event_loop.exit(),
            WindowEvent::Resized(size) => {
                if let Some(gpu) = self.gpu.as_mut() {
                    gpu.resize(size);
                }
            }
            WindowEvent::RedrawRequested => self.frame(),
            _ => {}
        }
    }

    fn about_to_wait(&mut self, event_loop: &ActiveEventLoop) {
        if SHUTDOWN.load(Ordering::Acquire) {
            event_loop.exit();
        } else if let Some(gpu) = &self.gpu {
            gpu.window.request_redraw();
        }
    }
}

impl App {
    fn frame(&mut self) {
        let camera = self.drain_feed();
        self.stats.lightmap_probe = [camera.lightmap[0], camera.lightmap[15 * 16], camera.lightmap[255]];
        self.stats.fog = camera.fog;

        let Some(gpu) = self.gpu.as_mut() else {
            return;
        };
        let (atlas, version) = self.world.atlas();
        if gpu.atlas_version != Some(version) {
            gpu.upload_atlas(atlas, self.world.environment(), version);
        }
        gpu.animate(atlas, camera.sky.cloud_time().floor() as u64);
        self.remesh(camera);
        let Some(gpu) = self.gpu.as_mut() else {
            return;
        };
        gpu.resort(&camera, &mut self.meshes);
        self.stats.drawn = gpu.draw(&camera, &self.meshes, &self.entities);
        self.report();
    }

    fn drain_feed(&mut self) -> Camera {
        let batches = std::mem::take(&mut *lock(&BATCHES));
        let mut removed = Vec::new();
        for batch in batches {
            match protocol::decode(&batch) {
                Ok(updates) => {
                    for update in updates {
                        if let Update::AssetRoots(roots) = &update {
                            log::info!(target: "rustvulkan", "asset roots: {roots:?}");
                        }
                        self.stats.feed.count(&update);
                        match update {
                            Update::GlList(list) => {
                                self.entities.lists.insert(list.id, list);
                            }
                            Update::FrameBegin(_) => self.entities.frame = std::mem::take(&mut self.entities.pending),
                            Update::ListCall(call) => self.entities.pending.push(call),
                            other => self.world.apply(other, &mut self.dirty, &mut removed),
                        }
                    }
                }
                Err(err) => set_error(format!("dropped a malformed feed batch: {err}")),
            }
        }
        for pos in removed {
            self.meshes.remove(&pos);
        }
        CAMERA.read()
    }

    /// Rebuilds dirty section meshes, nearest first, within the per-frame budget.
    fn remesh(&mut self, camera: Camera) {
        let Some(gpu) = self.gpu.as_ref() else {
            return;
        };
        if self.dirty.is_empty() {
            return;
        }
        let eye = camera.pos.as_vec3() / 16.0;
        let mut order: Vec<IVec3> = self.dirty.iter().copied().collect();
        order.sort_by(|a, b| a.as_vec3().distance_squared(eye).total_cmp(&b.as_vec3().distance_squared(eye)));
        let start = Instant::now();
        for pos in order {
            if start.elapsed() > MESH_BUDGET {
                break;
            }
            self.dirty.remove(&pos);
            if !self.world.contains(pos) {
                self.meshes.remove(&pos);
                continue;
            }
            let mesh = self.world.mesh(pos);
            if mesh.is_empty() {
                self.meshes.remove(&pos);
            } else {
                self.meshes.insert(pos, gpu.upload(&mesh));
            }
        }
    }

    fn report(&mut self) {
        let now = Instant::now();
        let since = *self.stats.since.get_or_insert(now);
        self.stats.frames += 1;
        let elapsed = now - since;
        if elapsed >= Duration::from_secs(1) {
            if let Some(gpu) = &self.gpu {
                gpu.window.set_title(&format!(
                    "Rust Vulkan (debug view) | {:.0} fps | {} meshes, {} drawn, {} pending",
                    f64::from(self.stats.frames) / elapsed.as_secs_f64(),
                    self.meshes.len(),
                    self.stats.drawn,
                    self.dirty.len()
                ));
            }
            self.stats.since = Some(now);
            self.stats.frames = 0;
        }
        let logged = *self.stats.feed_logged.get_or_insert(now);
        if now - logged >= FEED_LOG_INTERVAL && self.stats.feed != FeedCounts::default() {
            let f = std::mem::take(&mut self.stats.feed);
            let (sections, states, bytes) = self.world.stats();
            log::info!(
                target: "rustvulkan",
                "feed: +{} sections, +{} actual-state cells, +{} set-blocks, +{} states, +{} unloads, {} resets | mirror: {sections} sections ({} KiB), {states} states, {} meshes",
                f.sections, f.overrides, f.set_blocks, f.states, f.unloads, f.resets, bytes / 1024, self.meshes.len()
            );
            log::info!(
                target: "rustvulkan",
                "entities: {} lists known, {} list calls in the last frame, +{} records",
                self.entities.lists.len(), self.entities.frame.len(), f.entity_records
            );
            self.stats.feed_logged = Some(now);
        }
    }
}

impl Gpu {
    fn new(window: Arc<Window>) -> Result<Self, String> {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: wgpu::Backends::VULKAN,
            ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let surface = instance
            .create_surface(window.clone())
            .map_err(|e| format!("create_surface: {e}"))?;
        let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
            power_preference: wgpu::PowerPreference::HighPerformance,
            compatible_surface: Some(&surface),
            ..Default::default()
        }))
        .map_err(|e| format!("request_adapter: {e}"))?;
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            label: Some("rustvulkan"),
            required_features: wgpu::Features::IMMEDIATES,
            required_limits: wgpu::Limits {
                max_immediate_size: 16,
                ..Default::default()
            },
            ..Default::default()
        }))
        .map_err(|e| format!("request_device: {e}"))?;
        // wgpu's default handler panics; log and keep going instead.
        device.on_uncaptured_error(Arc::new(|err| set_error(format!("wgpu device error: {err}"))));

        let size = window.inner_size();
        let mut config = surface
            .get_default_config(&adapter, size.width.max(1), size.height.max(1))
            .ok_or("surface not supported by adapter")?;
        // Vanilla blends raw 0..1 values with no sRGB encoding; a non-sRGB swapchain does the same.
        let caps = surface.get_capabilities(&adapter);
        if let Some(&linear) = caps.formats.iter().find(|f| !f.is_srgb()) {
            config.format = linear;
        }
        log::info!(target: "rustvulkan", "surface format {:?} (offered {:?})", config.format, caps.formats);
        // Uncapped by default so the debug view shows the renderer's real frame rate
        // (Immediate, or Mailbox where tearing isn't supported); RUSTVULKAN_VSYNC=1 caps it.
        let vsync = std::env::var("RUSTVULKAN_VSYNC").is_ok_and(|v| v == "1" || v.eq_ignore_ascii_case("true"));
        config.present_mode = if vsync { wgpu::PresentMode::AutoVsync } else { wgpu::PresentMode::AutoNoVsync };
        log::info!(target: "rustvulkan", "present mode: {:?}", config.present_mode);
        surface.configure(&device, &config);
        let depth = create_depth(&device, &config);

        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("terrain"),
            source: wgpu::ShaderSource::Wgsl(SHADER.into()),
        });
        let globals = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("globals"),
            size: size_of::<Globals>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let bind_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("terrain"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: None,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 1,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 2,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 3,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 4,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                    count: None,
                },
            ],
        });
        // The block atlas with mipmaps: GL_NEAREST_MIPMAP_LINEAR / GL_NEAREST, like TextureMap.
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("atlas"),
            mag_filter: wgpu::FilterMode::Nearest,
            min_filter: wgpu::FilterMode::Nearest,
            mipmap_filter: wgpu::MipmapFilterMode::Linear,
            // Measured against the game (tools/compare.ps1): with mip sampling on, flat surfaces
            // came out ~7% darker than Cleanroom's; sampling the base level matched it within 1-2
            // levels. So the base level is the default until the game's mip use is verified;
            // "mips" in rustvulkan-debug.txt / RUSTVULKAN_DEBUG enables the mip chain.
            lod_max_clamp: if debug_flag("mips") { 32.0 } else { 0.0 },
            ..Default::default()
        });
        let (_, placeholder) = create_atlas_texture(&device, &queue, 1, &[vec![255; 4]]);
        // Vanilla's lightmap texture: linear filtering, clamped (EntityRenderer.enableLightmap).
        let lightmap = device.create_texture(&wgpu::TextureDescriptor {
            label: Some("lightmap"),
            size: wgpu::Extent3d { width: 16, height: 16, depth_or_array_layers: 1 },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            // lightmapColors are 0xAARRGGBB ints: little-endian bytes B, G, R, A.
            format: wgpu::TextureFormat::Bgra8Unorm,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
            view_formats: &[],
        });
        let lightmap_view = lightmap.create_view(&Default::default());
        let lightmap_sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("lightmap"),
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            ..Default::default()
        });
        let bind_group = create_bind_group(&device, &bind_layout, &globals, &placeholder, &sampler, &lightmap_view, &lightmap_sampler);
        let layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("terrain"),
            bind_group_layouts: &[Some(&bind_layout)],
            immediate_size: 16,
        });
        let terrain = |label: &str, blend: Option<wgpu::BlendState>, depth_write: bool, cull: Option<wgpu::Face>| {
            device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
                label: Some(label),
                layout: Some(&layout),
                vertex: wgpu::VertexState {
                    module: &shader,
                    entry_point: Some("vs_main"),
                    compilation_options: Default::default(),
                    buffers: &[Some(wgpu::VertexBufferLayout {
                        array_stride: size_of::<Vertex>() as u64,
                        step_mode: wgpu::VertexStepMode::Vertex,
                        attributes: &wgpu::vertex_attr_array![0 => Float32x3, 1 => Float32x2, 2 => Unorm8x4, 3 => Unorm8x4],
                    })],
                },
                primitive: wgpu::PrimitiveState { cull_mode: cull, ..Default::default() },
                depth_stencil: Some(wgpu::DepthStencilState {
                    format: DEPTH_FORMAT,
                    depth_write_enabled: Some(depth_write),
                    // GL_LEQUAL in reverse-Z: coplanar later quads win (grass side overlay over its base).
                    depth_compare: Some(wgpu::CompareFunction::GreaterEqual),
                    stencil: Default::default(),
                    bias: Default::default(),
                }),
                multisample: Default::default(),
                fragment: Some(wgpu::FragmentState {
                    module: &shader,
                    entry_point: Some("fs_main"),
                    compilation_options: Default::default(),
                    targets: &[Some(wgpu::ColorTargetState { format: config.format, blend, write_mask: wgpu::ColorWrites::ALL })],
                }),
                multiview_mask: None,
                cache: None,
            })
        };
        let pipeline = terrain("terrain", None, true, Some(wgpu::Face::Back));
        // The translucent layer: blended (SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO), depthMask(false).
        let translucent = terrain(
            "translucent",
            Some(wgpu::BlendState {
                color: wgpu::BlendComponent {
                    src_factor: wgpu::BlendFactor::SrcAlpha,
                    dst_factor: wgpu::BlendFactor::OneMinusSrcAlpha,
                    operation: wgpu::BlendOperation::Add,
                },
                alpha: wgpu::BlendComponent { src_factor: wgpu::BlendFactor::One, dst_factor: wgpu::BlendFactor::Zero, operation: wgpu::BlendOperation::Add },
            }),
            false,
            Some(wgpu::Face::Back),
        );

        let sky = SkyRenderer::new(&device, &queue, config.format, DEPTH_FORMAT);
        let entities = EntityRenderer::new(&device, &queue, config.format, DEPTH_FORMAT, &lightmap_view, &lightmap_sampler);
        Ok(Self {
            window,
            surface,
            device,
            queue,
            config,
            depth,
            pipeline,
            translucent,
            globals,
            bind_layout,
            bind_group,
            sampler,
            lightmap,
            lightmap_view,
            lightmap_sampler,
            sky,
            entities,
            atlas_version: None,
            atlas_texture: None,
            animation_state: Vec::new(),
        })
    }

    /// Animated tiles (water, lava, fire, portals...): uploads the frame each animation shows at
    /// the game's tick (vanilla's cloudTickCounter, one per client tick), every mip level,
    /// only when it changed. Interpolated animations blend towards the next frame per tick.
    fn animate(&mut self, atlas: &Atlas, tick: u64) {
        let Some(texture) = &self.atlas_texture else {
            return;
        };
        for (i, anim) in atlas.animations.iter().enumerate() {
            let (frame, next, t, time) = anim.at(tick);
            let key = (frame, next, if anim.interpolate { t } else { 0 });
            if self.animation_state.get(i).copied().flatten() == Some(key) {
                continue;
            }
            let chain: Vec<Image> = if anim.interpolate && frame != next {
                let f = 1.0 - f64::from(t) / f64::from(time);
                anim.frames[frame].iter().zip(&anim.frames[next]).map(|(a, b)| crate::atlas::interpolate(a, b, f)).collect()
            } else {
                Vec::new()
            };
            let levels = if chain.is_empty() { &anim.frames[frame] } else { &chain };
            for (level, image) in levels.iter().enumerate().take(texture.mip_level_count() as usize) {
                self.queue.write_texture(
                    wgpu::TexelCopyTextureInfo {
                        texture,
                        mip_level: level as u32,
                        origin: wgpu::Origin3d { x: anim.x >> level, y: anim.y >> level, z: 0 },
                        aspect: wgpu::TextureAspect::All,
                    },
                    &image.rgba,
                    wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(4 * image.width), rows_per_image: Some(image.height) },
                    wgpu::Extent3d { width: image.width, height: image.height, depth_or_array_layers: 1 },
                );
            }
            if let Some(slot) = self.animation_state.get_mut(i) {
                *slot = Some(key);
            }
        }
    }

    /// Uploads a (re)built atlas and rebinds it.
    fn upload_atlas(&mut self, atlas: &Atlas, env: &[Option<Arc<Image>>; 3], version: u64) {
        self.sky.set_textures(&self.device, &self.queue, env);
        let (texture, view) = create_atlas_texture(&self.device, &self.queue, atlas.size, &atlas.levels);
        self.atlas_texture = Some(texture);
        self.animation_state = vec![None; atlas.animations.len()];
        self.bind_group = create_bind_group(
            &self.device,
            &self.bind_layout,
            &self.globals,
            &view,
            &self.sampler,
            &self.lightmap_view,
            &self.lightmap_sampler,
        );
        self.atlas_version = Some(version);
        log::info!(target: "rustvulkan", "atlas {version} uploaded ({}x{})", atlas.size, atlas.size);
    }

    fn adapter_name(&self) -> String {
        format!("{:?} surface, {}x{}", self.config.format, self.config.width, self.config.height)
    }

    fn resize(&mut self, size: PhysicalSize<u32>) {
        if size.width == 0 || size.height == 0 {
            return;
        }
        self.config.width = size.width;
        self.config.height = size.height;
        self.surface.configure(&self.device, &self.config);
        self.depth = create_depth(&self.device, &self.config);
    }

    fn upload(&self, mesh: &crate::world::Mesh) -> GpuMesh {
        let buffer = |label: &str, bytes: &[u8], usage: wgpu::BufferUsages| {
            self.device.create_buffer_init(&wgpu::util::BufferInitDescriptor { label: Some(label), contents: bytes, usage })
        };
        let opaque = (!mesh.indices.is_empty()).then(|| {
            (
                buffer("section vertices", bytemuck::cast_slice(&mesh.vertices), wgpu::BufferUsages::VERTEX),
                buffer("section indices", bytemuck::cast_slice(&mesh.indices), wgpu::BufferUsages::INDEX),
                mesh.indices.len() as u32,
            )
        });
        let translucent = (!mesh.translucent.is_empty()).then(|| {
            let centers: Vec<Vec3> = mesh
                .translucent
                .as_chunks::<4>()
                .0
                .iter()
                .map(|q| q.iter().map(|v| Vec3::from(v.pos)).sum::<Vec3>() / 4.0)
                .collect();
            let indices = quad_indices(&(0..centers.len() as u32).collect::<Vec<_>>());
            TranslucentMesh {
                vertices: buffer("translucent vertices", bytemuck::cast_slice(&mesh.translucent), wgpu::BufferUsages::VERTEX),
                indices: buffer(
                    "translucent indices",
                    bytemuck::cast_slice(&indices),
                    wgpu::BufferUsages::INDEX | wgpu::BufferUsages::COPY_DST,
                ),
                count: indices.len() as u32,
                centers,
                sorted_for: None,
            }
        });
        GpuMesh { opaque, translucent }
    }

    /// `RenderGlobal.renderBlockLayer`'s resort: once the camera has moved more than a block,
    /// re-sort the nearest (up to 15) translucent sections' quads farthest first, by squared
    /// distance from the camera to each quad's centre (`BufferBuilder.sortVertexData`).
    fn resort(&self, camera: &Camera, meshes: &mut HashMap<IVec3, GpuMesh>) {
        let mut stale: Vec<(f64, IVec3)> = meshes
            .iter()
            .filter_map(|(pos, m)| {
                let t = m.translucent.as_ref()?;
                let moved = t.sorted_for.is_none_or(|p| p.distance_squared(camera.pos) > 1.0);
                moved.then(|| ((pos.as_dvec3() * 16.0 + DVec3::splat(8.0)).distance_squared(camera.pos), *pos))
            })
            .collect();
        stale.sort_by(|a, b| a.0.total_cmp(&b.0));
        for (_, pos) in stale.into_iter().take(15) {
            let Some(t) = meshes.get_mut(&pos).and_then(|m| m.translucent.as_mut()) else {
                continue;
            };
            let eye = (camera.pos - pos.as_dvec3() * 16.0).as_vec3();
            let mut order: Vec<u32> = (0..t.centers.len() as u32).collect();
            order.sort_by(|&a, &b| {
                let (da, db) = (t.centers[a as usize].distance_squared(eye), t.centers[b as usize].distance_squared(eye));
                db.total_cmp(&da)
            });
            self.queue.write_buffer(&t.indices, 0, bytemuck::cast_slice(&quad_indices(&order)));
            t.sorted_for = Some(camera.pos);
        }
    }

    /// Draws one frame; returns how many section meshes survived culling.
    fn draw(&mut self, camera: &Camera, meshes: &HashMap<IVec3, GpuMesh>, captured: &Entities) -> usize {
        let frame = match self.surface.get_current_texture() {
            wgpu::CurrentSurfaceTexture::Success(frame) | wgpu::CurrentSurfaceTexture::Suboptimal(frame) => frame,
            wgpu::CurrentSurfaceTexture::Outdated | wgpu::CurrentSurfaceTexture::Lost => {
                self.surface.configure(&self.device, &self.config);
                return 0;
            }
            _ => return 0,
        };
        let view = frame.texture.create_view(&Default::default());
        let aspect = self.config.width as f32 / self.config.height as f32;
        let view_proj = view_projection(camera, aspect);
        let [fr, fg, fb] = camera.fog;
        self.queue.write_texture(
            self.lightmap.as_image_copy(),
            bytemuck::cast_slice(&camera.lightmap),
            wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(64), rows_per_image: Some(16) },
            wgpu::Extent3d { width: 16, height: 16, depth_or_array_layers: 1 },
        );
        self.queue.write_buffer(
            &self.globals,
            0,
            bytemuck::bytes_of(&Globals {
                view_proj: view_proj.to_cols_array_2d(),
                fog: [fr, fg, fb, camera.view_distance],
            }),
        );
        let sky_frame = self.sky.prepare(&self.queue, camera, view_proj);
        let projection = projection_matrix(camera, aspect);
        self.entities.prepare(&self.device, &self.queue, &captured.lists, &captured.frame, projection);
        let planes = frustum_planes(&view_proj);
        let max_distance = camera.view_distance + 16.0;

        let mut encoder = self.device.create_command_encoder(&Default::default());
        let mut drawn = 0;
        let mut visible_translucent: Vec<(f32, Vec3, &TranslucentMesh)> = Vec::new();
        {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("terrain"),
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view: &view,
                    depth_slice: None,
                    resolve_target: None,
                    ops: wgpu::Operations {
                        load: wgpu::LoadOp::Clear(wgpu::Color {
                            r: f64::from(fr),
                            g: f64::from(fg),
                            b: f64::from(fb),
                            a: 1.0,
                        }),
                        store: wgpu::StoreOp::Store,
                    },
                })],
                depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                    view: &self.depth,
                    depth_ops: Some(wgpu::Operations {
                        load: wgpu::LoadOp::Clear(0.0),
                        store: wgpu::StoreOp::Discard,
                    }),
                    stencil_ops: None,
                }),
                ..Default::default()
            });
            // renderWorldPass order: sky, terrain, then clouds (below y 128; above, after the
            // translucent pass, which doesn't exist yet).
            self.sky.draw_sky(&mut pass, &sky_frame);
            pass.set_pipeline(&self.pipeline);
            pass.set_bind_group(0, &self.bind_group, &[]);
            for (pos, mesh) in meshes {
                // f64 subtraction first, so far-out coordinates stay exact.
                let offset = ((pos.as_dvec3() * 16.0) - camera.pos).as_vec3();
                let center = offset + Vec3::splat(8.0);
                if center.length() > max_distance + SECTION_RADIUS || !sphere_visible(&planes, center) {
                    continue;
                }
                if let Some(t) = &mesh.translucent {
                    visible_translucent.push((center.length_squared(), offset, t));
                }
                let Some((vertices, indices, count)) = &mesh.opaque else {
                    continue;
                };
                pass.set_immediates(0, bytemuck::bytes_of(&[offset.x, offset.y, offset.z, 0.0f32]));
                pass.set_vertex_buffer(0, vertices.slice(..));
                pass.set_index_buffer(indices.slice(..), wgpu::IndexFormat::Uint32);
                pass.draw_indexed(0..*count, 0, 0..1);
                drawn += 1;
            }
            // Entities (captured display lists) after the opaque terrain, like renderEntities.
            self.entities.draw(&mut pass);
            // renderWorldPass: clouds before the translucent layer below y 128, after it above.
            let above_clouds = camera.pos.y >= 128.0;
            if !above_clouds {
                self.sky.draw_clouds(&mut pass, &sky_frame);
            }
            // Translucent sections farthest first, each with its quads sorted back to front.
            visible_translucent.sort_by(|a, b| b.0.total_cmp(&a.0));
            pass.set_pipeline(&self.translucent);
            pass.set_bind_group(0, &self.bind_group, &[]);
            for (_, offset, t) in &visible_translucent {
                pass.set_immediates(0, bytemuck::bytes_of(&[offset.x, offset.y, offset.z, 0.0f32]));
                pass.set_vertex_buffer(0, t.vertices.slice(..));
                pass.set_index_buffer(t.indices.slice(..), wgpu::IndexFormat::Uint32);
                pass.draw_indexed(0..t.count, 0, 0..1);
            }
            if above_clouds {
                self.sky.draw_clouds(&mut pass, &sky_frame);
            }
        }
        self.queue.submit([encoder.finish()]);
        self.window.pre_present_notify();
        self.queue.present(frame);
        drawn
    }
}

/// Two triangles per quad, for quads listed in draw order.
fn quad_indices(quads: &[u32]) -> Vec<u32> {
    quads.iter().flat_map(|&q| {
        let b = q * 4;
        [b, b + 1, b + 2, b, b + 2, b + 3]
    }).collect()
}

fn create_atlas_texture(device: &wgpu::Device, queue: &wgpu::Queue, size: u32, levels: &[Vec<u8>]) -> (wgpu::Texture, wgpu::TextureView) {
    let extent = wgpu::Extent3d { width: size, height: size, depth_or_array_layers: 1 };
    let levels = &levels[..levels.len().min(size.ilog2() as usize + 1)];
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("atlas"),
        size: extent,
        mip_level_count: levels.len() as u32,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba8Unorm,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    });
    for (level, rgba) in levels.iter().enumerate() {
        let s = size >> level;
        queue.write_texture(
            wgpu::TexelCopyTextureInfo { texture: &texture, mip_level: level as u32, origin: wgpu::Origin3d::ZERO, aspect: wgpu::TextureAspect::All },
            rgba,
            wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(4 * s), rows_per_image: Some(s) },
            wgpu::Extent3d { width: s, height: s, depth_or_array_layers: 1 },
        );
    }
    let view = texture.create_view(&Default::default());
    (texture, view)
}

fn create_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    globals: &wgpu::Buffer,
    atlas: &wgpu::TextureView,
    sampler: &wgpu::Sampler,
    lightmap: &wgpu::TextureView,
    lightmap_sampler: &wgpu::Sampler,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("terrain"),
        layout,
        entries: &[
            wgpu::BindGroupEntry { binding: 0, resource: globals.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::TextureView(atlas) },
            wgpu::BindGroupEntry { binding: 2, resource: wgpu::BindingResource::Sampler(sampler) },
            wgpu::BindGroupEntry { binding: 3, resource: wgpu::BindingResource::TextureView(lightmap) },
            wgpu::BindGroupEntry { binding: 4, resource: wgpu::BindingResource::Sampler(lightmap_sampler) },
        ],
    })
}

/// Debug switches: words in `RUSTVULKAN_DEBUG` or in `rustvulkan-debug.txt` in the game directory.
fn debug_flag(name: &str) -> bool {
    let env = std::env::var("RUSTVULKAN_DEBUG").unwrap_or_default();
    let file = std::fs::read_to_string("rustvulkan-debug.txt").unwrap_or_default();
    let on = env.contains(name) || file.contains(name);
    log::info!(target: "rustvulkan", "debug flag {name}: {on} (cwd {:?})", std::env::current_dir().ok());
    on
}

fn create_depth(device: &wgpu::Device, config: &wgpu::SurfaceConfiguration) -> wgpu::TextureView {
    device
        .create_texture(&wgpu::TextureDescriptor {
            label: Some("depth"),
            size: wgpu::Extent3d {
                width: config.width,
                height: config.height,
                depth_or_array_layers: 1,
            },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: DEPTH_FORMAT,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT,
            view_formats: &[],
        })
        .create_view(&Default::default())
}

/// Minecraft camera → camera-relative view-projection (the eye sits at the origin).
/// Projection alone (eye space is GL's: camera at the origin, -Z forward, y up).
fn projection_matrix(camera: &Camera, aspect: f32) -> Mat4 {
    // wgpu clip space follows the DirectX convention (y up, depth 0..1), not raw Vulkan's.
    rh::proj::directx::perspective_infinite_reverse(camera.fov.to_radians(), aspect, 0.05)
}

fn view_projection(camera: &Camera, aspect: f32) -> Mat4 {
    projection_matrix(camera, aspect) * rh::view::look_to_mat4(Vec3::ZERO, forward(camera.yaw, camera.pitch), Vec3::Y)
}

/// Minecraft yaw/pitch (degrees) → unit look direction. Yaw 0 faces +Z, 90 faces -X;
/// positive pitch looks down.
fn forward(yaw: f32, pitch: f32) -> Vec3 {
    let (yaw, pitch) = (yaw.to_radians(), pitch.to_radians());
    Vec3::new(-yaw.sin() * pitch.cos(), -pitch.sin(), yaw.cos() * pitch.cos())
}

/// Left, right, bottom, top planes (the infinite reverse-Z projection has no useful far plane).
fn frustum_planes(m: &Mat4) -> [Vec4; 4] {
    let (r0, r1, r3) = (m.row(0), m.row(1), m.row(3));
    [r3 + r0, r3 - r0, r3 + r1, r3 - r1].map(|p| p / p.truncate().length())
}

fn sphere_visible(planes: &[Vec4; 4], center: Vec3) -> bool {
    planes.iter().all(|p| p.truncate().dot(center) + p.w >= -SECTION_RADIUS)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn approx(a: Vec3, b: Vec3) -> bool {
        (a - b).length() < 1e-5
    }

    #[test]
    fn minecraft_angles() {
        assert!(approx(forward(0.0, 0.0), Vec3::Z));
        assert!(approx(forward(90.0, 0.0), -Vec3::X));
        assert!(approx(forward(180.0, 0.0), -Vec3::Z));
        assert!(approx(forward(0.0, 90.0), -Vec3::Y));
    }

    #[test]
    fn frustum_keeps_ahead_and_drops_behind() {
        let camera = Camera {
            pos: glam::DVec3::ZERO,
            yaw: 0.0,
            pitch: 0.0,
            fov: 70.0,
            view_distance: 128.0,
            ..Camera::default()
        };
        let planes = frustum_planes(&view_projection(&camera, 16.0 / 9.0));
        assert!(sphere_visible(&planes, Vec3::new(0.0, 0.0, 50.0)));
        assert!(!sphere_visible(&planes, Vec3::new(0.0, 0.0, -50.0)));
        assert!(!sphere_visible(&planes, Vec3::new(200.0, 0.0, 10.0)));
    }

    #[test]
    fn point_ahead_projects_inside_clip_space_with_reverse_depth() {
        let camera = Camera {
            pos: glam::DVec3::ZERO,
            yaw: 0.0,
            pitch: 0.0,
            fov: 70.0,
            view_distance: 128.0,
            ..Camera::default()
        };
        let m = view_projection(&camera, 1.0);
        let near = m.project_point3(Vec3::new(0.0, 0.0, 1.0));
        let far = m.project_point3(Vec3::new(0.0, 0.0, 100.0));
        assert!(near.x.abs() < 1e-5 && near.y.abs() < 1e-5);
        assert!(near.z > far.z && far.z > 0.0, "reverse-Z: nearer is larger");
    }
}

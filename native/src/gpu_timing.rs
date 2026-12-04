use std::sync::mpsc::{self, Receiver, Sender};
use std::time::Duration;

const SLOTS: usize = 4;
const SAMPLE_EVERY: u32 = 16;

struct Slot {
    query: wgpu::QuerySet,
    resolve: wgpu::Buffer,
    readback: wgpu::Buffer,
    busy: bool,
}

pub struct GpuTiming {
    slots: [Slot; SLOTS],
    send: Sender<(usize, bool)>,
    receive: Receiver<(usize, bool)>,
    period: f32,
    frame: u32,
    enabled: bool,
    encoder_timestamps: bool,
}

#[derive(Debug, PartialEq)]
pub struct Sample {
    pub draw: Duration,
    pub encoder: Option<Duration>,
    /// Encoder start through the timestamp in the following command buffer.
    /// Includes wgpu's appended surface transition, not OS presentation.
    pub through_present: Option<Duration>,
    pub after_encoder: Option<Duration>,
}

fn elapsed(start: u64, end: u64, period: f32) -> Option<Duration> {
    if !period.is_finite() || period <= 0.0 {
        return None;
    }
    Duration::try_from_secs_f64(end.checked_sub(start)? as f64 * f64::from(period) / 1_000_000_000.0).ok()
}

fn read_sample(bytes: &[u8], period: f32, encoder: bool) -> Option<Sample> {
    let timestamp = |i: usize| Some(u64::from_le_bytes(bytes.get(i * 8..i * 8 + 8)?.try_into().ok()?));
    Some(Sample {
        draw: elapsed(timestamp(0)?, timestamp(1)?, period)?,
        encoder: if encoder { Some(elapsed(timestamp(2)?, timestamp(3)?, period)?) } else { None },
        through_present: if encoder { Some(elapsed(timestamp(2)?, timestamp(4)?, period)?) } else { None },
        after_encoder: if encoder { Some(elapsed(timestamp(3)?, timestamp(4)?, period)?) } else { None },
    })
}

pub fn requested_features(available: wgpu::Features, disabled: bool) -> wgpu::Features {
    if disabled { wgpu::Features::empty() }
    else { available & (wgpu::Features::TIMESTAMP_QUERY | wgpu::Features::TIMESTAMP_QUERY_INSIDE_ENCODERS) }
}

impl GpuTiming {
    pub fn new(device: &wgpu::Device, queue: &wgpu::Queue) -> Option<Self> {
        if !device.features().contains(wgpu::Features::TIMESTAMP_QUERY) {
            return None;
        }
        let (send, receive) = mpsc::channel();
        let encoder_timestamps = device.features().contains(wgpu::Features::TIMESTAMP_QUERY_INSIDE_ENCODERS);
        let count = if encoder_timestamps { 5 } else { 2 };
        let bytes = u64::from(count) * 8;
        Some(Self {
            slots: std::array::from_fn(|_| Slot {
                query: device.create_query_set(&wgpu::QuerySetDescriptor {
                    label: Some("draw timing"), ty: wgpu::QueryType::Timestamp, count,
                }),
                resolve: device.create_buffer(&wgpu::BufferDescriptor {
                    label: Some("timestamp resolve"), size: bytes,
                    usage: wgpu::BufferUsages::QUERY_RESOLVE | wgpu::BufferUsages::COPY_SRC,
                    mapped_at_creation: false,
                }),
                readback: device.create_buffer(&wgpu::BufferDescriptor {
                    label: Some("timestamp readback"), size: bytes,
                    usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
                    mapped_at_creation: false,
                }),
                busy: false,
            }),
            send, receive, period: queue.get_timestamp_period(), frame: 0, enabled: true, encoder_timestamps,
        })
    }

    pub fn begin(&mut self) -> Option<usize> {
        self.frame = (self.frame + 1) % SAMPLE_EVERY;
        if !self.enabled || self.frame != 0 {
            return None;
        }
        let index = self.slots.iter().position(|slot| !slot.busy)?;
        self.slots[index].busy = true;
        Some(index)
    }

    pub fn writes(&self, index: usize) -> wgpu::RenderPassTimestampWrites<'_> {
        wgpu::RenderPassTimestampWrites {
            query_set: &self.slots[index].query,
            beginning_of_pass_write_index: Some(0), end_of_pass_write_index: Some(1),
        }
    }

    pub fn start_encoder(&self, encoder: &mut wgpu::CommandEncoder, index: usize) {
        if self.encoder_timestamps {
            encoder.write_timestamp(&self.slots[index].query, 2);
        }
    }

    /// Submit the returned buffer AFTER the draw buffer, in the same queue.submit.
    /// wgpu 30 appends a Present transition after each buffer using a surface.
    /// The following buffer references only queries/buffers, so its timestamp
    /// follows that transition without moving the barrier or adding a submission.
    pub fn resolve(&self, device: &wgpu::Device, encoder: &mut wgpu::CommandEncoder, index: usize) -> Option<wgpu::CommandBuffer> {
        let slot = &self.slots[index];
        if self.encoder_timestamps {
            encoder.write_timestamp(&slot.query, 3);
            let mut tail = device.create_command_encoder(&wgpu::CommandEncoderDescriptor {
                label: Some("timestamp after draw surface transition"),
            });
            tail.write_timestamp(&slot.query, 4);
            self.resolve_queries(&mut tail, index, 5);
            Some(tail.finish())
        } else {
            self.resolve_queries(encoder, index, 2);
            None
        }
    }

    fn resolve_queries(&self, encoder: &mut wgpu::CommandEncoder, index: usize, count: u32) {
        let slot = &self.slots[index];
        encoder.resolve_query_set(&slot.query, 0..count, &slot.resolve, 0);
        encoder.copy_buffer_to_buffer(&slot.resolve, 0, &slot.readback, 0, u64::from(count) * 8);
    }

    pub fn map(&self, index: usize) {
        let send = self.send.clone();
        self.slots[index].readback.slice(..).map_async(wgpu::MapMode::Read, move |result| {
            let _ = send.send((index, result.is_ok()));
        });
    }

    pub fn collect(&mut self, device: &wgpu::Device, mut record: impl FnMut(Sample)) {
        if !self.slots.iter().any(|slot| slot.busy) {
            return;
        }
        if let Err(error) = device.poll(wgpu::PollType::Poll) {
            if self.enabled {
                log::warn!(target: "rustvulkan", "disabling GPU timing after poll failure: {error}");
            }
            self.enabled = false;
        }
        while let Ok((index, ready)) = self.receive.try_recv() {
            let slot = &mut self.slots[index];
            let duration = if ready {
                slot.readback.slice(..).get_mapped_range().ok().and_then(|bytes| {
                    read_sample(&bytes, self.period, self.encoder_timestamps)
                })
            } else { None };
            slot.readback.unmap();
            slot.busy = false;
            if let Some(duration) = duration {
                record(duration);
            } else {
                if self.enabled {
                    log::warn!(target: "rustvulkan", "disabling GPU timing after invalid timestamp readback");
                }
                self.enabled = false;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn timestamp_period_and_invalid_samples() {
        assert_eq!(elapsed(10, 110, 2.5), Some(Duration::from_nanos(250)));
        assert_eq!(elapsed(10, 10, 1.0), Some(Duration::ZERO));
        for period in [0.0, -1.0, f32::NAN, f32::INFINITY] {
            assert_eq!(elapsed(0, 1, period), None);
        }
        assert_eq!(elapsed(110, 10, 1.0), None);
    }

    #[test]
    fn optional_encoder_samples_validate_both_intervals_and_buffer_length() {
        let data: Vec<_> = [10u64, 20, 5, 30, 42].into_iter().flat_map(u64::to_le_bytes).collect();
        assert_eq!(read_sample(&data[..16], 1.0, false),
            Some(Sample { draw: Duration::from_nanos(10), encoder: None, through_present: None, after_encoder: None }));
        assert_eq!(read_sample(&data, 1.0, true),
            Some(Sample {
                draw: Duration::from_nanos(10), encoder: Some(Duration::from_nanos(25)),
                through_present: Some(Duration::from_nanos(37)), after_encoder: Some(Duration::from_nanos(12)),
            }));
        assert_eq!(read_sample(&data[..24], 1.0, true), None);
        assert_eq!(read_sample(&data[..32], 1.0, true), None);
        for values in [[10u64, 20, 30, 5, 42], [10, 20, 5, 30, 25]] {
            let backwards: Vec<_> = values.into_iter().flat_map(u64::to_le_bytes).collect();
            assert_eq!(read_sample(&backwards, 1.0, true), None);
        }
    }

    #[test]
    #[ignore = "requires a GPU adapter supporting timestamp queries"]
    fn gpu_timestamp_readback_is_bounded_and_reusable() {
        check_readback(false);
    }

    #[test]
    #[ignore = "requires a GPU adapter supporting encoder timestamps"]
    fn gpu_encoder_timestamps_bracket_validated_indirect_draws() {
        check_readback(true);
    }

    #[cfg(target_os = "windows")]
    #[test]
    #[ignore = "requires a desktop GPU surface and encoder timestamps"]
    fn gpu_surface_tail_timestamps_survive_latency_changes_and_slot_reuse() {
        use std::sync::Arc;
        use winit::application::ApplicationHandler;
        use winit::event::WindowEvent;
        use winit::event_loop::{ActiveEventLoop, EventLoop};
        use winit::platform::windows::EventLoopBuilderExtWindows;
        use winit::window::{Window, WindowId};

        #[derive(Default)]
        struct Check { completed: bool }
        impl ApplicationHandler for Check {
            fn resumed(&mut self, event_loop: &ActiveEventLoop) {
                let window = Arc::new(event_loop.create_window(Window::default_attributes()
                    .with_title("Rust Vulkan GPU Tail Check")
                    .with_inner_size(winit::dpi::PhysicalSize::new(64, 64))
                    .with_active(false)).unwrap());
                let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
                    backends: crate::test_backends(),
                    ..wgpu::InstanceDescriptor::new_without_display_handle()
                });
                let surface = instance.create_surface(window.clone()).unwrap();
                let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
                    compatible_surface: Some(&surface), ..Default::default()
                })).unwrap();
                let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
                    required_features: wgpu::Features::TIMESTAMP_QUERY | wgpu::Features::TIMESTAMP_QUERY_INSIDE_ENCODERS,
                    ..Default::default()
                })).unwrap();
                let mut config = surface.get_default_config(&adapter, 64, 64).unwrap();
                config.present_mode = wgpu::PresentMode::AutoNoVsync;
                let mut timing = GpuTiming::new(&device, &queue).unwrap();
                for latency in [1, 2, 1] {
                    config.desired_maximum_frame_latency = latency;
                    surface.configure(&device, &config);
                    let mut submitted = 0;
                    for _ in 0..SAMPLE_EVERY * (SLOTS as u32 + 1) {
                        let Some(index) = timing.begin() else { continue };
                        let frame = crate::performance::acquired(surface.get_current_texture()).unwrap();
                        let view = frame.texture.create_view(&Default::default());
                        let mut encoder = device.create_command_encoder(&Default::default());
                        timing.start_encoder(&mut encoder, index);
                        {
                            let _pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                                timestamp_writes: Some(timing.writes(index)),
                                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                                    view: &view, resolve_target: None, depth_slice: None,
                                    ops: wgpu::Operations {
                                        load: wgpu::LoadOp::Clear(wgpu::Color::BLACK),
                                        store: wgpu::StoreOp::Store,
                                    },
                                })], ..Default::default()
                            });
                        }
                        let tail = timing.resolve(&device, &mut encoder, index).unwrap();
                        queue.submit([encoder.finish(), tail]);
                        timing.map(index);
                        window.pre_present_notify();
                        queue.present(frame);
                        submitted += 1;
                    }
                    assert_eq!(submitted, SLOTS);
                    device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
                    let mut samples = 0;
                    timing.collect(&device, |sample| {
                        let encoder = sample.encoder.unwrap();
                        let through = sample.through_present.unwrap();
                        let tail = sample.after_encoder.unwrap();
                        assert!(through >= encoder);
                        assert!(through < Duration::from_secs(5));
                        assert!(through.abs_diff(encoder + tail) <= Duration::from_nanos(1));
                        samples += 1;
                    });
                    assert_eq!(samples, submitted);
                    assert!(timing.slots.iter().all(|slot| !slot.busy));
                }
                self.completed = true;
                event_loop.exit();
            }
            fn window_event(&mut self, _: &ActiveEventLoop, _: WindowId, _: WindowEvent) {}
        }
        let event_loop = EventLoop::builder().with_any_thread(true).build().unwrap();
        let mut check = Check::default();
        event_loop.run_app(&mut check).unwrap();
        assert!(check.completed);
    }

    fn check_readback(encoder_timestamps: bool) {
        use wgpu::util::DeviceExt;
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            required_features: wgpu::Features::TIMESTAMP_QUERY | if encoder_timestamps {
                wgpu::Features::TIMESTAMP_QUERY_INSIDE_ENCODERS
            } else { wgpu::Features::empty() }, ..Default::default()
        })).unwrap();
        let mut timing = GpuTiming::new(&device, &queue).unwrap();
        assert_eq!(timing.encoder_timestamps, encoder_timestamps);
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: None, source: wgpu::ShaderSource::Wgsl(r#"
@vertex fn vs(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
    let positions = array<vec2<f32>, 3>(vec2<f32>(-0.5, -0.5), vec2<f32>(0.5, -0.5), vec2<f32>(0.0, 0.5));
    return vec4<f32>(positions[i], 0.0, 1.0);
}
@fragment fn fs() -> @location(0) vec4<f32> { return vec4<f32>(1.0); }
"#.into()),
        });
        let pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: None, layout: None,
            vertex: wgpu::VertexState { module: &shader, entry_point: Some("vs"), compilation_options: Default::default(), buffers: &[] },
            primitive: Default::default(), depth_stencil: None, multisample: Default::default(),
            fragment: Some(wgpu::FragmentState {
                module: &shader, entry_point: Some("fs"), compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState { format: wgpu::TextureFormat::Rgba8Unorm, blend: None, write_mask: wgpu::ColorWrites::ALL })],
            }),
            multiview_mask: None, cache: None,
        });
        let indices = device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
            label: None, contents: bytemuck::cast_slice(&[0u32, 1, 2]), usage: wgpu::BufferUsages::INDEX,
        });
        let commands = device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
            label: None, contents: bytemuck::cast_slice(&[3u32, 1, 0, 0, 0]), usage: wgpu::BufferUsages::INDIRECT,
        });
        let target = device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: wgpu::Extent3d { width: 8, height: 8, depth_or_array_layers: 1 },
            mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm, usage: wgpu::TextureUsages::RENDER_ATTACHMENT, view_formats: &[],
        }).create_view(&Default::default());
        for _ in 0..2 {
            let mut submitted = 0;
            for _ in 0..SAMPLE_EVERY * (SLOTS as u32 + 1) {
                let Some(index) = timing.begin() else { continue };
                let mut encoder = device.create_command_encoder(&Default::default());
                timing.start_encoder(&mut encoder, index);
                {
                    let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                        timestamp_writes: Some(timing.writes(index)),
                        color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                            view: &target, resolve_target: None, depth_slice: None,
                            ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::BLACK), store: wgpu::StoreOp::Store },
                        })], ..Default::default()
                    });
                    pass.set_pipeline(&pipeline);
                    pass.set_index_buffer(indices.slice(..), wgpu::IndexFormat::Uint32);
                    pass.draw_indexed_indirect(&commands, 0);
                }
                let tail = timing.resolve(&device, &mut encoder, index);
                assert_eq!(tail.is_some(), encoder_timestamps);
                queue.submit(std::iter::once(encoder.finish()).chain(tail));
                timing.map(index);
                submitted += 1;
            }
            assert_eq!(submitted, SLOTS);
            device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
            let mut samples = 0;
            timing.collect(&device, |sample| {
                assert!(sample.draw < Duration::from_secs(5));
                assert_eq!(sample.encoder.is_some(), encoder_timestamps);
                assert_eq!(sample.through_present.is_some(), encoder_timestamps);
                assert_eq!(sample.after_encoder.is_some(), encoder_timestamps);
                if let Some(through) = sample.through_present {
                    assert!(through >= sample.encoder.unwrap());
                    assert!(through.abs_diff(sample.encoder.unwrap() + sample.after_encoder.unwrap()) <= Duration::from_nanos(1));
                }
                if let Some(encoder) = sample.encoder {
                    assert!(encoder >= sample.draw && encoder < Duration::from_secs(5));
                }
                samples += 1;
            });
            assert_eq!(samples, SLOTS);
            assert!(timing.slots.iter().all(|slot| !slot.busy));
            assert!(timing.enabled);
        }
    }

    /// Isolates where per-frame encode CPU time goes: finish() on an empty
    /// encoder, an empty pass, and passes with N draw calls in the entity/
    /// translucent pattern (dynamic-offset bind group + vertex/index buffers
    /// per draw). Not a pass/fail test — run with --nocapture.
    #[test]
    #[ignore = "requires a GPU adapter"]
    fn gpu_encoder_finish_cost_breakdown() {
        use wgpu::util::DeviceExt;
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let (device, _queue) = pollster::block_on(adapter.request_device(&Default::default())).unwrap();
        let view = device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: wgpu::Extent3d { width: 8, height: 8, depth_or_array_layers: 1 },
            mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm, usage: wgpu::TextureUsages::RENDER_ATTACHMENT, view_formats: &[],
        }).create_view(&Default::default());
        let depth = device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: wgpu::Extent3d { width: 8, height: 8, depth_or_array_layers: 1 },
            mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Depth32Float, usage: wgpu::TextureUsages::RENDER_ATTACHMENT, view_formats: &[],
        }).create_view(&Default::default());
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: None, source: wgpu::ShaderSource::Wgsl(r#"
struct U { offset: vec4<f32> }
@group(0) @binding(0) var<uniform> u: U;
@vertex fn vs(@location(0) pos: vec3<f32>) -> @builtin(position) vec4<f32> {
    return vec4<f32>(pos + u.offset.xyz, 1.0);
}
@fragment fn fs() -> @location(0) vec4<f32> { return vec4<f32>(1.0); }
"#.into()),
        });
        let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: None, entries: &[wgpu::BindGroupLayoutEntry {
                binding: 0, visibility: wgpu::ShaderStages::VERTEX,
                ty: wgpu::BindingType::Buffer { ty: wgpu::BufferBindingType::Uniform, has_dynamic_offset: true, min_binding_size: wgpu::BufferSize::new(16) },
                count: None,
            }],
        });
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: 256, usage: wgpu::BufferUsages::UNIFORM, mapped_at_creation: false,
        });
        let group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: None, layout: &layout, entries: &[wgpu::BindGroupEntry {
                binding: 0, resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding { buffer: &uniform, offset: 0, size: wgpu::BufferSize::new(16) }),
            }],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: None, bind_group_layouts: &[Some(&layout)], immediate_size: 0,
        });
        let pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: None, layout: Some(&pipeline_layout),
            vertex: wgpu::VertexState { module: &shader, entry_point: Some("vs"), compilation_options: Default::default(), buffers: &[Some(wgpu::VertexBufferLayout {
                array_stride: 12, step_mode: wgpu::VertexStepMode::Vertex,
                attributes: &wgpu::vertex_attr_array![0 => Float32x3],
            })] },
            primitive: Default::default(),
            depth_stencil: Some(wgpu::DepthStencilState {
                format: wgpu::TextureFormat::Depth32Float, depth_write_enabled: Some(true),
                depth_compare: Some(wgpu::CompareFunction::GreaterEqual), stencil: Default::default(), bias: Default::default(),
            }),
            multisample: Default::default(),
            fragment: Some(wgpu::FragmentState {
                module: &shader, entry_point: Some("fs"), compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState { format: wgpu::TextureFormat::Rgba8Unorm, blend: None, write_mask: wgpu::ColorWrites::ALL })],
            }),
            multiview_mask: None, cache: None,
        });
        let verts = device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
            label: None, contents: bytemuck::cast_slice(&[-0.5f32, -0.5, 0.5, 0.5, -0.5, 0.5, 0.0, 0.5, 0.5]),
            usage: wgpu::BufferUsages::VERTEX,
        });
        let indices = device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
            label: None, contents: bytemuck::cast_slice(&[0u32, 1, 2]), usage: wgpu::BufferUsages::INDEX,
        });
        const ROUNDS: u32 = 200;
        let time = |draws: u32, per_draw_state: bool| {
            let mut pass_ns = 0u128;
            let mut finish_ns = 0u128;
            for _ in 0..ROUNDS {
                let mut encoder = device.create_command_encoder(&Default::default());
                let t = std::time::Instant::now();
                {
                    let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                        label: None,
                        color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                            view: &view, resolve_target: None, depth_slice: None,
                            ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::BLACK), store: wgpu::StoreOp::Store },
                        })],
                        depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                            view: &depth, depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Clear(0.0), store: wgpu::StoreOp::Store }), stencil_ops: None,
                        }),
                        timestamp_writes: None, occlusion_query_set: None, multiview_mask: None,
                    });
                    pass.set_pipeline(&pipeline);
                    if !per_draw_state {
                        pass.set_bind_group(0, &group, &[0]);
                        pass.set_vertex_buffer(0, verts.slice(..));
                        pass.set_index_buffer(indices.slice(..), wgpu::IndexFormat::Uint32);
                    }
                    for _ in 0..draws {
                        if per_draw_state {
                            pass.set_bind_group(0, &group, &[0]);
                            pass.set_vertex_buffer(0, verts.slice(..));
                            pass.set_index_buffer(indices.slice(..), wgpu::IndexFormat::Uint32);
                        }
                        pass.draw_indexed(0..3, 0, 0..1);
                    }
                }
                pass_ns += t.elapsed().as_nanos();
                let t = std::time::Instant::now();
                let _ = encoder.finish();
                finish_ns += t.elapsed().as_nanos();
            }
            (pass_ns as f64 / ROUNDS as f64 / 1e6, finish_ns as f64 / ROUNDS as f64 / 1e6)
        };
        let mut encoder = device.create_command_encoder(&Default::default());
        drop(encoder);
        let t = std::time::Instant::now();
        for _ in 0..ROUNDS {
            encoder = device.create_command_encoder(&Default::default());
            let _ = encoder.finish();
        }
        println!("empty encoder+finish: {:.4} ms", t.elapsed().as_nanos() as f64 / ROUNDS as f64 / 1e6);
        for (draws, per_draw_state) in [(0, false), (1, true), (100, true), (700, true), (3000, true), (700, false), (3000, false)] {
            let (pass_ms, finish_ms) = time(draws, per_draw_state);
            let label = if per_draw_state { "state/draw" } else { "shared state" };
            println!("{draws:>5} draws {label}: record {pass_ms:.4} ms, finish {finish_ms:.4} ms");
        }
    }
}

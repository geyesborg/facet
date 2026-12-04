//! Native post-effect passes replacing vanilla's `shaders/post/*.json`
//! `ShaderGroup` chains: nausea (phosphor accumulation + blur) and spectator
//! mob vision (spider kaleidoscope, enderman invert, creeper green).
//!
//! When a frame carries a nonzero `TAG_POST_EFFECT` id the terrain/entity/gui
//! pass renders into `scene` instead of the surface, then a fullscreen pass
//! applies the effect scene→surface. Phosphor-family effects (4 nausea,
//! 15 phosphor) accumulate into a ping-pong texture pair first, then blit.

/// Wire ids — assigned in `EntityCapture.postEffectId` by post file name.
pub const NAUSEA: u32 = 4;
pub const PHOSPHOR: u32 = 15;
/// Internal only: scene + blurred outline mask composite (glowing entities).
pub const OUTLINE_COMPOSITE: u32 = 22;

#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
struct Params {
    texel: [f32; 2],
    time: f32,
    effect: u32,
}

pub(crate) struct Post {
    format: wgpu::TextureFormat,
    pipeline: wgpu::RenderPipeline,
    layout: wgpu::BindGroupLayout,
    sampler: wgpu::Sampler,
    params: wgpu::Buffer,
    /// Scene-colour texture the main pass renders into while an effect runs.
    scene: Option<(wgpu::Texture, wgpu::TextureView)>,
    /// Per-frame bind group: slot 1 = scene, slot 3 = previous accumulator.
    scene_groups: [Option<wgpu::BindGroup>; 2],
    /// Ping-pong accumulation textures for phosphor-family effects.
    accum: [Option<(wgpu::Texture, wgpu::TextureView, wgpu::BindGroup)>; 2],
    accum_write: usize,
    /// Glowing-entity silhouette target; blurred and composited over the scene.
    mask: Option<(wgpu::Texture, wgpu::TextureView)>,
    /// Remaining group combos the effect/mask passes use — precomputed on
    /// resize so `draw` never allocates groups per frame:
    /// accum[i]+accum[i] (nausea blur), scene+scene (effect→accum),
    /// {scene,accum0,accum1}+mask (composite), accum[i]+scene (blit).
    blur_same: [Option<wgpu::BindGroup>; 2],
    scene_self: Option<wgpu::BindGroup>,
    mask_comp: [Option<wgpu::BindGroup>; 3],
    blit_scene: [Option<wgpu::BindGroup>; 2],
    size: (u32, u32),
    start: std::time::Instant,
}

impl Post {
    pub(crate) fn new(device: &wgpu::Device, format: wgpu::TextureFormat) -> Self {
        let fmt = format;
        let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("post"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::FRAGMENT,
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
            ],
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("post"),
            source: wgpu::ShaderSource::Wgsl(include_str!("post.wgsl").into()),
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("post"),
            bind_group_layouts: &[Some(&layout)],
            immediate_size: 0,
        });
        let pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("post"),
            layout: Some(&pipeline_layout),
            vertex: wgpu::VertexState {
                module: &shader,
                entry_point: Some("vs_main"),
                compilation_options: Default::default(),
                buffers: &[],
            },
            fragment: Some(wgpu::FragmentState {
                module: &shader,
                entry_point: Some("fs_main"),
                compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format,
                    blend: None,
                    write_mask: wgpu::ColorWrites::ALL,
                })],
            }),
            primitive: wgpu::PrimitiveState::default(),
            depth_stencil: None,
            multisample: wgpu::MultisampleState::default(),
            multiview_mask: None,
            cache: None,
        });
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("post"),
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            ..Default::default()
        });
        let params = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("post params"),
            size: std::mem::size_of::<Params>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        Self {
            format: fmt,
            pipeline,
            layout,
            sampler,
            params,
            scene: None,
            scene_groups: [None, None],
            accum: [None, None],
            accum_write: 0,
            mask: None,
            blur_same: [None, None],
            scene_self: None,
            mask_comp: [None, None, None],
            blit_scene: [None, None],
            size: (0, 0),
            start: std::time::Instant::now(),
        }
    }

    fn color_target(&self, device: &wgpu::Device, w: u32, h: u32, label: &'static str) -> wgpu::Texture {
        device.create_texture(&wgpu::TextureDescriptor {
            label: Some(label),
            size: wgpu::Extent3d { width: w, height: h, depth_or_array_layers: 1 },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: self.format,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::TEXTURE_BINDING,
            view_formats: &[],
        })
    }

    fn group(&self, device: &wgpu::Device, input: &wgpu::TextureView, prev: &wgpu::TextureView)
            -> wgpu::BindGroup {
        device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("post"),
            layout: &self.layout,
            entries: &[
                wgpu::BindGroupEntry { binding: 0, resource: self.params.as_entire_binding() },
                wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::TextureView(input) },
                wgpu::BindGroupEntry { binding: 2, resource: wgpu::BindingResource::Sampler(&self.sampler) },
                wgpu::BindGroupEntry { binding: 3, resource: wgpu::BindingResource::TextureView(prev) },
            ],
        })
    }

    /// Ensures the scene texture matches the surface; returns the view the
    /// main pass should render into this frame.
    pub(crate) fn scene_view(&mut self, device: &wgpu::Device, w: u32, h: u32)
            -> &wgpu::TextureView {
        if self.size != (w, h) {
            self.size = (w, h);
            let scene = self.color_target(device, w, h, "post scene");
            let scene_view = scene.create_view(&Default::default());
            let tex0 = self.color_target(device, w, h, "post accum");
            let tex1 = self.color_target(device, w, h, "post accum");
            let view0 = tex0.create_view(&Default::default());
            let view1 = tex1.create_view(&Default::default());
            // scene_group[i] binds scene + accum[1-i] as prev; each accum
            // texture's group binds it as input + the other as prev.
            let scene_groups = [
                Some(self.group(device, &scene_view, &view1)),
                Some(self.group(device, &scene_view, &view0)),
            ];
            let accum = [
                Some((tex0, self.group(device, &view0, &view1))),
                Some((tex1, self.group(device, &view1, &view0))),
            ];
            let accum = accum.map(|entry| {
                let (tex, group) = entry.unwrap();
                let view = tex.create_view(&Default::default());
                (tex, view, group)
            });
            let mask_tex = self.color_target(device, w, h, "post outline mask");
            let mask_view = mask_tex.create_view(&Default::default());
            self.blur_same = [
                Some(self.group(device, &view0, &view0)),
                Some(self.group(device, &view1, &view1)),
            ];
            self.scene_self = Some(self.group(device, &scene_view, &scene_view));
            self.mask_comp = [
                Some(self.group(device, &scene_view, &mask_view)),
                Some(self.group(device, &view0, &mask_view)),
                Some(self.group(device, &view1, &mask_view)),
            ];
            self.blit_scene = [
                Some(self.group(device, &view0, &scene_view)),
                Some(self.group(device, &view1, &scene_view)),
            ];
            self.mask = Some((mask_tex, mask_view));
            self.scene = Some((scene, scene_view));
            self.scene_groups = scene_groups;
            self.accum = accum.map(Some);
            self.accum_write = 0;
        }
        &self.scene.as_ref().unwrap().1
    }

    /// The silhouette texture `draw_outline` renders into; valid once
    /// `scene_view` has sized the post targets.
    pub(crate) fn mask_view(&self) -> &wgpu::TextureView {
        &self.mask.as_ref().unwrap().1
    }

    /// Applies the post effect (and the outline-mask composite when `mask` is
    /// set) onto `target`. Phosphor-family effects accumulate into the
    /// ping-pong pair; the mask composite reads slot 3.
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn draw(&mut self, queue: &wgpu::Queue,
            encoder: &mut wgpu::CommandEncoder, target: &wgpu::TextureView,
            effect: u32, mask: bool) {
        if self.scene.is_none() {
            return;
        }
        let time = self.start.elapsed().as_secs_f32();
        let texel = [1.0 / self.size.0 as f32, 1.0 / self.size.1 as f32];
        let write = |e: u32| {
            queue.write_buffer(&self.params, 0, bytemuck::bytes_of(&Params { texel, time, effect: e }));
        };
        let blit = |group: &wgpu::BindGroup, view: &wgpu::TextureView,
                encoder: &mut wgpu::CommandEncoder| {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("post"),
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view,
                    resolve_target: None,
                    depth_slice: None,
                    ops: wgpu::Operations { load: wgpu::LoadOp::Load, store: wgpu::StoreOp::Store },
                })],
                ..Default::default()
            });
            pass.set_pipeline(&self.pipeline);
            pass.set_bind_group(0, group, &[]);
            pass.draw(0..3, 0..1);
        };
        let phosphor = matches!(effect, NAUSEA | PHOSPHOR);
        // `src` is either the scene index marker (usize::MAX) or an accum index.
        let mut src = usize::MAX;
        if phosphor {
            let w = self.accum_write;
            write(PHOSPHOR);
            blit(self.scene_groups[w].as_ref().unwrap(), &self.accum[w].as_ref().unwrap().1, encoder);
            if effect == NAUSEA {
                write(NAUSEA);
                blit(self.blur_same[w].as_ref().unwrap(), &self.accum[1 - w].as_ref().unwrap().1, encoder);
                src = 1 - w;
            } else {
                src = w;
            }
            self.accum_write = 1 - self.accum_write;
        } else if effect != 0 {
            write(effect);
            if mask {
                let w = self.accum_write;
                blit(self.scene_self.as_ref().unwrap(), &self.accum[w].as_ref().unwrap().1, encoder);
                src = w;
            } else {
                blit(self.scene_groups[0].as_ref().unwrap(), target, encoder);
                return;
            }
        }
        if mask {
            write(OUTLINE_COMPOSITE);
            let group = self.mask_comp[if src == usize::MAX { 0 } else { src + 1 }].as_ref().unwrap();
            blit(group, target, encoder);
        } else if src != usize::MAX {
            write(0);
            blit(self.blit_scene[src].as_ref().unwrap(), target, encoder);
        }
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn post_wgsl_validates() {
        let module = naga::front::wgsl::parse_str(include_str!("post.wgsl"))
            .expect("post.wgsl should parse");
        naga::valid::Validator::new(
            naga::valid::ValidationFlags::all(),
            naga::valid::Capabilities::all(),
        )
        .validate(&module)
        .expect("post.wgsl should validate");
    }
}

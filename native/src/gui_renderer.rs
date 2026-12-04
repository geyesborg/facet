//! GUI draws and masked clears retain their Java order in the world render pass.
use rustc_hash::{FxHashMap, FxHashSet};

use glam::Mat4;

use crate::entities::{EntityRenderer, GuiVertex, MeshArena};
use crate::entity_state::{self, DrawState, PipelineKey};
use crate::gui::{self, ClearUniform, Command, GuiUniform, StageUniform};
use crate::GlList;

const DRAW_SIZE: u64 = size_of::<GuiUniform>() as u64;
const CLEAR_SIZE: u64 = size_of::<ClearUniform>() as u64;
const INITIAL_GLYPHS: u32 = 4096;
type MeshKey = (u32, bool);
type ClearKey = (u32, bool);

struct GpuMesh {
    /// Vertex range start in the shared arena: the draw's base_vertex.
    base_vertex: i32,
    /// One (topology, absolute index range in the shared index buffer) run per
    /// topology in draw order.
    segments: Vec<(u8, std::ops::Range<u32>)>,
    /// Arena leases keeping this mesh's ranges alive; taken for re-uploads.
    vertex_lease: Option<crate::terrain_batch::Allocation>,
    index_lease: Option<crate::terrain_batch::Allocation>,
    dirty: bool,
}

/// Per-draw cached uniform: the built `GuiUniform` and its resolved texture
/// pairs, owned by a weak ref to the source `Rc<Draw>` (a dropped-then-recycled
/// `Rc` can't alias). Identity is the `Rc` pointer, not content: identical
/// pointer = identical captured state.
struct CachedDraw {
    uniform: GuiUniform,
    textures: [(u32, u32); 3],
    draw: std::rc::Weak<gui::Draw>,
}

enum Prepared {
    Draw {
        mesh: MeshKey, slot: u32, state: DrawState,
        textures: [(u32, u32); 3],
    },
    /// Instanced text: `glyphs` indexes `glyph_instances`; the uniform slot is
    /// carried per-glyph so same-state text runs merge across uniform changes.
    Text {
        slot: u32, glyphs: std::ops::Range<u32>, state: DrawState,
        textures: [(u32, u32); 3],
    },
    Clear { key: ClearKey, slot: u32 },
}

/// One entry in the indirect replay: a same-state run of indexed-indirect
/// commands, or a masked clear (non-indexed, different pipeline) that must
/// draw directly at that point in the order.
enum Replay {
    Run {
        commands: std::ops::Range<u32>,
        pipeline: wgpu::RenderPipeline,
        textures: [wgpu::BindGroup; 3],
        blend: wgpu::Color,
    },
    /// Same-state glyph run: the font bind group and the dedicated 6-index
    /// quad buffer replace the draw group and arena indices.
    Font {
        commands: std::ops::Range<u32>,
        pipeline: wgpu::RenderPipeline,
        textures: [wgpu::BindGroup; 3],
        blend: wgpu::Color,
    },
    Clear { key: ClearKey, slot: u32 },
}

pub struct GuiRenderer {
    uniform_layout: wgpu::BindGroupLayout,
    clear_layout: wgpu::BindGroupLayout,
    uniforms: wgpu::Buffer,
    clear_uniforms: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
    clear_bind_group: wgpu::BindGroup,
    meshes: FxHashMap<MeshKey, GpuMesh>,
    /// Shared vertex/index buffers for every GUI mesh: bound once per pass.
    arena: MeshArena,
    /// (DrawState key, topology class: 0 triangles, 1 lines, 2 points).
    pipelines: FxHashMap<(PipelineKey, u8), wgpu::RenderPipeline>,
    /// Off-thread compiles for first-seen state/topology variants — a lazy
    /// `create_render_pipeline` here used to stall prepare by ~10-30 ms.
    draw_jobs: crate::pipe_cache::PipeCompiler<(PipelineKey, u8)>,
    font_jobs: crate::pipe_cache::PipeCompiler<PipelineKey>,
    clear_jobs: crate::pipe_cache::PipeCompiler<ClearKey>,
    clear_pipelines: FxHashMap<ClearKey, wgpu::RenderPipeline>,
    /// (byte offset into `uniforms`, is-pass-B) for glint-flagged stages:
    /// their matrix translations are patched every present so enchant glints
    /// animate even while the retained screen replays.
    glint_slots: Vec<(u64, bool)>,
    /// Draw/clear uniform arrays: `frame_uniforms` is the dense per-frame
    /// upload — `Prepared::slot` indexes it, and repeated `Rc`s share one
    /// entry via `frame_slots`. `uniform_cache` is the persistent compute
    /// cache — `Rc` pointer → built uniform/textures — so an identical record
    /// skips the whole state walk regardless of stream position. Dead entries
    /// are swept each frame; `cache_target` invalidates on resize (clip_rect
    /// bakes the target). Both cleared each `prepare`.
    frame_uniforms: Vec<GuiUniform>,
    frame_slots: FxHashMap<usize, (u32, [(u32, u32); 3])>,
    uniform_cache: FxHashMap<usize, CachedDraw>,
    cache_target: [u32; 2],
    /// Cumulative slot-cache hits/misses — the `Rc` reuse rate driving the
    /// prepare fast path.
    slot_hits: u64,
    slot_misses: u64,
    clear_bytes: Vec<u8>,
    commands: Vec<Prepared>,
    /// Indirect replay: `commands` collapsed into same-state runs, uploaded to
    /// `indirect` each prepare. Empty when unsupported — `draw` then replays
    /// `commands` directly.
    replay: Vec<Replay>,
    indirect: Option<wgpu::Buffer>,
    indirect_capacity: usize,
    indirect_supported: bool,
    indirect_uploads: u64,
    /// Content key of the inputs `build_replay` last saw: identical commands,
    /// drawn-mesh ranges and texture bindings skip the rebuild and the upload.
    replay_key: Option<u64>,
    /// Instanced text path: per-glyph instances (16 B each) packed per frame
    /// plus the packed `FontMetrics` they index — animating text costs a small
    /// buffer write instead of regenerated quads and arena churn.
    glyph_instances: Vec<crate::gui_text::GlyphInstance>,
    glyph_buffer: wgpu::Buffer,
    glyph_capacity: u32,
    /// Group 0 for font pipelines: draw uniforms + glyph instances + metrics.
    font_layout: wgpu::BindGroupLayout,
    font_pipeline_layout: wgpu::PipelineLayout,
    font_pipelines: FxHashMap<PipelineKey, wgpu::RenderPipeline>,
    font_bind_group: Option<wgpu::BindGroup>,
    /// Set whenever `uniforms`, `glyph_buffer` or the metrics buffer regrow —
    /// `font_bind_group` is rebuilt lazily at the end of `prepare`.
    font_dirty: bool,
    font_metrics: Option<std::rc::Rc<crate::gui_text::FontMetrics>>,
    font_metrics_buffer: Option<wgpu::Buffer>,
    /// The canonical quad pattern [0,1,2,0,2,3]: instanced font draws bind it
    /// so `vertex_index` is the corner id directly.
    font_indices: wgpu::Buffer,
    /// Mesh ids whose missing-geometry warning already printed (dedupe — a draw
    /// referencing a stale handle would otherwise spam every frame).
    warned_meshes: FxHashSet<u32>,
    /// (mesh, reason) pairs already warned about — a recurring drop must not
    /// spam one warning per frame. RefCell so a borrow never outlives one warn.
    warned_drops: std::cell::RefCell<FxHashSet<(u32, u8)>>,
    shader: wgpu::ShaderModule,
    clear_shader: wgpu::ShaderModule,
    pipeline_layout: wgpu::PipelineLayout,
    clear_pipeline_layout: wgpu::PipelineLayout,
    color_format: wgpu::TextureFormat,
    depth_format: wgpu::TextureFormat,
    /// True for the per-handle FBO-lane renderers. GL render-to-texture keeps
    /// the attachment bottom-left-origin (texture `v = 0` reads the bottom
    /// row), while this pipeline's own targets store content for a y-flip at
    /// present — FBO lanes negate clip y (and mirror their clip rects) so the
    /// attachment samples the way a GL FBO texture does.
    fbo: bool,
    prepared: Option<(Option<u64>, [u32; 2])>,
}

/// Clip-space y negation applied when replaying into an FBO attachment (see `fbo`).
const FBO_FLIP: Mat4 = Mat4::from_cols_array(&[
    1.0, 0.0, 0.0, 0.0,
    0.0, -1.0, 0.0, 0.0,
    0.0, 0.0, 1.0, 0.0,
    0.0, 0.0, 0.0, 1.0]);

impl GuiRenderer {
    pub fn new(device: &wgpu::Device, textures: &wgpu::BindGroupLayout,
        color_format: wgpu::TextureFormat, depth_format: wgpu::TextureFormat) -> Self {
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("gui"), source: wgpu::ShaderSource::Wgsl(include_str!("gui.wgsl").into()),
        });
        let clear_shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("gui masked clear"), source: wgpu::ShaderSource::Wgsl(include_str!("gui_clear.wgsl").into()),
        });
        // Per-draw state lives in a storage array indexed by instance_index —
        // group 0 binds once per pass like the entity renderer.
        let layout = |label| device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some(label), entries: &[wgpu::BindGroupLayoutEntry {
                binding: 0, visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                ty: wgpu::BindingType::Buffer { ty: wgpu::BufferBindingType::Storage { read_only: true },
                    has_dynamic_offset: false, min_binding_size: None },
                count: None,
            }],
        });
        let uniform_layout = layout("gui draw");
        let clear_layout = layout("gui clear");
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("gui"), bind_group_layouts: &[Some(&uniform_layout), Some(textures), Some(textures), Some(textures)],
            immediate_size: 0,
        });
        let clear_pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("gui clear"), bind_group_layouts: &[Some(&clear_layout)], immediate_size: 0,
        });
        let uniforms = uniform_buffer(device, DRAW_SIZE);
        let clear_uniforms = uniform_buffer(device, CLEAR_SIZE);
        let bind_group = uniform_group(device, &uniform_layout, &uniforms);
        let clear_bind_group = uniform_group(device, &clear_layout, &clear_uniforms);
        let storage = |binding| wgpu::BindGroupLayoutEntry {
            binding, visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
            ty: wgpu::BindingType::Buffer { ty: wgpu::BufferBindingType::Storage { read_only: true },
                has_dynamic_offset: false, min_binding_size: None },
            count: None,
        };
        let font_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("gui font"), entries: &[storage(0), storage(1), storage(2)],
        });
        let font_pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("gui font"),
            bind_group_layouts: &[Some(&font_layout), Some(textures), Some(textures), Some(textures)],
            immediate_size: 0,
        });
        let glyph_buffer = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("gui glyph instances"), size: u64::from(INITIAL_GLYPHS) * 16,
            usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST, mapped_at_creation: false,
        });
        let font_indices = wgpu::util::DeviceExt::create_buffer_init(device,
            &wgpu::util::BufferInitDescriptor {
                label: Some("gui font quad indices"), contents: bytemuck::cast_slice(&[0u32, 1, 2, 0, 2, 3]),
                usage: wgpu::BufferUsages::INDEX,
            });
        Self {
            uniform_layout, clear_layout, uniforms, clear_uniforms, bind_group, clear_bind_group,
            meshes: FxHashMap::default(), arena: MeshArena::new(device, size_of::<GuiVertex>() as u64),
            pipelines: FxHashMap::default(),
            draw_jobs: crate::pipe_cache::PipeCompiler::new(device, "rv-gui-pipes"),
            font_jobs: crate::pipe_cache::PipeCompiler::new(device, "rv-gui-fonts"),
            clear_jobs: crate::pipe_cache::PipeCompiler::new(device, "rv-gui-clears"),
            clear_pipelines: FxHashMap::default(),
            glint_slots: Vec::new(), frame_uniforms: Vec::new(), frame_slots: FxHashMap::default(),
            uniform_cache: FxHashMap::default(), cache_target: [0; 2], slot_hits: 0, slot_misses: 0,
            clear_bytes: Vec::new(),
            commands: Vec::new(), replay: Vec::new(), indirect: None, indirect_capacity: 0,
            indirect_supported: device.features().contains(crate::terrain_batch::FEATURES), indirect_uploads: 0,
            replay_key: None,
            glyph_instances: Vec::new(), glyph_buffer, glyph_capacity: INITIAL_GLYPHS,
            font_layout, font_pipeline_layout, font_pipelines: FxHashMap::default(),
            font_bind_group: None, font_dirty: true, font_metrics: None, font_metrics_buffer: None,
            font_indices,
            warned_meshes: FxHashSet::default(),
            warned_drops: std::cell::RefCell::new(FxHashSet::default()),
            shader, clear_shader, pipeline_layout, clear_pipeline_layout, color_format, depth_format,
            fbo: false, prepared: None,
        }
    }

    /// Marks this renderer's target as a GL FBO attachment: replays negate
    /// clip y so the stored image matches GL's bottom-left-origin texture
    /// convention (see `fbo`).
    pub fn set_fbo_target(&mut self) {
        self.fbo = true;
    }

    /// Draw clip matrix for this target — FBO lanes get the y negation.
    fn clip(&self, draw: &gui::Draw, projection: &Mat4) -> Mat4 {
        let clip = gui::xy_viewport(draw.framebuffer, draw.viewport)
            * *projection * Mat4::from_cols_array(&draw.modelview);
        if self.fbo { FBO_FLIP * clip } else { clip }
    }

    /// `clip_rect` + `scale_rect` in target pixels — mirrored vertically for
    /// an FBO target since the stored rows run bottom-to-top.
    fn rect(&self, fb: [u32; 2], viewport: [i32; 4], scissor_on: bool,
        scissor: [i32; 4], target: [u32; 2]) -> Option<[f32; 4]> {
        let r = scale_rect(gui::clip_rect(fb, viewport, scissor_on, scissor)?, fb, target);
        Some(if self.fbo {
            let h = target[1] as f32;
            [r[0], h - r[3], r[2], h - r[1]]
        } else {
            r
        })
    }

    /// Distinct render states seen so far: how big the closed set of GUI recipes really is.
    pub fn diagnostics(&self) -> String {
        format!("gui pipelines {} (clear {}, font {}), retained meshes {}, indirect steps {}, uploads {}, glyphs {}, slot hits {} misses {}",
            self.pipelines.len(), self.clear_pipelines.len(), self.font_pipelines.len(), self.meshes.len(),
            self.replay.len(), self.indirect_uploads, self.glyph_instances.len(), self.slot_hits, self.slot_misses)
    }

    pub fn invalidate_list(&mut self, id: u32) {
        self.invalidate();
        for flat in [false, true] {
            if let Some(mesh) = self.meshes.get_mut(&(id, flat)) { mesh.dirty = true; }
        }
    }

    pub fn invalidate(&mut self) { self.prepared = None; }

    fn mesh(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, lists: &FxHashMap<u32, Vec<GlList>>, key: MeshKey) -> bool {
        if self.meshes.get(&key).is_some_and(|mesh| !mesh.dirty) { return true; }
        let decoded = lists.get(&key.0).and_then(|parts| decode_mesh(parts, key.1));
        let Some((vertices, segments)) = decoded else {
            self.meshes.remove(&key);
            return false;
        };
        if vertices.len() as u64 * size_of::<GuiVertex>() as u64 > device.limits().max_buffer_size {
            self.meshes.remove(&key);
            log::error!(target: "rustvulkan", "GUI mesh {} exceeds device buffer limits", key.0);
            return false;
        }
        let old = self.meshes.remove(&key);
        let (old_vertices, old_indices) = old.map_or((None, None), |m| (m.vertex_lease, m.index_lease));
        let Some((base_vertex, ranges, vertex_lease, index_lease)) = crate::entities::store_ranges(
            device, queue, &mut self.arena, &vertices, &segments, old_vertices, old_indices) else {
            return false;
        };
        self.meshes.insert(key, GpuMesh {
            base_vertex, segments: ranges,
            vertex_lease: Some(vertex_lease), index_lease: Some(index_lease), dirty: false,
        });
        true
    }

    /// The draw's resident uniform/textures, if its `Rc` was computed before:
    /// pointer-keyed, so stream position is irrelevant and repeats dedup. The
    /// weak upgrade + pointer compare guards recycled `Rc` addresses; texture
    /// bindings are re-ensured because the cache they come from can evict.
    /// `None` on any staleness — the caller runs the full state walk.
    fn cached_uniform(&mut self, draw: &std::rc::Rc<gui::Draw>, entities: &mut EntityRenderer,
        device: &wgpu::Device) -> Option<(GuiUniform, [(u32, u32); 3])> {
        let c = self.uniform_cache.get(&(std::rc::Rc::as_ptr(draw) as usize))?;
        (c.draw.upgrade()
            .is_some_and(|old| std::rc::Rc::as_ptr(&old) == std::rc::Rc::as_ptr(draw))
            && !c.textures.iter().filter(|(t, _)| *t != 0)
                .any(|&(t, s)| !entities.ensure_texture_binding(device, t, s)))
        .then_some((c.uniform, c.textures))
    }

    /// Registers each glint-flagged stage's matrix-translation byte offset in
    /// the uniforms buffer (`GuiUniform.texture_matrices` sits at byte 128;
    /// element 12 is byte 48 inside its mat4).
    fn note_glint(&mut self, draw: &gui::Draw, slot: u32) {
        for (i, stage) in draw.stages.iter().enumerate() {
            if stage.flags & (crate::gui::GLINT_A | crate::gui::GLINT_B) != 0 {
                self.glint_slots.push((
                    u64::from(slot) * DRAW_SIZE + 128 + i as u64 * 64 + 48,
                    stage.flags & crate::gui::GLINT_B != 0));
            }
        }
    }

    /// Replays Java-deferred texture animation into the uploaded uniforms.
    /// Runs every present, so the sweeps keep moving while the retained
    /// screen replays without Java redrawing.
    fn animate_glint(&self, queue: &wgpu::Queue) {
        let clock = crate::gui::anim_clock_ms();
        for &(offset, pass_b) in &self.glint_slots {
            let tx = crate::gui::glint_tx(pass_b, clock);
            queue.write_buffer(&self.uniforms, offset, &tx.to_le_bytes());
        }
    }

    /// Static: the compile worker calls it with cloned handles.
    fn draw_pipeline(device: &wgpu::Device, layout: &wgpu::PipelineLayout, shader: &wgpu::ShaderModule,
            color_format: wgpu::TextureFormat, depth_format: wgpu::TextureFormat,
            key: PipelineKey, topo: u8) -> wgpu::RenderPipeline {
        device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("gui draw"), layout: Some(layout),
            vertex: wgpu::VertexState {
                module: shader, entry_point: Some("vs_main"), compilation_options: Default::default(),
                buffers: &[Some(wgpu::VertexBufferLayout {
                    array_stride: u64::from(crate::entities::GUI_VERTEX_STRIDE), step_mode: wgpu::VertexStepMode::Vertex,
                    attributes: &wgpu::vertex_attr_array![0 => Float32x3, 1 => Float32x2, 2 => Float32x3,
                        3 => Float32x4, 4 => Float32, 5 => Float32x2, 6 => Float32, 7 => Float32x2, 8 => Float32x2,
                        9 => Uint32],
                })],
            },
            fragment: Some(wgpu::FragmentState {
                module: shader,
                entry_point: Some(if key.flags & entity_state::POLYGON_OFFSET_ANY != 0 {
                    "fs_main_offset"
                } else {
                    "fs_main"
                }),
                compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format: color_format,
                    blend: (key.flags & entity_state::BLEND != 0).then(|| entity_state::blend_state(key.blend)),
                    write_mask: wgpu::ColorWrites::from_bits_truncate((!key.flags >> 9) & 15),
                })],
            }),
            primitive: wgpu::PrimitiveState {
                topology: match topo {
                    1 => wgpu::PrimitiveTopology::LineList,
                    2 => wgpu::PrimitiveTopology::PointList,
                    _ => wgpu::PrimitiveTopology::TriangleList,
                },
                front_face: if key.flags & entity_state::FRONT_CW != 0 { wgpu::FrontFace::Cw } else { wgpu::FrontFace::Ccw },
                cull_mode: if key.flags & entity_state::CULL == 0 { None }
                    else if key.flags & entity_state::CULL_FRONT != 0 { Some(wgpu::Face::Front) } else { Some(wgpu::Face::Back) },
                ..Default::default()
            },
            depth_stencil: Some(wgpu::DepthStencilState {
                format: depth_format,
                depth_write_enabled: Some(key.flags & (entity_state::DEPTH_TEST | entity_state::DEPTH_WRITE)
                    == (entity_state::DEPTH_TEST | entity_state::DEPTH_WRITE)),
                depth_compare: Some(entity_state::depth_compare(key.depth)),
                stencil: Default::default(), bias: Default::default(),
            }),
            multisample: Default::default(), multiview_mask: None, cache: None,
        })
    }

    fn clear_pipeline(device: &wgpu::Device, layout: &wgpu::PipelineLayout, shader: &wgpu::ShaderModule,
            color_format: wgpu::TextureFormat, depth_format: wgpu::TextureFormat,
            (color, depth): ClearKey) -> wgpu::RenderPipeline {
        device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("gui clear"), layout: Some(layout),
            vertex: wgpu::VertexState {
                module: shader, entry_point: Some("vs_main"), buffers: &[], compilation_options: Default::default(),
            },
            fragment: Some(wgpu::FragmentState {
                module: shader, entry_point: Some("fs_main"), compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState { format: color_format, blend: None,
                    write_mask: wgpu::ColorWrites::from_bits_truncate(color) })],
            }),
            primitive: Default::default(),
            depth_stencil: Some(wgpu::DepthStencilState {
                format: depth_format, depth_write_enabled: Some(depth), depth_compare: Some(wgpu::CompareFunction::Always),
                stencil: Default::default(), bias: Default::default(),
            }),
            multisample: Default::default(), multiview_mask: None, cache: None,
        })
    }

    /// Instanced glyph pipeline: no vertex buffers; `vs_font` expands the
    /// glyph instances against the metrics buffer. Same state key as mesh
    /// draws — the topology is always triangles.
    fn font_pipeline(device: &wgpu::Device, layout: &wgpu::PipelineLayout, shader: &wgpu::ShaderModule,
            color_format: wgpu::TextureFormat, depth_format: wgpu::TextureFormat, key: PipelineKey) -> wgpu::RenderPipeline {
        device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("gui font"), layout: Some(layout),
            vertex: wgpu::VertexState {
                module: shader, entry_point: Some("vs_font"), buffers: &[], compilation_options: Default::default(),
            },
            fragment: Some(wgpu::FragmentState {
                module: shader,
                entry_point: Some(if key.flags & entity_state::POLYGON_OFFSET_ANY != 0 {
                    "fs_main_offset"
                } else {
                    "fs_main"
                }),
                compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format: color_format,
                    blend: (key.flags & entity_state::BLEND != 0).then(|| entity_state::blend_state(key.blend)),
                    write_mask: wgpu::ColorWrites::from_bits_truncate((!key.flags >> 9) & 15),
                })],
            }),
            primitive: wgpu::PrimitiveState {
                topology: wgpu::PrimitiveTopology::TriangleList,
                front_face: if key.flags & entity_state::FRONT_CW != 0 { wgpu::FrontFace::Cw } else { wgpu::FrontFace::Ccw },
                cull_mode: if key.flags & entity_state::CULL == 0 { None }
                    else if key.flags & entity_state::CULL_FRONT != 0 { Some(wgpu::Face::Front) } else { Some(wgpu::Face::Back) },
                ..Default::default()
            },
            depth_stencil: Some(wgpu::DepthStencilState {
                format: depth_format,
                depth_write_enabled: Some(key.flags & (entity_state::DEPTH_TEST | entity_state::DEPTH_WRITE)
                    == (entity_state::DEPTH_TEST | entity_state::DEPTH_WRITE)),
                depth_compare: Some(entity_state::depth_compare(key.depth)),
                stencil: Default::default(), bias: Default::default(),
            }),
            multisample: Default::default(), multiview_mask: None, cache: None,
        })
    }

    #[allow(clippy::too_many_arguments)]
    pub fn prepare(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, entities: &mut EntityRenderer,
        lists: &FxHashMap<u32, Vec<GlList>>, commands: &[Command],
        font_metrics: Option<&std::rc::Rc<crate::gui_text::FontMetrics>>, snapshot: Option<u64>, target: [u32; 2]) -> bool {
        // Java-deferred texture animation runs even when this call replays the
        // retained screen: a handful of 4-byte uniform writes per present.
        self.animate_glint(queue);
        self.draw_jobs.drain(&mut self.pipelines);
        self.font_jobs.drain(&mut self.font_pipelines);
        self.clear_jobs.drain(&mut self.clear_pipelines);
        if self.prepared == Some((snapshot, target)) { return false; }
        self.prepared = Some((snapshot, target));
        self.commands.clear();
        self.clear_bytes.clear();
        self.glyph_instances.clear();
        self.meshes.retain(|(id, _), _| lists.contains_key(id));
        if target.contains(&0) { return true; }
        self.frame_uniforms.clear();
        self.frame_slots.clear();
        self.glint_slots.clear();
        // A resize changes every clip_rect: only then is a cached uniform
        // unsafe to keep. A [0,x] blip leaves the cache untouched.
        if self.cache_target != target {
            self.uniform_cache.clear();
            self.cache_target = target;
        }
        // Font metrics upload only on change: Java resends them per reload,
        // and the Rc identity distinguishes the new arrays from the old.
        if let Some(metrics) = font_metrics {
            let same = self.font_metrics.as_ref()
                .is_some_and(|held| std::rc::Rc::ptr_eq(held, metrics));
            if !same {
                let packed = crate::gui_text::pack_metrics(metrics);
                let buffer = uniform_buffer(device, (packed.len() * 4) as u64);
                queue.write_buffer(&buffer, 0, bytemuck::cast_slice(&packed));
                self.font_metrics_buffer = Some(buffer);
                self.font_metrics = Some(metrics.clone());
                self.font_dirty = true;
            }
        }
        let limit = device.limits().max_buffer_size;
        let (Some(draw_capacity), Some(clear_capacity)) = (
            entity_state::draw_capacity(commands.len(), DRAW_SIZE, limit),
            entity_state::draw_capacity(commands.len(), CLEAR_SIZE, limit),
        ) else {
            log::error!(target: "rustvulkan", "GUI command uniforms exceed device limits");
            return true;
        };
        if self.uniforms.size() < draw_capacity {
            self.uniforms = uniform_buffer(device, draw_capacity);
            self.bind_group = uniform_group(device, &self.uniform_layout, &self.uniforms);
            self.font_dirty = true;
        }
        if self.clear_uniforms.size() < clear_capacity {
            self.clear_uniforms = uniform_buffer(device, clear_capacity);
            self.clear_bind_group = uniform_group(device, &self.clear_layout, &self.clear_uniforms);
        }
        for command in commands {
            match command {
                Command::Draw(draw) => {
                    let mesh = (draw.mesh, draw.flags & gui::FLAT != 0);
                    let ptr = std::rc::Rc::as_ptr(draw) as usize;
                    // Frame dedup: a repeated `Rc` reuses the emitted uniform —
                    // only the mesh store still needs checking (retained-list
                    // updates flag `dirty` and re-upload there).
                    if let Some(&(slot, textures)) = self.frame_slots.get(&ptr) {
                        if self.mesh(device, queue, lists, mesh) {
                            self.slot_hits += 1;
                            self.note_glint(draw, slot);
                            self.commands.push(Prepared::Draw { mesh, slot, state: draw.state, textures });
                        }
                        continue;
                    }
                    let (uniform, textures) = match self.cached_uniform(draw, entities, device) {
                        Some(v) => {
                            self.slot_hits += 1;
                            // The cached uniform skipped validation and the
                            // mesh check — liveness re-verified each appearance.
                            if !self.mesh(device, queue, lists, mesh) { continue; }
                            v
                        }
                        None => {
                    self.slot_misses += 1;
                    macro_rules! drop_once {
                        ($reason:expr, $detail:expr) => {
                            if self.warned_drops.borrow_mut().insert((draw.mesh, $reason)) {
                                log::warn!(target: "rustvulkan", "gui draw {} dropped ({}): {}",
                                    draw.mesh, $reason, $detail);
                            }
                        };
                    }
                    if !draw.valid() || draw.state.flags & (entity_state::CULL | entity_state::CULL_BOTH)
                        == (entity_state::CULL | entity_state::CULL_BOTH) {
                        drop_once!(1, format!("{:?}", draw));
                        continue;
                    }
                    let Some(rect) = self.rect(draw.framebuffer, draw.viewport,
                        draw.flags & gui::SCISSOR != 0, draw.scissor, target) else {
                        drop_once!(2, format!("clip_rect none fb={:?} vp={:?} sc={:?}",
                            draw.framebuffer, draw.viewport, draw.scissor));
                        continue;
                    };
                    let Some((normal, rescale)) = draw.normal_matrix() else {
                        drop_once!(3, "singular modelview");
                        continue;
                    };
                    let (projection, depth_range) = gui::z_convert(&Mat4::from_cols_array(&draw.projection),
                        draw.depth_range[0], draw.depth_range[1]);
                    let clip = self.clip(draw, &projection);
                    if !clip.is_finite() {
                        drop_once!(4, "non-finite clip");
                        continue;
                    }
                    if !self.mesh(device, queue, lists, mesh) {
                        if self.warned_meshes.insert(draw.mesh) {
                            log::warn!(target: "rustvulkan",
                                "invalid/missing GUI mesh {} (list parts {:?}) flags={:#x} color={:?} tex={:?} mv0={:.4}",
                                draw.mesh, lists.get(&draw.mesh).map(Vec::len), draw.flags, draw.color,
                                draw.stages.iter().map(|s| s.texture).collect::<Vec<_>>(), draw.modelview[0]);
                        }
                        continue;
                    }
                    let mut desired = [(0, 0); 3];
                    let mut textures = [(0, 0); 3];
                    for (i, stage) in draw.stages.iter().enumerate().filter(|(_, s)| s.enabled()) {
                        desired[i] = (stage.texture, stage.sampler);
                        if entities.ensure_texture_binding(device, stage.texture, stage.sampler) {
                            textures[i] = desired[i];
                        } else {
                            if self.warned_drops.borrow_mut().insert((draw.mesh, 5)) {
                                log::warn!(target: "rustvulkan",
                                    "gui draw {} texture {} not ready; white fallback until it lands",
                                    draw.mesh, stage.texture);
                            }
                            // White fallback (same as entity draws) until the
                            // texture lands — the draw retries each prepare.
                            textures[i] = (0, stage.sampler);
                        }
                    }
                    let key = draw.state.key();
                    let topos: Vec<u8> = self.meshes.get(&mesh)
                        .map(|gpu| gpu.segments.iter().map(|s| s.0).collect())
                        .unwrap_or_else(|| vec![0]);
                    for topo in topos {
                        if !self.pipelines.contains_key(&(key, topo)) {
                            let (layout, shader, cf, df) = (self.pipeline_layout.clone(), self.shader.clone(),
                                self.color_format, self.depth_format);
                            self.draw_jobs.ensure(&mut self.pipelines, (key, topo),
                                move |dev| Self::draw_pipeline(dev, &layout, &shader, cf, df, key, topo));
                        }
                    }
                    let uniform = GuiUniform {
                        clip: clip.to_cols_array_2d(), normal_mat: Mat4::from_mat3(normal).to_cols_array_2d(),
                        texture_matrices: std::array::from_fn(|i| Mat4::from_cols_array(&draw.stages[i].matrix).to_cols_array_2d()),
                        current_coords: std::array::from_fn(|i| draw.stages[i].coords), color: draw.color,
                        current_normal: [draw.normal[0], draw.normal[1], draw.normal[2], rescale],
                        params: [if draw.lighting_enabled() { 1.0 } else { 0.0 }, draw.state.material()[1], draw.state.alpha_ref,
                            (draw.flags & (gui::NORMALIZE | gui::RESCALE)) as f32],
                        light0: draw.light0, light1: draw.light1, diffuse0: draw.diffuse0, diffuse1: draw.diffuse1,
                        ambient: draw.ambient, emission: draw.emission,
                        stages: std::array::from_fn(|i| stage_uniform(&draw.stages[i])), clip_rect: rect,
                        polygon: [draw.state.polygon_offset[0], draw.state.polygon_offset[1], 0.0, 0.0],
                        depth_range: [depth_range[0], depth_range[1], 0.0, 0.0],
                    };
                    self.uniform_cache.insert(ptr, CachedDraw {
                        uniform, textures: desired, draw: std::rc::Rc::downgrade(draw) });
                    (uniform, textures)
                        }
                    };
                    let slot = self.frame_uniforms.len() as u32;
                    self.frame_uniforms.push(uniform);
                    self.frame_slots.insert(ptr, (slot, textures));
                    self.note_glint(draw, slot);
                    self.commands.push(Prepared::Draw { mesh, slot, state: draw.state, textures });
                }
                Command::Text(draw, glyphs) => {
                    let ptr = std::rc::Rc::as_ptr(draw) as usize;
                    let (slot, textures) = match self.frame_slots.get(&ptr) {
                        Some(&st) => { self.slot_hits += 1; st }
                        None => {
                            let (uniform, textures) = match self.cached_uniform(draw, entities, device) {
                                Some(v) => { self.slot_hits += 1; v }
                                None => {
                                self.slot_misses += 1;
                    if !draw.valid_body() || draw.state.flags & (entity_state::CULL | entity_state::CULL_BOTH)
                        == (entity_state::CULL | entity_state::CULL_BOTH) {
                        continue;
                    }
                    let Some(rect) = self.rect(draw.framebuffer, draw.viewport,
                        draw.flags & gui::SCISSOR != 0, draw.scissor, target) else {
                        continue;
                    };
                    let Some((normal, rescale)) = draw.normal_matrix() else { continue; };
                    let (projection, depth_range) = gui::z_convert(&Mat4::from_cols_array(&draw.projection),
                        draw.depth_range[0], draw.depth_range[1]);
                    let clip = self.clip(draw, &projection);
                    if !clip.is_finite() { continue; }
                    let mut desired = [(0, 0); 3];
                    let mut textures = [(0, 0); 3];
                    for (i, stage) in draw.stages.iter().enumerate().filter(|(_, s)| s.enabled()) {
                        desired[i] = (stage.texture, stage.sampler);
                        if entities.ensure_texture_binding(device, stage.texture, stage.sampler) {
                            textures[i] = desired[i];
                        } else {
                            textures[i] = (0, stage.sampler);
                        }
                    }
                    let key = draw.state.key();
                    if !self.font_pipelines.contains_key(&key) {
                        let (layout, shader, cf, df) = (self.font_pipeline_layout.clone(), self.shader.clone(),
                            self.color_format, self.depth_format);
                        self.font_jobs.ensure(&mut self.font_pipelines, key,
                            move |dev| Self::font_pipeline(dev, &layout, &shader, cf, df, key));
                    }
                    let uniform = GuiUniform {
                        clip: clip.to_cols_array_2d(), normal_mat: Mat4::from_mat3(normal).to_cols_array_2d(),
                        texture_matrices: std::array::from_fn(|i| Mat4::from_cols_array(&draw.stages[i].matrix).to_cols_array_2d()),
                        current_coords: std::array::from_fn(|i| draw.stages[i].coords), color: draw.color,
                        current_normal: [draw.normal[0], draw.normal[1], draw.normal[2], rescale],
                        params: [if draw.lighting_enabled() { 1.0 } else { 0.0 }, draw.state.material()[1], draw.state.alpha_ref,
                            (draw.flags & (gui::NORMALIZE | gui::RESCALE)) as f32],
                        light0: draw.light0, light1: draw.light1, diffuse0: draw.diffuse0, diffuse1: draw.diffuse1,
                        ambient: draw.ambient, emission: draw.emission,
                        stages: std::array::from_fn(|i| stage_uniform(&draw.stages[i])), clip_rect: rect,
                        polygon: [draw.state.polygon_offset[0], draw.state.polygon_offset[1], 0.0, 0.0],
                        depth_range: [depth_range[0], depth_range[1], 0.0, 0.0],
                    };
                    self.uniform_cache.insert(ptr, CachedDraw {
                        uniform, textures: desired, draw: std::rc::Rc::downgrade(draw) });
                    (uniform, textures)
                                }
                            };
                            let slot = self.frame_uniforms.len() as u32;
                            self.frame_uniforms.push(uniform);
                            self.frame_slots.insert(ptr, (slot, textures));
                            (slot, textures)
                        }
                    };
                    // Glyphs the metrics cannot expand are filtered here — the
                    // shader can then treat every instance as drawable.
                    let start = self.glyph_instances.len() as u32;
                    let metrics = font_metrics.map(|m| &**m);
                    for g in glyphs.iter() {
                        if metrics.is_some_and(|m| crate::gui_text::expandable(m, g)) {
                            self.glyph_instances.push(crate::gui_text::GlyphInstance {
                                x: g.x, y: g.y, packed: (g.c & 0xffff) | (g.flags << 16), slot });
                        }
                    }
                    let end = self.glyph_instances.len() as u32;
                    if end != start {
                        self.note_glint(draw, slot);
                        self.commands.push(Prepared::Text {
                            slot, glyphs: start..end, state: draw.state, textures });
                    }
                }
                Command::Clear(clear) => {
                    if !clear.valid() { continue; }
                    let key = (if clear.mask & 0x4000 != 0 { clear.color_mask } else { 0 },
                        clear.mask & 0x100 != 0 && clear.depth_write);
                    if key == (0, false) { continue; }
                    let Some(rect) = self.rect(clear.framebuffer,
                        [0, 0, clear.framebuffer[0] as i32, clear.framebuffer[1] as i32],
                        clear.scissor_enabled, clear.scissor, target) else { continue; };
                    if !self.clear_pipelines.contains_key(&key) {
                        let (layout, shader, cf, df) = (self.clear_pipeline_layout.clone(), self.clear_shader.clone(),
                            self.color_format, self.depth_format);
                        self.clear_jobs.ensure(&mut self.clear_pipelines, key,
                            move |dev| Self::clear_pipeline(dev, &layout, &shader, cf, df, key));
                    }
                    let slot = (self.clear_bytes.len() / CLEAR_SIZE as usize) as u32;
                    self.clear_bytes.extend_from_slice(bytemuck::bytes_of(&ClearUniform {
                        color: clear.color, clip_rect: rect, params: [1.0 - clear.depth, 0.0, 0.0, 0.0],
                    }));
                    self.commands.push(Prepared::Clear { key, slot });
                }
            }
        }
        // Drop cached uniforms whose draw went away — dead pointer keys can't
        // hit anyway (the weak verify fails), this just bounds the map.
        self.uniform_cache.retain(|_, c| c.draw.upgrade().is_some());
        if !self.frame_uniforms.is_empty() {
            queue.write_buffer(&self.uniforms, 0, bytemuck::cast_slice(&self.frame_uniforms));
            self.animate_glint(queue);
        }
        if !self.clear_bytes.is_empty() {
            queue.write_buffer(&self.clear_uniforms, 0, &self.clear_bytes);
        }
        if self.glyph_instances.len() as u32 > self.glyph_capacity {
            self.glyph_capacity = (self.glyph_instances.len() as u32).next_power_of_two();
            self.glyph_buffer = uniform_buffer(device, u64::from(self.glyph_capacity) * 16);
            self.font_dirty = true;
        }
        if !self.glyph_instances.is_empty() {
            queue.write_buffer(&self.glyph_buffer, 0, bytemuck::cast_slice(&self.glyph_instances));
        }
        if self.font_dirty {
            self.font_dirty = false;
            self.font_bind_group = self.font_metrics_buffer.as_ref().map(|metrics| {
                device.create_bind_group(&wgpu::BindGroupDescriptor {
                    label: Some("gui font"), layout: &self.font_layout,
                    entries: &[
                        wgpu::BindGroupEntry { binding: 0, resource: self.uniforms.as_entire_binding() },
                        wgpu::BindGroupEntry { binding: 1, resource: self.glyph_buffer.as_entire_binding() },
                        wgpu::BindGroupEntry { binding: 2, resource: metrics.as_entire_binding() },
                    ],
                })
            });
        }
        self.build_replay(device, queue, entities);
        true
    }

    /// Collapses `commands` into same-state runs over a shared indirect buffer,
    /// mirroring the entity pass: a run breaks wherever pipeline, texture or
    /// blend state changes, and masked clears keep their place in the order as
    /// direct draws. `first_instance` carries the uniform slot so every command
    /// still addresses its own array element.
    fn build_replay(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, entities: &EntityRenderer) {
        // Most frames emit an identical command stream: hashing the inputs is
        // far cheaper than resolving bind groups and re-uploading the buffer.
        let key = self.replay_input_key(entities);
        if self.replay_key == Some(key) {
            return;
        }
        self.replay_key = Some(key);
        self.replay.clear();
        if !self.indirect_supported {
            return;
        }
        let mut commands = Vec::<crate::terrain_batch::Command>::with_capacity(self.commands.len());
        for command in &self.commands {
            match command {
                Prepared::Clear { key, slot } => self.replay.push(Replay::Clear { key: *key, slot: *slot }),
                Prepared::Draw { mesh, slot, state, textures } => {
                    let groups = textures.map(|(id, sampler)| entities.texture_binding(id, sampler));
                    let [Some(g0), Some(g1), Some(g2)] = groups else { continue };
                    let groups = [g0.clone(), g1.clone(), g2.clone()];
                    let blend = state.blend_constant();
                    let Some(gpu) = self.meshes.get(mesh) else { continue };
                    for (topo, range) in &gpu.segments {
                        let Some(pipe) = self.pipelines.get(&(state.key(), *topo)) else { continue };
                        let same = matches!(self.replay.last(),
                            Some(Replay::Run { pipeline, textures, blend: b, .. })
                                if pipeline == pipe && textures == &groups && *b == blend);
                        if !same {
                            self.replay.push(Replay::Run {
                                commands: commands.len() as u32..commands.len() as u32,
                                pipeline: pipe.clone(), textures: groups.clone(), blend,
                            });
                        }
                        commands.push(crate::terrain_batch::Command {
                            index_count: range.end - range.start, instance_count: 1,
                            first_index: range.start, base_vertex: gpu.base_vertex, first_instance: *slot,
                        });
                        if let Some(Replay::Run { commands: run, .. }) = self.replay.last_mut() {
                            run.end += 1;
                        }
                    }
                }
                Prepared::Text { glyphs, state, textures, .. } => {
                    let groups = textures.map(|(id, sampler)| entities.texture_binding(id, sampler));
                    let [Some(g0), Some(g1), Some(g2)] = groups else { continue };
                    let groups = [g0.clone(), g1.clone(), g2.clone()];
                    let blend = state.blend_constant();
                    let Some(pipe) = self.font_pipelines.get(&state.key()) else { continue };
                    // Uniform slots ride inside each glyph instance, so same-
                    // state text records merge across differing uniforms.
                    let same = matches!(self.replay.last(),
                        Some(Replay::Font { pipeline, textures, blend: b, .. })
                            if pipeline == pipe && textures == &groups && *b == blend);
                    if !same {
                        self.replay.push(Replay::Font {
                            commands: commands.len() as u32..commands.len() as u32,
                            pipeline: pipe.clone(), textures: groups.clone(), blend,
                        });
                    }
                    commands.push(crate::terrain_batch::Command {
                        index_count: 6, instance_count: glyphs.end - glyphs.start,
                        first_index: 0, base_vertex: 0, first_instance: glyphs.start,
                    });
                    if let Some(Replay::Font { commands: run, .. }) = self.replay.last_mut() {
                        run.end += 1;
                    }
                }
            }
        }
        let max = (device.limits().max_buffer_size / size_of::<crate::terrain_batch::Command>() as u64)
            .min(crate::entities::MAX_INDIRECT_COMMANDS as u64) as usize;
        if commands.is_empty() || commands.len() > max {
            self.replay.clear();
            return;
        }
        if commands.len() > self.indirect_capacity {
            self.indirect_capacity = commands.len().next_power_of_two();
            self.indirect = Some(device.create_buffer(&wgpu::BufferDescriptor {
                label: Some("gui indirect commands"),
                size: self.indirect_capacity as u64 * size_of::<crate::terrain_batch::Command>() as u64,
                usage: wgpu::BufferUsages::INDIRECT | wgpu::BufferUsages::COPY_DST,
                mapped_at_creation: false,
            }));
        }
        queue.write_buffer(self.indirect.as_ref().unwrap(), 0, bytemuck::cast_slice(&commands));
        self.indirect_uploads += 1;
    }

    /// FNV over everything `build_replay` reads: the prepared commands plus the
    /// versions tracking mesh-range and entity texture-binding mutations. The
    /// pipeline map is insert-only, so its length suffices. A matching key
    /// means the rebuilt replay would be identical to the stored one.
    fn replay_input_key(&self, entities: &EntityRenderer) -> u64 {
        let mut key = 0xcbf29ce484222325u64;
        mix(&mut key, self.commands.len() as u64);
        for command in &self.commands {
            match command {
                Prepared::Draw { mesh, slot, state, textures } => {
                    mix(&mut key, 0);
                    mix(&mut key, u64::from(mesh.0));
                    mix(&mut key, u64::from(mesh.1));
                    mix(&mut key, u64::from(*slot));
                    // Commands embed this mesh's arena shape — hash it directly
                    // so only drawn-mesh changes invalidate the replay.
                    match self.meshes.get(mesh) {
                        Some(gpu) => {
                            mix(&mut key, gpu.base_vertex as u32 as u64);
                            for (topo, range) in &gpu.segments {
                                mix(&mut key, u64::from(*topo));
                                mix(&mut key, u64::from(range.start));
                                mix(&mut key, u64::from(range.end));
                            }
                        }
                        None => mix(&mut key, u64::MAX),
                    }
                    mix_draw(&mut key, state, textures);
                }
                Prepared::Text { slot, glyphs, state, textures } => {
                    mix(&mut key, 2);
                    mix(&mut key, u64::from(*slot));
                    // Glyph commands embed only the instance range — the
                    // instance contents re-upload per frame regardless.
                    mix(&mut key, u64::from(glyphs.start));
                    mix(&mut key, u64::from(glyphs.end));
                    mix_draw(&mut key, state, textures);
                }
                Prepared::Clear { key: clear, slot } => {
                    mix(&mut key, 1);
                    mix(&mut key, u64::from(clear.0));
                    mix(&mut key, u64::from(clear.1));
                    mix(&mut key, u64::from(*slot));
                }
            }
        }
        mix(&mut key, self.pipelines.len() as u64);
        mix(&mut key, self.font_pipelines.len() as u64);
        mix(&mut key, entities.texture_version());
        key
    }


    pub fn draw(&self, pass: &mut wgpu::RenderPass, entities: &EntityRenderer) {
        let Some((_, target)) = self.prepared else { return; };
        if target.contains(&0) { return; }
        // Uniforms are a storage array indexed by instance_index and all mesh
        // data lives in the shared arena: group 0, vertex and index buffers
        // bind once. Scissor and depth range live in the uniforms — the shaders
        // clip/ remap themselves — so per-draw state is only blend constant,
        // textures and pipeline, each re-set only on change.
        pass.set_vertex_buffer(0, self.arena.vertices.slice(..));
        pass.set_index_buffer(self.arena.indices.slice(..), wgpu::IndexFormat::Uint32);
        let mut draw_bound = false;
        let mut clear_bound = false;
        let mut font_bound = false;
        let mut font_indices = false;
        let mut blend: Option<wgpu::Color> = None;
        let mut pipeline_bound: Option<*const wgpu::RenderPipeline> = None;
        let mut textures_bound: [Option<*const wgpu::BindGroup>; 3] = [None; 3];
        if let Some(commands) = &self.indirect && !self.replay.is_empty() {
            for step in &self.replay {
                match step {
                    Replay::Run { commands: run, pipeline, textures, blend: constant } => {
                        if !draw_bound {
                            draw_bound = true;
                            clear_bound = false;
                            font_bound = false;
                            pass.set_bind_group(0, &self.bind_group, &[]);
                        }
                        if font_indices {
                            font_indices = false;
                            pass.set_index_buffer(self.arena.indices.slice(..), wgpu::IndexFormat::Uint32);
                        }
                        if blend != Some(*constant) {
                            blend = Some(*constant);
                            pass.set_blend_constant(*constant);
                        }
                        for (i, group) in textures.iter().enumerate() {
                            if textures_bound[i] != Some(group as *const _) {
                                textures_bound[i] = Some(group);
                                pass.set_bind_group(i as u32 + 1, group, &[]);
                            }
                        }
                        if pipeline_bound != Some(pipeline as *const _) {
                            pipeline_bound = Some(pipeline);
                            pass.set_pipeline(pipeline);
                        }
                        pass.multi_draw_indexed_indirect(commands,
                            u64::from(run.start) * size_of::<crate::terrain_batch::Command>() as u64,
                            run.end - run.start);
                    }
                    Replay::Font { commands: run, pipeline, textures, blend: constant } => {
                        let Some(group) = &self.font_bind_group else { continue };
                        if !font_bound {
                            font_bound = true;
                            draw_bound = false;
                            clear_bound = false;
                            pass.set_bind_group(0, group, &[]);
                        }
                        if !font_indices {
                            font_indices = true;
                            pass.set_index_buffer(self.font_indices.slice(..), wgpu::IndexFormat::Uint32);
                        }
                        if blend != Some(*constant) {
                            blend = Some(*constant);
                            pass.set_blend_constant(*constant);
                        }
                        for (i, group) in textures.iter().enumerate() {
                            if textures_bound[i] != Some(group as *const _) {
                                textures_bound[i] = Some(group);
                                pass.set_bind_group(i as u32 + 1, group, &[]);
                            }
                        }
                        if pipeline_bound != Some(pipeline as *const _) {
                            pipeline_bound = Some(pipeline);
                            pass.set_pipeline(pipeline);
                        }
                        pass.multi_draw_indexed_indirect(commands,
                            u64::from(run.start) * size_of::<crate::terrain_batch::Command>() as u64,
                            run.end - run.start);
                    }
                    Replay::Clear { key, slot } => {
                        if !clear_bound {
                            clear_bound = true;
                            draw_bound = false;
                            font_bound = false;
                            pass.set_bind_group(0, &self.clear_bind_group, &[]);
                        }
                        let Some(pipe) = self.clear_pipelines.get(key) else { continue };
                        if pipeline_bound != Some(pipe as *const _) {
                            pipeline_bound = Some(pipe);
                            pass.set_pipeline(pipe);
                        }
                        pass.draw(0..3, *slot..*slot + 1);
                    }
                }
            }
            return;
        }
        for command in &self.commands {
            match command {
                Prepared::Draw { mesh, slot, state, textures } => {
                    let groups = textures.map(|(id, sampler)| entities.texture_binding(id, sampler));
                    let [Some(g0), Some(g1), Some(g2)] = groups else {
                        log::error!(target: "rustvulkan", "GUI binding disappeared after preparation");
                        continue;
                    };
                    let Some(gpu) = self.meshes.get(mesh) else { continue; };
                    if !draw_bound {
                        draw_bound = true;
                        clear_bound = false;
                        font_bound = false;
                        pass.set_bind_group(0, &self.bind_group, &[]);
                        pass.set_index_buffer(self.arena.indices.slice(..), wgpu::IndexFormat::Uint32);
                    }
                    let constant = state.blend_constant();
                    if blend != Some(constant) {
                        blend = Some(constant);
                        pass.set_blend_constant(constant);
                    }
                    for (i, group) in [g0, g1, g2].into_iter().enumerate() {
                        if textures_bound[i] != Some(group as *const _) {
                            textures_bound[i] = Some(group as *const _);
                            pass.set_bind_group(i as u32 + 1, group, &[]);
                        }
                    }
                    for (topo, range) in &gpu.segments {
                        let Some(pipe) = self.pipelines.get(&(state.key(), *topo)) else { continue };
                        if pipeline_bound != Some(pipe as *const _) {
                            pipeline_bound = Some(pipe as *const _);
                            pass.set_pipeline(pipe);
                        }
                        pass.draw_indexed(range.clone(), gpu.base_vertex, *slot..*slot + 1);
                    }
                }
                Prepared::Text { glyphs, state, textures, .. } => {
                    let groups = textures.map(|(id, sampler)| entities.texture_binding(id, sampler));
                    let [Some(g0), Some(g1), Some(g2)] = groups else {
                        log::error!(target: "rustvulkan", "GUI binding disappeared after preparation");
                        continue;
                    };
                    let (Some(group), Some(pipe)) = (&self.font_bind_group, self.font_pipelines.get(&state.key())) else { continue };
                    if !font_bound {
                        font_bound = true;
                        draw_bound = false;
                        clear_bound = false;
                        pass.set_bind_group(0, group, &[]);
                        pass.set_index_buffer(self.font_indices.slice(..), wgpu::IndexFormat::Uint32);
                    }
                    let constant = state.blend_constant();
                    if blend != Some(constant) {
                        blend = Some(constant);
                        pass.set_blend_constant(constant);
                    }
                    for (i, group) in [g0, g1, g2].into_iter().enumerate() {
                        if textures_bound[i] != Some(group as *const _) {
                            textures_bound[i] = Some(group as *const _);
                            pass.set_bind_group(i as u32 + 1, group, &[]);
                        }
                    }
                    if pipeline_bound != Some(pipe as *const _) {
                        pipeline_bound = Some(pipe);
                        pass.set_pipeline(pipe);
                    }
                    pass.draw_indexed(0..6, 0, glyphs.clone());
                }
                Prepared::Clear { key, slot } => {
                    if !clear_bound {
                        clear_bound = true;
                        draw_bound = false;
                        font_bound = false;
                        pass.set_bind_group(0, &self.clear_bind_group, &[]);
                    }
                    let Some(pipe) = self.clear_pipelines.get(key) else { continue };
                    if pipeline_bound != Some(pipe as *const _) {
                        pipeline_bound = Some(pipe as *const _);
                        pass.set_pipeline(pipe);
                    }
                    pass.draw(0..3, *slot..*slot + 1);
                }
            }
        }
    }
}

type DecodedMesh = (Vec<GuiVertex>, Vec<(u8, Vec<u32>)>);

fn mix(key: &mut u64, v: u64) {
    *key = (*key ^ v).wrapping_mul(0x100000001b3);
}

/// State fields every indirect command embeds, shared by the Draw and Text
/// arms of `replay_input_key`.
fn mix_draw(key: &mut u64, state: &DrawState, textures: &[(u32, u32); 3]) {
    mix(key, u64::from(state.flags));
    mix(key, u64::from(state.depth));
    for v in state.blend {
        mix(key, u64::from(v));
    }
    mix(key, u64::from(state.alpha_func));
    mix(key, state.alpha_ref.to_bits() as u64);
    for v in state.blend_color {
        mix(key, v.to_bits() as u64);
    }
    for v in state.polygon_offset {
        mix(key, v.to_bits() as u64);
    }
    for &(texture, sampler) in textures {
        mix(key, u64::from(texture));
        mix(key, u64::from(sampler));
    }
}

fn decode_mesh(parts: &[GlList], flat: bool) -> Option<DecodedMesh> {
    let mut vertices = Vec::new();
    let mut segments: Vec<(u8, Vec<u32>)> = Vec::new();
    for part in parts {
        let (v, i, topo) = crate::entities::decode_gui_list(part, flat)?;
        let base = u32::try_from(vertices.len()).ok()?;
        match segments.last_mut() {
            Some((t, seg)) if *t == topo => for index in i { seg.push(base.checked_add(index)?); },
            _ => {
                let mut seg = Vec::with_capacity(i.len());
                for index in i { seg.push(base.checked_add(index)?); }
                segments.push((topo, seg));
            }
        }
        vertices.extend(v);
    }
    (!segments.is_empty()).then_some((vertices, segments))
}

fn uniform_buffer(device: &wgpu::Device, size: u64) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor { label: Some("gui uniforms"), size,
        usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST, mapped_at_creation: false })
}

fn uniform_group(device: &wgpu::Device, layout: &wgpu::BindGroupLayout, buffer: &wgpu::Buffer) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor { label: Some("gui uniforms"), layout,
        entries: &[wgpu::BindGroupEntry { binding: 0, resource: buffer.as_entire_binding() }] })
}

fn scale_rect(rect: [f32; 4], source: [u32; 2], target: [u32; 2]) -> [f32; 4] {
    std::array::from_fn(|i| (f64::from(rect[i]) * f64::from(target[i % 2]) / f64::from(source[i % 2])) as f32)
}

fn stage_uniform(stage: &gui::TextureStage) -> StageUniform {
    let values = |v: [u32; 3], w| [v[0] as f32, v[1] as f32, v[2] as f32, w as f32];
    StageUniform {
        meta: [stage.flags as f32, stage.mode as f32, stage.combine_rgb as f32, stage.combine_alpha as f32],
        source_rgb: values(stage.source_rgb, stage.rgb_scale), source_alpha: values(stage.source_alpha, stage.alpha_scale),
        operands_rgb: values(stage.operand_rgb, 0), operands_alpha: values(stage.operand_alpha, 0), color: stage.color,
    }
}

#[cfg(test)]
mod tests {
    use rustc_hash::FxHashMap;
    use std::rc::Rc;

    use crate::entities::EntityRenderer;
    use crate::{GlElement, GlList};
    use crate::entity_state;
    use crate::gui::{Clear, Command, Draw};
    use super::GuiRenderer;

    fn device() -> (wgpu::Device, wgpu::Queue) {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        pollster::block_on(adapter.request_device(&Default::default())).unwrap()
    }

    /// Same device, but requesting indirect features when the adapter allows
    /// them — exercises the multi-draw replay instead of the direct loop.
    fn indirect_device() -> (wgpu::Device, wgpu::Queue) {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            required_features: if crate::terrain_batch::supported(adapter.features(), adapter.get_downlevel_capabilities().flags) {
                crate::terrain_batch::FEATURES
            } else {
                wgpu::Features::empty()
            }, ..Default::default() })).unwrap()
    }

    #[test]
    #[ignore]
    fn gpu_splash_like_clear_and_draw_produce_pixels() {
        let (device, queue) = device();
        let extent = wgpu::Extent3d { width: 64, height: 64, depth_or_array_layers: 1 };
        let make = |format, usage| device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: extent, mip_level_count: 1, sample_count: 1,
            dimension: wgpu::TextureDimension::D2, format, usage, view_formats: &[],
        });
        let color = make(wgpu::TextureFormat::Rgba8Unorm,
            wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC);
        let depth = make(wgpu::TextureFormat::Depth32Float, wgpu::TextureUsages::RENDER_ATTACHMENT);
        let lightmap = device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 },
            mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST, view_formats: &[],
        });
        queue.write_texture(lightmap.as_image_copy(), &[255, 255, 255, 255], wgpu::TexelCopyBufferLayout {
            offset: 0, bytes_per_row: Some(4), rows_per_image: Some(1),
        }, wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 });
        let mut entities = EntityRenderer::new(&device, &queue, wgpu::TextureFormat::Rgba8Unorm,
            wgpu::TextureFormat::Depth32Float, &lightmap.create_view(&Default::default()),
            &device.create_sampler(&Default::default()));
        let mut gui = GuiRenderer::new(&device, entities.texture_layout(),
            wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureFormat::Depth32Float);

        // glOrtho(0,64,64,0,-1,1) column-major, like the splash's projection.
        let s = 2.0f32 / 64.0;
        let projection = [s, 0.0, 0.0, 0.0, 0.0, -s, 0.0, 0.0, 0.0, 0.0, -1.0, 0.0,
            -1.0, 1.0, 0.0, 1.0];
        // Quad covering the left half in framebuffer pixel coords.
        let mut bytes = Vec::new();
        for [x, y] in [[0.0f32, 0.0], [32.0, 0.0], [32.0, 64.0], [0.0, 64.0]] {
            for v in [x, y, 0.0, 0.0, 0.0] { bytes.extend(v.to_le_bytes()); }
        }
        let lists = FxHashMap::from_iter([(1u32, vec![GlList {
            id: 1, mode: 7, vertices: 4, stride: 20, bytes,
            elements: vec![
                GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
            ],
        }])]);
        let commands = vec![
            Command::Clear(Clear {
                mask: 0x4100, color_mask: 15, depth_write: true,
                framebuffer: [64, 64], scissor_enabled: false, scissor: [0, 0, 64, 64],
                color: [1.0; 4], depth: 1.0,
            }),
            Command::Draw(Rc::new(Draw {
                mesh: 1, framebuffer: [64, 64], viewport: [0, 0, 64, 64],
                projection, color: [0.0, 1.0, 0.0, 1.0],
                state: entity_state::DrawState {
                    flags: entity_state::DEPTH_WRITE | entity_state::BLEND | entity_state::ALPHA_TEST,
                    ..Default::default()
                },
                ..Default::default()
            })),
        ];
        assert!(gui.prepare(&device, &queue, &mut entities, &lists, &commands, None, Some(1), [64, 64]));

        let view = color.create_view(&Default::default());
        let depth_view = depth.create_view(&Default::default());
        let mut encoder = device.create_command_encoder(&Default::default());
        {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: None,
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view: &view, resolve_target: None, depth_slice: None,
                    ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::BLACK), store: wgpu::StoreOp::Store },
                })],
                depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                    view: &depth_view,
                    depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Clear(0.0), store: wgpu::StoreOp::Store }),
                    stencil_ops: None,
                }),
                ..Default::default()
            });
            gui.draw(&mut pass, &entities);
        }
        let readback = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: 64 * 64 * 4,
            usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ, mapped_at_creation: false,
        });
        encoder.copy_texture_to_buffer(color.as_image_copy(),
            wgpu::TexelCopyBufferInfo { buffer: &readback, layout: wgpu::TexelCopyBufferLayout {
                offset: 0, bytes_per_row: Some(64 * 4), rows_per_image: Some(64) } }, extent);
        queue.submit([encoder.finish()]);
        let (send, recv) = std::sync::mpsc::channel();
        readback.slice(..).map_async(wgpu::MapMode::Read, move |r| send.send(r).unwrap());
        device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
        recv.recv().unwrap().unwrap();
        let data = readback.slice(..).get_mapped_range().unwrap();
        let px = |x: usize, y: usize| [data[(y * 64 + x) * 4], data[(y * 64 + x) * 4 + 1],
            data[(y * 64 + x) * 4 + 2], data[(y * 64 + x) * 4 + 3]];
        let left = px(16, 32);
        let right = px(48, 32);
        drop(data);
        readback.unmap();
        assert_eq!(right, [255, 255, 255, 255], "clear region should be white");
        assert_eq!(left, [0, 255, 0, 255], "quad region should be green");
    }

    /// Creative-inventory regression: `GuiContainer.drawScreen` ends each frame
    /// with `enableDepth`, so the next frame's `drawGuiContainerBackgroundLayer`
    /// draws the panel/tab/scrollbar quads with DEPTH_TEST + GL_LEQUAL still on.
    /// Vanilla survives because `setupOverlayRendering`/`updateCameraAndRender`
    /// issue `glClear(GL_DEPTH_BUFFER_BIT)` on the shared framebuffer — the GUI
    /// pass replays that as `Command::Clear`. Without the clear, the panel's
    /// depth (~0.5 under the overlay ortho + z=-2000 modelview) fails against
    /// leftover world depth and it is silently occluded by terrain.
    #[test]
    #[ignore]
    fn gui_depth_clear_restores_occluded_panel() {
        let (device, queue) = device();
        let extent = wgpu::Extent3d { width: 64, height: 64, depth_or_array_layers: 1 };
        let make = |format, usage| device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: extent, mip_level_count: 1, sample_count: 1,
            dimension: wgpu::TextureDimension::D2, format, usage, view_formats: &[],
        });
        let color = make(wgpu::TextureFormat::Rgba8Unorm,
            wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC);
        let depth = make(wgpu::TextureFormat::Depth32Float, wgpu::TextureUsages::RENDER_ATTACHMENT);
        let lightmap = device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 },
            mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST, view_formats: &[],
        });
        queue.write_texture(lightmap.as_image_copy(), &[255, 255, 255, 255], wgpu::TexelCopyBufferLayout {
            offset: 0, bytes_per_row: Some(4), rows_per_image: Some(1),
        }, wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 });
        let mut entities = EntityRenderer::new(&device, &queue, wgpu::TextureFormat::Rgba8Unorm,
            wgpu::TextureFormat::Depth32Float, &lightmap.create_view(&Default::default()),
            &device.create_sampler(&Default::default()));
        let mut gui = GuiRenderer::new(&device, entities.texture_layout(),
            wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureFormat::Depth32Float);

        // setupOverlayRendering: glOrtho(0,64,64,0,1000,3000) + translate(0,0,-2000).
        let projection = [2.0 / 64.0, 0.0, 0.0, 0.0, 0.0, -2.0 / 64.0, 0.0, 0.0,
            0.0, 0.0, -2.0 / 2000.0, 0.0, -1.0, 1.0, -2.0, 1.0];
        let modelview = [1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0,
            0.0, 0.0, 1.0, 0.0, 0.0, 0.0, -2000.0, 1.0];
        let mut bytes = Vec::new();
        for [x, y] in [[0.0f32, 0.0], [64.0, 0.0], [64.0, 64.0], [0.0, 64.0]] {
            for v in [x, y, 0.0, 0.0, 0.0] { bytes.extend(v.to_le_bytes()); }
        }
        let lists = FxHashMap::from_iter([(1u32, vec![GlList {
            id: 1, mode: 7, vertices: 4, stride: 20, bytes,
            elements: vec![
                GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
            ],
        }])]);
        // The panel: fullscreen quad at z=0 -> view z=-2000 -> clip z=0 -> depth 0.5,
        // captured with the leaked DEPTH_TEST|LEQUAL state (depth func 515).
        let panel = || Command::Draw(Rc::new(Draw {
            mesh: 1, framebuffer: [64, 64], viewport: [0, 0, 64, 64],
            projection, modelview, color: [0.0, 1.0, 0.0, 1.0],
            state: entity_state::DrawState {
                flags: entity_state::DEPTH_TEST | entity_state::DEPTH_WRITE,
                depth: 515,
                ..Default::default()
            },
            ..Default::default()
        }));
        let depth_clear = || Command::Clear(Clear {
            mask: 0x100, color_mask: 0, depth_write: true,
            framebuffer: [64, 64], scissor_enabled: false, scissor: [0, 0, 64, 64],
            color: [0.0; 4], depth: 1.0,
        });

        let view = color.create_view(&Default::default());
        let depth_view = depth.create_view(&Default::default());
        let readback = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: 64 * 64 * 4,
            usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ, mapped_at_creation: false,
        });
        // Two passes over "leftover world depth" (reversed: 0.8 = close geometry):
        // (1) panel alone must be occluded; (2) the captured glClear restores it.
        for (index, commands, expect) in [
            (1u64, vec![panel()], [0u8, 0, 0, 255]),
            (2u64, vec![depth_clear(), panel()], [0u8, 255, 0, 255]),
        ] {
            assert!(gui.prepare(&device, &queue, &mut entities, &lists, &commands,
                None, Some(index), [64, 64]));
            let mut encoder = device.create_command_encoder(&Default::default());
            {
                let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                    label: None,
                    color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                        view: &view, resolve_target: None, depth_slice: None,
                        ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::BLACK),
                            store: wgpu::StoreOp::Store },
                    })],
                    depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                        view: &depth_view,
                        depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Clear(0.8),
                            store: wgpu::StoreOp::Store }),
                        stencil_ops: None,
                    }),
                    ..Default::default()
                });
                gui.draw(&mut pass, &entities);
            }
            encoder.copy_texture_to_buffer(color.as_image_copy(),
                wgpu::TexelCopyBufferInfo { buffer: &readback, layout: wgpu::TexelCopyBufferLayout {
                    offset: 0, bytes_per_row: Some(64 * 4), rows_per_image: Some(64) } }, extent);
            queue.submit([encoder.finish()]);
            let (send, recv) = std::sync::mpsc::channel();
            readback.slice(..).map_async(wgpu::MapMode::Read, move |r| send.send(r).unwrap());
            device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
            recv.recv().unwrap().unwrap();
            let data = readback.slice(..).get_mapped_range().unwrap();
            let px = [data[(32 * 64 + 32) * 4], data[(32 * 64 + 32) * 4 + 1],
                data[(32 * 64 + 32) * 4 + 2], data[(32 * 64 + 32) * 4 + 3]];
            drop(data);
            readback.unmap();
            assert_eq!(px, expect, "commands {:?} index {}", commands.len(), index);
        }
    }

    /// The Forge splash's drawBar: border, inset background and fill are three
    /// untextured quads under GL_ALPHA_TEST(GL_GREATER,0.1)+GL_BLEND(SRC_ALPHA)
    /// — the fill's per-vertex colour must paint over the background quad.
    #[test]
    #[ignore]
    fn gpu_splash_bar_fills_rasterize() {
        let (device, queue) = indirect_device();
        let extent = wgpu::Extent3d { width: 64, height: 64, depth_or_array_layers: 1 };
        let make = |format, usage| device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: extent, mip_level_count: 1, sample_count: 1,
            dimension: wgpu::TextureDimension::D2, format, usage, view_formats: &[],
        });
        let color = make(wgpu::TextureFormat::Rgba8Unorm,
            wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC);
        let depth = make(wgpu::TextureFormat::Depth32Float, wgpu::TextureUsages::RENDER_ATTACHMENT);
        let lightmap = device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 },
            mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST, view_formats: &[],
        });
        queue.write_texture(lightmap.as_image_copy(), &[255, 255, 255, 255], wgpu::TexelCopyBufferLayout {
            offset: 0, bytes_per_row: Some(4), rows_per_image: Some(1),
        }, wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 });
        let mut entities = EntityRenderer::new(&device, &queue, wgpu::TextureFormat::Rgba8Unorm,
            wgpu::TextureFormat::Depth32Float, &lightmap.create_view(&Default::default()),
            &device.create_sampler(&Default::default()));
        let mut gui = GuiRenderer::new(&device, entities.texture_layout(),
            wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureFormat::Depth32Float);

        let s = 2.0f32 / 64.0;
        let projection = [s, 0.0, 0.0, 0.0, 0.0, -s, 0.0, 0.0, 0.0, 0.0, -1.0, 0.0,
            -1.0, 1.0, 0.0, 1.0];
        // Immediate-mode vertex format: pos3@0, uv2@12, colour4@20, normal3@36.
        let quad = |x0: f32, y0: f32, x1: f32, y1: f32, rgba: [f32; 4]| {
            let mut bytes = Vec::new();
            for [x, y] in [[x0, y0], [x0, y1], [x1, y1], [x1, y0]] {
                for v in [x, y, 0.0, 0.0, 0.0, rgba[0], rgba[1], rgba[2], rgba[3], 0.0, 0.0, 1.0] {
                    bytes.extend(v.to_le_bytes());
                }
            }
            bytes
        };
        let elements = vec![
            GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
            GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
            GlElement { usage: 2, ty: 0, count: 4, offset: 20 },
            GlElement { usage: 1, ty: 0, count: 3, offset: 36 },
        ];
        let list = |id: u32, bytes: Vec<u8>| (id, vec![GlList {
            id, mode: 7, vertices: 4, stride: 48, bytes, elements: elements.clone(),
        }]);
        let lists: FxHashMap<u32, Vec<GlList>> = [
            list(1, quad(8.0, 8.0, 56.0, 24.0, [0.75, 0.75, 0.75, 1.0])),  // border
            list(2, quad(9.0, 9.0, 55.0, 23.0, [1.0, 1.0, 1.0, 1.0])),     // background
            list(3, quad(9.0, 9.0, 33.0, 23.0, [0.80, 0.24, 0.21, 1.0])), // fill
        ].into_iter().collect();
        // glEnable(GL_ALPHA_TEST)+glAlphaFunc(GREATER,.1)+glBlendFunc(SRC_ALPHA,
        // ONE_MINUS_SRC_ALPHA), depth test off — the splash's drawBar state.
        let state = entity_state::DrawState {
            flags: entity_state::BLEND | entity_state::ALPHA_TEST | entity_state::DEPTH_WRITE,
            alpha_func: 516, alpha_ref: 0.1,
            blend: [770, 771, 1, 0, 32774, 32774],
            ..Default::default()
        };
        let draw = |mesh: u32, color: [f32; 4]| Command::Draw(Rc::new(Draw {
            mesh, framebuffer: [64, 64], viewport: [0, 0, 64, 64],
            projection, color, state, ..Default::default()
        }));
        let commands = vec![
            Command::Clear(Clear {
                mask: 0x4100, color_mask: 15, depth_write: true,
                framebuffer: [64, 64], scissor_enabled: false, scissor: [0, 0, 64, 64],
                color: [1.0; 4], depth: 1.0,
            }),
            draw(1, [0.75, 0.75, 0.75, 1.0]),
            draw(2, [1.0; 4]),
            draw(3, [0.80, 0.24, 0.21, 1.0]),
        ];
        assert!(gui.prepare(&device, &queue, &mut entities, &lists, &commands, None, Some(1), [64, 64]));

        let view = color.create_view(&Default::default());
        let depth_view = depth.create_view(&Default::default());
        let mut encoder = device.create_command_encoder(&Default::default());
        {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: None,
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view: &view, resolve_target: None, depth_slice: None,
                    ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::BLACK), store: wgpu::StoreOp::Store },
                })],
                depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                    view: &depth_view,
                    depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Clear(0.0), store: wgpu::StoreOp::Store }),
                    stencil_ops: None,
                }),
                ..Default::default()
            });
            gui.draw(&mut pass, &entities);
        }
        let readback = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: 64 * 64 * 4,
            usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ, mapped_at_creation: false,
        });
        encoder.copy_texture_to_buffer(color.as_image_copy(),
            wgpu::TexelCopyBufferInfo { buffer: &readback, layout: wgpu::TexelCopyBufferLayout {
                offset: 0, bytes_per_row: Some(64 * 4), rows_per_image: Some(64) } }, extent);
        queue.submit([encoder.finish()]);
        let (send, recv) = std::sync::mpsc::channel();
        readback.slice(..).map_async(wgpu::MapMode::Read, move |r| send.send(r).unwrap());
        device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
        recv.recv().unwrap().unwrap();
        let data = readback.slice(..).get_mapped_range().unwrap();
        let px = |x: usize, y: usize| [data[(y * 64 + x) * 4], data[(y * 64 + x) * 4 + 1],
            data[(y * 64 + x) * 4 + 2], data[(y * 64 + x) * 4 + 3]];
        let (fill, bg, border, outside) = (px(16, 16), px(45, 16), px(8, 16), px(2, 2));
        drop(data);
        readback.unmap();
        assert_eq!(outside, [255, 255, 255, 255], "outside bar should be the white clear");
        assert_eq!(bg, [255, 255, 255, 255], "uncovered background should be white");
        assert!(border[0] > 180 && border[0] < 200 && border[0] == border[1] && border[1] == border[2],
            "border quad should be ~0.75 grey, got {border:?}");
        assert!(fill[0] > 180 && fill[1] < 90 && fill[2] < 90 && fill[3] == 255,
            "fill quad should be the red bar colour, got {fill:?}");
    }

    /// Instanced text end-to-end: a `Command::Text` must expand glyphs into
    /// instances, survive the metrics filter, build a font replay step, and
    /// rasterize the shader-generated quads — an ASCII glyph spans its metric
    /// width while the unicode glyph renders at half the nibble bounds.
    #[test]
    #[ignore]
    fn gpu_font_instances_expand_to_glyph_quads() {
        let (device, queue) = indirect_device();
        let extent = wgpu::Extent3d { width: 64, height: 64, depth_or_array_layers: 1 };
        let make = |format, usage| device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: extent, mip_level_count: 1, sample_count: 1,
            dimension: wgpu::TextureDimension::D2, format, usage, view_formats: &[],
        });
        let color = make(wgpu::TextureFormat::Rgba8Unorm,
            wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC);
        let depth = make(wgpu::TextureFormat::Depth32Float, wgpu::TextureUsages::RENDER_ATTACHMENT);
        let lightmap = device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 },
            mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST, view_formats: &[],
        });
        queue.write_texture(lightmap.as_image_copy(), &[255, 255, 255, 255], wgpu::TexelCopyBufferLayout {
            offset: 0, bytes_per_row: Some(4), rows_per_image: Some(1),
        }, wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 });
        let mut entities = EntityRenderer::new(&device, &queue, wgpu::TextureFormat::Rgba8Unorm,
            wgpu::TextureFormat::Depth32Float, &lightmap.create_view(&Default::default()),
            &device.create_sampler(&Default::default()));
        let mut gui = GuiRenderer::new(&device, entities.texture_layout(),
            wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureFormat::Depth32Float);

        let s = 2.0f32 / 64.0;
        let projection = [s, 0.0, 0.0, 0.0, 0.0, -s, 0.0, 0.0, 0.0, 0.0, -1.0, 0.0,
            -1.0, 1.0, 0.0, 1.0];
        let state = entity_state::DrawState {
            flags: entity_state::BLEND | entity_state::ALPHA_TEST | entity_state::DEPTH_WRITE,
            alpha_func: 516, alpha_ref: 0.1,
            blend: [770, 771, 1, 0, 32774, 32774],
            ..Default::default()
        };
        // 'A' at width 6 → quad spans x..x+4.99, y..y+7.99; unicode 0x1234's
        // nibble 0x4B (left 4, right 12) → half of 7.98 ≈ x..x+3.99.
        let mut char_width = [4i32; 256];
        char_width[b'A' as usize] = 6;
        let mut glyph_width = Box::new([0u8; 65536]);
        glyph_width[0x1234] = 0x4B;
        let metrics = std::rc::Rc::new(crate::gui_text::FontMetrics { char_width, glyph_width });
        let glyphs = std::rc::Rc::new(vec![
            crate::gui_text::Glyph { x: 10.0, y: 20.0, c: b'A' as u32, flags: crate::gui_text::GLYPH_ASCII },
            crate::gui_text::Glyph { x: 40.0, y: 20.0, c: 0x1234, flags: 0 },
            // Filtered out: ASCII flag on a code unit >= 256.
            crate::gui_text::Glyph { x: 0.0, y: 0.0, c: 0x300, flags: crate::gui_text::GLYPH_ASCII },
        ]);
        let commands = vec![
            Command::Clear(Clear {
                mask: 0x4100, color_mask: 15, depth_write: true,
                framebuffer: [64, 64], scissor_enabled: false, scissor: [0, 0, 64, 64],
                color: [1.0; 4], depth: 1.0,
            }),
            Command::Text(Rc::new(Draw {
                mesh: 0, framebuffer: [64, 64], viewport: [0, 0, 64, 64],
                projection, color: [0.0, 1.0, 0.0, 1.0], state, ..Default::default()
            }), glyphs),
        ];
        let lists = FxHashMap::default();
        assert!(gui.prepare(&device, &queue, &mut entities, &lists, &commands,
            Some(&metrics), Some(1), [64, 64]));
        assert_eq!(gui.glyph_instances.len(), 2,
            "the over-256 ASCII glyph must be filtered, the other two kept");
        assert!(matches!(gui.commands.last(), Some(super::Prepared::Text { .. })));
        assert_eq!(gui.glyph_instances[1].packed & 0x30000, 0,
            "the unicode glyph must keep its zero flags");

        let view = color.create_view(&Default::default());
        let depth_view = depth.create_view(&Default::default());
        let mut encoder = device.create_command_encoder(&Default::default());
        {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: None,
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view: &view, resolve_target: None, depth_slice: None,
                    ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::BLACK), store: wgpu::StoreOp::Store },
                })],
                depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                    view: &depth_view,
                    depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Clear(0.0), store: wgpu::StoreOp::Store }),
                    stencil_ops: None,
                }),
                ..Default::default()
            });
            gui.draw(&mut pass, &entities);
        }
        let readback = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: 64 * 64 * 4,
            usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ, mapped_at_creation: false,
        });
        encoder.copy_texture_to_buffer(color.as_image_copy(),
            wgpu::TexelCopyBufferInfo { buffer: &readback, layout: wgpu::TexelCopyBufferLayout {
                offset: 0, bytes_per_row: Some(64 * 4), rows_per_image: Some(64) } }, extent);
        queue.submit([encoder.finish()]);
        let (send, recv) = std::sync::mpsc::channel();
        readback.slice(..).map_async(wgpu::MapMode::Read, move |r| send.send(r).unwrap());
        device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
        recv.recv().unwrap().unwrap();
        let data = readback.slice(..).get_mapped_range().unwrap();
        let px = |x: usize, y: usize| [data[(y * 64 + x) * 4], data[(y * 64 + x) * 4 + 1],
            data[(y * 64 + x) * 4 + 2], data[(y * 64 + x) * 4 + 3]];
        let (ascii, unicode, gap, above) = (px(12, 24), px(42, 24), px(30, 24), px(12, 10));
        drop(data);
        readback.unmap();
        assert_eq!(ascii, [0, 255, 0, 255], "inside the ASCII 'A' quad should be the draw colour");
        assert_eq!(unicode, [0, 255, 0, 255], "inside the unicode quad should be the draw colour");
        assert_eq!(gap, [255, 255, 255, 255], "between the glyphs should stay the white clear");
        assert_eq!(above, [255, 255, 255, 255], "above the glyphs should stay the white clear");
    }
}

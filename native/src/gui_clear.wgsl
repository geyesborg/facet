struct ClearUniform {
    color: vec4<f32>,
    clip_rect: vec4<f32>,
    params: vec4<f32>,
}
struct Clears { items: array<ClearUniform> }
@group(0) @binding(0) var<storage, read> clears: Clears;

struct VOut {
    @builtin(position) @invariant pos: vec4<f32>,
    @location(0) @interpolate(flat) instance: u32,
}

@vertex
fn vs_main(@builtin(vertex_index) index: u32, @builtin(instance_index) instance: u32) -> VOut {
    let xy = array<vec2<f32>, 3>(vec2<f32>(-1.0, -1.0), vec2<f32>(3.0, -1.0), vec2<f32>(-1.0, 3.0));
    var out: VOut;
    out.pos = vec4<f32>(xy[index], clears.items[instance].params.x, 1.0);
    out.instance = instance;
    return out;
}

@fragment
fn fs_main(in: VOut) -> @location(0) vec4<f32> {
    let d = clears.items[in.instance];
    if in.pos.x < d.clip_rect.x || in.pos.y < d.clip_rect.y ||
        in.pos.x >= d.clip_rect.z || in.pos.y >= d.clip_rect.w { discard; }
    return d.color;
}

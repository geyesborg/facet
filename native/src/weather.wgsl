// Vanilla renderRainSnow: textured streak quads x vertex colour x lightmap,
// alpha-tested at >0.1, fogged, depth-tested with writes off.
// Prepended with fog.wgsl (FogState, fog_distance, apply_fog).

struct Uniforms {
    projection: mat4x4<f32>,
    fog: FogState,
}

@group(0) @binding(0) var<uniform> u: Uniforms;
@group(0) @binding(1) var lightmap: texture_2d<f32>;
@group(0) @binding(2) var lightmap_sampler: sampler;
@group(1) @binding(0) var tex: texture_2d<f32>;
@group(1) @binding(1) var tex_sampler: sampler;

struct VertexOut {
    @builtin(position) @invariant pos: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) color: vec4<f32>,
    @location(2) light: vec3<f32>,
    @location(3) dist: f32,
}

@vertex
fn vs_main(@location(0) pos: vec3<f32>, @location(1) uv: vec2<f32>,
        @location(2) color: vec4<f32>, @location(3) lm: vec2<f32>) -> VertexOut {
    var out: VertexOut;
    out.pos = u.projection * vec4<f32>(pos, 1.0);
    out.uv = uv;
    out.color = color;
    // Lightmap coords are constant per quad, so sampling in the vertex stage
    // is identical to GL's per-fragment fetch: texel centre (c + 8) / 256.
    out.light = textureSampleLevel(lightmap, lightmap_sampler, (lm + 8.0) / 256.0, 0.0).rgb;
    out.dist = fog_distance(u.fog, pos);
    return out;
}

@fragment
fn fs_main(in: VertexOut) -> @location(0) vec4<f32> {
    var c = textureSample(tex, tex_sampler, in.uv) * in.color;
    // alphaFunc(GL_GREATER, 0.1)
    if c.a <= 0.1 {
        discard;
    }
    return apply_fog(u.fog, vec4<f32>(c.rgb * in.light, c.a), in.dist);
}

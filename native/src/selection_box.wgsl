// Selection outline as screen-space fat lines — vanilla's glLineWidth(2) coverage
// (wgpu LineList is always 1 px). Each edge's four vertices carry both endpoints;
// the vertex stage projects them and extrudes ±1 px perpendicular in NDC.

struct Uniforms {
    modelview: mat4x4<f32>,
    projection: mat4x4<f32>,
    color: vec4<f32>,
    viewport: vec2<f32>,
};
@group(0) @binding(0) var<uniform> u: Uniforms;

struct VsIn {
    @location(0) pos: vec3<f32>,
    @location(1) other: vec3<f32>,
    @location(2) side: f32,
};
struct VsOut {
    @builtin(position) @invariant clip: vec4<f32>,
};

@vertex fn vs_main(in: VsIn) -> VsOut {
    let a = u.projection * u.modelview * vec4<f32>(in.pos, 1.0);
    let b = u.projection * u.modelview * vec4<f32>(in.other, 1.0);
    // `unit` always points away from this vertex's own endpoint toward the
    // other one, so `-unit` extends the rectangle 1 px past the endpoint —
    // making the three edges meeting at a corner overlap into a solid join.
    let dir_px = (b.xy / b.w - a.xy / a.w) * u.viewport * 0.5;
    let unit = dir_px / max(length(dir_px), 1e-6);
    let perp = vec2<f32>(-unit.y, unit.x);
    let off_px = perp * in.side - unit;
    let off = off_px * (2.0 / u.viewport);
    var out: VsOut;
    out.clip = vec4<f32>(a.xy + off * a.w, a.z, a.w);
    return out;
}

@fragment fn fs_main() -> @location(0) vec4<f32> {
    return u.color;
}

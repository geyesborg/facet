// Main-menu panorama: vanilla drawPanorama + rotateAndBlurSkybox passes into a
// 256x256 target. The geometry is static; only the rotation changes per frame.
// Fragments are GL_MODULATE of the texture with a white vertex colour of the
// given alpha.

struct Uniforms {
    // Target clip conversion * gluPerspective(120, 1, .05, 10) * base rotation.
    projection: mat4x4<f32>,
    // Rx(pitch) * Ry(yaw) from panoramaTimer.
    rotation: mat4x4<f32>,
};

struct VOut {
    @builtin(position) @invariant pos: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) alpha: f32,
    @location(2) @interpolate(flat) layer: u32,
};

// Blur passes: the previous pass's copy.
@group(0) @binding(0) var tex: texture_2d<f32>;
@group(0) @binding(1) var samp: sampler;
// Cube passes: the six faces as one array texture (layer = face).
@group(0) @binding(2) var faces: texture_2d_array<f32>;
@group(0) @binding(3) var face_samp: sampler;
@group(1) @binding(0) var<uniform> u: Uniforms;

// Cube: `pos` is the face-rotated corner, `offset.xyz` the pass jitter, applied
// as vanilla's translate between the base rotation and the timer rotation.
// Blur (`offset.w` = 1): `pos` is already a clip position.
@vertex
fn vs_main(@location(0) pos: vec4<f32>, @location(1) offset: vec4<f32>, @location(2) uv: vec2<f32>,
    @location(3) alpha: f32, @location(4) layer: f32) -> VOut {
    var clip = pos;
    if offset.w < 0.5 {
        let eye = (u.rotation * pos).xyz + offset.xyz;
        clip = u.projection * vec4<f32>(eye, 1.0);
    }
    return VOut(clip, uv, alpha, u32(layer));
}

@fragment
fn fs_cube(v: VOut) -> @location(0) vec4<f32> {
    let c = textureSample(faces, face_samp, v.uv, v.layer);
    return vec4<f32>(c.rgb, c.a * v.alpha);
}

@fragment
fn fs_blur(v: VOut) -> @location(0) vec4<f32> {
    let c = textureSample(tex, samp, v.uv);
    return vec4<f32>(c.rgb, c.a * v.alpha);
}

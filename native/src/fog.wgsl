// Shared fixed-function fog, matching GL_LINEAR / GL_EXP / GL_EXP2 with
// eye-plane-absolute or eye-radial distance. Prefixed into every shader that
// fogs; no color-space or gamma conversion anywhere.

struct FogState {
    params: vec4<f32>,
    color: vec4<f32>,
}

// w of color is the coordinate policy: <=0.5 eye-plane abs(z), >0.5 radial.
fn fog_distance(fog: FogState, eye: vec3<f32>) -> f32 {
    return select(abs(eye.z), length(eye), fog.color.w > 0.5);
}

fn fog_visibility(fog: FogState, distance: f32) -> f32 {
    var visibility = 1.0;
    switch u32(fog.params.x) {
        case 1u: {
            let span = fog.params.z - fog.params.y;
            if span == 0.0 {
                visibility = select(0.0, 1.0, distance < fog.params.z);
            } else {
                visibility = (fog.params.z - distance) / span;
            }
        }
        case 2u: {
            visibility = exp(-fog.params.w * distance);
        }
        case 3u: {
            let d = fog.params.w * distance;
            visibility = exp(-d * d);
        }
        default: {}
    }
    return clamp(visibility, 0.0, 1.0);
}

fn apply_fog(fog: FogState, color: vec4<f32>, distance: f32) -> vec4<f32> {
    return vec4<f32>(mix(fog.color.rgb, color.rgb, fog_visibility(fog, distance)), color.a);
}

// Native post-effects replacing vanilla shaders/post/*.json chains.
// Effect ids match EntityCapture.postEffectId; params = texel, time, effect.

struct Params {
    texel: vec2<f32>,
    time: f32,
    effect: u32,
};

@group(0) @binding(0) var<uniform> params: Params;
@group(0) @binding(1) var scene_tex: texture_2d<f32>;
@group(0) @binding(2) var samp: sampler;
@group(0) @binding(3) var prev_tex: texture_2d<f32>;

struct VsOut {
    @builtin(position) @invariant pos: vec4<f32>,
    @location(0) uv: vec2<f32>,
};

@vertex
fn vs_main(@builtin(vertex_index) i: u32) -> VsOut {
    var p = array<vec2<f32>, 3>(
        vec2<f32>(-1.0, -1.0), vec2<f32>(3.0, -1.0), vec2<f32>(-1.0, 3.0));
    var out: VsOut;
    out.pos = vec4<f32>(p[i], 0.0, 1.0);
    out.uv = p[i] * vec2<f32>(0.5, -0.5) + vec2<f32>(0.5, 0.5);
    return out;
}

fn scene(uv: vec2<f32>) -> vec4<f32> {
    return textureSample(scene_tex, samp, clamp(uv, vec2<f32>(0.0), vec2<f32>(1.0)));
}

fn luminance(c: vec3<f32>) -> f32 {
    return dot(c, vec3<f32>(0.299, 0.587, 0.114));
}

fn blur9(uv: vec2<f32>, scale: f32) -> vec4<f32> {
    let t = params.texel * scale;
    var sum = scene(uv) * 0.227027;
    sum += scene(uv + vec2<f32>(t.x, 0.0)) * 0.194594;
    sum += scene(uv - vec2<f32>(t.x, 0.0)) * 0.194594;
    sum += scene(uv + vec2<f32>(0.0, t.y)) * 0.194594;
    sum += scene(uv - vec2<f32>(0.0, t.y)) * 0.194594;
    sum += scene(uv + t) * 0.054054;
    sum += scene(uv - t) * 0.054054;
    sum += scene(uv + vec2<f32>(t.x, -t.y)) * 0.054054;
    sum += scene(uv + vec2<f32>(-t.x, t.y)) * 0.054054;
    return sum / (0.227027 + 4.0 * 0.194594 + 4.0 * 0.054054);
}

fn sobel_edge(uv: vec2<f32>) -> f32 {
    let t = params.texel;
    var gx = 0.0;
    var gy = 0.0;
    let tl = luminance(scene(uv + vec2<f32>(-t.x, -t.y)).rgb);
    let tc = luminance(scene(uv + vec2<f32>(0.0, -t.y)).rgb);
    let tr = luminance(scene(uv + vec2<f32>(t.x, -t.y)).rgb);
    let ml = luminance(scene(uv + vec2<f32>(-t.x, 0.0)).rgb);
    let mr = luminance(scene(uv + vec2<f32>(t.x, 0.0)).rgb);
    let bl = luminance(scene(uv + vec2<f32>(-t.x, t.y)).rgb);
    let bc = luminance(scene(uv + vec2<f32>(0.0, t.y)).rgb);
    let br = luminance(scene(uv + vec2<f32>(t.x, t.y)).rgb);
    gx = -tl - 2.0 * ml - bl + tr + 2.0 * mr + br;
    gy = -tl - 2.0 * tc - tr + bl + 2.0 * bc + br;
    return sqrt(gx * gx + gy * gy);
}

@fragment
fn fs_main(in: VsOut) -> @location(0) vec4<f32> {
    var uv = in.uv;
    let t = params.texel;
    switch params.effect {
        // 1 spider: 8-fold kaleidoscope wedge fold.
        case 1u: {
            let p = uv - vec2<f32>(0.5);
            let r = length(p);
            var a = atan2(p.y, p.x) + params.time * 0.02;
            let seg = 0.7853982; // 2*pi/8
            a = abs(abs(a) % (seg * 2.0) - seg);
            uv = vec2<f32>(cos(a), sin(a)) * r + vec2<f32>(0.5);
            return scene(uv);
        }
        // 2 invert (enderman vision, invert.json).
        case 2u: {
            let c = scene(uv);
            return vec4<f32>(vec3<f32>(1.0) - c.rgb, c.a);
        }
        // 3 creeper/green: luminance mapped into the green channel.
        case 3u: {
            let c = scene(uv);
            let l = luminance(c.rgb);
            return vec4<f32>(l * 0.25, l, l * 0.25, c.a);
        }
        // 4 nausea: phosphor accumulation (updated separately) + light blur.
        case 4u: {
            return blur9(uv, 1.5);
        }
        // 5 desaturate.
        case 5u: {
            let c = scene(uv);
            return vec4<f32>(mix(c.rgb, vec3<f32>(luminance(c.rgb)), 0.8), c.a);
        }
        // 6 sobel edge detect.
        case 6u: {
            let e = sobel_edge(uv);
            return vec4<f32>(vec3<f32>(e), 1.0);
        }
        // 7 flip.
        case 7u: {
            return scene(vec2<f32>(uv.x, 1.0 - uv.y));
        }
        // 8 wobble.
        case 8u: {
            let shift = sin(uv.y * 50.0 + params.time * 8.0) * 0.008;
            return scene(uv + vec2<f32>(shift, 0.0));
        }
        // 9 bumpy: emboss-style local distortion.
        case 9u: {
            let c = scene(uv);
            let dx = luminance(scene(uv + vec2<f32>(t.x, 0.0)).rgb)
                    - luminance(scene(uv - vec2<f32>(t.x, 0.0)).rgb);
            let dy = luminance(scene(uv + vec2<f32>(0.0, t.y)).rgb)
                    - luminance(scene(uv - vec2<f32>(0.0, t.y)).rgb);
            let shade = 0.5 + (dx - dy) * 8.0;
            return vec4<f32>(vec3<f32>(luminance(c.rgb) * shade), c.a);
        }
        // 10 bits: posterize to 4 levels per channel.
        case 10u: {
            let c = scene(uv);
            return vec4<f32>(floor(c.rgb * 4.0 + 0.5) / 4.0, c.a);
        }
        // 11 ntsc: chroma smear + scanlines + vignette.
        case 11u: {
            var c = scene(uv + vec2<f32>(t.x * 1.5, 0.0)).rgb;
            let c2 = scene(uv - vec2<f32>(t.x * 1.5, 0.0)).rgb;
            let l = luminance(c);
            c = mix(vec3<f32>(l), c, 0.6);
            c = mix(c, c2, 0.25);
            let line = 0.85 + 0.15 * sin(uv.y * 900.0);
            let d = distance(uv, vec2<f32>(0.5));
            return vec4<f32>(c * line * (1.0 - d * 0.6), 1.0);
        }
        // 12 scan_pincushion: barrel distortion + scanlines.
        case 12u: {
            let p = uv - vec2<f32>(0.5);
            let r2 = dot(p, p);
            let distorted = uv + p * r2 * 0.18;
            let c = scene(distorted);
            let line = 0.8 + 0.2 * sin(uv.y * 700.0);
            return vec4<f32>(c.rgb * line, c.a);
        }
        // 13 deconverge: per-channel radial offsets.
        case 13u: {
            let p = uv - vec2<f32>(0.5);
            let off = p * 0.006;
            return vec4<f32>(
                scene(uv + off).r,
                scene(uv).g,
                scene(uv - off).b,
                1.0);
        }
        // 14 blur.
        case 14u: {
            return blur9(uv, 2.0);
        }
        // 15 phosphor accumulator: new = scene*0.35 + prev*0.65 (trails).
        case 15u: {
            let c = scene(uv);
            let prev = textureSample(prev_tex, samp, uv);
            return vec4<f32>(mix(c.rgb, prev.rgb, 0.65), 1.0);
        }
        // 16 notch: wobble + scanlines + desaturate-tint.
        case 16u: {
            let shift = sin(uv.y * 40.0 + params.time * 5.0) * 0.006;
            let c = scene(uv + vec2<f32>(shift, 0.0));
            let l = luminance(c.rgb);
            let line = 0.8 + 0.2 * sin(uv.y * 800.0 + params.time * 30.0);
            return vec4<f32>(mix(c.rgb, vec3<f32>(l, l * 0.9, l * 0.8), 0.5) * line, c.a);
        }
        // 17 outline: brighten edges over dimmed scene.
        case 17u: {
            let e = sobel_edge(uv);
            let c = scene(uv);
            return vec4<f32>(min(c.rgb * 0.4 + vec3<f32>(e), vec3<f32>(1.0)), c.a);
        }
        // 18 blobs: soft radial lens distortion.
        case 18u: {
            let p = uv - vec2<f32>(0.5);
            let w = 1.0 + sin(radians(dot(p, p) * 900.0 + params.time)) * 0.02;
            return scene(uv + p * (w - 1.0) * 4.0);
        }
        // 19 art: posterize + warm hue push.
        case 19u: {
            let c = scene(uv);
            let q = floor(c.rgb * 6.0 + 0.5) / 6.0;
            return vec4<f32>(q * vec3<f32>(1.1, 1.0, 0.9), c.a);
        }
        // 20 antialias/fxaa: small 4-tap blur.
        case 20u: {
            var sum = scene(uv) * 0.4;
            sum += scene(uv + vec2<f32>(t.x, 0.0)) * 0.15;
            sum += scene(uv - vec2<f32>(t.x, 0.0)) * 0.15;
            sum += scene(uv + vec2<f32>(0.0, t.y)) * 0.15;
            sum += scene(uv - vec2<f32>(0.0, t.y)) * 0.15;
            return sum;
        }
        // 21 color_convolve: mild saturation boost.
        case 21u: {
            let c = scene(uv);
            let l = luminance(c.rgb);
            return vec4<f32>(mix(vec3<f32>(l), c.rgb, 1.4), c.a);
        }
        // 22 outline composite: scene + soft blur of the silhouette mask
        // (slot 3). The mask already carries the team colours.
        case 22u: {
            let c = scene(uv);
            var m = textureSample(prev_tex, samp, uv).rgb * 2.0;
            m += textureSample(prev_tex, samp, uv + vec2<f32>(-t.x, -t.y) * 2.0).rgb;
            m += textureSample(prev_tex, samp, uv + vec2<f32>(t.x, -t.y) * 2.0).rgb;
            m += textureSample(prev_tex, samp, uv + vec2<f32>(-t.x, t.y) * 2.0).rgb;
            m += textureSample(prev_tex, samp, uv + vec2<f32>(t.x, t.y) * 2.0).rgb;
            m += textureSample(prev_tex, samp, uv + vec2<f32>(-t.x, 0.0) * 3.0).rgb;
            m += textureSample(prev_tex, samp, uv + vec2<f32>(t.x, 0.0) * 3.0).rgb;
            m += textureSample(prev_tex, samp, uv + vec2<f32>(0.0, -t.y) * 3.0).rgb;
            m += textureSample(prev_tex, samp, uv + vec2<f32>(0.0, t.y) * 3.0).rgb;
            m /= 10.0;
            return vec4<f32>(min(c.rgb + m, vec3<f32>(1.0)), c.a);
        }
        default: {
            return scene(uv);
        }
    }
}

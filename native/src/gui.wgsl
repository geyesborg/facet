// Native GUI command shader — fixed-function semantics captured per draw.
// Bindings: group0 draw UBO (GuiUniform); groups 1/2/3 = stage0/1/2 texture+sampler.

struct DrawUniform {
    clip: mat4x4<f32>,
    normal_mat: mat4x4<f32>,
    texture_matrices: array<mat4x4<f32>, 3>,
    current_coords: array<vec4<f32>, 3>,
    color: vec4<f32>,
    current_normal: vec4<f32>, // xyz normal, w rescale factor
    params: vec4<f32>,         // lightingEnabled, alphaOp 0..7, alphaRef, normalPolicy
    light0: vec4<f32>, light1: vec4<f32>,
    diffuse0: vec4<f32>, diffuse1: vec4<f32>,
    ambient: vec4<f32>, emission: vec4<f32>,
    stages: array<StageUniform, 3>,
    clip_rect: vec4<f32>,
    polygon: vec4<f32>,        // glPolygonOffset factor, units (fs_main_offset only)
    depth_range: vec4<f32>,    // glDepthRange [min,max], remapped in vs_main
}
struct StageUniform {
    info: vec4<f32>,         // flags, mode, combineRGB, combineAlpha
    source_rgb: vec4<f32>,
    source_alpha: vec4<f32>,
    operands_rgb: vec4<f32>, // xyz ops, w unused
    operands_alpha: vec4<f32>,
    color: vec4<f32>,
}

struct Draws { items: array<DrawUniform> }
@group(0) @binding(0) var<storage, read> draws: Draws;

// Instanced text path (vs_font): one glyph per instance; the vertex shader
// expands quads from GPU-resident metrics instead of CPU vertex data. Bound
// only by the font pipeline layout — vs_main pipelines never reference them.
struct GlyphInstance { pos: vec2<f32>, packed: u32, slot: u32 }
struct Glyphs { items: array<GlyphInstance> }
// charWidth[256] words, then glyphWidth[65536] packed four bytes per word.
struct FontMetrics { char_width: array<i32, 256>, glyph_width: array<u32, 16384> }
@group(0) @binding(1) var<storage, read> glyphs: Glyphs;
@group(0) @binding(2) var<storage, read> font_metrics: FontMetrics;
@group(1) @binding(0) var t0_tex: texture_2d<f32>;
@group(1) @binding(1) var t0_sam: sampler;
@group(2) @binding(0) var t1_tex: texture_2d<f32>;
@group(2) @binding(1) var t1_sam: sampler;
@group(3) @binding(0) var t2_tex: texture_2d<f32>;
@group(3) @binding(1) var t2_sam: sampler;

struct VOut {
    @builtin(position) @invariant clip: vec4<f32>,
    @location(0) primary: vec4<f32>,
    @location(1) stq0: vec3<f32>,
    @location(2) stq1: vec3<f32>,
    @location(3) stq2: vec3<f32>,
    @location(4) @interpolate(flat) instance: u32,
}

fn unit(v: vec3<f32>) -> vec3<f32> {
    let n = length(v);
    if n > 0.0 { return v / n; }
    return vec3<f32>(0.0);
}

fn stq(matrix: mat4x4<f32>, coords: vec4<f32>) -> vec3<f32> {
    let t = matrix * coords;
    return vec3<f32>(t.x, t.y, t.w);
}

@vertex
fn vs_main(@builtin(instance_index) instance: u32, @location(0) pos: vec3<f32>, @location(1) uv: vec2<f32>,
           @location(2) normal: vec3<f32>, @location(3) color: vec4<f32>,
           @location(4) has_color: f32, @location(5) vlm: vec2<f32>, @location(6) has_lm: f32,
           @location(7) uv1: vec2<f32>, @location(8) uv2: vec2<f32>, @location(9) attribs: u32) -> VOut {
    let d = draws.items[instance];
    var out: VOut;
    out.instance = instance;
    out.clip = d.clip * vec4<f32>(pos, 1.0);
    // glDepthRange folded into the vertex stage: the affine remap commutes with
    // screen-space z interpolation, matching the old per-draw viewport exactly.
    out.clip.z = (d.depth_range.x + (d.depth_range.y - d.depth_range.x) * (out.clip.z / out.clip.w)) * out.clip.w;
    var primary = select(d.color, color, has_color > 0.5);
    var n = vec3<f32>(0.0, 0.0, 1.0);
    if (attribs & 1u) != 0u {
        n = normal;
    } else {
        n = d.current_normal.xyz;
    }
    // Per-vertex lighting: ambient + two directional diffuse, multiplied by the
    // primary; the result is clamped per-vertex before the texture modulates —
    // GL COLOR_MATERIAL ordering.
    if d.params.x > 0.5 {
        var m = (d.normal_mat * vec4<f32>(n, 0.0)).xyz;
        if (u32(d.params.w) & 2u) != 0u { // RESCALE
            m *= d.current_normal.w;
        }
        if (u32(d.params.w) & 1u) != 0u { // NORMALIZE
            m = unit(m);
        }
        let l0 = unit(d.light0.xyz);
        let l1 = unit(d.light1.xyz);
        primary = vec4<f32>(
            d.emission.rgb + primary.rgb * (d.ambient.rgb
                + d.diffuse0.rgb * max(dot(m, l0), 0.0)
                + d.diffuse1.rgb * max(dot(m, l1), 0.0)),
            primary.a);
    }
    out.primary = clamp(primary, vec4<f32>(0.0), vec4<f32>(1.0));
    let uv0v = select(d.current_coords[0], vec4<f32>(uv, 0.0, 1.0), (attribs & 2u) != 0u);
    let uv1v = select(d.current_coords[1], vec4<f32>(uv1, 0.0, 1.0), (attribs & 4u) != 0u);
    let uv2v = select(d.current_coords[2], vec4<f32>(uv2, 0.0, 1.0), (attribs & 8u) != 0u);
    out.stq0 = stq(d.texture_matrices[0], uv0v);
    out.stq1 = stq(d.texture_matrices[1], uv1v);
    out.stq2 = stq(d.texture_matrices[2], uv2v);
    return out;
}

// Glyph instancing: `vertex_index` is the quad corner (index pattern
// 0,1,2,0,2,3 -> TL,BL,BR,TL,BR,TR), `instance_index` the glyph. Geometry and
// atlas UVs reproduce `gui_text::list`'s vanilla math exactly.
@vertex
fn vs_font(@builtin(vertex_index) corner: u32, @builtin(instance_index) instance: u32) -> VOut {
    let g = glyphs.items[instance];
    let d = draws.items[g.slot];
    var out: VOut;
    out.instance = g.slot;
    let c = g.packed & 0xffffu;
    let italic = select(0.0, 1.0, (g.packed & 0x20000u) != 0u);
    var quad_w: f32; var uv_w: f32; var uv_h: f32;
    var u0: f32; var v0: f32; var tex_size: f32;
    if (g.packed & 0x10000u) != 0u {
        // renderDefaultChar: 8x8 cells in the 128px ascii.png atlas,
        // w = charWidth - 0.01.
        let w = f32(font_metrics.char_width[c]) - 0.01;
        u0 = f32((c % 16u) * 8u);
        v0 = f32((c / 16u) * 8u);
        quad_w = w - 1.0; uv_w = w - 1.0; uv_h = 7.99; tex_size = 128.0;
    } else {
        // renderUnicodeChar: 16x16 cells in the 256px page; the bounds byte
        // sign-extends like Java's `byte`, nibbles give left/right clip.
        let b = (font_metrics.glyph_width[c >> 2u] >> ((c & 3u) << 3u)) & 0xffu;
        let s = (i32(b) << 24) >> 24;
        let left = f32(s >> 4);
        let right = f32(s & 15) + 1.0;
        u0 = f32((c % 16u) * 16u) + left;
        v0 = f32(((c & 255u) / 16u) * 16u);
        let f4 = right - left - 0.02;
        quad_w = f4 * 0.5; uv_w = f4; uv_h = 15.98; tex_size = 256.0;
    }
    // Corners 0,1,2,3 = TL,BL,BR,TR: right when corner >= 2, bottom on 1|2.
    let right_side = corner >= 2u;
    let bottom = corner == 1u || corner == 2u;
    let shear = select(italic, -italic, bottom);
    let pos = vec3<f32>(
        g.pos.x + select(0.0, quad_w, right_side) + shear,
        g.pos.y + select(0.0, 7.99, bottom), 0.0);
    let uv = vec2<f32>(
        (u0 + select(0.0, uv_w, right_side)) / tex_size,
        (v0 + select(0.0, uv_h, bottom)) / tex_size);
    out.clip = d.clip * vec4<f32>(pos, 1.0);
    out.clip.z = (d.depth_range.x + (d.depth_range.y - d.depth_range.x) * (out.clip.z / out.clip.w)) * out.clip.w;
    // Text carries no per-vertex color/normal: the captured draw state owns
    // both, exactly as a zero-attrib mesh does in vs_main.
    var primary = d.color;
    if d.params.x > 0.5 {
        var m = (d.normal_mat * vec4<f32>(d.current_normal.xyz, 0.0)).xyz;
        if (u32(d.params.w) & 2u) != 0u { // RESCALE
            m *= d.current_normal.w;
        }
        if (u32(d.params.w) & 1u) != 0u { // NORMALIZE
            m = unit(m);
        }
        let l0 = unit(d.light0.xyz);
        let l1 = unit(d.light1.xyz);
        primary = vec4<f32>(
            d.emission.rgb + primary.rgb * (d.ambient.rgb
                + d.diffuse0.rgb * max(dot(m, l0), 0.0)
                + d.diffuse1.rgb * max(dot(m, l1), 0.0)),
            primary.a);
    }
    out.primary = clamp(primary, vec4<f32>(0.0), vec4<f32>(1.0));
    out.stq0 = stq(d.texture_matrices[0], vec4<f32>(uv, 0.0, 1.0));
    out.stq1 = stq(d.texture_matrices[1], d.current_coords[1]);
    out.stq2 = stq(d.texture_matrices[2], d.current_coords[2]);
    return out;
}

fn rgb_operand(v: vec4<f32>, op: u32) -> vec3<f32> {
    switch op {
        case 768u: { return v.rgb; }
        case 769u: { return vec3<f32>(1.0) - v.rgb; }
        case 770u: { return vec3<f32>(v.a); }
        default: { return vec3<f32>(1.0 - v.a); }
    }
}
fn alpha_operand(v: vec4<f32>, op: u32) -> f32 {
    return select(v.a, 1.0 - v.a, op == 771u);
}
fn source(src: u32, current: vec4<f32>, constant: vec4<f32>, primary: vec4<f32>,
          previous: vec4<f32>, t0: vec4<f32>, t1: vec4<f32>, t2: vec4<f32>) -> vec4<f32> {
    switch src {
        case 5890u: { return current; }
        case 34166u: { return constant; }
        case 34167u: { return primary; }
        case 34168u: { return previous; }
        case 33984u: { return t0; }
        case 33985u: { return t1; }
        default: { return t2; }
    }
}
fn combine_rgb(op: u32, a: vec3<f32>, b: vec3<f32>, c: vec3<f32>) -> vec3<f32> {
    switch op {
        case 7681u: { return a; }
        case 8448u: { return a * b; }
        case 260u: { return a + b; }
        case 34164u: { return a + b - vec3<f32>(0.5); }
        case 34165u: { return a * c + b * (vec3<f32>(1.0) - c); }
        case 34023u: { return a - b; }
        default: { return vec3<f32>(4.0 * dot(a - vec3<f32>(0.5), b - vec3<f32>(0.5))); }
    }
}
fn combine_alpha(op: u32, a: f32, b: f32, c: f32) -> f32 {
    switch op {
        case 7681u: { return a; }
        case 8448u: { return a * b; }
        case 260u: { return a + b; }
        case 34164u: { return a + b - 0.5; }
        case 34165u: { return a * c + b * (1.0 - c); }
        default: { return a - b; }
    }
}

fn shade(in: VOut) -> vec4<f32> {
    let d = draws.items[in.instance];
    var t0 = vec4<f32>(1.0);
    var t1 = vec4<f32>(1.0);
    var t2 = vec4<f32>(1.0);
    if (u32(d.stages[0].info.x) & 1u) != 0u {
        t0 = textureSample(t0_tex, t0_sam, in.stq0.xy / in.stq0.z);
    }
    if (u32(d.stages[1].info.x) & 1u) != 0u {
        t1 = textureSample(t1_tex, t1_sam, in.stq1.xy / in.stq1.z);
    }
    if (u32(d.stages[2].info.x) & 1u) != 0u {
        t2 = textureSample(t2_tex, t2_sam, in.stq2.xy / in.stq2.z);
    }
    var prev = in.primary;
    let tex = array<vec4<f32>, 3>(t0, t1, t2);
    for (var i = 0u; i < 3u; i++) {
        let s = d.stages[i];
        if (u32(s.info.x) & 1u) == 0u { continue; }
        let texel = tex[i];
        let constant = s.color;
        var rgb: vec3<f32>;
        var alpha: f32;
        if u32(s.info.y) == 34160u { // COMBINE
            let arg0 = source(u32(s.source_rgb.x), texel, constant, in.primary, prev, t0, t1, t2);
            let arg1 = source(u32(s.source_rgb.y), texel, constant, in.primary, prev, t0, t1, t2);
            let arg2 = source(u32(s.source_rgb.z), texel, constant, in.primary, prev, t0, t1, t2);
            let aarg0 = source(u32(s.source_alpha.x), texel, constant, in.primary, prev, t0, t1, t2);
            let aarg1 = source(u32(s.source_alpha.y), texel, constant, in.primary, prev, t0, t1, t2);
            let aarg2 = source(u32(s.source_alpha.z), texel, constant, in.primary, prev, t0, t1, t2);
            let a0 = rgb_operand(arg0, u32(s.operands_rgb.x));
            let a1 = rgb_operand(arg1, u32(s.operands_rgb.y));
            let a2 = rgb_operand(arg2, u32(s.operands_rgb.z));
            rgb = combine_rgb(u32(s.info.z), a0, a1, a2) * s.source_rgb.w;
            // DOT3_RGBA: the raw dot replaces the alpha-combine entirely.
            if u32(s.info.z) == 34479u {
                alpha = 4.0 * dot(a0 - vec3<f32>(0.5), a1 - vec3<f32>(0.5)) * s.source_alpha.w;
            } else {
                alpha = combine_alpha(u32(s.info.w),
                    alpha_operand(aarg0, u32(s.operands_alpha.x)),
                    alpha_operand(aarg1, u32(s.operands_alpha.y)),
                    alpha_operand(aarg2, u32(s.operands_alpha.z))) * s.source_alpha.w;
            }
        } else if u32(s.info.y) == 8448u { // MODULATE
            rgb = prev.rgb * texel.rgb;
            alpha = prev.a * texel.a;
        } else if u32(s.info.y) == 7681u { // REPLACE
            rgb = texel.rgb;
            alpha = select(texel.a, prev.a, (u32(s.info.x) & 2u) != 0u);
        } else if u32(s.info.y) == 8449u { // DECAL
            rgb = select(mix(prev.rgb, texel.rgb, texel.a), texel.rgb, (u32(s.info.x) & 2u) != 0u);
            alpha = prev.a;
        } else if u32(s.info.y) == 3042u { // BLEND
            rgb = prev.rgb * (vec3<f32>(1.0) - texel.rgb) + constant.rgb * texel.rgb;
            alpha = prev.a * texel.a;
        } else { // ADD (260)
            rgb = prev.rgb + texel.rgb;
            alpha = prev.a * texel.a;
        }
        prev = clamp(vec4<f32>(rgb, alpha), vec4<f32>(0.0), vec4<f32>(1.0));
    }
    // GL alpha test opcode 0..7.
    var keep = true;
    switch u32(d.params.y) {
        case 0u: { keep = false; }
        case 1u: { keep = prev.a < d.params.z; }
        case 2u: { keep = prev.a == d.params.z; }
        case 3u: { keep = prev.a <= d.params.z; }
        case 4u: { keep = prev.a > d.params.z; }
        case 5u: { keep = prev.a != d.params.z; }
        case 6u: { keep = prev.a >= d.params.z; }
        default: {}
    }
    if !keep {
        discard;
    }
    if in.clip.x < d.clip_rect.x || in.clip.y < d.clip_rect.y
        || in.clip.x >= d.clip_rect.z || in.clip.y >= d.clip_rect.w {
        discard;
    }
    return prev;
}

struct FOut { @location(0) color: vec4<f32> }
struct FOutDepth { @location(0) color: vec4<f32>, @builtin(frag_depth) depth: f32 }

@fragment
fn fs_main(in: VOut) -> FOut {
    return FOut(shade(in));
}

// glPolygonOffset: offset = factor * maxDepthSlope + units * r. Positive GL
// offsets push fragments away; our depth is reversed (larger = closer), so the
// captured offset is subtracted. r is larger than GL's 2^-24 step because our
// captured vertices take a different float path than the baked chunk, so the
// coplanar gap is wider — the captured factor/units stay proportional.
@fragment
fn fs_main_offset(in: VOut) -> FOutDepth {
    let d = draws.items[in.instance];
    let offset = d.polygon.x * fwidth(in.clip.z) + d.polygon.y * 3e-5;
    return FOutDepth(shade(in), in.clip.z - offset);
}

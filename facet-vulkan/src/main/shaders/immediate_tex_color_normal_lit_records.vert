#version 450

// Facet - the lit variant of immediate_tex_color_records.vert for POSITION_TEX_COLOR_NORMAL (BH-29): the same
// record, varyings and fragment stage as the unlit form, with the fixed-function lighting the layout's normal
// element makes possible evaluated in the vertex stage. The record is the lit family's 256-byte block - light
// directions (already rotated into model space by the CPU) at 128..207, the light-map coordinate at 208 and the
// fog block at 224/240 - because the recorder attaches the lighting payload to exactly the layouts that carry a
// normal, and a payload-carrying group is only ever drawn by a pipeline that reads this layout.
//
// The eval is the GL fixed-function equation the ITEM family's lit shader performs: the vertex colour doubles
// as the ambient and diffuse material, so lit = ambient + sum_i diffuse_i * max(dot(N, L_i), 0), clamped to
// [0,1] before the light map modulates, as unit 1 does. The current glColor is NOT multiplied in here: this
// family's fragment stage applies the combine / alpha-test rule from v_AlphaColour itself, exactly as the
// unlit form's does, and the vertex colour of a BufferBuilder batch already carries the colour the game set.
struct DrawRecord {
    mat4 u_ProjectionMatrix;   // 0
    vec4 u_TexA;               // 64
    vec4 u_TexB;               // 80
    vec4 u_TexPad;             // 96
    vec4 u_AlphaColour;        // 112: x alpha reference, yzw the current glColor's rgb
    vec4 u_Light0Dir;          // 128
    vec4 u_Light1Dir;          // 144
    vec4 u_Ambient;            // 160
    vec4 u_Diffuse0;           // 176
    vec4 u_Diffuse1;           // 192
    vec4 u_LightCoordPad;      // 208: xy the light-map coordinate, zw the bindless index (unused by this path)
    vec4 u_FogColor;           // 224
    vec4 u_FogParams;          // 240: x density, y start, z end, w mode + 8 * shape
};

layout(std430, set = 1, binding = 0) readonly buffer DrawRecords {
    DrawRecord records[];
};

layout(set = 0, binding = 1) uniform sampler2D u_Lightmap;

layout(location = 0) in vec3 a_Position;
layout(location = 1) in vec2 a_TexCoord;
layout(location = 2) in vec4 a_Color;
layout(location = 3) in vec3 a_Normal;

layout(location = 0) out vec2 v_TexCoord;
layout(location = 1) out vec4 v_Color;
layout(location = 2) out float v_FogDistance;
layout(location = 3) flat out vec4 v_AlphaColour;
layout(location = 4) flat out vec4 v_Matte;
layout(location = 5) flat out vec4 v_FogColour;
layout(location = 6) flat out vec4 v_FogParams;

/**
 * The lit family's eye-space reconstruction, shared with immediate_tex_color_lit_records.vert: the block
 * carries the combined projection (P * MV) and no model view, so the eye position comes from the perspective
 * structure, with P00/P11 riding in the lighting payload's unused .w slots.
 */
float facetFogDistance(vec4 clip, DrawRecord record) {
    float sx = record.u_Light0Dir.w;
    float sy = record.u_Light1Dir.w;
    vec3 eye = (sx != 0.0 && sy != 0.0)
            ? vec3(clip.x / sx, clip.y / sy, -clip.w)
            : vec3(0.0, 0.0, -clip.w);
    int selector = int(record.u_FogParams.w + 0.5);
    return (selector >> 3) == 2 ? abs(eye.z) : length(eye);
}

void main() {
    DrawRecord record = records[gl_InstanceIndex];
    if (record.u_TexB.z > 0.5) {
        v_TexCoord = vec2(record.u_TexA.x * a_TexCoord.x + record.u_TexA.z * a_TexCoord.y + record.u_TexB.x,
                record.u_TexA.y * a_TexCoord.x + record.u_TexA.w * a_TexCoord.y + record.u_TexB.y);
    } else {
        v_TexCoord = a_TexCoord;
    }
    float nLen2 = dot(a_Normal, a_Normal);
    vec3 n = nLen2 > 1e-12 ? a_Normal * inversesqrt(nLen2) : vec3(0.0);
    vec3 lit = record.u_Ambient.rgb
            + record.u_Diffuse0.rgb * max(dot(n, record.u_Light0Dir.xyz), 0.0)
            + record.u_Diffuse1.rgb * max(dot(n, record.u_Light1Dir.xyz), 0.0);
    // The world light level: the same +8 texel-centre bias the ITEM lit shader documents - a raw light
    // coordinate of 0 must land on the centre of the light map's first texel, not on its corner.
    vec3 lightmap = texture(u_Lightmap, (record.u_LightCoordPad.xy + 8.0) / 256.0).rgb;
    v_Color = vec4(clamp(a_Color.rgb * lit, 0.0, 1.0) * lightmap, a_Color.a);
    v_AlphaColour = record.u_AlphaColour;
    // u_TexPad holds the alpha-test selector in y (raw GL enum, 0 disabled) and the combine's displaced
    // reference in z - the unlit form's v_Matte construction, unchanged.
    v_Matte = vec4(record.u_TexPad.y, record.u_TexPad.z, 0.0, 0.0);
    vec4 clip = record.u_ProjectionMatrix * vec4(a_Position, 1.0);
    v_FogDistance = (int(record.u_FogParams.w + 0.5) & 7) == 0 ? 0.0 : facetFogDistance(clip, record);
    v_FogColour = record.u_FogColor;
    v_FogParams = record.u_FogParams;
    gl_Position = clip;
}

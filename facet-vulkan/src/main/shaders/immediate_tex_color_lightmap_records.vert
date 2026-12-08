#version 450

// Facet - the lightmap-only variant of immediate_tex_color_records.vert (ITEM, item 29 (b)).
//
// An ITEM batch the game offered with fixed-function lighting disabled (state[8] == 0) but
// inside a bracket where the light-map unit is enabled - the first-person hand is the case in
// point: EntityRenderer enables the unit around renderHand, and GVCR2's first-person gun
// renderer draws its model there with lighting off. Real GL modulates such a draw by the
// light map on unit 1 and by nothing else: no diffuse eval (lighting is off), but the world
// light level still applies. The plain unlit form samples no light map at all, so the gun
// presented at its raw texture brightness at midnight - full-bright against a black wall
// (leg leg774: barrel texel 59 by day and by night, terrain at ~20).
//
// This variant is the unlit record layout (fog block at 128..207, rows at 160..192) plus the
// light-map coordinate pair at 208 - the slot the unlit writer otherwise spends on the point
// size, which no ITEM batch reads - sampled against the light map bound at set 0 binding 1,
// with no lighting payload and no normal attribute. The fragment stage is the lit family's
// (immediate_tex_color_lit.frag): the varyings below are exactly the ones it reads, with the
// combine constant attenuated by the same light-map sample, as the lit vertex does.
struct DrawRecord {
    mat4 u_ProjectionMatrix;   // 0: projection alone - the model view is baked into the positions
    vec4 u_TexA;               // 64
    vec4 u_TexB;               // 80
    vec4 u_TexPad;             // 96: x the current colour's alpha, y the alpha-test selector, z the combine's displaced reference
    vec4 u_AlphaColour;        // 112: x alpha reference, yzw the current glColor's rgb
    vec4 u_FogColor;           // 128
    vec4 u_FogParams;          // 144: x density, y start, z end, w mode + 8 * shape
    vec4 u_FogRow0;            // 160
    vec4 u_FogRow1;            // 176
    vec4 u_FogRow2;            // 192
    vec4 u_LightCoordPad;      // 208: xy the light-map coordinate, zw the bindless indices (unread here)
    vec4 u_RecordPad2;         // 224: the unit-1 tint (unread here, as in the unlit form's colour path)
    vec4 u_RecordPad3;         // 240
};

layout(std430, set = 1, binding = 0) readonly buffer DrawRecords {
    DrawRecord records[];
};

layout(set = 0, binding = 0) uniform sampler2D u_Texture;
layout(set = 0, binding = 1) uniform sampler2D u_Lightmap;

layout(location = 0) in vec3 a_Position;
layout(location = 1) in vec2 a_TexCoord;
layout(location = 2) in vec4 a_Color;

layout(location = 0) out vec2 v_TexCoord;
layout(location = 1) out vec4 v_Color;
layout(location = 2) out float v_FogDistance;
layout(location = 3) flat out vec4 v_FogColor;
layout(location = 4) flat out vec4 v_FogParams;
// The combine constant attenuated by this draw's light-map sample, as the lit vertex emits:
// vanilla modulates the INTERPOLATE result with the light map on unit 2.
layout(location = 5) flat out vec3 v_CombineColour;

/** The fog coordinate in eye space, the same computation the unlit record form performs. */
float facetFogDistance(in DrawRecord record, vec3 position) {
    vec3 eye = vec3(dot(position, record.u_FogRow0.xyz) + record.u_FogRow0.w,
                    dot(position, record.u_FogRow1.xyz) + record.u_FogRow1.w,
                    dot(position, record.u_FogRow2.xyz) + record.u_FogRow2.w);
    int selector = int(record.u_FogParams.w + 0.5);
    return (selector >> 3) == 2 ? abs(eye.z) : length(eye);
}

void main() {
    DrawRecord record = records[gl_InstanceIndex];
    if (record.u_TexB.z > 0.5) {
        v_TexCoord = vec2(record.u_TexA.x * a_TexCoord.x + record.u_TexA.z * a_TexCoord.y + record.u_TexB.x,
                record.u_TexA.y * a_TexCoord.x + record.u_TexA.z * a_TexCoord.y + record.u_TexB.y);
    } else {
        v_TexCoord = a_TexCoord;
    }
    // The world light level, and the only light term this variant applies: the light map is
    // the 16x16 texture vanilla modulates unit 1 with, and the coordinate is the pair the
    // game set for this draw. The +8 bias is vanilla's unit-1 texture matrix (scale 1/256,
    // translate 8/256), the same conversion the lit and particle families use.
    vec3 lightmap = texture(u_Lightmap, (record.u_LightCoordPad.xy + 8.0) / 256.0).rgb;
    // The current glColor, which fixed-function multiplies into the vertex colour; the
    // combine case is excluded, as in the lit form, because the fragment stage mixes the
    // constant in itself.
    vec4 groupColour = record.u_AlphaColour.x < 0.0 ? vec4(1.0)
            : vec4(record.u_AlphaColour.y, record.u_AlphaColour.z, record.u_AlphaColour.w, record.u_TexPad.x);
    v_Color = vec4(a_Color.rgb * groupColour.rgb * lightmap, a_Color.a * groupColour.a);
    v_CombineColour = record.u_AlphaColour.yzw
            * (record.u_AlphaColour.x < 0.0 ? lightmap : vec3(1.0));
    v_FogDistance = (int(record.u_FogParams.w + 0.5) & 7) == 0 ? 0.0 : facetFogDistance(record, a_Position);
    v_FogColor = record.u_FogColor;
    v_FogParams = record.u_FogParams;
    gl_Position = record.u_ProjectionMatrix * vec4(a_Position, 1.0);
}

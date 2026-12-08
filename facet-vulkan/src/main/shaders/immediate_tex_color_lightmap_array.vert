#version 450

#extension GL_EXT_nonuniform_qualifier : enable

// Facet - the bindless-array form of immediate_tex_color_lightmap_records.vert (ITEM,
// item 29 (b)): an unlit ITEM batch drawn inside a light-map-enabled bracket takes the
// world light level and no diffuse term - see the records form for the seat. The texture
// and the light map both come from the shared BindlessDescriptorArray at set 0, indexed by
// the record (offset 216 the diffuse index, 220 the light-map index), and every fragment
// term arrives as a flat varying, so immediate_tex_color_lit_array.frag - this form's
// fragment - declares no push-constant block at all. The record layout is the unlit one
// (fog at 128..207, rows at 160..192) with the light-map coordinate at 208.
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
    vec4 u_LightCoordPad;      // 208: xy the light-map coordinate, z diffuse index (216), w lightmap index (220)
    vec4 u_RecordPad2;         // 224
    vec4 u_RecordPad3;         // 240
};

layout(std430, set = 1, binding = 0) readonly buffer DrawRecords {
    DrawRecord records[];
};

layout(set = 0, binding = 0) uniform sampler2D u_Textures[];

layout(location = 0) in vec3 a_Position;
layout(location = 1) in vec2 a_TexCoord;
layout(location = 2) in vec4 a_Color;

layout(location = 0) out vec2 v_TexCoord;
layout(location = 1) out vec4 v_Color;
layout(location = 2) out float v_FogDistance;
layout(location = 3) flat out vec4 v_FogColor;
layout(location = 4) flat out vec4 v_FogParams;
layout(location = 5) flat out int v_TextureIndex;
layout(location = 6) flat out vec4 v_AlphaColour;
layout(location = 7) flat out float v_CombineAlphaRef;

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
    v_TextureIndex = floatBitsToInt(record.u_LightCoordPad.z);
    if (record.u_TexB.z > 0.5) {
        v_TexCoord = vec2(record.u_TexA.x * a_TexCoord.x + record.u_TexA.z * a_TexCoord.y + record.u_TexB.x,
                record.u_TexA.y * a_TexCoord.x + record.u_TexA.z * a_TexCoord.y + record.u_TexB.y);
    } else {
        v_TexCoord = a_TexCoord;
    }
    // The world light level, and the only light term this variant applies (see the records
    // form): the light map sampled from the array at the record's own index, at the
    // coordinate pair the game set for this draw, with vanilla's +8 texel-centre bias.
    int lightmapIndex = floatBitsToInt(record.u_LightCoordPad.w);
    vec3 lightmap = texture(u_Textures[nonuniformEXT(lightmapIndex)],
            (record.u_LightCoordPad.xy + 8.0) / 256.0).rgb;
    vec4 groupColour = record.u_AlphaColour.x < 0.0 ? vec4(1.0)
            : vec4(record.u_AlphaColour.y, record.u_AlphaColour.z, record.u_AlphaColour.w, record.u_TexPad.x);
    v_Color = vec4(a_Color.rgb * groupColour.rgb * lightmap, a_Color.a * groupColour.a);
    vec4 clip = record.u_ProjectionMatrix * vec4(a_Position, 1.0);
    v_FogDistance = (int(record.u_FogParams.w + 0.5) & 7) == 0 ? 0.0 : facetFogDistance(record, a_Position);
    v_FogColor = record.u_FogColor;
    v_FogParams = record.u_FogParams;
    // Under a combine (x < 0) yzw is the interpolate constant, attenuated by this draw's
    // light-map sample here, as the lit array form does; outside a combine it is the
    // glColor, already folded into v_Color, and passes through untouched.
    v_AlphaColour = record.u_AlphaColour.x < 0.0
            ? vec4(record.u_AlphaColour.x, record.u_AlphaColour.yzw * lightmap)
            : record.u_AlphaColour;
    v_CombineAlphaRef = record.u_TexPad.z;
    gl_Position = clip;
}

#version 450

// Facet - the narrow-device form of immediate_tex_color_array.vert: the bindless-array records pair as
// drawn on a device whose maxPushConstantsSize is below the 256 the full form's layouts declare (the Vulkan
// guaranteed minimum is 128; a Radeon RX 580 reports exactly that). The record reading is identical, but
// the fragment twin declares no push block at all, so the values it used to read out of the push range (the
// alpha reference and current colour, the alpha-test selector and combine reference, the fog block) travel
// as flat varyings instead - the same set, in the same slots, that immediate_tex_color_records.vert already
// emits for the per-texture pair. The pipeline built on this pair declares no push range and pushes nothing.
//
// The struct mirrors the push layout of immediate_tex_color.vert byte for byte: 0 matrix, 64/80/96 the texture affines
// and pad, 112 the alpha reference and the current colour, 128..207 the fog block. The offset comments are the contract
// with the writer (facet$writeDrawRecord).
struct DrawRecord {
    mat4 u_ProjectionMatrix;   // 0: projection alone - the model view is baked into the positions
    vec4 u_TexA;               // 64
    vec4 u_TexB;               // 80
    vec4 u_TexPad;             // 96
    vec4 u_AlphaColour;        // 112: x alpha reference, yzw the current glColor's rgb
    vec4 u_FogColor;           // 128
    vec4 u_FogParams;          // 144: x density, y start, z end, w mode + 8 * shape
    vec4 u_FogRow0;            // 160
    vec4 u_FogRow1;            // 176
    vec4 u_FogRow2;            // 192
    vec4 u_RecordPad;          // 208: padding to the array's 256-byte stride, which the lit family needs for its
                               // light coordinates (208), the record writer's bindless index (216 - read below as
                               // v_TextureIndex) and its fog block (224/240). The unlit block ends at 208.
    vec4 u_RecordPad2;         // 224
    vec4 u_RecordPad3;         // 240
};

// Set 1, not set 0: set 0 is the texture array this variant samples, and set 1 is the records buffer the
// immediate path already binds per window.
layout(std430, set = 1, binding = 0) readonly buffer DrawRecords {
    DrawRecord records[];
};

layout(location = 0) in vec3 a_Position;
layout(location = 1) in vec2 a_TexCoord;
layout(location = 2) in vec4 a_Color;

layout(location = 0) out vec2 v_TexCoord;
layout(location = 1) out vec4 v_Color;
layout(location = 2) out float v_FogDistance;
layout(location = 3) flat out int v_TextureIndex;
// Per record, not per run: the alpha reference, the current colour, the alpha-test selector and the fog block all vary
// between the groups a run merges, so they travel with the record instead of the run's push constants.
layout(location = 4) flat out vec4 v_AlphaColour;
layout(location = 5) flat out vec4 v_Matte;
layout(location = 6) flat out vec4 v_FogColour;
layout(location = 7) flat out vec4 v_FogParams;

/** The fog coordinate in eye space, the same computation the push-block variant performs. */
float facetFogDistance(in DrawRecord record, vec3 position) {
    vec3 eye = vec3(dot(position, record.u_FogRow0.xyz) + record.u_FogRow0.w,
                    dot(position, record.u_FogRow1.xyz) + record.u_FogRow1.w,
                    dot(position, record.u_FogRow2.xyz) + record.u_FogRow2.w);
    int selector = int(record.u_FogParams.w + 0.5);
    return (selector >> 3) == 2 ? abs(eye.z) : length(eye);
}

void main() {
    DrawRecord record = records[gl_InstanceIndex];
    v_TextureIndex = floatBitsToInt(record.u_RecordPad.z);
    if (record.u_TexB.z > 0.5) {
        v_TexCoord = vec2(record.u_TexA.x * a_TexCoord.x + record.u_TexA.z * a_TexCoord.y + record.u_TexB.x,
                record.u_TexA.y * a_TexCoord.x + record.u_TexA.w * a_TexCoord.y + record.u_TexB.y);
    } else {
        v_TexCoord = a_TexCoord;
    }
    v_Color = record.u_RecordPad3.x > 0.5 ? a_Color * record.u_RecordPad2 : a_Color;
    v_AlphaColour = record.u_AlphaColour;
    // u_TexPad holds the alpha-test selector in y (raw GL enum, 0 disabled) and the combine's displaced reference in z.
    v_Matte = vec4(record.u_TexPad.y, record.u_TexPad.z, 0.0, 0.0);
    v_FogColour = record.u_FogColor;
    v_FogParams = record.u_FogParams;
    v_FogDistance = (int(record.u_FogParams.w + 0.5) & 7) == 0 ? 0.0 : facetFogDistance(record, a_Position);
    gl_Position = record.u_ProjectionMatrix * vec4(a_Position, 1.0);
}

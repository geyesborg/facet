#version 450

// Facet - the bindless-array form of immediate_combine4_records.vert:
// forwards the diffuse index stored at DrawRecord offset 216 (u_RecordPad.z) to
// immediate_combine4_array.frag.

struct DrawRecord {
    mat4 u_ProjectionMatrix;   // 0
    vec4 u_TexA;               // 64: unit-0 texture affine (a, b, c, d)
    vec4 u_TexB;               // 80: (tx, ty, affine enable, combine selector at byte 92)
    vec4 u_TexPad;             // 96: x current colour's alpha
    vec4 u_AlphaColour;        // 112: x alpha reference, yzw current glColor's rgb
    vec4 u_FogColor;           // 128
    vec4 u_FogParams;          // 144: x density, y start, z end, w mode + 8 * shape
    vec4 u_FogRow0;            // 160
    vec4 u_FogRow1;            // 176
    vec4 u_FogRow2;            // 192
    vec4 u_RecordPad;          // 208: z diffuse bindless index (216)
    vec4 u_RecordPad2;         // 224
    vec4 u_RecordPad3;         // 240
};

layout(std430, set = 1, binding = 0) readonly buffer DrawRecords {
    DrawRecord records[];
};

layout(location = 0) in vec3 a_Position;
layout(location = 1) in vec2 a_TexCoord;  // unit 0
layout(location = 3) in vec2 a_TexCoord2; // unit 2
layout(location = 4) in vec2 a_TexCoord3; // unit 3

layout(location = 0) out vec2 v_TexCoord;
layout(location = 1) out vec4 v_Color;
layout(location = 2) out float v_FogDistance;
layout(location = 3) out vec2 v_TexCoord2;
layout(location = 4) out vec2 v_TexCoord3;
layout(location = 5) flat out vec4 v_AlphaColour;
layout(location = 6) flat out float v_Combine;
layout(location = 7) flat out vec4 v_FogColour;
layout(location = 8) flat out vec4 v_FogParams;
layout(location = 9) flat out int v_TextureIndex;
// The alpha reference a combine marker in u_AlphaColour.x displaced: record offset 104 (u_TexPad.z).
layout(location = 10) flat out float v_CombineAlphaRef;
layout(location = 11) flat out float v_AlphaFunc;   // record u_TexPad.y: raw GL alpha-function enum, 0 = disabled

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
    v_TexCoord2 = a_TexCoord2;
    v_TexCoord3 = a_TexCoord3;
    v_Color = record.u_AlphaColour.x < 0.0 ? vec4(1.0)
            : vec4(record.u_AlphaColour.yzw, record.u_TexPad.x);
    v_AlphaColour = record.u_AlphaColour;
    v_CombineAlphaRef = record.u_TexPad.z;
    v_AlphaFunc = record.u_TexPad.y;
    v_Combine = record.u_TexB.w;
    v_FogColour = record.u_FogColor;
    v_FogParams = record.u_FogParams;
    v_FogDistance = (int(record.u_FogParams.w + 0.5) & 7) == 0 ? 0.0 : facetFogDistance(record, a_Position);
    gl_Position = record.u_ProjectionMatrix * vec4(a_Position, 1.0);
}

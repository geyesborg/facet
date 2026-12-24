#version 450

// Facet - the bindless-array form of immediate_texgen_records.vert:
// forwards the diffuse index stored at DrawRecord offset 216 (u_RecordPad.z) to
// immediate_texgen_array.frag.

struct DrawRecord {
    mat4 u_ProjectionMatrix;   // 0
    vec4 u_GenRowS;            // 64
    vec4 u_GenRowT;            // 80
    vec4 u_GenRowQ;            // 96
    vec4 u_AlphaColour;        // 112: x alpha reference, yzw the current glColor's rgb
    vec4 u_FogColor;           // 128
    vec4 u_FogParams;          // 144: x density, y start, z end, w mode + 8 * shape
    vec4 u_FogRow0;            // 160
    vec4 u_FogRow1;            // 176
    vec4 u_FogRow2;            // 192
    vec4 u_RecordPad;          // 208: z diffuse bindless index (216)
    vec4 u_RecordPad2;         // 224
    vec4 u_RecordPad3;         // 240: y alpha-test selector (244), z combine displaced reference (248)
};

layout(std430, set = 1, binding = 0) readonly buffer DrawRecords {
    DrawRecord records[];
};

layout(location = 0) in vec3 a_Position;
layout(location = 2) in vec4 a_Color;

layout(location = 0) out vec3 v_Gen;
layout(location = 1) out vec4 v_Color;
layout(location = 2) out float v_FogDistance;
layout(location = 3) flat out vec4 v_FogColour;
layout(location = 4) flat out vec4 v_FogParams;
layout(location = 5) flat out int v_TextureIndex;
layout(location = 6) flat out vec4 v_AlphaColour;
layout(location = 7) flat out vec2 v_TexGenAlpha;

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
    vec4 position = vec4(a_Position, 1.0);
    v_Gen = vec3(dot(record.u_GenRowS, position), dot(record.u_GenRowT, position),
            dot(record.u_GenRowQ, position));
    v_Color = a_Color;
    v_FogColour = record.u_FogColor;
    v_FogParams = record.u_FogParams;
    v_AlphaColour = record.u_AlphaColour;
    v_TexGenAlpha = record.u_RecordPad3.yz;
    v_FogDistance = (int(record.u_FogParams.w + 0.5) & 7) == 0 ? 0.0 : facetFogDistance(record, a_Position);
    gl_Position = record.u_ProjectionMatrix * position;
}

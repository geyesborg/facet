#version 450

// Facet - the bindless array form of immediate_block_records.vert: reads the diffuse texture
// array index at offset 216 (u_RecordPad6.z) and the lightmap array index at offset 220
// (u_RecordPad6.w), stored as float bits by InstanceDataStore.record(push, texIdx, lmapIdx).

struct DrawRecord {
    mat4 u_ProjectionMatrix;   // 0: projection alone - the model view is baked into the positions
    vec4 u_TexA;               // 64
    vec4 u_TexB;               // 80
    vec4 u_TexPad;             // 96
    vec4 u_AlphaColour;        // 112: x alpha reference, yzw the current glColor's rgb
    vec4 u_RecordPad;          // 128: padding to the array's 256-byte stride
    vec4 u_RecordPad2;         // 144
    vec4 u_RecordPad3;         // 160
    vec4 u_RecordPad4;         // 176
    vec4 u_RecordPad5;         // 192
    vec4 u_RecordPad6;         // 208: z = bindless diffuse index (216), w = bindless lightmap index (220)
    vec4 u_RecordPad7;         // 224
    vec4 u_RecordPad8;         // 240
};

layout(std430, set = 1, binding = 0) readonly buffer DrawRecords {
    DrawRecord records[];
};

layout(location = 0) in vec3 a_Position;
layout(location = 1) in vec4 a_Color;
layout(location = 2) in vec2 a_TexCoord;
layout(location = 3) in uvec2 a_LightCoord;

layout(location = 0) out vec4 v_Color;
layout(location = 1) out vec2 v_TexCoord;
layout(location = 2) out vec2 v_Lightmap;
layout(location = 3) flat out float v_AlphaRef;
layout(location = 4) flat out int v_TextureIndex;
layout(location = 5) flat out int v_LightmapIndex;
layout(location = 6) flat out float v_AlphaFunc;   // raw GL alpha-function enum from u_TexPad.y, 0 = test disabled

void main() {
    DrawRecord record = records[gl_InstanceIndex];
    v_Color = a_Color;
    if (record.u_TexB.z > 0.5) {
        v_TexCoord = vec2(record.u_TexA.x * a_TexCoord.x + record.u_TexA.z * a_TexCoord.y + record.u_TexB.x,
                record.u_TexA.y * a_TexCoord.x + record.u_TexA.w * a_TexCoord.y + record.u_TexB.y);
    } else {
        v_TexCoord = a_TexCoord;
    }
    v_Lightmap = (vec2(a_LightCoord) + 8.0) / 256.0;
    v_AlphaRef = record.u_AlphaColour.x;
    v_AlphaFunc = record.u_TexPad.y;
    v_TextureIndex = floatBitsToInt(record.u_RecordPad6.z);
    v_LightmapIndex = floatBitsToInt(record.u_RecordPad6.w);
    gl_Position = record.u_ProjectionMatrix * vec4(a_Position, 1.0);
}

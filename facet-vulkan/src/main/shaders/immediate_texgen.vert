#version 450

// Facet - POSITION_COLOR geometry drawn while GL texture-coordinate generation is on (NativeTexGen): the end portal
// and end gateway. The S, T and Q rows of (texture matrix * generated coordinate), re-expressed over this group's vertex
// positions, arrive at 64/80/96; the coordinate is projective, so (s, t, q) is interpolated and divided per fragment
// exactly as the fixed pipeline does. Same 208-byte block as the textured family: projection at 0, fog at 128.

layout(push_constant) uniform PushConstants {
    mat4 u_ProjectionMatrix;
    vec4 u_GenRowS;
    vec4 u_GenRowT;
    vec4 u_GenRowQ;
    layout(offset = 112) float u_AlphaRef;
    layout(offset = 116) float u_ColorR;
    layout(offset = 120) float u_ColorG;
    layout(offset = 124) float u_ColorB;
    layout(offset = 128) vec4 u_FogColor;
    layout(offset = 144) vec4 u_FogParams;
    layout(offset = 160) vec4 u_FogRow0;
    layout(offset = 176) vec4 u_FogRow1;
    layout(offset = 192) vec4 u_FogRow2;
    // 244/248: the alpha-test selector and the combine's displaced reference. Their usual slots
    // (100/104) sit inside the texgen rows at 64..111, so this family carries them in the record
    // pad instead; declared here so both stages describe the same block, read by the fragment.
    layout(offset = 244) float u_TexGenAlphaFunc;
    layout(offset = 248) float u_TexGenCombineAlphaRef;
} facet;

layout(location = 0) in vec3 a_Position;
layout(location = 2) in vec4 a_Color;

layout(location = 0) out vec3 v_Gen;
layout(location = 1) out vec4 v_Color;
layout(location = 2) out float v_FogDistance;

float facetFogDistance(vec3 position) {
    vec3 eye = vec3(dot(position, facet.u_FogRow0.xyz) + facet.u_FogRow0.w,
                    dot(position, facet.u_FogRow1.xyz) + facet.u_FogRow1.w,
                    dot(position, facet.u_FogRow2.xyz) + facet.u_FogRow2.w);
    int selector = int(facet.u_FogParams.w + 0.5);
    return (selector >> 3) == 2 ? abs(eye.z) : length(eye);
}

void main() {
    vec4 position = vec4(a_Position, 1.0);
    v_Gen = vec3(dot(facet.u_GenRowS, position), dot(facet.u_GenRowT, position), dot(facet.u_GenRowQ, position));
    v_Color = a_Color;
    v_FogDistance = (int(facet.u_FogParams.w + 0.5) & 7) == 0 ? 0.0 : facetFogDistance(a_Position);
    gl_Position = facet.u_ProjectionMatrix * position;
}

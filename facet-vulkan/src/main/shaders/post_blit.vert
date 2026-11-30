#version 450
// Vanilla post-chain vertex shader (blit.vsh): fullscreen quad, per-pixel uv only.
// Normalized push schema: ProjMat, InSize, OutSize, Time, then the program's extras.
layout(push_constant) uniform Push {
    mat4 ProjMat;       // @0
    vec2 InSize;        // @64
    vec2 OutSize;       // @72
    float Time;         // @80
    // extras (InverseAmount / ColorModulate) are not read by this stage and are left undeclared
} facet;

layout(location = 0) out vec2 texCoord;

void main() {
    vec2 pos = vec2((gl_VertexIndex & 1) == 0 ? 0.0 : facet.OutSize.x,
            gl_VertexIndex < 2 ? facet.OutSize.y : 0.0);
    vec4 outPos = facet.ProjMat * vec4(pos, 0.0, 1.0);
    gl_Position = vec4(outPos.xy, 0.2, 1.0);
    texCoord = pos / facet.OutSize;
    texCoord.y = 1.0 - texCoord.y;
}

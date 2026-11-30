#version 450
// color_convolve.fsh: colour matrix + offset/scale + saturation (creeper/desaturate chains).
// 192 bytes of push (the executor reads the size out of this module's SPIR-V, not from this comment) - the
// executor pushes it only when maxPushConstantsSize allows, and writes it to the set-0 binding 2 buffer when not.
layout(location = 0) in vec2 texCoord;
layout(location = 1) in vec2 oneTexel;
layout(location = 0) out vec4 o_Color;

layout(set = 0, binding = 0) uniform sampler2D DiffuseSampler;

layout(push_constant) uniform Push {
    mat4 ProjMat;   // @0
    vec2 InSize;    // @64
    vec2 OutSize;   // @72
    float Time;     // @80
    vec3 Gray;       // @96
    vec3 RedMatrix;  // @112
    vec3 GreenMatrix;// @128
    vec3 BlueMatrix; // @144
    vec3 Offset;     // @160
    vec3 ColorScale; // @176
    float Saturation;// @188
} facet;

void main() {
    vec4 texel = texture(DiffuseSampler, texCoord);

    float red = dot(texel.rgb, facet.RedMatrix);
    float green = dot(texel.rgb, facet.GreenMatrix);
    float blue = dot(texel.rgb, facet.BlueMatrix);
    vec3 outColor = vec3(red, green, blue);

    outColor = (outColor * facet.ColorScale) + facet.Offset;

    float luma = dot(outColor, facet.Gray);
    vec3 chroma = outColor - luma;
    outColor = (chroma * facet.Saturation) + luma;

    o_Color = vec4(outColor, 1.0);
}

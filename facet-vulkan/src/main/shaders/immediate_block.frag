#version 450

layout(set = 0, binding = 0) uniform sampler2D u_Texture;
layout(set = 0, binding = 1) uniform sampler2D u_Lightmap;


layout(location = 0) in vec4 v_Color;
layout(location = 1) in vec2 v_TexCoord;
layout(location = 2) in vec2 v_Lightmap;

layout(location = 0) out vec4 fragColor;

// The lightmap coordinates arrive as unsigned shorts whose upper 8 bits are the coordinate and whose lower 8 bits
// carry the blend weight, which is how Minecraft packs them. The lightmap image is 16x16 with NEAREST sampling, so
// sampling its centre for each texel reproduces what GL does with the same coordinates.
layout(push_constant) uniform PushConstants {
    mat4 u_ProjectionMatrix;
    // The model view is affine, so only its three rotation/translation columns are passed and the shader rebuilds the
    // fourth. With the alpha reference at 112 the whole block is 116 bytes - inside the 128 Vulkan guarantees (S19) -
    // and it is declared identically in both stages, which is what the driver requires.
    vec4 u_MvColumn0;
    vec4 u_MvColumn1;
    vec4 u_MvColumn2;
    layout(offset = 112) float u_AlphaRef;
    layout(offset = 116) float u_ColorR;
    layout(offset = 120) float u_ColorG;
    layout(offset = 124) float u_ColorB;
} facet;

/**
 * The GL alpha comparison, as immediate_tex_color.frag evaluates it (BH-03): the selector arrives in the spare
 * {@code u_MvColumn2.y} at offset 100 (the slot the vertex stage declares as {@code u_TexPad}) as the raw GL enum, with
 * 0 meaning "the test is disabled" - no GL enum is 0, so a reference of 0 stays distinguishable from a disabled test,
 * which the old {@code u_AlphaRef > 0.0} guard conflated (it implemented GEQUAL alone, whatever glAlphaFunc said).
 */
bool facetAlphaPass(int func, float alpha, float reference) {
    // GL 2.1 4.1.4 + 2.14.9: for an RGBA8 target the alpha test compares quantised integers -
    // both the fragment alpha and the reference are round(clamp(f) * 255) - under every
    // comparison function, matching the FFP generator (#1902). Raw float comparison is off by
    // one quantum at the boundary (ref 0.5 -> qr 128 must pass LEQUAL/EQUAL at qa 128).
    float qa = round(clamp(alpha, 0.0, 1.0) * 255.0);
    float qr = round(clamp(reference, 0.0, 1.0) * 255.0);
    if (func == 0x0200) return false;       // GL_NEVER
    if (func == 0x0201) return qa < qr;     // GL_LESS
    if (func == 0x0202) return qa == qr;    // GL_EQUAL
    if (func == 0x0203) return qa <= qr;    // GL_LEQUAL
    if (func == 0x0204) return qa > qr;     // GL_GREATER
    if (func == 0x0205) return qa != qr;    // GL_NOTEQUAL
    if (func == 0x0206) return qa >= qr;    // GL_GEQUAL
    return true;                                    // GL_ALWAYS
}

void main() {

    vec4 light = texture(u_Lightmap, v_Lightmap);
    vec4 colour = texture(u_Texture, v_TexCoord) * v_Color * light;
    colour.a = texture(u_Texture, v_TexCoord).a * v_Color.a;
    // A negative reference is the combine marker (immediate_tex_color.frag's mix path); this family never draws a
    // combine and the old guard never discarded under a negative reference, so neither does this one.
    if (facet.u_AlphaRef >= 0.0) {
        int alphaFunc = int(facet.u_MvColumn2.y + 0.5);
        if (alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, facet.u_AlphaRef)) {
            discard;
        }
    }
    fragColor = colour;
}

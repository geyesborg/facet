#version 450

#extension GL_EXT_nonuniform_qualifier : enable

// Facet - the bindless-array form of immediate_tex_color_lit.frag (ITEM lit):
// samples from the shared BindlessDescriptorArray at set 0 and reads alpha/combine terms
// from flat varyings so no push-constant block is needed (works on both 128B and 256B devices).
layout(set = 0, binding = 0) uniform sampler2D u_Textures[];

layout(location = 0) in vec2 v_TexCoord;
layout(location = 1) in vec4 v_Color;
layout(location = 2) in float v_FogDistance;
layout(location = 3) flat in vec4 v_FogColor;
layout(location = 4) flat in vec4 v_FogParams;
layout(location = 5) flat in int v_TextureIndex;
layout(location = 6) flat in vec4 v_AlphaColour;
layout(location = 7) flat in float v_CombineAlphaRef;
layout(location = 8) flat in float v_AlphaFunc;   // raw GL alpha-function enum, 0 = test disabled
layout(location = 0) out vec4 fragColor;

float facetFogAmount(float distance) {
    int mode = int(v_FogParams.w + 0.5) & 7;
    if (mode == 0) {
        return 0.0;
    }
    float weight;
    if (mode == 1) {        // GL_EXP2
        float scaled = distance * v_FogParams.x;
        weight = clamp(exp(-(scaled * scaled)), 0.0, 1.0);
    } else if (mode == 2) { // GL_EXP
        weight = clamp(exp(-(distance * v_FogParams.x)), 0.0, 1.0);
    } else {                // GL_LINEAR
        float span = max(v_FogParams.z - v_FogParams.y, 0.000001);
        weight = clamp((v_FogParams.z - distance) / span, 0.0, 1.0);
    }
    return (1.0 - weight) * v_FogColor.a;
}

/**
 * The GL alpha comparison, as immediate_tex_color.frag evaluates it (BH-03): the selector is the raw GL enum
 * (0 = test disabled, so a reference of 0 stays distinguishable from a disabled test). This family used to
 * hard-code {@code colour.a < reference} - GEQUAL - whatever function the game set.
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
    vec4 colour = texture(u_Textures[nonuniformEXT(v_TextureIndex)], v_TexCoord) * v_Color;
    if (v_AlphaColour.x < 0.0) {
        if (v_CombineAlphaRef > 0.0 && colour.a <= v_CombineAlphaRef) {
            discard;
        }
        colour.rgb = mix(colour.rgb, v_AlphaColour.yzw, -v_AlphaColour.x);
    } else {
        int alphaFunc = int(v_AlphaFunc + 0.5);
        if (alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, v_AlphaColour.x)) {
            discard;
        }
    }
    float fog = facetFogAmount(v_FogDistance);
    if (fog > 0.0) {
        colour.rgb = mix(colour.rgb, v_FogColor.rgb, fog);
    }
    fragColor = colour;
}

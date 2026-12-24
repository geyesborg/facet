#version 450

// Facet - the texgen family's fragment stage: the projective coordinate is divided here, then the fixed-function
// modulate (texture * vertex colour), the alpha test / combine and fog, as in immediate_tex_color.frag. Vanilla's
// texgen users draw with the alpha test off, but the test and the combine are the game's state, not vanilla's
// habit: the selector and the combine's displaced reference ride the record pad at 244/248 because their usual
// slots (100/104) are inside the texgen rows.

layout(set = 0, binding = 0) uniform sampler2D u_Texture;

layout(location = 0) in vec3 v_Gen;
layout(location = 1) in vec4 v_Color;
layout(location = 2) in float v_FogDistance;
layout(location = 0) out vec4 fragColor;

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
    layout(offset = 244) float u_TexGenAlphaFunc;       // raw GL enum, 0 = test disabled
    layout(offset = 248) float u_TexGenCombineAlphaRef; // reference a combine marker at 112 displaced
} facet;

float facetFogAmount(float distance) {
    int mode = int(facet.u_FogParams.w + 0.5) & 7;
    if (mode == 0) {
        return 0.0;
    }
    float weight;
    if (mode == 1) {
        float scaled = distance * facet.u_FogParams.x;
        weight = clamp(exp(-(scaled * scaled)), 0.0, 1.0);
    } else if (mode == 2) {
        weight = clamp(exp(-(distance * facet.u_FogParams.x)), 0.0, 1.0);
    } else {
        float span = max(facet.u_FogParams.z - facet.u_FogParams.y, 0.000001);
        weight = clamp((facet.u_FogParams.z - distance) / span, 0.0, 1.0);
    }
    return (1.0 - weight) * facet.u_FogColor.a;
}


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
    vec2 uv = v_Gen.xy / v_Gen.z;
    vec4 colour = texture(u_Texture, uv) * v_Color;
    if (facet.u_AlphaRef < 0.0) {
        // The alpha test still applies under the combine (GREATER, on the alpha computed above): the reference the
        // combine displaced from 112 travels at 248. The same branch in immediate_tex_color.frag.
        if (facet.u_TexGenCombineAlphaRef > 0.0 && colour.a <= facet.u_TexGenCombineAlphaRef) {
            discard;
        }
        // The GL_COMBINE interpolate: the constant sits in the colour slots and its alpha is the mix factor.
        colour.rgb = mix(colour.rgb, vec3(facet.u_ColorR, facet.u_ColorG, facet.u_ColorB), -facet.u_AlphaRef);
    } else {
        // The game's own comparison: 0 is a disabled test, so a reference of 0 is not conflated with one.
        int alphaFunc = int(facet.u_TexGenAlphaFunc + 0.5);
        if (alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, facet.u_AlphaRef)) {
            discard;
        }
    }
    colour.rgb = mix(colour.rgb, facet.u_FogColor.rgb, facetFogAmount(v_FogDistance));
    fragColor = colour;
}

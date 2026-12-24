#version 450

// Facet - the record-reading form of immediate_texgen.frag (Stage 5 stage 6): the
// projective coordinate is divided here, then the fixed-function modulate (texture * vertex
// colour), the alpha test / combine and fog, as in immediate_tex_color.frag. The fog block
// and the alpha pair arrive per record through the vertex stage's flat outputs; the selector
// and displaced combine reference ride the record pad at 244/248 (their usual slots, 100/104,
// are inside GenRowQ). Vanilla's texgen users draw with the test off, so selector 0 is the
// common case and discards nothing.

layout(set = 0, binding = 0) uniform sampler2D u_Texture;

layout(location = 0) in vec3 v_Gen;
layout(location = 1) in vec4 v_Color;
layout(location = 2) in float v_FogDistance;
layout(location = 3) flat in vec4 v_FogColour;
layout(location = 4) flat in vec4 v_FogParams;
layout(location = 5) flat in vec4 v_AlphaColour;   // x alpha reference (negative = combine), yzw current colour
layout(location = 6) flat in vec2 v_TexGenAlpha;   // x alpha-test selector, y combine displaced reference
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
    return (1.0 - weight) * v_FogColour.a;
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
    if (v_AlphaColour.x < 0.0) {
        // The alpha test still applies under the combine (GREATER): the displaced reference
        // arrives in v_TexGenAlpha.y (record pad 248; its usual slot is inside GenRowQ).
        if (v_TexGenAlpha.y > 0.0 && colour.a <= v_TexGenAlpha.y) {
            discard;
        }
        // The GL_COMBINE interpolate: the constant sits in the colour slots, its alpha the mix factor.
        colour.rgb = mix(colour.rgb, v_AlphaColour.yzw, -v_AlphaColour.x);
    } else {
        int alphaFunc = int(v_TexGenAlpha.x + 0.5);
        if (alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, v_AlphaColour.x)) {
            discard;
        }
    }
    colour.rgb = mix(colour.rgb, v_FogColour.rgb, facetFogAmount(v_FogDistance));
    fragColor = colour;
}

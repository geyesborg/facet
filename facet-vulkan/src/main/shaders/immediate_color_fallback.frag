#version 450

// Facet - the narrow-device form of immediate_color.frag: the same fixed-function fog and alpha test, with
// the inputs arriving as the vertex stage's flat varyings rather than from a push block this device cannot
// host (its layouts declare up to 256 bytes; the guaranteed minimum is 128). The computation is unchanged:
// the alpha reference is the record's alpha/colour x, the fog colour and params are the record's own, exactly
// the bytes the push form's fragment stage read at offsets 112/128/144.

layout(location = 0) in vec4 v_Color;
layout(location = 1) in float v_FogDistance;
layout(location = 2) flat in vec4 v_AlphaColour;   // x alpha reference, yzw the current glColor's rgb
layout(location = 3) flat in vec4 v_FogColour;
layout(location = 4) flat in vec4 v_FogParams;
layout(location = 5) flat in float v_AlphaFunc;    // the record's u_MvColumn2.y: the push form's offset 100
layout(location = 0) out vec4 fragColor;

/** How much fog this fragment gets: 0 for none, 1 for the fog colour entirely. Mode 0 is "fog off for this batch". */
float facetFogAmount(float distance) {
    int mode = int(v_FogParams.w + 0.5) & 7;
    if (mode == 0) {
        return 0.0;
    }
    float weight;
    if (mode == 1) {        // GL_EXP2: exp(-(density * d)^2), base e - the terrain block's sodium fog uses base 2 here
        float scaled = distance * v_FogParams.x;
        weight = clamp(exp(-(scaled * scaled)), 0.0, 1.0);
    } else if (mode == 2) { // GL_EXP: exp(-density * d)
        weight = clamp(exp(-(distance * v_FogParams.x)), 0.0, 1.0);
    } else {                // GL_LINEAR
        float span = max(v_FogParams.z - v_FogParams.y, 0.000001);
        weight = clamp((v_FogParams.z - distance) / span, 0.0, 1.0);
    }
    return (1.0 - weight) * v_FogColour.a;
}

/**
 * BH-03: the GL alpha comparison, as immediate_color.frag evaluates it. The selector is the raw GL enum, with 0 meaning
 * "the test is disabled".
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
    vec4 colour = v_Color;
    // A negative reference still skips the test, as in the push form.
    int alphaFunc = int(v_AlphaFunc + 0.5);
    if (v_AlphaColour.x >= 0.0 && alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, v_AlphaColour.x)) {
        discard;
    }
    colour.rgb = mix(colour.rgb, v_FogColour.rgb, facetFogAmount(v_FogDistance));
    fragColor = colour;
}

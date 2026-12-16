#version 450
// Record-reading form of immediate_position.frag.
layout(location = 0) in vec4 v_Color;
layout(location = 1) in float v_FogDistance;
layout(location = 2) flat in vec4 v_Matte;
layout(location = 3) flat in vec4 v_FogColour;
layout(location = 4) flat in vec4 v_FogParams;
layout(location = 5) flat in float v_AlphaFunc;    // the record's u_TexPad.y: the push form's offset 100
layout(location = 0) out vec4 o_Color;
float facetFogAmount(float distance) {
    int mode = int(v_FogParams.w + 0.5) & 7;
    if (mode == 0) { return 0.0; }
    float weight;
    if (mode == 1) { float s = distance * v_FogParams.x; weight = clamp(exp(-(s * s)), 0.0, 1.0); }
    else if (mode == 2) { weight = clamp(exp(-(distance * v_FogParams.x)), 0.0, 1.0); }
    else { float span = max(v_FogParams.z - v_FogParams.y, 0.000001);
           weight = clamp((v_FogParams.z - distance) / span, 0.0, 1.0); }
    return (1.0 - weight) * v_FogColour.a;
}
/**
 * BH-03: the GL alpha comparison, so the fragment stops implementing GEQUAL alone. The selector arrives in the record's
 * spare {@code u_TexPad.y} (offset 100) as the raw GL enum, with 0 meaning "the test is disabled" - no GL enum is 0, so a
 * reference of 0 stays distinguishable from a disabled test, which the old unguarded {@code alpha < ref} ignored.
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
    // A negative reference is the textured families' combine marker; no POSITION group carries a combine, and the old
    // test never discarded on one, so a negative reference still skips the test here.
    int alphaFunc = int(v_AlphaFunc + 0.5);
    if (v_Matte.x >= 0.0 && alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, v_Matte.x)) { discard; }
    colour.rgb = mix(colour.rgb, v_FogColour.rgb, facetFogAmount(v_FogDistance));
    o_Color = colour;
}

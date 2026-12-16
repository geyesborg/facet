#version 450

// Facet - immediate-mode POSITION geometry, fragment stage (the sky dome, the stars, the horizon plane).
//
// The fixed-function fog is applied here, after the alpha test, exactly where OpenGL applies it: the fog coordinate
// arrives interpolated from the vertex stage and the mode decides the fragment's weight. GL's own formulas, not
// approximations of them:
//   LINEAR  f = (end - d) / (end - start), clamped to 0..1
//   EXP     f = exp(-density * d)
//   EXP2    f = exp(-(density * d)^2)
// f is the fragment's own weight; the blended colour is mix(fragment, fogColour, 1 - f). The fragment's alpha is not
// touched, which is also what the fixed pipeline does.
//
// This is what makes the sky a sky: the dome is a flat grid at y = +16 (RenderGlobal.renderSky), and with the fog the
// part seen overhead is 16 units away and almost unfogged while the part at the horizon is hundreds of units away and
// therefore the fog colour. Without it the whole plane is one flat colour.

layout(location = 0) in vec4 v_Color;
layout(location = 1) in float v_FogDistance;

layout(push_constant) uniform PushConstants {
    mat4 u_ProjectionMatrix;
    vec4 u_MvColumn0;   // 64, dead
    vec4 u_MvColumn1;   // 80, dead
    // 96: the current colour's alpha, which the vertex stage has already put into v_Color.a. Declared here so both
    // stages describe the same block; this stage reads the interpolated value, not the slot.
    layout(offset = 96) float u_ColorA;
    // 100: the alpha comparison function as the raw GL enum, 0 = test disabled (see facetAlphaPass). The push writer
    // puts it there for every group; the vertex stage does not declare it.
    layout(offset = 100) float u_AlphaFunc;
    layout(offset = 112) float u_AlphaRef;
    layout(offset = 116) float u_ColorR;
    layout(offset = 120) float u_ColorG;
    layout(offset = 124) float u_ColorB;

    // ---- fixed-function fog, appended after the original 128 bytes (declared identically in the vertex stage) ----
    layout(offset = 128) vec4 u_FogColor;   // rgb = GL_FOG_COLOR, a = blend weight (1.0 in vanilla)
    layout(offset = 144) vec4 u_FogParams;  // x density, y start, z end, w = mode + 8 * shape
    layout(offset = 160) vec4 u_FogRow0;
    layout(offset = 176) vec4 u_FogRow1;
    layout(offset = 192) vec4 u_FogRow2;
} facet;

layout(location = 0) out vec4 o_Color;

/** How much fog this fragment gets: 0 for none, 1 for the fog colour entirely. Mode 0 is "fog off for this batch". */
float facetFogAmount(float distance) {
    int mode = int(facet.u_FogParams.w + 0.5) & 7;
    if (mode == 0) {
        return 0.0;
    }
    float weight;
    if (mode == 1) {        // GL_EXP2: exp(-(density * d)^2), base e - the terrain block's sodium fog uses base 2 here
        float scaled = distance * facet.u_FogParams.x;
        weight = clamp(exp(-(scaled * scaled)), 0.0, 1.0);
    } else if (mode == 2) { // GL_EXP: exp(-density * d)
        weight = clamp(exp(-(distance * facet.u_FogParams.x)), 0.0, 1.0);
    } else {                // GL_LINEAR
        float span = max(facet.u_FogParams.z - facet.u_FogParams.y, 0.000001);
        weight = clamp((facet.u_FogParams.z - distance) / span, 0.0, 1.0);
    }
    return (1.0 - weight) * facet.u_FogColor.a;
}

/**
 * BH-03: the GL alpha comparison, so the fragment stops implementing GEQUAL alone. The selector arrives in the spare
 * {@code u_AlphaFunc} at offset 100 as the raw GL enum, with 0 meaning "the test is disabled" - no GL enum is 0, so a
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
    // test never discarded on one (alpha < negative is false), so a negative reference still skips the test here.
    int alphaFunc = int(facet.u_AlphaFunc + 0.5);
    if (facet.u_AlphaRef >= 0.0 && alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, facet.u_AlphaRef)) {
        discard;
    }
    colour.rgb = mix(colour.rgb, facet.u_FogColor.rgb, facetFogAmount(v_FogDistance));
    o_Color = colour;
}

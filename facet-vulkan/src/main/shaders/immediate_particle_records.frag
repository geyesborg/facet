#version 450

// Facet - the record-reading variant of immediate_particle.frag: the same evaluation the push variant
// performs - texture times vertex colour times the light map sample, the alpha product taken from the
// texture and the vertex colour alone, and the alpha-reference discard - with the reference arriving per
// record through the vertex stage's flat varying instead of the push block. No fog, no combine: the push
// variant applied neither, and this stage must not start.

layout(set = 0, binding = 0) uniform sampler2D u_Texture;
layout(set = 0, binding = 1) uniform sampler2D u_Lightmap;

layout(location = 0) in vec2 v_TexCoord;
layout(location = 1) in vec4 v_Color;
layout(location = 2) in vec2 v_Lightmap;
layout(location = 3) flat in float v_AlphaRef;
layout(location = 4) flat in float v_AlphaFunc;   // raw GL alpha-function enum, 0 = test disabled
layout(location = 0) out vec4 fragColor;

/**
 * The GL alpha comparison, as immediate_tex_color.frag evaluates it (BH-03): the selector is the raw GL enum
 * forwarded from the record's u_TexPad.y (offset 100), with 0 meaning "the test is disabled" - no GL enum is 0,
 * so a reference of 0 stays distinguishable from a disabled test, which the old {@code v_AlphaRef > 0.0} guard
 * conflated (it implemented GEQUAL alone, whatever glAlphaFunc said).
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
    vec4 textureColour = texture(u_Texture, v_TexCoord);
    vec4 colour = textureColour * v_Color * texture(u_Lightmap, v_Lightmap);
    colour.a = textureColour.a * v_Color.a;
    int alphaFunc = int(v_AlphaFunc + 0.5);
    if (alphaFunc != 0 && !facetAlphaPass(alphaFunc, colour.a, v_AlphaRef)) {
        discard;
    }
    fragColor = colour;
}

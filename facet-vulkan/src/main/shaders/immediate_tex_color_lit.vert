#version 450

// Facet - the lit variant of immediate_tex_color.vert: POSITION_TEX_COLOR vertices plus the fixed-function
// lighting the ITEM format carries. The normal the trailing element of every vertex already holds becomes a real
// attribute, and the push block's extension carries the light directions (already rotated into model space by the
// CPU, where the modelview inverse was available), the scene ambient and each light's diffuse.
//
// The eval is the GL fixed-function equation with colour-material on: vertex colour doubles as the ambient and
// diffuse material, so lit = colour * (ambient + sum_i diffuse_i * max(dot(N, L_i), 0)). Flat shading needs no
// special casing - vanilla sets one normal per quad, so every vertex of a quad evaluates identically.

layout(push_constant) uniform PushConstants {
    mat4 u_ProjectionMatrix;
    vec4 u_TexA;
    vec4 u_TexB;
    // x: the current glColor's alpha - the CPU writes it into every group's slot 96, the other pipelines' u_ColorA.
    // y: the alpha-func selector (GL enum as float, 0 = disabled). z/w: unused pad.
    vec4 u_TexPad;
    layout(offset = 112) float u_AlphaRef;
    layout(offset = 116) float u_ColorR;
    layout(offset = 120) float u_ColorG;
    layout(offset = 124) float u_ColorB;
    layout(offset = 128) vec4 u_Light0Dir; // xyz model space
    layout(offset = 144) vec4 u_Light1Dir;
    layout(offset = 160) vec4 u_Ambient;
    layout(offset = 176) vec4 u_Diffuse0;
    layout(offset = 192) vec4 u_Diffuse1;
    // The world light level: the light-map coordinate pair the game set for this draw with
    // OpenGlHelper.setLightmapTextureCoords, captured per draw by LightmapCoordsMixin. Vanilla applies it on texture
    // unit 1 through the fixed-function texture matrix, whose scale is 1/256, so the sample is u_LightCoord / 256.
    layout(offset = 208) vec2 u_LightCoord;

    // The fixed-function fog, at 224: the same two vec4 the shared immediate_tex_color block puts at 128/144, moved
    // past the lighting payload because 128..215 is the lighting. Declaring it is what ends this family's exemption
    // from fog: every lit batch - entities, TESRs, the held item, dropped items - was drawn unfogged, so a mob in
    // water, in the Nether or under the blindness effect stayed crisp while the terrain around it dissolved into the
    // fog colour. 216..223 stays free: the record-reading path writes its bindless texture index there. The block ends
    // at 256, which is the range the pipeline declares. Only this stage reads the fog: the weight is computed here from
    // the interpolated distance and handed to the fragment stage as the flat pair below, so the record-reading variant
    // reads its own record's fog instead of a run-wide push block.
    layout(offset = 224) vec4 u_FogColor;   // rgb = GL_FOG_COLOR, a = blend weight (1.0 in vanilla)
    layout(offset = 240) vec4 u_FogParams;  // x density, y start, z end, w = mode + 8 * shape
} facet;

layout(set = 0, binding = 0) uniform sampler2D u_Texture;
layout(set = 0, binding = 1) uniform sampler2D u_Lightmap;

// view, so the matrix here is lightWorld * inverse(modelView) and needs no further transform. Binding 3 is the map.

layout(location = 0) in vec3 a_Position;
layout(location = 1) in vec2 a_TexCoord;
layout(location = 2) in vec4 a_Color;
layout(location = 3) in vec3 a_Normal;

layout(location = 0) out vec2 v_TexCoord;
layout(location = 1) out vec4 v_Color;
layout(location = 2) out float v_FogDistance;
// Constant over the draw, so flat: the fragment stage evaluates the fog curve from the interpolated distance exactly
// where GL does, without the params having to travel through the push block (which the record-reading variant does not
// have per draw).
layout(location = 3) flat out vec4 v_FogColor;
layout(location = 4) flat out vec4 v_FogParams;
// The combine constant (the colour slots under a negative alpha reference), already attenuated by this
// draw's light-map sample. Vanilla's combine INTERPOLATE sits on unit 1 and unit 2 modulates the whole
// result with the light map, so the constant takes the light level as well; the push slots themselves
// cannot be rewritten from this stage, so the attenuated value travels as a varying and the fragment
// stage mixes with it instead of the raw slots.
layout(location = 5) flat out vec3 v_CombineColour;

/**
 * The fog coordinate in eye space, reconstructed without a model-view matrix.
 * <p>
 * This family's push block carries the *combined* projection (P * MV) at 0 and no model-view: the lighting payload
 * spends 128..215 and the model-view's three columns are the texture affine's slots. For the perspective projection
 * the world draws with, the combined matrix still answers the eye position exactly:
 * {@code clip.x = P00 * eye.x}, {@code clip.y = P11 * eye.y} and {@code clip.w = -eye.z} (P's fourth row is
 * {@code (0,0,-1,0)}), so the two projection scales are all that is missing. They ride in the lighting payload's
 * unused {@code .w} components - {@code u_Light0Dir.w = P00}, {@code u_Light1Dir.w = P11} - which the CPU writes and
 * the lighting eval never reads. A zero scale means the projection is not the perspective one (an orthographic GUI
 * projection, where fog is off anyway): the distance then falls back to the eye depth, which is still exact.
 */
float facetFogDistance(vec4 clip) {
    float sx = facet.u_Light0Dir.w;
    float sy = facet.u_Light1Dir.w;
    vec3 eye = (sx != 0.0 && sy != 0.0)
            ? vec3(clip.x / sx, clip.y / sy, -clip.w)
            : vec3(0.0, 0.0, -clip.w);
    int selector = int(facet.u_FogParams.w + 0.5);
    return (selector >> 3) == 2 ? abs(eye.z) : length(eye);
}

void main() {
    if (facet.u_TexB.z > 0.5) {
        v_TexCoord = vec2(facet.u_TexA.x * a_TexCoord.x + facet.u_TexA.z * a_TexCoord.y + facet.u_TexB.x,
                facet.u_TexA.y * a_TexCoord.x + facet.u_TexA.w * a_TexCoord.y + facet.u_TexB.y);
    } else {
        v_TexCoord = a_TexCoord;
    }
    float nLen2 = dot(a_Normal, a_Normal);
    vec3 n = nLen2 > 1e-12 ? a_Normal * inversesqrt(nLen2) : vec3(0.0);
    vec3 lit = facet.u_Ambient.rgb
            + facet.u_Diffuse0.rgb * max(dot(n, facet.u_Light0Dir.xyz), 0.0)
            + facet.u_Diffuse1.rgb * max(dot(n, facet.u_Light1Dir.xyz), 0.0);
    // The world light level, the term that makes an entity dark at night: the light map is the 16x16 texture vanilla
    // modulates unit 1 with, and the coordinate is the pair the game set for this entity. Everything else here is the
    // fixed-function lighting, which is a function of the normal and the light directions and so is identical at noon
    // and at midnight - which is why the batch stayed bright without this line.
    // The same conversion the particle family uses, and the one vanilla's unit-1 texture matrix performs
    // (scale 1/256, translate 8/256): a raw light coordinate of 0 must land on the centre of the light map's first
    // texel (0.5/16 = 8/256), not on its corner. Dividing without the +8 bias sampled half a texel off, which on a
    // 16x16 light map is the neighbouring texel at the boundaries.
    vec3 lightmap = texture(u_Lightmap, (facet.u_LightCoord + 8.0) / 256.0).rgb;
    // The current glColor, which fixed-function multiplies into the vertex colour: the hurt flash's red
    // (glColor(1,0,0,0.3)) and the slime gel's translucent white (glColor(1,1,1,0.25)) both arrive this way, and a
    // drop leaves the gel opaque white and the flash invisible - the two operator reports this line exists for. The
    // combine case is excluded: under a negative alpha reference the colour slots carry the combine constant, which
    // the fragment stage mixes in itself, and multiplying it in here would tint twice.
    vec4 groupColour = facet.u_AlphaRef < 0.0 ? vec4(1.0)
            : vec4(facet.u_ColorR, facet.u_ColorG, facet.u_ColorB, facet.u_TexPad.x);
    // GL clamps the lit primary colour to [0,1] before the texture stages: material * (ambient + both diffuse terms)
    // exceeds 1 on a face both lights reach (0.4 + 0.6 + 0.6 at most), and unclamped it drew the first-person arm
    // x1.16 brighter than Celeritas. The light map modulates after the clamp, as unit 1 does.
    v_Color = vec4(clamp(a_Color.rgb * groupColour.rgb * lit, 0.0, 1.0) * lightmap, a_Color.a * groupColour.a);
    // Under a combine the colour slots hold the interpolate constant, not a glColor: attenuate it by the
    // same light-map sample v_Color just took, so the fragment mix matches vanilla's unit order. Outside
    // a combine the varying is never read and carries the raw slots.
    v_CombineColour = vec3(facet.u_ColorR, facet.u_ColorG, facet.u_ColorB)
            * (facet.u_AlphaRef < 0.0 ? lightmap : vec3(1.0));
    vec4 clip = facet.u_ProjectionMatrix * vec4(a_Position, 1.0);
    // A batch offered while the game had fog off carries selector 0, and then no distance is evaluated at all: the
    // GUI and every orthographic lit draw pay one integer test, not three dot products per vertex.
    v_FogDistance = (int(facet.u_FogParams.w + 0.5) & 7) == 0 ? 0.0 : facetFogDistance(clip);
    v_FogColor = facet.u_FogColor;
    v_FogParams = facet.u_FogParams;
    gl_Position = clip;
}

/*
 * Built-in shader pack engine for Celtium (LGPL-3.0).
 * Native GLSL AST transformer for Celtium's terrain vertex-pulling ABI (Method A,
 * diagnosis T0-2): the transformed vertex shader reads the 16 B PackedAxisQuad /
 * 84 B GeneralQuad streams and the auxiliary columns from Lane 1's resident slabs
 * through the storage-buffer fetch declared by {@link CeltiumTerrainFetch}, instead of
 * receiving vertices through binding-0 attributes no Lane 1 draw ever binds.
 */
package org.soutalab.celtium.shader.transform;

import org.soutalab.celtium.core.shader.TerrainVertexRequirements;
import org.soutalab.celtium.shader.transform.parameter.CeltiumTerrainParameters;
import org.soutalab.celtium.shader.transform.parameter.Parameters;
import org.taumc.glsl.Transformer;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

public final class CeltiumTerrainTransformer {

    private static final Pattern MC_ENTITY_PATTERN = Pattern.compile("\\bmc_Entity\\b");
    private static final Pattern NORMAL_PATTERN = Pattern.compile("\\b(?:gl_Normal|vaNormal|iris_Normal)\\b");
    private static final Pattern TANGENT_PATTERN = Pattern.compile("\\bat_tangent\\b");
    private static final Pattern MID_TEX_PATTERN = Pattern.compile("\\b(?:mc_midTexCoord|gl_MultiTexCoord3)\\b");

    private CeltiumTerrainTransformer() {
    }

    /**
     * Inspects a terrain vertex shader source (post-preprocessing) to determine which optional
     * per-vertex attributes the pack reads, driving Celtium's auxiliary-column generation (gap G-5).
     */
    public static TerrainVertexRequirements detectVertexRequirements(String vertexSource) {
        if (vertexSource == null || vertexSource.isEmpty()) {
            return TerrainVertexRequirements.NONE;
        }
        boolean mcEntity = MC_ENTITY_PATTERN.matcher(vertexSource).find();
        boolean normal = NORMAL_PATTERN.matcher(vertexSource).find();
        boolean tangent = TANGENT_PATTERN.matcher(vertexSource).find();
        boolean midTexCoord = MID_TEX_PATTERN.matcher(vertexSource).find();
        return new TerrainVertexRequirements(mcEntity, normal, tangent, midTexCoord);
    }

    /**
     * Header prepended ahead of terrain vertex shaders: the Method A fetch declarations
     * (storage buffers, fetched-value globals, fetch functions) of
     * {@link CeltiumTerrainFetch} for the axis quad stream.
     */
    public static String terrainVertexHeader() {
        return terrainVertexHeader(false);
    }

    /**
     * Header prepended ahead of terrain vertex shaders, for one quad stream: the fetch
     * form of {@link CeltiumTerrainFetch#headerGlsl(boolean)}. The fetched values
     * ({@code celtium_Position} and friends) are plain globals the fetch assigns at the
     * head of {@code main} - never vertex attributes, because no Lane 1 draw binds a
     * vertex buffer.
     */
    public static String terrainVertexHeader(boolean generalStream) {
        return CeltiumTerrainFetch.headerGlsl(generalStream);
    }

    /** The quad stream a parameter set targets; AXIS for anything not terrain-shaped. */
    public static boolean generalStream(Parameters parameters) {
        return parameters instanceof CeltiumTerrainParameters terrain
                && terrain.stream() == CeltiumTerrainParameters.Stream.GENERAL;
    }

    public static void transform(Transformer transformer, Parameters parameters, int glslVersion) {
        CommonTransformer.transform(transformer, parameters, true, glslVersion);

        switch (parameters.type) {
            case FRAGMENT -> transformFragment(transformer, parameters);
            case GEOMETRY -> transformGeometry(transformer, parameters);
            case VERTEX -> transformVertex(transformer, parameters);
            default -> throw new IllegalStateException(
                    "Unexpected Celtium terrain patching shader type: " + parameters.type);
        }
    }

    public static void transformVertex(Transformer transformer, Parameters parameters) {
        transformer.injectVariable("vec4 iris_LightTexCoord;");
        transformer.injectFunction(
                "vec4 iris_ftransform() { return gl_ModelViewProjectionMatrix * celtium_getVertexPosition(); }");
        transformer.injectFunction(
                "vec4 celtium_getVertexPosition() { return vec4(celtium_Position + celtium_RegionOffset, 1.0); }");
        transformer.injectFunction(
                "void celtium_terrain_init() { celtium_fetchTerrain(); "
                        + "iris_LightTexCoord = vec4(vec2(celtium_LightCoord), 0.0, 1.0); }");
        transformer.prependMain("celtium_terrain_init();");
        transformShared(transformer, parameters);

        transformer.replaceExpression(
                "vec4(worldpos, 0.0)",
                "iris_ProjectionMatrix * gbufferModelView * vec4(worldpos, 1.0)");

        // The modern Iris attribute names read the same fetched values; a pack's own
        // declarations of them are removed first, so no vertex input survives the
        // transform (the fetch header declares the targets as plain globals).
        mapFetchedAttribute(transformer, "vaPosition", "celtium_Position");
        mapFetchedAttribute(transformer, "vaColor", "celtium_Color");
        mapFetchedAttribute(transformer, "vaUV0", "celtium_TexCoord");
        mapFetchedAttribute(transformer, "vaUV2", "iris_LightTexCoord");
        mapFetchedAttribute(transformer, "vaNormal", "celtium_Normal");
        mapFetchedAttribute(transformer, "iris_Normal", "celtium_Normal");

        Map<String, String> vertexReplacements = new HashMap<>();
        vertexReplacements.put("gl_Vertex", "celtium_getVertexPosition()");
        vertexReplacements.put("gl_MultiTexCoord0", "vec4(celtium_TexCoord, 0.0, 1.0)");
        vertexReplacements.put("gl_MultiTexCoord1", "iris_LightTexCoord");
        vertexReplacements.put("gl_MultiTexCoord2", "iris_LightTexCoord");
        vertexReplacements.forEach(transformer::replaceExpression);

        // chunkOffset is the pack's name for the section's camera-relative origin: the
        // fetch computes it into celtium_RegionOffset (a plain global, not a uniform -
        // the value is per section, derived in-shader from the descriptor and the pack
        // uniform block's cameraPosition, so nothing is left for the uniform harvest to
        // zero-write). The pack's own uniform declaration of it is removed.
        if (transformer.hasVariable("chunkOffset")) {
            transformer.removeVariable("chunkOffset");
        }
        transformer.replaceExpression("chunkOffset", "celtium_RegionOffset");

        Map<String, String> vertexRenames = new HashMap<>();
        vertexRenames.put("gl_Color", "celtium_Color");
        vertexRenames.put("ftransform", "iris_ftransform");
        vertexRenames.put("gl_Normal", "celtium_Normal");
        transformer.rename(vertexRenames);
    }

    /**
     * Points every use of a pack-declared vertex attribute at the fetched global of the
     * same meaning, removing the pack's declaration so the compiled program carries no
     * vertex input for it.
     */
    private static void mapFetchedAttribute(Transformer transformer, String name, String fetched) {
        if (transformer.hasVariable(name)) {
            transformer.removeVariable(name);
        }
        transformer.replaceExpression(name, fetched);
    }

    public static void transformFragment(Transformer transformer, Parameters parameters) {
        transformShared(transformer, parameters);
    }

    private static void transformGeometry(Transformer transformer, Parameters parameters) {
        transformShared(transformer, parameters);
        transformer.replaceExpression(
                "toClipSpace3(mat3(gbufferModelView) * vec3(vertex) + gbufferModelView[3].xyz)",
                "vertex");
    }

    private static void transformShared(Transformer transformer, Parameters parameters) {
        CoreTransformHelper.injectMatrixUniforms(transformer);
    }
}

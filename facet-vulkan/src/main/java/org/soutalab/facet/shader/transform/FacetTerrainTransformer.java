/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 * Native GLSL AST transformer for Facet's terrain vertex-pulling ABI (Method A,
 * diagnosis T0-2): the transformed vertex shader reads the 16 B PackedAxisQuad /
 * 84 B GeneralQuad streams and the auxiliary columns from Lane 1's resident slabs
 * through the storage-buffer fetch declared by {@link FacetTerrainFetch}, instead of
 * receiving vertices through binding-0 attributes no Lane 1 draw ever binds.
 */
package org.soutalab.facet.shader.transform;

import org.soutalab.facet.core.shader.TerrainVertexRequirements;
import org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters;
import org.soutalab.facet.shader.transform.parameter.Parameters;
import org.taumc.glsl.Transformer;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

public final class FacetTerrainTransformer {

    private static final Pattern MC_ENTITY_PATTERN = Pattern.compile("\\bmc_Entity\\b");
    private static final Pattern NORMAL_PATTERN = Pattern.compile("\\b(?:gl_Normal|vaNormal|iris_Normal)\\b");
    private static final Pattern TANGENT_PATTERN = Pattern.compile("\\bat_tangent\\b");
    private static final Pattern MID_TEX_PATTERN = Pattern.compile("\\b(?:mc_midTexCoord|gl_MultiTexCoord3)\\b");
    private static final Pattern MID_BLOCK_PATTERN = Pattern.compile("\\bat_midBlock\\b");

    private FacetTerrainTransformer() {
    }

    /**
     * Inspects a terrain vertex shader source (post-preprocessing) to determine which optional
     * per-vertex attributes the pack reads, driving Facet's auxiliary-column generation (gap G-5).
     */
    public static TerrainVertexRequirements detectVertexRequirements(String vertexSource) {
        if (vertexSource == null || vertexSource.isEmpty()) {
            return TerrainVertexRequirements.NONE;
        }
        // Each pattern requires one of its attribute-name literals, so a source
        // without that literal cannot match: skip the full-source regex scan.
        // When a literal is present the original word-boundary pattern decides.
        boolean mcEntity = vertexSource.contains("mc_Entity")
                && MC_ENTITY_PATTERN.matcher(vertexSource).find();
        boolean normal = (vertexSource.contains("gl_Normal")
                || vertexSource.contains("vaNormal")
                || vertexSource.contains("iris_Normal"))
                && NORMAL_PATTERN.matcher(vertexSource).find();
        boolean tangent = vertexSource.contains("at_tangent")
                && TANGENT_PATTERN.matcher(vertexSource).find();
        boolean midTexCoord = (vertexSource.contains("mc_midTexCoord")
                || vertexSource.contains("gl_MultiTexCoord3"))
                && MID_TEX_PATTERN.matcher(vertexSource).find();
        boolean midBlock = vertexSource.contains("at_midBlock")
                && MID_BLOCK_PATTERN.matcher(vertexSource).find();
        return new TerrainVertexRequirements(mcEntity, normal, tangent, midTexCoord, midBlock);
    }

    /**
     * Header prepended ahead of terrain vertex shaders: the Method A fetch declarations
     * (storage buffers, fetched-value globals, fetch functions) of
     * {@link FacetTerrainFetch} for the axis quad stream.
     */
    public static String terrainVertexHeader() {
        return terrainVertexHeader(false);
    }

    /**
     * Header prepended ahead of terrain vertex shaders, for one quad stream: the fetch
     * form of {@link FacetTerrainFetch#headerGlsl(boolean)}. The fetched values
     * ({@code facet_Position} and friends) are plain globals the fetch assigns at the
     * head of {@code main} - never vertex attributes, because no Lane 1 draw binds a
     * vertex buffer.
     */
    public static String terrainVertexHeader(boolean generalStream) {
        return FacetTerrainFetch.headerGlsl(generalStream);
    }

    /**
     * The header for a parameter set: its quad stream's variant, in the separate-AO
     * colour form when the pack's directives (carried on the parameters) ask for it.
     */
    public static String terrainVertexHeader(Parameters parameters) {
        return FacetTerrainFetch.headerGlsl(generalStream(parameters), separateAo(parameters));
    }

    /**
     * The pruned header for a parameter set and the post-transform vertex body's actual
     * attribute usage (S-3 dead-fetch pruning).
     */
    public static String terrainVertexHeader(Parameters parameters, FacetTerrainFetch.FetchUsage usage) {
        return FacetTerrainFetch.headerGlsl(generalStream(parameters), separateAo(parameters), usage);
    }

    /** The quad stream a parameter set targets; AXIS for anything not terrain-shaped. */
    public static boolean generalStream(Parameters parameters) {
        return parameters instanceof FacetTerrainParameters terrain
                && terrain.stream() == FacetTerrainParameters.Stream.GENERAL;
    }

    /** Whether a parameter set asks for the separate-AO fetch header form. */
    public static boolean separateAo(Parameters parameters) {
        return parameters instanceof FacetTerrainParameters terrain && terrain.separateAo();
    }

    /** Whether a parameter set targets a shadow pass. */
    public static boolean shadowPass(Parameters parameters) {
        return parameters instanceof FacetTerrainParameters terrain && terrain.shadowPass();
    }

    public static void transform(Transformer transformer, Parameters parameters, int glslVersion) {
        CommonTransformer.transform(transformer, parameters, true, glslVersion);

        switch (parameters.type) {
            case FRAGMENT -> transformFragment(transformer, parameters);
            case GEOMETRY -> transformGeometry(transformer, parameters);
            case VERTEX -> transformVertex(transformer, parameters);
            default -> throw new IllegalStateException(
                    "Unexpected Facet terrain patching shader type: " + parameters.type);
        }
    }

    public static void transformVertex(Transformer transformer, Parameters parameters) {
        transformer.injectVariable("vec4 iris_LightTexCoord;");
        transformer.injectFunction(
                "vec4 iris_ftransform() { return iris_ProjectionMatrix * (iris_ModelViewMatrix * facet_getVertexPosition()); }");
        transformer.injectFunction(
                "vec4 facet_getVertexPosition() { return vec4(facet_Position + facet_RegionOffset, 1.0); }");
        transformer.injectFunction(
                "void facet_terrain_init() { facet_fetchTerrain(); "
                        + "iris_LightTexCoord = vec4(vec2(facet_LightCoord), 0.0, 1.0); }");
        transformer.prependMain("facet_terrain_init();");
        transformShared(transformer, parameters);

        transformer.replaceExpression(
                "vec4(worldpos, 0.0)",
                "iris_ProjectionMatrix * gbufferModelView * vec4(worldpos, 1.0)");

        // The modern Iris attribute names read the same fetched values; a pack's own
        // declarations of them are removed first, so no vertex input survives the
        // transform (the fetch header declares the targets as plain globals).
        mapFetchedAttribute(transformer, "vaPosition", "facet_Position");
        mapFetchedAttribute(transformer, "vaColor", "facet_Color");
        mapFetchedAttribute(transformer, "vaUV0", "facet_TexCoord");
        mapFetchedAttribute(transformer, "vaUV2", "iris_LightTexCoord");
        mapFetchedAttribute(transformer, "vaNormal", "facet_Normal");
        mapFetchedAttribute(transformer, "iris_Normal", "facet_Normal");

        Map<String, String> vertexReplacements = new HashMap<>();
        vertexReplacements.put("gl_Vertex", "facet_getVertexPosition()");
        vertexReplacements.put("gl_MultiTexCoord0", "vec4(facet_TexCoord, 0.0, 1.0)");
        vertexReplacements.put("gl_MultiTexCoord1", "iris_LightTexCoord");
        vertexReplacements.put("gl_MultiTexCoord2", "iris_LightTexCoord");
        vertexReplacements.forEach(transformer::replaceExpression);

        // chunkOffset is the pack's name for the section's camera-relative origin: the
        // fetch computes it into facet_RegionOffset (a plain global, not a uniform -
        // the value is per section, derived in-shader from the descriptor and the pack
        // uniform block's cameraPosition, so nothing is left for the uniform harvest to
        // zero-write). The pack's own uniform declaration of it is removed.
        if (transformer.hasVariable("chunkOffset")) {
            transformer.removeVariable("chunkOffset");
        }
        transformer.replaceExpression("chunkOffset", "facet_RegionOffset");

        Map<String, String> vertexRenames = new HashMap<>();
        vertexRenames.put("gl_Color", "facet_Color");
        vertexRenames.put("ftransform", "iris_ftransform");
        vertexRenames.put("gl_Normal", "facet_Normal");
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

package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.compiler.PackSpirvCompiler;
import org.soutalab.facet.shader.transform.FacetTerrainFetch;
import org.soutalab.facet.shader.transform.PatchShaderType;
import org.soutalab.facet.shader.transform.TransformPatcher;
import org.soutalab.facet.shader.transform.parameter.FacetTerrainParameters.Stream;
import org.soutalab.facet.vulkan.pack.SpirvReflection;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Contract tests for S-3 dead-fetch pruning in {@link FacetTerrainFetch}:
 * shadow terrain vertex shaders (e.g. BSL {@code shadow.glsl}) never consume
 * lightmap coordinates, 4-corner AO scores, or vertex normals, so pruning those
 * dead fetches eliminates two random {@code facet_auxWords} SSBO loads per vertex
 * and shrinks compiled SPIR-V vertex modules while preserving full GBuffer parity.
 */
class FacetTerrainFetchPruningTest {

    private static final String SHADOW_VSH = """
            #version 120
            attribute vec4 mc_Entity;
            attribute vec4 mc_midTexCoord;
            varying vec2 texCoord;
            varying vec4 color;
            void main() {
                texCoord = gl_MultiTexCoord0.xy;
                color = gl_Color;
                float id = mc_Entity.x;
                float isTop = gl_MultiTexCoord0.t < mc_midTexCoord.t ? 1.0 : 0.0;
                gl_Position = ftransform() + vec4(0.0, isTop * 0.01 * id, 0.0, 0.0);
            }
            """;

    private static final String SHADOW_FSH = """
            #version 120
            uniform sampler2D tex;
            varying vec2 texCoord;
            varying vec4 color;
            void main() {
                vec4 albedo = texture2D(tex, texCoord) * color;
                if (albedo.a < 0.1) discard;
                gl_FragData[0] = albedo;
            }
            """;

    private static final String GBUFFER_VSH = """
            #version 120
            varying vec2 texCoord;
            varying vec2 lmCoord;
            varying vec4 color;
            varying vec3 normal;
            void main() {
                texCoord = gl_MultiTexCoord0.xy;
                lmCoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
                color = gl_Color;
                normal = gl_Normal;
                gl_Position = ftransform();
            }
            """;

    private static final String GBUFFER_FSH = """
            #version 120
            uniform sampler2D texture;
            varying vec2 texCoord;
            varying vec2 lmCoord;
            varying vec4 color;
            varying vec3 normal;
            void main() {
                gl_FragData[0] = texture2D(texture, texCoord) * color
                        * vec4(lmCoord, normal.y * 0.5 + 0.5, 1.0);
            }
            """;

    @Test
    void shadowPassPrunesAuxLightAoAndNormalFetchesOnBothStreams() {
        for (Stream stream : Stream.values()) {
            Map<PatchShaderType, String> shadow = TransformPatcher.patchFacetTerrain(
                    SHADOW_VSH, null, SHADOW_FSH, null, stream, false, true);
            String patchedVsh = shadow.get(PatchShaderType.VERTEX);
            assertNotNull(patchedVsh);

            String fetchBody = extractFetchBody(patchedVsh);
            assertFalse(patchedVsh.contains("facet_aoScore"),
                    "shadow VS must not emit 4-corner AO score computation (" + stream + ")");
            assertFalse(fetchBody.contains("lightBase"),
                    "shadow VS must not fetch facet_auxWords[lightBase] (" + stream + ")");
            assertFalse(fetchBody.contains("facet_Normal ="),
                    "shadow VS without gl_Normal/vaNormal must not unpack facet_Normal (" + stream + ")");
            assertTrue(fetchBody.contains("facet_Color ="),
                    "shadow VS using gl_Color must still decode tint/shade/alpha (" + stream + ")");
            assertTrue(fetchBody.contains("facet_TexCoord ="),
                    "shadow VS using gl_MultiTexCoord0 must still decode UV (" + stream + ")");

            PackSpirvCompiler.CompiledProgram compiledShadow = PackSpirvCompiler.SHADERC.compileGraphics(
                    "shadow", patchedVsh, shadow.get(PatchShaderType.FRAGMENT), null);
            assertNotNull(compiledShadow);
            SpirvReflection.ModuleInfo reflected =
                    SpirvReflection.reflect(compiledShadow.spirv().vertexWords());
            assertTrue(reflected.inputs().isEmpty(),
                    "pruned shadow VS must still have zero vertex inputs (" + stream + ")");

            // Compare SPIR-V word count against unpruned (non-shadow) transform of same shader
            Map<PatchShaderType, String> unpruned = TransformPatcher.patchFacetTerrain(
                    SHADOW_VSH, null, SHADOW_FSH, null, stream, false, false);
            PackSpirvCompiler.CompiledProgram compiledUnpruned = PackSpirvCompiler.SHADERC.compileGraphics(
                    "shadow_unpruned", unpruned.get(PatchShaderType.VERTEX),
                    unpruned.get(PatchShaderType.FRAGMENT), null);
            assertTrue(compiledShadow.spirv().vertexWords().length
                            < compiledUnpruned.spirv().vertexWords().length,
                    "pruned shadow VS must produce smaller SPIR-V than unpruned (" + stream
                            + "): pruned=" + compiledShadow.spirv().vertexWords().length
                            + " vs unpruned=" + compiledUnpruned.spirv().vertexWords().length);
        }
    }

    @Test
    void gbufferShaderKeepsFullFetchParity() {
        for (Stream stream : Stream.values()) {
            Map<PatchShaderType, String> gbuf = TransformPatcher.patchFacetTerrain(
                    GBUFFER_VSH, null, GBUFFER_FSH, null, stream, false, false);
            String patchedVsh = gbuf.get(PatchShaderType.VERTEX);
            assertNotNull(patchedVsh);
            assertTrue(patchedVsh.contains("facet_aoScore"), "GBuffer keeps AO diagonal flip (" + stream + ")");
            assertTrue(patchedVsh.contains("facet_LightCoord ="), "GBuffer keeps lightmap (" + stream + ")");
            assertTrue(patchedVsh.contains("facet_Normal ="), "GBuffer keeps normal (" + stream + ")");

            PackSpirvCompiler.CompiledProgram compiled = PackSpirvCompiler.SHADERC.compileGraphics(
                    "gbuffers_terrain", patchedVsh, gbuf.get(PatchShaderType.FRAGMENT), null);
            assertNotNull(compiled);
            assertTrue(SpirvReflection.reflect(compiled.spirv().vertexWords()).inputs().isEmpty());
        }
    }

    @Test
    void depthOnlyShaderPrunesColorTexCoordLightAndNormal() {
        String depthOnlyVsh = """
                #version 120
                void main() {
                    gl_Position = ftransform();
                }
                """;
        String depthOnlyFsh = """
                #version 120
                void main() {
                    gl_FragData[0] = vec4(1.0);
                }
                """;
        for (Stream stream : Stream.values()) {
            Map<PatchShaderType, String> res = TransformPatcher.patchFacetTerrain(
                    depthOnlyVsh, null, depthOnlyFsh, null, stream, false, true);
            String patchedVsh = res.get(PatchShaderType.VERTEX);
            String fetchBody = extractFetchBody(patchedVsh);
            assertFalse(patchedVsh.contains("facet_aoScore"));
            assertFalse(fetchBody.contains("facet_Color ="));
            assertFalse(fetchBody.contains("facet_TexCoord ="));
            assertFalse(fetchBody.contains("facet_Normal ="));
            assertFalse(fetchBody.contains("facet_LightCoord ="));
            PackSpirvCompiler.CompiledProgram compiled = PackSpirvCompiler.SHADERC.compileGraphics(
                    "depth_only", patchedVsh, res.get(PatchShaderType.FRAGMENT), null);
            assertNotNull(compiled);
        }
    }

    private static String extractFetchBody(String patchedVsh) {
        int start = patchedVsh.indexOf("void facet_fetchTerrain()");
        int end = patchedVsh.indexOf("uint facet_fetchEntityRaw()", start);
        assertTrue(start >= 0 && end > start, "facet_fetchTerrain() must exist in patched VSH");
        return patchedVsh.substring(start, end);
    }
}

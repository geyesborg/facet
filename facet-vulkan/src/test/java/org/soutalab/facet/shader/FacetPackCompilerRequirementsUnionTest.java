package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.compiler.CompiledShaderPack;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The union rule of issue #429 section 8-2 (ledger R-344): the terrain vertex
 * requirements a compiled pack hands to the terrain driver are the union over
 * ALL terrain programs, not the main terrain program's alone - a requirement
 * declared by a single program kind (the water program, a shadow program)
 * must still raise the combined requirement, because the resident store arms
 * its auxiliary columns from that one combined value and every kind draws
 * from the same slabs. The existing compiler tests declare their attributes
 * in {@code gbuffers_terrain}; these pins declare each attribute in exactly
 * one other kind.
 */
class FacetPackCompilerRequirementsUnionTest {

    /** A terrain vertex shader that declares no optional attribute at all. */
    private static final String PLAIN_VSH = """
            #version 120
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                tint = gl_Color;
                gl_Position = ftransform();
            }
            """;

    private static final String ENTITY_VSH = """
            #version 120
            attribute vec2 mc_Entity;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                tint = gl_Color + vec4(mc_Entity.x * 0.0);
                gl_Position = ftransform();
            }
            """;

    private static final String TANGENT_VSH = """
            #version 120
            attribute vec4 at_tangent;
            varying vec3 binormal;
            void main() {
                binormal = normalize(gl_NormalMatrix
                        * cross(at_tangent.xyz, gl_Normal.xyz) * at_tangent.w);
                gl_Position = ftransform();
            }
            """;

    private static final String PLAIN_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord);
            }
            """;

    private static final String POST_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String POST_FSH = """
            #version 120
            uniform sampler2D colortex0;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(colortex0, texcoord);
            }
            """;

    /** Writes the minimal pack skeleton; the water program is added by the caller when wanted. */
    private static Path writePack(Path tempDir, String shadowVsh, String terrainVsh) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shadow.vsh"), shadowVsh, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.fsh"), PLAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), terrainVsh, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), PLAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);
        return shaders;
    }

    @Test
    void mcEntityDeclaredOnlyByTheWaterProgramRaisesTheCombinedRequirement(
            @TempDir Path tempDir) throws IOException {
        Path shaders = writePack(tempDir, PLAIN_VSH, PLAIN_VSH);
        Files.writeString(shaders.resolve("gbuffers_water.vsh"), ENTITY_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.fsh"), PLAIN_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            var requirements = compiled.terrainPrograms().vertexRequirements();
            assertTrue(requirements.mcEntity(),
                    "mc_Entity declared only in gbuffers_water must reach the combined requirements");
            assertEquals(2, requirements.auxiliaryBytesPerQuad());
            assertFalse(requirements.tangent());
            assertFalse(requirements.midBlock());
        }
    }

    @Test
    void tangentDeclaredOnlyByTheShadowProgramRaisesTheCombinedRequirement(
            @TempDir Path tempDir) throws IOException {
        Path shaders = writePack(tempDir, TANGENT_VSH, PLAIN_VSH);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            var requirements = compiled.terrainPrograms().vertexRequirements();
            assertTrue(requirements.tangent(),
                    "at_tangent declared only in the shadow program must reach the combined requirements");
            assertFalse(requirements.mcEntity());
            assertFalse(requirements.midBlock());
        }
    }

    @Test
    void noDeclarationAnywhereLeavesEveryRequirementOff(@TempDir Path tempDir) throws IOException {
        Path shaders = writePack(tempDir, PLAIN_VSH, PLAIN_VSH);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            var requirements = compiled.terrainPrograms().vertexRequirements();
            assertFalse(requirements.mcEntity());
            assertFalse(requirements.normal());
            assertFalse(requirements.tangent());
            assertFalse(requirements.midTexCoord());
            assertFalse(requirements.midBlock());
            assertEquals(0, requirements.auxiliaryBytesPerQuad());
        }
    }
}

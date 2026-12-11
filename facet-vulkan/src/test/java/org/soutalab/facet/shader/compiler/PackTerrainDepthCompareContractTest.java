package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.core.shader.DepthCompareOp;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.core.shader.TerrainStageProgram;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pack terrain programs carry {@code DepthCompareOp.LESS_OR_EQUAL} explicitly
 * (NEON-R363-DUAL-SPRITE-2026-12-02 ruling).
 * <p>
 * Vanilla terrain runs under {@code GL_LEQUAL} (515), set by {@code Minecraft} at
 * startup, so an exactly coplanar overlay quad ({@code grass_side_overlay} over
 * {@code grass_side}) must pass over its base in pack terrain exactly as in Lane 1.
 * The compiler resolves both terrain program variants - the axis program and its
 * general-stream variant - to LESS_OR_EQUAL at the construction seat, while
 * {@code DepthCompareOp.DEFAULT} itself stays LESS: the fullscreen and non-terrain
 * programs resolve through it and must not be swept along.
 */
class PackTerrainDepthCompareContractTest {

    private static final String TERRAIN_VSH = """
            #version 120
            attribute vec2 mc_Entity;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                tint = gl_Color;
                float entityFlag = mc_Entity.x;
                gl_Position = ftransform() + vec4(entityFlag * 0.0, 0.0, 0.0, 0.0);
            }
            """;

    private static final String SIMPLE_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String TERRAIN_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord) * tint;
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

    private static Path writeMiniPack(Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shaders.properties"), "", StandardCharsets.UTF_8);
        for (String name : new String[]{"shadow", "gbuffers_terrain", "gbuffers_water"}) {
            Files.writeString(shaders.resolve(name + ".vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
            Files.writeString(shaders.resolve(name + ".fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        }
        Files.writeString(shaders.resolve("gbuffers_textured.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_textured.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);
        return shaders;
    }

    @Test
    void packTerrainProgramsCarryLessOrEqual(@TempDir Path tempDir) throws IOException {
        Path shaders = writeMiniPack(tempDir);
        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            int checkedKinds = 0;
            for (TerrainPassKind kind : TerrainPassKind.values()) {
                TerrainStageProgram axisProgram = compiled.terrainPrograms().programFor(kind).orElse(null);
                if (axisProgram == null) {
                    continue;
                }
                checkedKinds++;
                assertEquals(DepthCompareOp.LESS_OR_EQUAL, axisProgram.depthCompareOp(),
                        kind + " axis terrain program carries LESS_OR_EQUAL explicitly");
                TerrainStageProgram generalProgram = axisProgram.generalStreamVariant();
                assertNotNull(generalProgram, kind + " axis terrain program carries a general-stream variant");
                assertEquals(DepthCompareOp.LESS_OR_EQUAL, generalProgram.depthCompareOp(),
                        kind + " general-stream terrain program carries LESS_OR_EQUAL explicitly");
            }
            assertTrue(checkedKinds >= 4, "expected main and shadow terrain passes to compile, got " + checkedKinds);

            NonTerrainProgramCatalog.ProgramSpec textured = compiled.nonTerrainPrograms()
                    .program("gbuffers_textured")
                    .orElseThrow(() -> new AssertionError("expected gbuffers_textured in non-terrain catalog"));
            assertEquals(DepthCompareOp.LESS, textured.depthCompareOp(),
                    "non-terrain programs resolve through DepthCompareOp.DEFAULT (LESS) and are not swept along");
        }
    }

    @Test
    void depthCompareDefaultStaysLess() {
        assertEquals(DepthCompareOp.LESS, DepthCompareOp.DEFAULT,
                "DepthCompareOp.DEFAULT stays LESS for the non-terrain programs sharing it");
    }
}

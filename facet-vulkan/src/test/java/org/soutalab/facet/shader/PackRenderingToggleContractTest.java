package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.core.shader.TerrainStageProgram;
import org.soutalab.facet.shader.compiler.CompiledShaderPack;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;
import org.soutalab.facet.shader.compiler.NonTerrainProgramCatalog;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The rendering-state toggles a pack declares in {@code shaders.properties}
 * used to parse into {@code ShaderProperties} and stop there: the values
 * reached {@code PackDirectives} and never left it, so {@code rain.depth},
 * {@code beacon.beam.depth} and {@code backFace.*} read as honored while
 * resolving to fixed pipeline state. The wires under test:
 *
 * <ul>
 *   <li>{@code rain.depth} (OptiFine default false - vanilla renders weather
 *       with {@code depthMask(false)}) drives {@code gbuffers_weather}'s
 *       depth write;</li>
 *   <li>{@code beacon.beam.depth} (OptiFine default false) drives
 *       {@code gbuffers_beaconbeam}'s depth write;</li>
 *   <li>{@code backFace.<layer>} (OptiFine default false - back-face culling
 *       on, the vanilla terrain state) frees its terrain layer's back faces
 *       when set {@code true}. Facet's one cutout program serves both
 *       vanilla cutout layers, so {@code backFace.cutout} and
 *       {@code backFace.cutoutMipped} each free {@code MAIN_CUTOUT}.</li>
 * </ul>
 */
class PackRenderingToggleContractTest {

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

    private static final String TERRAIN_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord) * tint;
            }
            """;

    private static final String TEXTURED_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String TEXTURED_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord);
            }
            """;

    private static Path writePack(Path tempDir, String properties) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        if (properties != null) {
            Files.writeString(shaders.resolve("shaders.properties"), properties, StandardCharsets.UTF_8);
        }
        Files.writeString(shaders.resolve("shadow.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_textured.vsh"), TEXTURED_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_textured.fsh"), TEXTURED_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), TEXTURED_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), TEXTURED_FSH, StandardCharsets.UTF_8);
        return shaders;
    }

    private static CompiledShaderPack compile(Path shaders) throws IOException {
        return new FacetPackCompiler().compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13);
    }

    private static boolean weatherWritesDepth(Path tempDir, String properties) throws IOException {
        try (CompiledShaderPack pack = compile(writePack(tempDir, properties))) {
            NonTerrainProgramCatalog.ProgramSpec weather = pack.nonTerrainPrograms()
                    .program("gbuffers_weather").orElseThrow(
                            () -> new AssertionError("weather resolves through the textured fallback"));
            return weather.depthWrite();
        }
    }

    private static boolean beaconWritesDepth(Path tempDir, String properties) throws IOException {
        try (CompiledShaderPack pack = compile(writePack(tempDir, properties))) {
            NonTerrainProgramCatalog.ProgramSpec beam = pack.nonTerrainPrograms()
                    .program("gbuffers_beaconbeam").orElseThrow(
                            () -> new AssertionError("the beacon beam resolves through the textured fallback"));
            return beam.depthWrite();
        }
    }

    private static boolean cullsFaces(Path tempDir, String properties, TerrainPassKind kind) throws IOException {
        try (CompiledShaderPack pack = compile(writePack(tempDir, properties))) {
            TerrainStageProgram program = pack.terrainPrograms().programFor(kind).orElseThrow();
            return program.faceCullEnabled();
        }
    }

    @Test
    void weatherDepthWriteFollowsRainDepth(@TempDir Path tempDir) throws IOException {
        assertFalse(weatherWritesDepth(tempDir, null),
                "the OptiFine default is false - vanilla masks weather depth writes");
        assertFalse(weatherWritesDepth(tempDir, "rain.depth=false\n"));
        assertTrue(weatherWritesDepth(tempDir, "rain.depth=true\n"),
                "rain.depth=true stamps weather into depth for the deferred reads");
    }

    @Test
    void beaconBeamDepthWriteFollowsBeaconBeamDepth(@TempDir Path tempDir) throws IOException {
        assertFalse(beaconWritesDepth(tempDir, null),
                "the OptiFine default is false - the beam stays out of depth");
        assertFalse(beaconWritesDepth(tempDir, "beacon.beam.depth=false\n"));
        assertTrue(beaconWritesDepth(tempDir, "beacon.beam.depth=true\n"));
    }

    @Test
    void backFaceTogglesFreeTheirTerrainLayer(@TempDir Path tempDir) throws IOException {
        assertTrue(cullsFaces(tempDir, null, TerrainPassKind.MAIN_SOLID),
                "undeclared keeps the vanilla culling state");

        assertFalse(cullsFaces(tempDir, "backFace.solid=true\n", TerrainPassKind.MAIN_SOLID));
        assertTrue(cullsFaces(tempDir, "backFace.solid=true\n", TerrainPassKind.MAIN_CUTOUT),
                "backFace.solid does not reach the cutout program");
        assertTrue(cullsFaces(tempDir, "backFace.solid=true\n", TerrainPassKind.MAIN_TRANSLUCENT));

        assertFalse(cullsFaces(tempDir, "backFace.cutout=true\n", TerrainPassKind.MAIN_CUTOUT));
        assertFalse(cullsFaces(tempDir, "backFace.cutoutMipped=true\n", TerrainPassKind.MAIN_CUTOUT),
                "both vanilla cutout layers share Facet's single cutout program");
        assertTrue(cullsFaces(tempDir, "backFace.cutout=true\n", TerrainPassKind.MAIN_SOLID));

        assertFalse(cullsFaces(tempDir, "backFace.translucent=true\n", TerrainPassKind.MAIN_TRANSLUCENT));
        assertTrue(cullsFaces(tempDir, "backFace.translucent=true\n", TerrainPassKind.MAIN_SOLID));
    }

    @Test
    void backFaceTogglesNeverReachTheShadowPasses(@TempDir Path tempDir) throws IOException {
        // The shadow kinds carry the opposite cull rule from main terrain:
        // the shadow pass never culls ({@code !isShadowKind} was already
        // false), and the {@code backFace.*} keys address main-stage layers
        // only - setting them all must leave the shadow state untouched.
        for (TerrainPassKind shadow : new TerrainPassKind[]{
                TerrainPassKind.SHADOW_SOLID, TerrainPassKind.SHADOW_CUTOUT,
                TerrainPassKind.SHADOW_TRANSLUCENT}) {
            assertFalse(cullsFaces(tempDir, null, shadow),
                    shadow + " never culls, the shadow terrain rule");
            assertFalse(cullsFaces(tempDir,
                    "backFace.solid=true\nbackFace.cutout=true\n"
                            + "backFace.cutoutMipped=true\nbackFace.translucent=true\n",
                    shadow), shadow + " is untouched by the backFace.* keys");
        }
    }
}

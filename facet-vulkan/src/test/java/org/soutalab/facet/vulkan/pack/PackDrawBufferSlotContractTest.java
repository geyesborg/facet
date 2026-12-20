package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.core.shader.AttachmentBlendSpec;
import org.soutalab.facet.core.shader.BlendFactor;
import org.soutalab.facet.core.shader.BlendOp;
import org.soutalab.facet.core.shader.BlendStateSpec;
import org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The DRAWBUFFERS slot contract (NEON-PACK-DIAGNOSIS-2026-11-30, T0-6): inside a
 * stage scope, attachment position k is the k-th member of the sorted union of
 * every stage program's declared draw targets - NOT the k-th entry of one
 * program's own DRAWBUFFERS list. Every stage program must therefore be lowered
 * against the union: its fragment outputs carry the union positions of its
 * declared buffers, its pipeline formats are the union's formats, and its blend
 * state sits at the union positions of its buffers (no-write elsewhere). The
 * fixtures reproduce the diagnosis' own clashes: Complementary's terrain
 * DRAWBUFFERS:064 against a union of [0,1,2,3,4,6,8], and a RENDERTARGETS
 * program writing colortex1/2.
 */
class PackDrawBufferSlotContractTest {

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

    private static final String TERRAIN_064_FSH = """
            #version 120
            /* DRAWBUFFERS:064 */
            /*
            const int colortex6Format = R11F_G11F_B10F;
            */
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                vec4 c = texture2D(gtexture, texcoord) * tint;
                gl_FragData[0] = c;
                gl_FragData[1] = c * 0.5;
                gl_FragData[2] = c * 0.25;
            }
            """;

    private static final String WATER_03648_FSH = """
            #version 120
            /* DRAWBUFFERS:03648 */
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                vec4 c = texture2D(gtexture, texcoord) * tint;
                gl_FragData[0] = c;
                gl_FragData[1] = c;
                gl_FragData[2] = c;
                gl_FragData[3] = c;
                gl_FragData[4] = c;
            }
            """;

    private static final String WEATHER_RT12_FSH = """
            #version 120
            /* RENDERTARGETS:1,2 */
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            void main() {
                vec4 c = texture2D(gtexture, texcoord);
                gl_FragData[0] = c;
                gl_FragData[1] = c;
            }
            """;

    private static final String WATER_EXPLICIT_FSH = """
            #version 120
            /* DRAWBUFFERS:03648 */
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            layout (location = 0) out vec4 waterOut0;
            layout (location = 1) out vec4 waterOut1;
            layout (location = 2) out vec4 waterOut2;
            layout (location = 3) out vec4 waterOut3;
            layout (location = 4) out vec4 waterOut4;
            void main() {
                vec4 c = texture2D(gtexture, texcoord) * tint;
                waterOut0 = c;
                waterOut1 = c;
                waterOut2 = c;
                waterOut3 = c;
                waterOut4 = c;
            }
            """;

    private static final String WEATHER_EXPLICIT_FSH = """
            #version 120
            /* RENDERTARGETS:1,2 */
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            layout (location = 0) out vec4 weatherColor;
            layout (location = 1) out vec3 weatherData;
            void main() {
                vec4 c = texture2D(gtexture, texcoord);
                weatherColor = c;
                weatherData = c.rgb;
            }
            """;

    private static final String WEATHER_EXPLICIT_OVERFLOW_FSH = """
            #version 120
            /* RENDERTARGETS:1,2 */
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            layout (location = 0) out vec4 weatherColor;
            layout (location = 1) out vec4 weatherData;
            layout (location = 2) out vec4 weatherExtra;
            void main() {
                vec4 c = texture2D(gtexture, texcoord);
                weatherColor = c;
                weatherData = c;
                weatherExtra = c;
            }
            """;

    private static final String SINGLE_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord);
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

    private static final String SHADOW_01_FSH = """
            #version 120
            /* DRAWBUFFERS:01 */
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                vec4 c = texture2D(gtexture, texcoord) * tint;
                gl_FragData[0] = c;
                gl_FragData[1] = vec4(0.25, 0.5, 0.75, 1.0);
            }
            """;

    private static final String SHADOWWATER_12_FSH = """
            #version 120
            /* DRAWBUFFERS:12 */
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                vec4 c = texture2D(gtexture, texcoord) * tint;
                gl_FragData[0] = c;
                gl_FragData[1] = c * 0.5;
            }
            """;

    /**
     * The sorted SPIR-V locations of a fragment module's outputs. The compiled
     * modules carry no variable names, so the pin is the location SET plus the
     * count (the size of the returned list): an unremapped program would report
     * its local indices instead of the union positions, and a dropped or extra
     * output changes the count. Which declared state sits at which union slot is
     * pinned separately by the blend assertions below, whose placement is
     * per-buffer.
     */
    private static List<Integer> fragOutputLocations(int[] fragmentWords) {
        return SpirvReflection.reflect(fragmentWords).outputs().stream()
                .map(SpirvReflection.InterfaceVariable::location)
                .sorted()
                .toList();
    }

    @Test
    void gbufferProgramsAreLoweredAgainstTheStageUnion(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shaders.properties"), """
                blend.gbuffers_water.colortex4 = off
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_064_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.fsh"), WATER_03648_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_weather.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_weather.fsh"), WEATHER_RT12_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_entities.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_entities.fsh"), SINGLE_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            // The scope itself: union [0,1,2,3,4,6,8] plus depth, in target order.
            OrderedPass.GBufferPass gbuffer = compiled.executionPlan().passes().stream()
                    .filter(OrderedPass.GBufferPass.class::isInstance)
                    .map(OrderedPass.GBufferPass.class::cast)
                    .findFirst().orElseThrow();
            assertEquals(List.of("colortex0", "colortex1", "colortex2", "colortex3",
                            "colortex4", "colortex6", "colortex8", "depthtex0"),
                    gbuffer.outputTargets());

            // Fragment outputs land on the union positions of the declared buffers:
            // terrain 064 -> colortex0@0, colortex6@5, colortex4@4.
            TerrainStageProgram terrain = compiled.terrainPrograms()
                    .programFor(TerrainPassKind.MAIN_SOLID).orElseThrow();
            assertEquals(List.of(0, 4, 5),
                    fragOutputLocations(terrain.spirv().fragmentWords()),
                    "terrain DRAWBUFFERS:064 outputs take union slots");
            TerrainStageProgram terrainGeneral = compiled.terrainPrograms()
                    .generalProgramFor(TerrainPassKind.MAIN_SOLID).orElseThrow();
            assertEquals(List.of(0, 4, 5),
                    fragOutputLocations(terrainGeneral.spirv().fragmentWords()),
                    "the general-stream variant takes the same union slots");

            // Water 03648 -> colortex0@0, colortex3@3, colortex6@5, colortex4@4, colortex8@6.
            TerrainStageProgram water = compiled.terrainPrograms()
                    .programFor(TerrainPassKind.MAIN_TRANSLUCENT).orElseThrow();
            assertEquals(List.of(0, 3, 4, 5, 6),
                    fragOutputLocations(water.spirv().fragmentWords()),
                    "water DRAWBUFFERS:03648 outputs take union slots");

            // Catalog programs share the stage scope and the same remap.
            NonTerrainProgramCatalog.ProgramSpec weather = compiled.nonTerrainPrograms()
                    .program("gbuffers_weather").orElseThrow();
            assertEquals(List.of(1, 2),
                    fragOutputLocations(weather.spirv().fragmentWords()),
                    "weather RENDERTARGETS:1,2 outputs take union slots");
            NonTerrainProgramCatalog.ProgramSpec waterCatalog = compiled.nonTerrainPrograms()
                    .program("gbuffers_water").orElseThrow();
            assertEquals(List.of(0, 3, 4, 5, 6),
                    fragOutputLocations(waterCatalog.spirv().fragmentWords()),
                    "catalog water takes the same union slots as terrain water");

            // Pipeline formats are the union's formats, in union order - the
            // colortex6 format sits at union position 5 for every stage program.
            List<Integer> unionFormats = List.of(
                    VK10.VK_FORMAT_R8G8B8A8_UNORM, VK10.VK_FORMAT_R8G8B8A8_UNORM,
                    VK10.VK_FORMAT_R8G8B8A8_UNORM, VK10.VK_FORMAT_R8G8B8A8_UNORM,
                    VK10.VK_FORMAT_R8G8B8A8_UNORM, VK10.VK_FORMAT_B10G11R11_UFLOAT_PACK32,
                    VK10.VK_FORMAT_R8G8B8A8_UNORM);
            assertEquals(unionFormats, terrain.targetFormats().colorFormats());
            assertEquals(unionFormats, water.targetFormats().colorFormats());
            assertEquals(unionFormats, weather.targetFormats().colorFormats());

            // Blend state is scattered over the union: the program's own states at
            // its buffers' union positions, no-write on the slots it skips.
            BlendStateSpec terrainBlend = terrain.blendSpec();
            assertEquals(7, terrainBlend.attachmentCount());
            for (int slot : new int[]{0, 4, 5}) {
                assertEquals(AttachmentBlendSpec.opaque(), terrainBlend.forAttachment(slot),
                        "terrain's declared state sits at union slot " + slot);
            }
            for (int slot : new int[]{1, 2, 3, 6}) {
                assertEquals(AttachmentBlendSpec.noWrite(), terrainBlend.forAttachment(slot),
                        "terrain does not write union slot " + slot);
            }

            // The colortex4 blend override names its buffer by colortex number;
            // in water's own list (03648) colortex4 is slot 3, whose union
            // position is 4. The pre-fix indexing wrote the override onto slot 4
            // of the program-sized list - colortex8's entry.
            BlendStateSpec waterBlend = water.blendSpec();
            assertEquals(7, waterBlend.attachmentCount());
            assertEquals(AttachmentBlendSpec.opaque(), waterBlend.forAttachment(4),
                    "the colortex4 override lands on colortex4's union slot");
            for (int slot : new int[]{0, 3, 5, 6}) {
                assertEquals(AttachmentBlendSpec.alphaBlend(), waterBlend.forAttachment(slot),
                        "water's default blend sits at union slot " + slot);
            }
            for (int slot : new int[]{1, 2}) {
                assertEquals(AttachmentBlendSpec.noWrite(), waterBlend.forAttachment(slot),
                        "water does not write union slot " + slot);
            }

            BlendStateSpec weatherBlend = weather.blendSpec();
            assertEquals(7, weatherBlend.attachmentCount());
            // Weather is a translucent stage: since O-5 its undeclared
            // default is alpha blending (this pin read opaque() before the
            // O-5 disposition), scattered onto its declared slots 1 and 2.
            assertEquals(AttachmentBlendSpec.alphaBlend(), weatherBlend.forAttachment(1));
            assertEquals(AttachmentBlendSpec.alphaBlend(), weatherBlend.forAttachment(2));
            assertEquals(AttachmentBlendSpec.noWrite(), weatherBlend.forAttachment(0));
        }
    }

    @Test
    void explicitLayoutOutputsAreRemappedToUnionSlots(@TempDir Path tempDir) throws IOException {
        // INT-05 (NEON-APP-COMPLEMENTARY-AUDIT-2026-12-01): a pack that
        // declares its own layout (location = k) out outputs instead of
        // writing gl_FragData numbers them by its own DRAWBUFFERS list, so
        // they must take the same union remap as the flattened shape. Before
        // the fix the remap pattern matched only iris_FragDataK vec4
        // declarations, and these programs kept their local locations -
        // writing the union's first attachments instead of their declared
        // buffers.
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_064_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.fsh"), WATER_EXPLICIT_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_weather.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_weather.fsh"), WEATHER_EXPLICIT_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_entities.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_entities.fsh"), SINGLE_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            // The flattened control program is unchanged: terrain 064 still
            // lands on union slots 0, 4, 5 of the union [0,1,2,3,4,6,8].
            TerrainStageProgram terrain = compiled.terrainPrograms()
                    .programFor(TerrainPassKind.MAIN_SOLID).orElseThrow();
            assertEquals(List.of(0, 4, 5),
                    fragOutputLocations(terrain.spirv().fragmentWords()),
                    "terrain DRAWBUFFERS:064 outputs take union slots");

            // Water's explicit outs are numbered by its own list (03648):
            // local locations 0..4 must land on union slots 0, 3, 4, 5, 6 -
            // on both the terrain kind and the catalog entry fed by the
            // same source.
            TerrainStageProgram water = compiled.terrainPrograms()
                    .programFor(TerrainPassKind.MAIN_TRANSLUCENT).orElseThrow();
            assertEquals(List.of(0, 3, 4, 5, 6),
                    fragOutputLocations(water.spirv().fragmentWords()),
                    "water's explicit outputs take union slots");
            NonTerrainProgramCatalog.ProgramSpec waterCatalog = compiled.nonTerrainPrograms()
                    .program("gbuffers_water").orElseThrow();
            assertEquals(List.of(0, 3, 4, 5, 6),
                    fragOutputLocations(waterCatalog.spirv().fragmentWords()),
                    "catalog water's explicit outputs take the same union slots");

            // Weather's explicit outs (a vec4 and a vec3: the remap is not
            // vec4-only) are numbered by RENDERTARGETS:1,2, so local
            // locations 0/1 land on union slots 1/2.
            NonTerrainProgramCatalog.ProgramSpec weather = compiled.nonTerrainPrograms()
                    .program("gbuffers_weather").orElseThrow();
            assertEquals(List.of(1, 2),
                    fragOutputLocations(weather.spirv().fragmentWords()),
                    "weather's explicit outputs take union slots");
        }
    }

    @Test
    void explicitLayoutOutputPastTheDeclaredBuffersFailsLoudly(@TempDir Path tempDir)
            throws IOException {
        // A pack-declared output whose location runs past the program's own
        // DRAWBUFFERS list has no union slot: the compile fails loudly
        // instead of silently writing a wrong attachment, the same rule the
        // flattened gl_FragData shape already follows.
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), SINGLE_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_weather.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_weather.fsh"),
                WEATHER_EXPLICIT_OVERFLOW_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> {
            try (CompiledShaderPack ignored = compiler.compile(
                    shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
                // Not reached: the weather program's third output has no slot.
            }
        });
        assertTrue(failure.getMessage().contains("no stage slot exists for that write"),
                failure.getMessage());
        assertTrue(failure.getMessage().contains("weatherExtra"), failure.getMessage());
    }

    @Test
    void shadowProgramsAreLoweredAgainstTheShadowUnion(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shadow.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.fsh"), SHADOW_01_FSH, StandardCharsets.UTF_8);
        // The loader reads the shadow water program as shadow_water (ProgramSet),
        // this engine's naming for ProgramId.ShadowWater.
        Files.writeString(shaders.resolve("shadow_water.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow_water.fsh"), SHADOWWATER_12_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), SINGLE_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            OrderedPass.ShadowPass shadowPass = compiled.executionPlan().passes().stream()
                    .filter(OrderedPass.ShadowPass.class::isInstance)
                    .map(OrderedPass.ShadowPass.class::cast)
                    .findFirst().orElseThrow();
            assertEquals(List.of("shadowtex0", "shadowcolor0", "shadowcolor1", "shadowcolor2"),
                    shadowPass.outputTargets());

            TerrainStageProgram shadow = compiled.terrainPrograms()
                    .programFor(TerrainPassKind.SHADOW_SOLID).orElseThrow();
            assertEquals(List.of(0, 1),
                    fragOutputLocations(shadow.spirv().fragmentWords()),
                    "shadow DRAWBUFFERS:01 outputs take shadow union slots");

            // shadowwater declares shadowcolor1/2: its local outputs 0/1 must be
            // remapped to union slots 1/2, or its first write overwrites
            // shadowcolor0 (the diagnosis' weather-overwrites-colortex0 shape,
            // one stage earlier).
            TerrainStageProgram shadowWater = compiled.terrainPrograms()
                    .programFor(TerrainPassKind.SHADOW_TRANSLUCENT).orElseThrow();
            assertEquals(List.of(1, 2),
                    fragOutputLocations(shadowWater.spirv().fragmentWords()),
                    "shadowwater DRAWBUFFERS:12 outputs take shadow union slots");
            assertEquals(List.of(VK10.VK_FORMAT_R8G8B8A8_UNORM, VK10.VK_FORMAT_R8G8B8A8_UNORM,
                            VK10.VK_FORMAT_R8G8B8A8_UNORM),
                    shadowWater.targetFormats().colorFormats(),
                    "shadow pipelines carry the shadow union's formats");
            assertEquals(3, shadowWater.blendSpec().attachmentCount());
        }
    }

    /**
     * Writes the raster-state fixture pack: terrain, water, entities, weather,
     * shadow and shadow water programs plus a final pass. When
     * {@code waterBlendOff} is set, the properties carry the program-level
     * {@code blend.gbuffers_water = off} override (the shape that used to
     * flip the translucent depth-write derivation; the depth-write rule no
     * longer follows it - H2-02).
     */
    private static Path rasterStateFixture(Path tempDir, boolean waterBlendOff)
            throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        if (waterBlendOff) {
            Files.writeString(shaders.resolve("shaders.properties"), """
                    blend.gbuffers_water = off
                    """, StandardCharsets.UTF_8);
        }
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_064_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.fsh"), WATER_03648_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_entities.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_entities.fsh"), SINGLE_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_weather.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_weather.fsh"), WEATHER_RT12_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.fsh"), SHADOW_01_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow_water.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow_water.fsh"), SHADOWWATER_12_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);
        return shaders;
    }

    @Test
    void nonTerrainProgramsCarryTheirStageRasterState(@TempDir Path tempDir)
            throws IOException {
        // Diagnosis T1-1 (1c): the non-terrain pipeline factory hardcoded
        // depthWrite=false / cullBack=false, so entities, block entities and
        // shadow casters wrote no depth and culled nothing. The catalog spec
        // now carries the stage's raster state, resolved by the same rule as
        // the terrain programs'. The depth-write half of that rule was
        // corrected by H2-02: T1-1 resolved the translucent programs through
        // the pack's stained-glass derivation, which left water writing no
        // depth in normally-blending packs and collapsed depthtex0 onto
        // depthtex1; the depthtex contract (depthtex0 is the everything
        // texture) makes every non-sky program write depth, terrain and
        // catalog alike.
        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                rasterStateFixture(tempDir, false), Map.of(),
                PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            TerrainStageProgram terrainWater = compiled.terrainPrograms()
                    .programFor(TerrainPassKind.MAIN_TRANSLUCENT).orElseThrow();
            assertEquals(true, terrainWater.depthWrite(),
                    "translucent terrain writes depth (depthtex0 is the everything texture)");

            // The shadow half of H2-02: translucent shadow casters land in
            // shadowtex0, the everything shadow texture. The shadowtex1
            // snapshot is taken before the translucent shadow kind renders,
            // so this cannot leak translucent depth into it.
            TerrainStageProgram shadowWater = compiled.terrainPrograms()
                    .programFor(TerrainPassKind.SHADOW_TRANSLUCENT).orElseThrow();
            assertEquals(true, shadowWater.depthWrite(),
                    "translucent shadow terrain writes the shadow depth");

            NonTerrainProgramCatalog.ProgramSpec entities = compiled.nonTerrainPrograms()
                    .program("gbuffers_entities").orElseThrow();
            assertEquals(true, entities.depthWrite(), "opaque-stage programs write depth");
            assertEquals(true, entities.faceCullEnabled(), "main-stage programs cull");

            // Translucent-stage catalog programs write depth under the same
            // rule as the translucent terrain kind. The weather program is
            // the one exception: its depth write now follows the pack's
            // rain.depth directive (OptiFine default false, the vanilla
            // depthMask(false) weather state), pinned in
            // PackRenderingToggleContractTest.
            for (String name : new String[]{"gbuffers_water"}) {
                NonTerrainProgramCatalog.ProgramSpec spec = compiled.nonTerrainPrograms()
                        .program(name).orElseThrow();
                assertEquals(terrainWater.depthWrite(), spec.depthWrite(),
                        name + " shares the translucent depth-write derivation");

            }
            NonTerrainProgramCatalog.ProgramSpec weatherDepthSpec = compiled.nonTerrainPrograms()
                    .program("gbuffers_weather").orElseThrow();
            assertEquals(false, weatherDepthSpec.depthWrite(),
                    "no rain.depth declaration resolves the OptiFine default - no write");
            // Culling is a separate axis from the depth-write derivation
            // (O-5, shadow hunt 2): the water program culls like the terrain
            // rule, while the weather program is one of the stages the game
            // itself draws with culling disabled (renderRainSnow), so it
            // must not cull here either.
            NonTerrainProgramCatalog.ProgramSpec waterSpec = compiled.nonTerrainPrograms()
                    .program("gbuffers_water").orElseThrow();
            assertEquals(true, waterSpec.faceCullEnabled(), "gbuffers_water culls");
            NonTerrainProgramCatalog.ProgramSpec weatherSpec = compiled.nonTerrainPrograms()
                    .program("gbuffers_weather").orElseThrow();
            assertEquals(false, weatherSpec.faceCullEnabled(),
                    "gbuffers_weather never culls");

            // The shadow stage writes depth (it produces the shadow map) and
            // does not cull, the terrain shadow rule - for the plain shadow
            // program and its water variant alike.
            for (String name : new String[]{"shadow", "shadow_water"}) {
                NonTerrainProgramCatalog.ProgramSpec spec = compiled.nonTerrainPrograms()
                        .program(name).orElseThrow();
                assertEquals(true, spec.depthWrite(), name + " writes the shadow depth");
                assertEquals(false, spec.faceCullEnabled(), name + " does not cull");
            }
        }

        // The rule no longer follows the water program's blending: with the
        // blend override forced off the answer is the same true, terrain and
        // catalog together.
        try (CompiledShaderPack compiled = compiler.compile(
                rasterStateFixture(tempDir.resolve("off"), true), Map.of(),
                PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            TerrainStageProgram terrainWater = compiled.terrainPrograms()
                    .programFor(TerrainPassKind.MAIN_TRANSLUCENT).orElseThrow();
            assertEquals(true, terrainWater.depthWrite());
            NonTerrainProgramCatalog.ProgramSpec water = compiled.nonTerrainPrograms()
                    .program("gbuffers_water").orElseThrow();
            assertEquals(true, water.depthWrite(),
                    "translucent programs write depth under both blend shapes");
        }
    }

    @Test
    void skyProgramsNeverWriteDepth(@TempDir Path tempDir)
            throws IOException {
        // CLOUD-01 (NEON-APP-COMPLEMENTARY-AUDIT-2026-12-01): the sky
        // programs resolved to depthWrite=true, so the vanilla dome (a
        // horizontal quad at y=+16) stamped a ceiling into depthtex0/1 and
        // the deferred/composite cloud passes read the whole sky above it
        // as occluded - volumetric clouds survived only in the horizon band
        // outside the dome quad. Vanilla draws the dome with depth writes
        // masked off, unconditionally, so the sky rule is an unconditional
        // exception to the write-depth rule and must hold under both pack
        // shapes (with and without the water program's blend override).
        for (boolean waterBlendOff : new boolean[]{false, true}) {
            Path shaders = rasterStateFixture(
                    tempDir.resolve(waterBlendOff ? "off" : "on"), waterBlendOff);
            Files.writeString(shaders.resolve("gbuffers_skybasic.vsh"),
                    SIMPLE_VSH, StandardCharsets.UTF_8);
            Files.writeString(shaders.resolve("gbuffers_skybasic.fsh"),
                    SINGLE_FSH, StandardCharsets.UTF_8);
            Files.writeString(shaders.resolve("gbuffers_skytextured.vsh"),
                    SIMPLE_VSH, StandardCharsets.UTF_8);
            Files.writeString(shaders.resolve("gbuffers_skytextured.fsh"),
                    SINGLE_FSH, StandardCharsets.UTF_8);
            FacetPackCompiler compiler = new FacetPackCompiler();
            try (CompiledShaderPack compiled = compiler.compile(
                    shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
                for (String name : new String[]{
                        "gbuffers_skybasic", "gbuffers_skytextured"}) {
                    NonTerrainProgramCatalog.ProgramSpec spec = compiled
                            .nonTerrainPrograms().program(name).orElseThrow();
                    assertEquals(false, spec.depthWrite(),
                            name + " never writes depth (waterBlendOff="
                                    + waterBlendOff + ")");
                    // O-5 (shadow hunt 2): the sky stages are cull-free
                    // too - the dome, the void plane and the celestial
                    // quads are inside-out geometry, and culling eats
                    // their far sides. This reverses the pin this test
                    // originally carried ("keeps the main-stage cull
                    // rule"), which predated the O-5 disposition.
                    assertEquals(false, spec.faceCullEnabled(),
                            name + " never culls (waterBlendOff="
                                    + waterBlendOff + ")");
                }

                // The neighbouring rules are untouched by the sky exception:
                // opaque-stage and translucent programs still write depth,
                // and the shadow stage still writes the shadow depth.
                NonTerrainProgramCatalog.ProgramSpec entities = compiled
                        .nonTerrainPrograms().program("gbuffers_entities").orElseThrow();
                assertEquals(true, entities.depthWrite(),
                        "opaque-stage programs write depth");
                TerrainStageProgram terrainWater = compiled.terrainPrograms()
                        .programFor(TerrainPassKind.MAIN_TRANSLUCENT).orElseThrow();
                assertEquals(true, terrainWater.depthWrite(),
                        "translucent terrain writes depth under both blend shapes");
                NonTerrainProgramCatalog.ProgramSpec water = compiled
                        .nonTerrainPrograms().program("gbuffers_water").orElseThrow();
                assertEquals(true, water.depthWrite(),
                        "translucent catalog programs write depth under both blend shapes");
                NonTerrainProgramCatalog.ProgramSpec shadow = compiled
                        .nonTerrainPrograms().program("shadow").orElseThrow();
                assertEquals(true, shadow.depthWrite(), "shadow writes the shadow depth");
            }
        }
    }

    /**
     * Writes the blend-default fixture pack: every program draws to
     * colortex0 only, so the stage union has exactly one slot and a
     * catalog spec's attachment 0 carries the program's own blend state.
     * When {@code cloudsBlendOff} is set, the properties carry the
     * explicit {@code blend.gbuffers_clouds = off} override.
     */
    private static Path blendDefaultFixture(Path tempDir, boolean cloudsBlendOff)
            throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        if (cloudsBlendOff) {
            Files.writeString(shaders.resolve("shaders.properties"), """
                    blend.gbuffers_clouds = off
                    """, StandardCharsets.UTF_8);
        }
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), SINGLE_FSH, StandardCharsets.UTF_8);
        for (String name : new String[]{
                "gbuffers_skybasic", "gbuffers_skytextured", "gbuffers_clouds",
                "gbuffers_weather", "gbuffers_hand_water", "gbuffers_block_translucent",
                "gbuffers_entities", "gbuffers_entities_translucent",
                "gbuffers_particles_translucent"}) {
            Files.writeString(shaders.resolve(name + ".vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
            Files.writeString(shaders.resolve(name + ".fsh"), SINGLE_FSH, StandardCharsets.UTF_8);
        }
        Files.writeString(shaders.resolve("gbuffers_water.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.fsh"), SINGLE_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);
        return shaders;
    }

    @Test
    void translucentCatalogProgramsDefaultToAlphaBlend(@TempDir Path tempDir)
            throws IOException {
        // O-5 (shadow hunt 2): buildBlendSpec composed every non-terrain
        // program over the opaque default, so a pack that does not spell
        // blend.* drew its translucent catalog programs - rain, snow,
        // clouds, translucent entities and blocks, the water programs -
        // as opaque rectangles. The translucent stages now default to alpha
        // blending, as the translucent terrain kinds already did. The
        // textured sky is the one exception (item 6-継, q-facet-v040-1095):
        // the sun/moon textures have no alpha, so their quads take vanilla
        // renderSky's additive blend as a built-in, not the alpha default -
        // under alpha blending the texture ground painted a dark plate
        // around the sun.
        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                blendDefaultFixture(tempDir.resolve("plain"), false), Map.of(),
                PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            for (String name : new String[]{
                    "gbuffers_clouds", "gbuffers_weather",
                    "gbuffers_water", "gbuffers_hand_water", "gbuffers_block_translucent",
                    "gbuffers_entities_translucent", "gbuffers_particles_translucent"}) {
                NonTerrainProgramCatalog.ProgramSpec spec = compiled.nonTerrainPrograms()
                        .program(name).orElseThrow();
                assertEquals(AttachmentBlendSpec.alphaBlend(),
                        spec.blendSpec().forAttachment(0),
                        name + " defaults to alpha blending");
            }
            assertEquals(new AttachmentBlendSpec(true,
                            BlendFactor.SRC_ALPHA, BlendFactor.ONE, BlendOp.ADD,
                            BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD,
                            AttachmentBlendSpec.WRITE_RGBA),
                    compiled.nonTerrainPrograms().program("gbuffers_skytextured")
                            .orElseThrow().blendSpec().forAttachment(0),
                    "gbuffers_skytextured defaults to vanilla's additive celestial blend");
            // The opaque stages keep the overwrite default.
            for (String name : new String[]{"gbuffers_skybasic", "gbuffers_entities"}) {
                NonTerrainProgramCatalog.ProgramSpec spec = compiled.nonTerrainPrograms()
                        .program(name).orElseThrow();
                assertEquals(AttachmentBlendSpec.opaque(),
                        spec.blendSpec().forAttachment(0),
                        name + " stays opaque by default");
            }
            // Culling is a separate axis (O-5): the sky, cloud and weather
            // stages are cull-free, the translucent entity stage is not -
            // translucency alone does not free a stage from culling.
            for (String name : new String[]{
                    "gbuffers_skybasic", "gbuffers_skytextured",
                    "gbuffers_clouds", "gbuffers_weather"}) {
                NonTerrainProgramCatalog.ProgramSpec spec = compiled.nonTerrainPrograms()
                        .program(name).orElseThrow();
                assertEquals(false, spec.faceCullEnabled(), name + " never culls");
            }
            for (String name : new String[]{
                    "gbuffers_entities", "gbuffers_entities_translucent", "gbuffers_water"}) {
                NonTerrainProgramCatalog.ProgramSpec spec = compiled.nonTerrainPrograms()
                        .program(name).orElseThrow();
                assertEquals(true, spec.faceCullEnabled(), name + " culls");
            }
        }

        // A declared blend mode still wins over the stage default: the
        // explicit off on clouds restores the opaque overwrite for that
        // program alone.
        try (CompiledShaderPack compiled = compiler.compile(
                blendDefaultFixture(tempDir.resolve("off"), true), Map.of(),
                PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            NonTerrainProgramCatalog.ProgramSpec clouds = compiled.nonTerrainPrograms()
                    .program("gbuffers_clouds").orElseThrow();
            assertEquals(AttachmentBlendSpec.opaque(),
                    clouds.blendSpec().forAttachment(0),
                    "declared blend.gbuffers_clouds = off beats the alpha default");
            NonTerrainProgramCatalog.ProgramSpec weather = compiled.nonTerrainPrograms()
                    .program("gbuffers_weather").orElseThrow();
            assertEquals(AttachmentBlendSpec.alphaBlend(),
                    weather.blendSpec().forAttachment(0),
                    "the override is per-program: weather keeps the alpha default");
        }
    }

    @Test
    void scatteredBlendSpecPlacesEntriesAndPadsWithNoWrite() {
        BlendStateSpec local = new BlendStateSpec(List.of(
                AttachmentBlendSpec.opaque(), AttachmentBlendSpec.alphaBlend()));
        BlendStateSpec scattered = local.scattered(new int[]{2, 0}, 3);
        assertEquals(AttachmentBlendSpec.alphaBlend(), scattered.forAttachment(0));
        assertEquals(AttachmentBlendSpec.noWrite(), scattered.forAttachment(1));
        assertEquals(AttachmentBlendSpec.opaque(), scattered.forAttachment(2));
        assertThrows(IllegalArgumentException.class,
                () -> local.scattered(new int[]{1, 1}, 3),
                "two entries on one slot is a composition bug, not a merge");
    }

    @Test
    void noIndependentBlendFallbackFlattensToTheFirstDeclaredState() {
        // A stage-scattered spec whose attachment 0 is another program's
        // no-write padding: flattening to attachment 0 (the pre-T0-6 fallback)
        // would silence the program on devices without independentBlend.
        BlendStateSpec scattered = new BlendStateSpec(List.of(AttachmentBlendSpec.alphaBlend()))
                .scattered(new int[]{2}, 3);
        BlendStateSpec effective = PackPipelineFactory.effectiveBlendSpec(scattered, false);
        assertTrue(effective.uniformAcrossAttachments());
        assertEquals(AttachmentBlendSpec.alphaBlend(), effective.forAttachment(0),
                "the fallback shares the program's declared state, not the padding");
        assertEquals(AttachmentBlendSpec.alphaBlend(), effective.forAttachment(2));
    }
}

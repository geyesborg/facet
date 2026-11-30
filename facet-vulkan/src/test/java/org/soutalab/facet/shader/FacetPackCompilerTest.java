package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.NonTerrainPackTarget;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass;
import org.soutalab.facet.core.shader.SpirvModuleBundle;
import org.soutalab.facet.core.shader.TerrainPackProgramSet;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.core.shader.TerrainStageProgram;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;
import org.soutalab.facet.shader.compiler.CompiledShaderPack;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FacetPackCompilerTest {

    private static final String COMMON_GLSL = """
            // Shared helper included via #include
            vec4 boostColor(vec4 c) {
                return c * vec4(1.0);
            }
            """;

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
            #include "/common.glsl"
            uniform sampler2D gtexture;
            uniform float myDayFactor;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                gl_FragData[0] = boostColor(texture2D(gtexture, texcoord) * tint) * myDayFactor;
            }
            """;

    private static final String ENTITY_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String ENTITY_FSH = """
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

    @Test
    void compilesMiniPackEndToEndIntoNativeContractsWithRealShaderc(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);

        Files.writeString(shaders.resolve("shaders.properties"), """
                uniform.float.myDayFactor = clamp(sunAngle * 2.0, 0.0, 1.0)
                flip.prepare.colortex0 = false
                flip.prepare.colortex1 = true
                flip.composite1.colortex0 = true
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("block.properties"), """
                block.10008 = minecraft:water
                block.10018 = minecraft:leaves
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("common.glsl"), COMMON_GLSL, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_entities.vsh"), ENTITY_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_entities.fsh"), ENTITY_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("prepare.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("prepare.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite1.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite1.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {

            // 1. PackExecutionPlan (Interface 2)
            PackExecutionPlan plan = compiled.executionPlan();
            assertTrue(plan.targetNamed("shadowtex0").isPresent());
            assertTrue(plan.targetNamed("colortex0").isPresent());
            assertTrue(plan.targetNamed("depthtex0").isPresent());
            assertTrue(plan.uniformLayout().fieldNamed("myDayFactor").isPresent());

            List<OrderedPass> passes = plan.passes();
            assertTrue(passes.stream().anyMatch(p -> p instanceof OrderedPass.ShadowPass));
            assertTrue(passes.stream().anyMatch(p -> p instanceof OrderedPass.GBufferPass));
            var prepare = passes.stream().filter(OrderedPass.PreparePass.class::isInstance)
                    .map(OrderedPass.PreparePass.class::cast).findFirst().orElseThrow();
            assertEquals(List.of("colortex0"), prepare.outputTargets());
            assertEquals(List.of("colortex1"), prepare.flipTargets());
            var deferred = passes.stream().filter(OrderedPass.DeferredPass.class::isInstance)
                    .map(OrderedPass.DeferredPass.class::cast).findFirst().orElseThrow();
            assertEquals(deferred.outputTargets(), deferred.flipTargets());
            var composites = passes.stream().filter(OrderedPass.CompositePass.class::isInstance)
                    .map(OrderedPass.CompositePass.class::cast).toList();
            assertEquals(List.of("composite", "composite1"),
                    composites.stream().map(OrderedPass.CompositePass::name).toList());
            assertEquals(List.of("colortex0"), composites.get(0).flipTargets());
            assertEquals(List.of(), composites.get(1).flipTargets());
            OrderedPass.FinalPass finalPass = passes.stream()
                    .filter(p -> p instanceof OrderedPass.FinalPass)
                    .map(p -> (OrderedPass.FinalPass) p)
                    .findFirst()
                    .orElseThrow();
            assertEquals(List.of(OrderedPass.FinalPass.SWAPCHAIN), finalPass.outputTargets());
            assertTrue(finalPass.program().isPresent());
            assertEquals(SpirvModuleBundle.SPIRV_MAGIC, finalPass.program().get().vertexWords()[0]);
            assertEquals(SpirvModuleBundle.SPIRV_MAGIC, finalPass.program().get().fragmentWords()[0]);

            // 2. TerrainPackProgramSet (Interface 1)
            TerrainPackProgramSet terrain = compiled.terrainPrograms();
            assertTrue(terrain.hasShadowPass());
            assertTrue(terrain.vertexRequirements().mcEntity());
            assertEquals(2, terrain.vertexRequirements().auxiliaryBytesPerQuad());

            for (TerrainPassKind kind : TerrainPassKind.values()) {
                TerrainStageProgram prog = terrain.programFor(kind).orElseThrow(
                        () -> new AssertionError("Missing compiled terrain stage: " + kind));
                assertEquals(SpirvModuleBundle.SPIRV_MAGIC, prog.spirv().vertexWords()[0]);
                assertEquals(SpirvModuleBundle.SPIRV_MAGIC, prog.spirv().fragmentWords()[0]);
            }
            assertEquals(0.0f, terrain.programFor(TerrainPassKind.MAIN_SOLID).orElseThrow().alphaDiscardThreshold(), 1e-6f);
            assertEquals(0.1f, terrain.programFor(TerrainPassKind.MAIN_CUTOUT).orElseThrow().alphaDiscardThreshold(), 1e-6f);
            assertEquals(0.0001f, terrain.programFor(TerrainPassKind.MAIN_TRANSLUCENT).orElseThrow().alphaDiscardThreshold(), 1e-6f);

            // Method A (diagnosis T0-2, Wave 1 exit conditions): every kind links a
            // general-stream variant; both variants' plans carry the fetch bindings
            // (48 descs, 49 quads, 50 aux, plus 51 rects for the general variant);
            // the real-compiled vertex stages declare no inputs at all - every value
            // is pulled from the fetch buffers; and no u_RegionOffset uniform exists
            // for the harvest to zero-write.
            assertTrue(plan.uniformLayout().fieldNamed("u_RegionOffset").isEmpty(),
                    "u_RegionOffset must not exist as a pack uniform");
            for (TerrainPassKind kind : TerrainPassKind.values()) {
                TerrainStageProgram axisProgram = terrain.programFor(kind).orElseThrow();
                TerrainStageProgram generalProgram = terrain.generalProgramFor(kind).orElseThrow(
                        () -> new AssertionError("Missing general-stream variant: " + kind));
                assertFalse(axisProgram.generalStream());
                assertTrue(generalProgram.generalStream());
                assertFalse(java.util.Arrays.equals(
                                axisProgram.spirv().vertexWords(), generalProgram.spirv().vertexWords()),
                        "the two stream variants must compile to different vertex modules");
                for (TerrainStageProgram program : List.of(axisProgram, generalProgram)) {
                    var bindings = program.bindings().bindings();
                    for (int fetchBinding : new int[]{48, 49, 50}) {
                        assertTrue(bindings.stream().anyMatch(b -> b.binding() == fetchBinding
                                        && b.kind() == org.soutalab.facet.core.shader.DescriptorBindingPlan.Kind.STORAGE_BUFFER),
                                kind + " plan must carry fetch binding " + fetchBinding);
                    }
                    assertEquals(program.generalStream(), bindings.stream()
                                    .anyMatch(b -> b.binding() == 51),
                            kind + " rect binding must exist exactly for the general variant");
                    var vertexInfo = org.soutalab.facet.vulkan.pack.SpirvReflection.reflect(
                            program.spirv().vertexWords());
                    assertTrue(vertexInfo.inputs().isEmpty(),
                            kind + " vertex stage must declare no inputs, got " + vertexInfo.inputs());
                    assertTrue(compiled.namedBindingsFor("terrain:" + kind.name()
                                    + (program.generalStream() ? ":general" : "")).stream()
                                    .anyMatch(n -> n.binding() == 48
                                            && "FacetTerrainDescs".equals(n.name())),
                            kind + " named bindings must name the fetch descriptors");
                }
            }

            // 3. Single-block std140 UBO update via FFM MemorySegment
            compiled.frameState().sunAngle = 0.35f;
            PackExecutionPlan.PackUniformLayout.UniformField dayField =
                    plan.uniformLayout().fieldNamed("myDayFactor").orElseThrow();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment ubo = arena.allocate(plan.uniformLayout().blockSizeBytes());
                terrain.updateFrameUniforms(ubo, new FrameContext(5L, 120, 0.5f));
                assertEquals(0.70f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, dayField.offsetBytes()), 1e-5f);

                // 4. NonTerrainPackTarget (Interface 2 -> Lane 2)
                assertTrue(compiled.nonTerrainPrograms().program("gbuffers_entities").isPresent());
                ActiveRenderTargets dummyTargets = new ActiveRenderTargets(List.of(), null, 1280, 720);
                NonTerrainPackTarget target = compiled.nonTerrainPrograms().bindStageTarget(
                        "gbuffers_entities", dummyTargets, ubo, Map.of("gbuffers_entities", 0xCAFE_BABEL));
                assertEquals(0xCAFE_BABEL, target.pipelineHandle("gbuffers_entities"));
                assertEquals(NonTerrainPackTarget.NO_PIPELINE, target.pipelineHandle("gbuffers_nonexistent"));
            }

            // 5. BlockRenderingSettings from block.properties
            assertEquals(10008, compiled.blockSettings().resolveBlockId(new NamespacedId("minecraft", "water"), 0));
            assertEquals(10018, compiled.blockSettings().resolveBlockId(new NamespacedId("minecraft", "leaves"), 0));
        }
    }

    /**
     * Complementary's sky programs compare the pack-declared renderStage uniform
     * against Iris's MC_RENDER_STAGE_* preprocessor macros under #ifdef IS_IRIS.
     * The compiler's default environment defines must carry the macros with the
     * WorldRenderingPhase ordinal values (SUN=4, MOON=5); before they were added
     * the real ComplementaryReimagined r5.9.3 pack failed with
     * 'MC_RENDER_STAGE_SUN' : undeclared identifier.
     */
    @Test
    void compilesRenderStageComparisonsWithTheStandardDefines(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("gbuffers_skytextured.vsh"), """
                #version 120
                varying vec2 texcoord;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    gl_Position = ftransform();
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_skytextured.fsh"), """
                #version 120
                uniform int renderStage;
                varying vec2 texcoord;
                void main() {
                #ifdef IS_IRIS
                    bool isSun = renderStage == MC_RENDER_STAGE_SUN;
                    bool isMoon = renderStage == MC_RENDER_STAGE_MOON;
                #else
                    bool isSun = false;
                    bool isMoon = false;
                #endif
                    gl_FragColor = vec4(isSun ? 1.0 : 0.0, isMoon ? 1.0 : 0.0, texcoord.x, 1.0);
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            assertTrue(compiled.nonTerrainPrograms().programNames().contains("gbuffers_skytextured"));
        }
        assertTrue(FacetPackCompiler.defaultEnvironmentDefines(PackCompilerCapabilities.DEFAULT_VULKAN_13)
                .stream().anyMatch(p -> p.getKey().equals("MC_RENDER_STAGE_SUN") && p.getValue().equals("4")));
        assertTrue(FacetPackCompiler.defaultEnvironmentDefines(PackCompilerCapabilities.DEFAULT_VULKAN_13)
                .stream().anyMatch(p -> p.getKey().equals("MC_RENDER_STAGE_MOON") && p.getValue().equals("5")));
    }

    @Test
    void compilesShadowlessPackWithoutShadowPassOrShadowTargets(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), ENTITY_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), ENTITY_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            assertFalse(compiled.terrainPrograms().hasShadowPass());
            assertTrue(compiled.executionPlan().targetNamed("shadowtex0").isEmpty());
            assertTrue(compiled.executionPlan().passes().stream().noneMatch(p -> p instanceof OrderedPass.ShadowPass));
            assertFalse(compiled.terrainPrograms().vertexRequirements().mcEntity());
            assertEquals(0, compiled.terrainPrograms().vertexRequirements().auxiliaryBytesPerQuad());
        }
    }

    private static final String SHADOW_FSH_TWO_BUFFERS = """
            #version 120
            /* DRAWBUFFERS:01 */
            #include "/common.glsl"
            uniform sampler2D gtexture;
            uniform float myDayFactor;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                gl_FragData[0] = boostColor(texture2D(gtexture, texcoord) * tint) * myDayFactor;
                gl_FragData[1] = vec4(0.25, 0.5, 0.75, 1.0);
            }
            """;

    private static OrderedPass.ShadowPass shadowPassOf(CompiledShaderPack compiled) {
        return compiled.executionPlan().passes().stream()
                .filter(p -> p instanceof OrderedPass.ShadowPass)
                .map(p -> (OrderedPass.ShadowPass) p)
                .findFirst().orElseThrow();
    }

    private static Path writeShadowPack(Path tempDir, String shadowFsh) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shaders.properties"), """
                uniform.float.myDayFactor = clamp(sunAngle * 2.0, 0.0, 1.0)
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("common.glsl"), COMMON_GLSL, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.fsh"), shadowFsh, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);
        return shaders;
    }

    /**
     * The shadow stage's output list is the attachment set the executor renders into:
     * exactly one depth target (shadowtex0) plus the shadow colours the pack's shadow
     * programs declare. shadowtex1 is the second sampling view of the shadow depth -
     * it stays a render target and a gbuffer-stage input, but naming it as a second
     * shadow-stage output made the scope builder demote it to a colour attachment and
     * put a depth format at the head of the colour list both real packs died on at
     * shadow generation time (PACK-CONFIRM-LEG-VERDICTS-2026-11-29).
     */
    @Test
    void shadowPassOutputsCarryOneDepthAndTheDeclaredShadowColours(@TempDir Path tempDir) throws IOException {
        Path shaders = writeShadowPack(tempDir, TERRAIN_FSH);
        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            assertEquals(List.of("shadowtex0", "shadowcolor0"),
                    shadowPassOf(compiled).outputTargets(),
                    "one depth output plus the one declared shadow colour");
            assertTrue(compiled.executionPlan().targetNamed("shadowtex1").isPresent(),
                    "shadowtex1 remains a render target (the sampling side is untouched)");
            OrderedPass.GBufferPass gbuffers = compiled.executionPlan().passes().stream()
                    .filter(p -> p instanceof OrderedPass.GBufferPass)
                    .map(p -> (OrderedPass.GBufferPass) p)
                    .findFirst().orElseThrow();
            assertTrue(gbuffers.inputTargets().contains("shadowtex1"),
                    "the gbuffer stage still samples shadowtex1");
        }
    }

    /** The Complementary shape: the shadow source declares two draw buffers, so the stage attaches both shadow colours. */
    @Test
    void shadowPassOutputsWidenWithTwoDeclaredShadowColours(@TempDir Path tempDir) throws IOException {
        Path shaders = writeShadowPack(tempDir, SHADOW_FSH_TWO_BUFFERS);
        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            assertEquals(List.of("shadowtex0", "shadowcolor0", "shadowcolor1"),
                    shadowPassOf(compiled).outputTargets(),
                    "the stage attaches every shadow colour the shadow programs declare");
        }
    }

    /**
     * The plan-list contract (PACK-DEVLOST-DIAGNOSIS-2026-11-30, F2): the executor
     * transitions ONLY the targets a pass declares, but resolves descriptor writes
     * by program name - so the declared lists must cover what the programs actually
     * declare. A terrain program writing draw buffers 0 and 2 widens the gbuffer
     * stage's attachment set to both targets (in index order), and a deferred
     * program sampling colortex2 and shadowtex0 carries both in its input list.
     * The old hardcoded lists ([colortex0, depthtex0] out, [colortex0, depthtex0]
     * in) left colortex2 bound in COLOR_ATTACHMENT_OPTIMAL while sampled - the
     * leg-6 VUID-00344 shape.
     */
    @Test
    void passListsCoverTheTargetsTheProgramsDeclare(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        String terrainFshWide = """
                #version 120
                /* DRAWBUFFERS:02 */
                uniform sampler2D gtexture;
                varying vec2 texcoord;
                varying vec4 tint;
                void main() {
                    gl_FragData[0] = texture2D(gtexture, texcoord) * tint;
                    gl_FragData[1] = vec4(0.5);
                }
                """;
        String deferredFsh = """
                #version 120
                uniform sampler2D colortex0;
                uniform sampler2D colortex2;
                uniform sampler2D shadowtex0;
                varying vec2 texcoord;
                void main() {
                    gl_FragData[0] = texture2D(colortex0, texcoord)
                            + texture2D(colortex2, texcoord)
                            + texture2D(shadowtex0, texcoord);
                }
                """;
        Files.writeString(shaders.resolve("shaders.properties"), """
                uniform.float.myDayFactor = clamp(sunAngle * 2.0, 0.0, 1.0)
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("common.glsl"), COMMON_GLSL, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), terrainFshWide, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.fsh"), deferredFsh, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            OrderedPass.GBufferPass gbuffers = compiled.executionPlan().passes().stream()
                    .filter(p -> p instanceof OrderedPass.GBufferPass)
                    .map(p -> (OrderedPass.GBufferPass) p)
                    .findFirst().orElseThrow();
            assertEquals(List.of("colortex0", "colortex2", "depthtex0"), gbuffers.outputTargets(),
                    "the gbuffer scope attaches every draw target the terrain program declares, in index order");
            OrderedPass.DeferredPass deferred = compiled.executionPlan().passes().stream()
                    .filter(p -> p instanceof OrderedPass.DeferredPass)
                    .map(p -> (OrderedPass.DeferredPass) p)
                    .findFirst().orElseThrow();
            assertTrue(deferred.inputTargets().contains("colortex2"),
                    "a target the deferred program samples is transitioned before the pass: "
                            + deferred.inputTargets());
            assertTrue(deferred.inputTargets().contains("shadowtex0"),
                    "a shadow target the deferred program samples is transitioned before the pass: "
                            + deferred.inputTargets());
            assertTrue(deferred.inputTargets().contains("colortex0")
                            && deferred.inputTargets().contains("depthtex0"),
                    "the hardcoded floor stays: " + deferred.inputTargets());
        }
    }

    /**
     * The shadow-format contract (PACK-DEVLOST-DIAGNOSIS-2026-11-30, F3): a shadow
     * program's pipeline formats come from the SHADOW colour settings - the table
     * the shadowcolor render targets are built from - not from the colortex table.
     * With colortex0 declared R11F_G11F_B10F and shadowcolor0 at its default, the
     * shadow pipeline must carry R8G8B8A8_UNORM (the attachment's format) while the
     * main terrain pipeline keeps B10G11R11_UFLOAT_PACK32. Reading the colortex
     * table for shadow programs was the leg-6 VUID-08910 shape exactly: pipeline
     * B10G11R11_UFLOAT_PACK32 against an R8G8B8A8_UNORM attachment.
     */
    @Test
    void shadowProgramsTakeTheirFormatsFromTheShadowTable(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        String formattedFsh = """
                #version 120
                /*
                const int colortex0Format = R11F_G11F_B10F;
                */
                #include "/common.glsl"
                uniform sampler2D gtexture;
                uniform float myDayFactor;
                varying vec2 texcoord;
                varying vec4 tint;
                void main() {
                    gl_FragData[0] = boostColor(texture2D(gtexture, texcoord) * tint) * myDayFactor;
                }
                """;
        Files.writeString(shaders.resolve("shaders.properties"), """
                uniform.float.myDayFactor = clamp(sunAngle * 2.0, 0.0, 1.0)
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("common.glsl"), COMMON_GLSL, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.fsh"), formattedFsh, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), formattedFsh, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            TerrainStageProgram shadow = compiled.terrainPrograms()
                    .programFor(TerrainPassKind.SHADOW_SOLID).orElseThrow();
            assertEquals(List.of(org.lwjgl.vulkan.VK10.VK_FORMAT_R8G8B8A8_UNORM),
                    shadow.targetFormats().colorFormats(),
                    "the shadow pipeline carries the shadowcolor attachment's format");
            TerrainStageProgram main = compiled.terrainPrograms()
                    .programFor(TerrainPassKind.MAIN_SOLID).orElseThrow();
            assertEquals(List.of(org.lwjgl.vulkan.VK10.VK_FORMAT_B10G11R11_UFLOAT_PACK32),
                    main.targetFormats().colorFormats(),
                    "the main pipeline still reads the colortex table");
            assertEquals(org.lwjgl.vulkan.VK10.VK_FORMAT_R8G8B8A8_UNORM,
                    compiled.executionPlan().targetNamed("shadowcolor0").orElseThrow().format(),
                    "pipeline and attachment agree on the shadow colour format");
        }
    }

    /**
     * The stage-order contract (NEON-PACK-DIAGNOSIS-2026-11-30, T0-7): the plan must
     * follow the Iris/OptiFine canonical order - opaque G-buffers, the depthtex1
     * snapshot, the deferred passes, the translucent G-buffers, the depthtex2
     * snapshot, composite, final. The old single GBufferPass ran the translucent
     * kinds (water, and with them the hand/weather/particle tail) BEFORE the
     * deferred passes, so deferred lighting overwrote them wholesale, and both
     * depth copies trailed the whole stage, leaving depthtex1 == depthtex0 ==
     * depthtex2 at composite time and the water depth (depthtex1 - depthtex0)
     * permanently zero.
     */
    @Test
    void planSplitsTheGBufferStageAroundTheDeferredPasses(@TempDir Path tempDir) throws IOException {
        Path shaders = writeStageOrderPack(tempDir, true);
        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            List<OrderedPass> passes = compiled.executionPlan().passes();
            List<OrderedPass.GBufferPass> halves = passes.stream()
                    .filter(p -> p instanceof OrderedPass.GBufferPass)
                    .map(p -> (OrderedPass.GBufferPass) p)
                    .toList();
            assertEquals(2, halves.size(), "the G-buffer stage is exactly two halves");
            OrderedPass.GBufferPass opaque = halves.get(0);
            OrderedPass.GBufferPass translucent = halves.get(1);
            assertFalse(opaque.translucent(), "the first half is the opaque half");
            assertEquals(
                    List.of(TerrainPassKind.MAIN_SOLID, TerrainPassKind.MAIN_CUTOUT),
                    opaque.terrainKinds(), "the opaque half carries solid/cutout only");
            assertTrue(translucent.translucent(), "the second half is the translucent half");
            assertEquals(List.of(TerrainPassKind.MAIN_TRANSLUCENT), translucent.terrainKinds(),
                    "the translucent half carries the translucent kind only");
            assertEquals(opaque.inputTargets(), translucent.inputTargets(),
                    "both halves declare the one stage scope (inputs)");
            assertEquals(opaque.outputTargets(), translucent.outputTargets(),
                    "both halves declare the one stage scope (outputs)");

            int copy1 = indexOfFirst(passes, p -> p instanceof OrderedPass.DepthCopyPass copy
                    && copy.destinationTarget().equals("depthtex1"));
            int copy2 = indexOfFirst(passes, p -> p instanceof OrderedPass.DepthCopyPass copy
                    && copy.destinationTarget().equals("depthtex2"));
            int deferred = indexOfFirst(passes, p -> p instanceof OrderedPass.DeferredPass);
            int composite = indexOfFirst(passes, p -> p instanceof OrderedPass.CompositePass);
            int last = indexOfFirst(passes, p -> p instanceof OrderedPass.FinalPass);
            assertTrue(passes.indexOf(opaque) < copy1, "opaque G-buffers precede the depthtex1 copy");
            assertTrue(copy1 < deferred, "the depthtex1 copy precedes the deferred passes");
            assertTrue(deferred < passes.indexOf(translucent),
                    "the deferred passes precede the translucent G-buffers");
            assertTrue(passes.indexOf(translucent) < copy2,
                    "the translucent G-buffers precede the depthtex2 copy");
            assertTrue(copy2 < composite, "the depthtex2 copy precedes the composite passes");
            assertTrue(composite < last, "the composite passes precede the final pass");

            OrderedPass.DepthCopyPass depthCopy = (OrderedPass.DepthCopyPass) passes.get(copy1);
            assertEquals("depthtex0", depthCopy.sourceTarget());
            assertEquals(List.of("depthtex0"), depthCopy.inputTargets());
            assertEquals(List.of("depthtex1"), depthCopy.outputTargets());
            assertTrue(depthCopy.program().isEmpty(), "a depth copy carries no program");
        }
    }

    /**
     * The copies are structural, not deferred-driven: a pack with no deferred
     * programs still snapshots depthtex1 between the halves (composite programs
     * sample depthtex1) and depthtex2 after the translucent half.
     */
    @Test
    void planKeepsTheDepthCopiesWithoutDeferredPrograms(@TempDir Path tempDir) throws IOException {
        Path shaders = writeStageOrderPack(tempDir, false);
        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            List<OrderedPass> passes = compiled.executionPlan().passes();
            assertTrue(passes.stream().noneMatch(p -> p instanceof OrderedPass.DeferredPass));
            List<String> skeleton = passes.stream().map(p -> {
                if (p instanceof OrderedPass.GBufferPass gbuffer) {
                    return gbuffer.translucent() ? "gbuffer-translucent" : "gbuffer-opaque";
                }
                if (p instanceof OrderedPass.DepthCopyPass copy) {
                    return "copy->" + copy.destinationTarget();
                }
                return p.getClass().getSimpleName();
            }).toList();
            assertEquals(List.of(
                    "gbuffer-opaque", "copy->depthtex1",
                    "gbuffer-translucent", "copy->depthtex2",
                    "CompositePass", "FinalPass"), skeleton,
                    "the split and both copies survive with no deferred programs in the pack");
        }
    }

    private static int indexOfFirst(List<OrderedPass> passes,
                                    java.util.function.Predicate<OrderedPass> predicate) {
        for (int i = 0; i < passes.size(); i++) {
            if (predicate.test(passes.get(i))) {
                return i;
            }
        }
        return -1;
    }

    private static Path writeStageOrderPack(Path tempDir, boolean withDeferred) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shaders.properties"), """
                uniform.float.myDayFactor = clamp(sunAngle * 2.0, 0.0, 1.0)
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("common.glsl"), COMMON_GLSL, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        if (withDeferred) {
            Files.writeString(shaders.resolve("deferred.vsh"), POST_VSH, StandardCharsets.UTF_8);
            Files.writeString(shaders.resolve("deferred.fsh"), POST_FSH, StandardCharsets.UTF_8);
        }
        Files.writeString(shaders.resolve("composite.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);
        return shaders;
    }

    /**
     * The enablement contract (NEON-PACK-DIAGNOSIS T1-3): a
     * {@code program.<dim>/<name>.enabled} gate keeps its program out of the
     * plan when it evaluates false - the literal {@code false} of BSL's
     * default-off passes, and an option expression whose option the pack never
     * turns on (the old evaluation defaulted unknown options to true, so
     * option-gated passes always ran). A gate that evaluates true, and
     * ungated programs, compile as before.
     */
    @Test
    void disabledProgramsStayOutOfThePlan(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Path world0 = shaders.resolve("world0");
        Files.createDirectories(world0);
        Files.writeString(shaders.resolve("common.glsl"), COMMON_GLSL, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shaders.properties"), """
                program.world0/composite2.enabled = false
                program.world0/composite3.enabled = MOTION_BLUR
                program.world0/composite1.enabled = true
                """, StandardCharsets.UTF_8);
        Files.writeString(world0.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(world0.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        for (String name : List.of("composite", "composite1", "composite2", "composite3", "final")) {
            Files.writeString(world0.resolve(name + ".vsh"), POST_VSH, StandardCharsets.UTF_8);
            Files.writeString(world0.resolve(name + ".fsh"), POST_FSH, StandardCharsets.UTF_8);
        }
        // The gated program's option is a declared pack option (a commented
        // #define, the BSL settings shape): declared, default off, and
        // referenced by an #ifdef like every real option - an unreferenced
        // define never enters the pack's option set. The first compile below
        // leaves it off; the second turns it on by override.
        Files.writeString(world0.resolve("composite3.fsh"), """
                //#define MOTION_BLUR
                #version 120
                uniform sampler2D colortex0;
                varying vec2 texcoord;
                void main() {
                #ifdef MOTION_BLUR
                    gl_FragData[0] = texture2D(colortex0, texcoord);
                #else
                    gl_FragData[0] = texture2D(colortex0, texcoord);
                #endif
                }
                """, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            assertEquals(Set.of("world0/composite2", "world0/composite3"),
                    Set.copyOf(compiled.sourcePack().getDisabledPrograms()),
                    "both the literal gate and the undeclared-option gate resolve disabled");
            List<String> compositeNames = compiled.executionPlan().passes().stream()
                    .filter(p -> p instanceof OrderedPass.CompositePass)
                    .map(p -> ((OrderedPass.CompositePass) p).name())
                    .toList();
            assertEquals(List.of("composite", "composite1"), compositeNames,
                    "disabled composite passes never enter the plan");
            assertFalse(compiled.computeModules().containsKey("composite2"));
        }

        // The same gate opens when the pack's option is actually on.
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of("MOTION_BLUR", "true"), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            List<String> compositeNames = compiled.executionPlan().passes().stream()
                    .filter(p -> p instanceof OrderedPass.CompositePass)
                    .map(p -> ((OrderedPass.CompositePass) p).name())
                    .toList();
            assertEquals(List.of("composite", "composite1", "composite3"), compositeNames,
                    "an enabled option gate lets its program into the plan");
        }
    }

    /**
     * The render-target directive contract (NEON-PACK-DIAGNOSIS T1-3): the
     * plan's target specs carry the pack's own per-target directives -
     * {@code colortexNClear=false} (the history targets the executor must
     * LOAD, not clear), {@code colortexNMipmapEnabled} (the mip chain),
     * {@code size.buffer.*} per-axis sizing (relative scales and absolute
     * extents) - and a pass' {@code scale.*} directive becomes its plan
     * viewport. Before this wave the compiler hardcoded scale 1.0, clear
     * always, no mipmaps, and no viewport.
     */
    @Test
    void renderTargetSpecsCarryThePacksDirectives(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("common.glsl"), COMMON_GLSL, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shaders.properties"), """
                size.buffer.colortex1 = 0.5 0.25
                size.buffer.colortex2 = 512 256
                scale.composite = 0.5 0.25 0.125
                """, StandardCharsets.UTF_8);
        String compositeFsh = """
                #version 120
                /*
                const bool colortex1Clear = false;
                const bool colortex1MipmapEnabled = true;
                */
                uniform sampler2D colortex0;
                varying vec2 texcoord;
                void main() {
                    gl_FragData[0] = texture2D(colortex0, texcoord);
                }
                """;
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.fsh"), compositeFsh, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            PackExecutionPlan plan = compiled.executionPlan();
            var colortex0 = plan.targetNamed("colortex0").orElseThrow();
            assertTrue(colortex0.clear(), "an undirected target keeps the clearing default");
            assertFalse(colortex0.mipmapEnabled());
            assertEquals(1.0f, colortex0.sizeScale());

            var colortex1 = plan.targetNamed("colortex1").orElseThrow();
            assertFalse(colortex1.clear(), "colortex1Clear=false reaches the spec");
            assertTrue(colortex1.mipmapEnabled(), "colortex1MipmapEnabled reaches the spec");
            assertEquals(0.5f, colortex1.sizeScale(), "relative size.buffer scales X");
            assertEquals(0.25f, colortex1.sizeScaleY(), "relative size.buffer scales Y");

            var colortex2 = plan.targetNamed("colortex2").orElseThrow();
            assertEquals(512, colortex2.fixedWidth(), "absolute size.buffer fixes the width");
            assertEquals(256, colortex2.fixedHeight(), "absolute size.buffer fixes the height");

            OrderedPass.CompositePass composite = plan.passes().stream()
                    .filter(p -> p instanceof OrderedPass.CompositePass)
                    .map(p -> (OrderedPass.CompositePass) p)
                    .findFirst().orElseThrow();
            assertEquals(0.5f, composite.viewport().scale(), "scale.* becomes the pass viewport");
            assertEquals(0.25f, composite.viewport().offsetX());
            assertEquals(0.125f, composite.viewport().offsetY());
        }
    }

    /**
     * The custom-image contract (NEON-PACK-DIAGNOSIS T1-4b): {@code image.*}
     * directives become the plan's custom image specs - name, sampler name,
     * Vulkan format, extent, depth, clear flag and relative sizing - which
     * the executor allocates as GENERAL-layout images. Before this wave the
     * parsed directives had no consumer at all.
     */
    @Test
    void customImagesRideIntoThePlan(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("common.glsl"), COMMON_GLSL, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shaders.properties"), """
                image.voxel_img = voxel_img RED_INTEGER R16UI UNSIGNED_SHORT false false 128 128 64
                image.puddle_img = puddle_img RED_INTEGER R8UI UNSIGNED_BYTE true false 128 128
                image.rel_img = rel_img RGBA RGBA16F FLOAT false true 0.5 0.25
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            List<PackExecutionPlan.CustomImageSpec> images = compiled.executionPlan().customImages();
            assertEquals(3, images.size(), "every image.* directive reaches the plan: " + images);
            Map<String, PackExecutionPlan.CustomImageSpec> byName = images.stream()
                    .collect(java.util.stream.Collectors.toMap(
                            PackExecutionPlan.CustomImageSpec::name, java.util.function.Function.identity()));
            var voxel = byName.get("voxel_img");
            assertEquals("voxel_img", voxel.samplerName());
            assertEquals(org.lwjgl.vulkan.VK10.VK_FORMAT_R16_UINT, voxel.format());
            assertEquals(128, voxel.width());
            assertEquals(128, voxel.height());
            assertEquals(64, voxel.depth(), "a three-extent image is a 3D image");
            assertFalse(voxel.clear());
            var puddle = byName.get("puddle_img");
            assertEquals(org.lwjgl.vulkan.VK10.VK_FORMAT_R8_UINT, puddle.format());
            assertEquals(1, puddle.depth());
            assertTrue(puddle.clear(), "the clear flag rides into the spec");
            var rel = byName.get("rel_img");
            assertEquals(org.lwjgl.vulkan.VK10.VK_FORMAT_R16G16B16A16_SFLOAT, rel.format());
            assertEquals(0.5f, rel.relativeWidth());
            assertEquals(0.25f, rel.relativeHeight());
        }
    }

    private static final String COMPUTE_SAMPLE_WRITE = """
            #version 120
            layout(local_size_x = 1, local_size_y = 1) in;
            uniform sampler2D %s;
            layout(rgba8) uniform image2D %s;
            void main() {
                imageStore(%s, ivec2(0, 0), texture2D(%s, vec2(0.5)));
            }
            """;

    /**
     * The compute placement contract (NEON-PACK-DIAGNOSIS T1-4b): begin
     * compute opens the frame; the shadow companions and shadowcomp run
     * AFTER the shadow pass whose targets they consume (the previous shape
     * never admitted shadowcomp at all, and ran shadow compute ahead of the
     * pass); a pass' compute companions follow their own graphics pass. The
     * pass edges come from the compiled bindings: sampled targets are
     * inputs, storage targets outputs.
     */
    @Test
    void computePassesArePlacedAndEdgedFromTheirBindings(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("common.glsl"), COMMON_GLSL, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("begin.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("begin.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("begin.csh"),
                COMPUTE_SAMPLE_WRITE.formatted("colortex0", "colortex1", "colortex1", "colortex0"),
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadowcomp.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadowcomp.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadowcomp.csh"),
                COMPUTE_SAMPLE_WRITE.formatted("shadowcolor0", "colortex0", "colortex0", "shadowcolor0"),
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.csh"),
                COMPUTE_SAMPLE_WRITE.formatted("colortex0", "colortex1", "colortex1", "colortex0"),
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            List<OrderedPass> passes = compiled.executionPlan().passes();
            List<OrderedPass.ComputePass> compute = passes.stream()
                    .filter(p -> p instanceof OrderedPass.ComputePass)
                    .map(p -> (OrderedPass.ComputePass) p)
                    .toList();
            assertEquals(List.of("begin", "shadowcomp", "composite"),
                    compute.stream().map(OrderedPass.ComputePass::name).toList(),
                    "every compute program of the pack enters the plan exactly once");
            assertEquals(OrderedPass.ComputeStage.BEGIN, compute.get(0).stage());
            assertEquals(0, passes.indexOf(compute.get(0)), "begin compute opens the frame");
            assertEquals(OrderedPass.ComputeStage.SHADOW, compute.get(1).stage());
            int shadowPass = indexOfFirst(passes, p -> p instanceof OrderedPass.ShadowPass);
            assertTrue(shadowPass >= 0 && shadowPass < passes.indexOf(compute.get(1)),
                    "shadowcomp runs after the shadow pass whose colours it reads");
            assertEquals(List.of("shadowcolor0"), compute.get(1).inputTargets(),
                    "a sampled target is a compute input");
            assertEquals(List.of("colortex0"), compute.get(1).outputTargets(),
                    "a storage target is a compute output");
            assertEquals(OrderedPass.ComputeStage.COMPOSITE, compute.get(2).stage());
            int compositePass = indexOfFirst(passes, p -> p instanceof OrderedPass.CompositePass);
            assertTrue(compositePass >= 0 && compositePass < passes.indexOf(compute.get(2)),
                    "a pass' compute companions follow their graphics pass");
            assertEquals(List.of("colortex0"), compute.get(2).inputTargets());
            assertEquals(List.of("colortex1"), compute.get(2).outputTargets());
            assertTrue(compiled.computeModules().keySet()
                            .containsAll(List.of("begin", "shadowcomp", "composite")),
                    "the executor's compute module table carries every compute pass");
        }
    }
}

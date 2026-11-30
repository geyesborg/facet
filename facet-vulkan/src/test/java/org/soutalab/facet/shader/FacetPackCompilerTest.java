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
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.shader.uniforms.Std140UniformPacker;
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

    private static final String WATER_VSH = """
            #version 120
            attribute vec4 at_tangent;
            varying vec2 texcoord;
            varying vec3 binormal;
            varying vec3 tangentv;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                binormal = normalize(gl_NormalMatrix * cross(at_tangent.xyz, gl_Normal.xyz) * at_tangent.w);
                tangentv = normalize(gl_NormalMatrix * at_tangent.xyz);
                gl_Position = ftransform();
            }
            """;

    private static final String WATER_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec3 binormal;
            varying vec3 tangentv;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord)
                        + vec4(binormal * 0.001 + tangentv * 0.001, 0.0);
            }
            """;

    /**
     * The at_tangent contract (Neon at_tangent ruling, Wave 3): a water program in
     * the BSL/Complementary shape - at_tangent declared and used unguarded, as both
     * yardstick packs do at default settings - must compile through the production
     * compiler to vertex stages with NO inputs at all, on both quad streams. Before
     * the fix the declaration survived as a location-13 vertex input no Lane 1 draw
     * binds (VUID-vkCmdDraw-None-04007 on every water frame, and a zero tangent
     * collapsing the water TBN to NaN in BSL).
     */
    @Test
    void waterProgramWithTangentCompilesToZeroVertexInputs(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("common.glsl"), COMMON_GLSL, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.vsh"), WATER_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.fsh"), WATER_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        CompiledShaderPack pack;
        try {
            pack = compiler.compile(
                    shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13);
        } catch (Throwable failure) {
            // Same self-diagnosing form as PackAttributeSemanticsContractTest: the
            // CI console prints only the exception class and top frame for the
            // failure itself, so flatten the whole cause chain into the assertion
            // message - and echo it to stdout as well, since test standard output
            // does reach the CI log.
            StringBuilder chain = new StringBuilder("compile threw:");
            for (Throwable t = failure; t != null; t = t.getCause()) {
                chain.append(" [").append(t.getClass().getSimpleName()).append(": ")
                        .append(String.valueOf(t.getMessage()).replace('\n', ' '))
                        .append("]");
            }
            StackTraceElement[] trace = failure.getStackTrace();
            for (int i = 0; i < Math.min(6, trace.length); i++) {
                chain.append(" at ").append(trace[i]);
            }
            System.out.println("WATER-TANGENT DIAGNOSTIC " + chain);
            failure.printStackTrace(System.out);
            throw new AssertionError(chain.toString());
        }
        try (CompiledShaderPack compiled = pack) {
            TerrainPackProgramSet terrain = compiled.terrainPrograms();
            // The contract's subject is the water program (MAIN_TRANSLUCENT) and the
            // terrain program it shares the pack with: both must exist in both stream
            // variants with zero vertex inputs. Kinds this minimal pack does not
            // provide programs for follow the compiler's fallback rules (covered by
            // the full-pack end-to-end test) and are skipped when a variant is absent.
            for (TerrainPassKind kind : TerrainPassKind.values()) {
                boolean required = kind == TerrainPassKind.MAIN_TRANSLUCENT
                        || kind == TerrainPassKind.MAIN_SOLID;
                var axisProgram = terrain.programFor(kind);
                var generalProgram = terrain.generalProgramFor(kind);
                if (required) {
                    assertTrue(axisProgram.isPresent() && generalProgram.isPresent(),
                            "the " + kind + " program must compile in both stream variants");
                }
                for (var program : List.of(axisProgram, generalProgram)) {
                    program.ifPresent(p -> {
                        var vertexInfo = org.soutalab.facet.vulkan.pack.SpirvReflection.reflect(
                                p.spirv().vertexWords());
                        assertTrue(vertexInfo.inputs().isEmpty(),
                                kind + " (general=" + p.generalStream()
                                        + ") vertex stage must declare no inputs - no location 13 - got "
                                        + vertexInfo.inputs());
                    });
                }
            }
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

    /**
     * Diagnosis T1-2 (Wave 3): the per-program constants and the injected
     * uniform supply. A terrain program's alpha discard threshold and render
     * stage are fixed by its pass kind, so both are baked as compile-time
     * constants and never become block members; a catalog program's render
     * stage varies per captured draw, so it stays a member with a writer. The
     * transformer-injected fog set and colour modulator carry real writers
     * over the frame state, and frameCounter reads the state's single source
     * even when the engine frame id disagrees with it.
     */
    @Test
    void bakesPerProgramConstantsAndSuppliesInjectedUniforms(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), """
                #version 120
                uniform int renderStage;
                varying vec2 texcoord;
                varying float stageBit;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    stageBit = renderStage == MC_RENDER_STAGE_TERRAIN_SOLID ? 1.0 : 0.0;
                    gl_Position = ftransform();
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), """
                #version 120
                uniform sampler2D gtexture;
                uniform int renderStage;
                varying vec2 texcoord;
                varying float stageBit;
                void main() {
                    vec4 c = texture2D(gtexture, texcoord);
                    gl_FragData[0] = vec4(c.rgb, c.a + stageBit * 0.0 + float(renderStage) * 0.0);
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_entities.vsh"), ENTITY_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_entities.fsh"), """
                #version 120
                uniform sampler2D gtexture;
                uniform int renderStage;
                varying vec2 texcoord;
                void main() {
                    vec4 c = texture2D(gtexture, texcoord);
                    gl_FragData[0] = vec4(c.rgb, c.a + float(renderStage) * 0.0);
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            PackExecutionPlan plan = compiled.executionPlan();
            assertTrue(compiled.terrainPrograms()
                    .programFor(TerrainPassKind.MAIN_SOLID).isPresent());
            assertTrue(compiled.nonTerrainPrograms().program("gbuffers_entities").isPresent());

            // Baked, not carried: neither the injected alpha-test uniform nor
            // the terrain renderStage is a plan field.
            assertTrue(plan.uniformLayout().fieldNamed("iris_currentAlphaTest").isEmpty(),
                    "the alpha discard threshold is baked per program, not carried");
            // The catalog program's renderStage stays a member (per-draw patch).
            var renderStage = plan.uniformLayout().fieldNamed("renderStage");
            assertTrue(renderStage.isPresent(),
                    "the catalog renderStage stays a plan field for the per-draw patch");
            // The injected fog set carries writers. (The colour modulator is
            // asserted on the standard packer below: the catalog patch injects
            // its member only for colour-less instanced programs, which this
            // synthetic pack does not contain.)
            for (String name : List.of("iris_FogDensity", "iris_FogStart", "iris_FogEnd",
                    "iris_FogColor")) {
                assertTrue(plan.uniformLayout().fieldNamed(name).isPresent(),
                        "injected uniform " + name + " must be a plan field with a writer");
            }

            // The writers read the frame state: fog span and colour (with the
            // host alpha), and the frame counter from the state alone - the
            // engine frame id passed here would give a different count under
            // the old dual-source write.
            compiled.frameState().fogDensity = 0.125f;
            compiled.frameState().fogStart = 33.0f;
            compiled.frameState().fogEnd = 99.0f;
            compiled.frameState().fogColor.set(0.25f, 0.5f, 0.75f);
            compiled.frameState().fogColorAlpha = 0.5f;
            compiled.frameState().frameCounter = 424242;
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment ubo = arena.allocate(plan.uniformLayout().blockSizeBytes());
                compiled.terrainPrograms().updateFrameUniforms(
                        ubo, new FrameContext(999_999_999L, 120, 0.5f));
                assertEquals(0.125f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED,
                        plan.uniformLayout().fieldNamed("iris_FogDensity").orElseThrow()
                                .offsetBytes()), 1e-6f);
                assertEquals(33.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED,
                        plan.uniformLayout().fieldNamed("iris_FogStart").orElseThrow()
                                .offsetBytes()), 1e-6f);
                assertEquals(99.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED,
                        plan.uniformLayout().fieldNamed("iris_FogEnd").orElseThrow()
                                .offsetBytes()), 1e-6f);
                long fogColor = plan.uniformLayout().fieldNamed("iris_FogColor")
                        .orElseThrow().offsetBytes();
                assertEquals(0.25f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, fogColor), 1e-6f);
                assertEquals(0.5f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, fogColor + 4), 1e-6f);
                assertEquals(0.75f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, fogColor + 8), 1e-6f);
                assertEquals(0.5f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, fogColor + 12), 1e-6f);
                assertEquals(424242, ubo.get(ValueLayout.JAVA_INT_UNALIGNED,
                        plan.uniformLayout().fieldNamed("frameCounter").orElseThrow()
                                .offsetBytes()));
            }
        }

        // The colour modulator's writer on the standard packer: wherever the
        // member exists (the colour-less instanced programs the transformer
        // injects it into), the value behind it is the frame state's colour -
        // white by default, the GL initial colour - not the harvest's zeros.
        ShaderFrameState stdState = new ShaderFrameState();
        Std140UniformPacker stdPacker = Std140UniformPacker.buildStandard(null, stdState);
        PackExecutionPlan.PackUniformLayout stdLayout = stdPacker.layout();
        var modulatorField = stdLayout.fieldNamed("iris_ColorModulator").orElseThrow();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(stdLayout.blockSizeBytes());
            stdPacker.writeFrame(ubo, new FrameContext(1L, 0, 0.0f), stdState);
            assertEquals(1.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED,
                    modulatorField.offsetBytes()), 1e-6f);
            assertEquals(1.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED,
                    modulatorField.offsetBytes() + 12), 1e-6f);
        }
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
}

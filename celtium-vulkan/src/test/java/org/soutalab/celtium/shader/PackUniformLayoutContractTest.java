/*
 * Built-in shader pack engine for Celtium (LGPL-3.0).
 */
package org.soutalab.celtium.shader;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.celtium.core.frame.FrameContext;
import org.soutalab.celtium.core.shader.PackExecutionPlan;
import org.soutalab.celtium.core.shader.PackExecutionPlan.OrderedPass;
import org.soutalab.celtium.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.celtium.core.shader.SpirvModuleBundle;
import org.soutalab.celtium.shader.compiler.CeltiumPackCompiler;
import org.soutalab.celtium.shader.compiler.CompiledShaderPack;
import org.soutalab.celtium.shader.features.PackCompilerCapabilities;
import org.soutalab.celtium.shader.transform.PatchShaderType;
import org.soutalab.celtium.shader.transform.TransformPatcher;
import org.soutalab.celtium.shader.uniforms.ShaderFrameState;
import org.soutalab.celtium.shader.uniforms.Std140UniformPacker;
import org.soutalab.celtium.vulkan.pack.SpirvReflection;
import org.soutalab.celtium.vulkan.shader.ModGlslTranslator;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The layout contract the G3 fidelity seat escaped through
 * (G3-FIDELITY-SEAT-HUNT-2026-11-30): the executor binds ONE uniform buffer -
 * the plan's {@link PackUniformLayout}, written by the packer - for every
 * program of a pack, so the block a program's compiled SPIR-V declares must be
 * that layout for the members the program carries. Before this contract, no
 * test compared the SPIR-V side's member offsets against the plan: fullscreen
 * programs read the transformer-injected {@code iris_ProjectionMatrix} /
 * {@code iris_ModelViewMatrix} at declaration-order offsets the plan never
 * registered, over unrelated matrices' fragments, and the fullscreen quad
 * covered nothing. This test compiles a mini-pack end to end and pins, for
 * its fullscreen (deferred / final) programs:
 *
 * <ul>
 *   <li>the plan carries the injected matrix names (and the bare spellings)
 *       as fields - a field's presence is what gives the name a writer;</li>
 *   <li>the pair's fields are WRITTEN the frame's gbuffer matrices;</li>
 *   <li>every block member offset in the compiled SPIR-V, both stages, equals
 *       the plan offset of the same member, in the lowering's emission order
 *       (production strips member names, so the order is reproduced through
 *       the same patch + lowering the compiler runs);</li>
 *   <li>the fullscreen vertex transform the lowering emits is the identity -
 *       the executor's quad is already in NDC, the Iris fullscreen supply
 *       form - so coverage no longer depends on any uniform value.</li>
 * </ul>
 */
class PackUniformLayoutContractTest {

    private static final String TERRAIN_VSH = """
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
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord);
            }
            """;

    // The uniform reads below are scaled by a small NON-ZERO factor on purpose:
    // a * 0.0 factor is constant-folded by the compiler before liveness analysis,
    // which drops the whole block from the stage module and leaves nothing to
    // reflect. The reads must stay live so the compiled block is really there.
    private static final String POST_VSH = """
            #version 120
            uniform float frameTimeCounter;
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform()
                        + vec4(frameTimeCounter * 0.0000001)
                        + vec4((iris_ProjectionMatrix[3][3] + iris_ModelViewMatrix[3][3]) * 0.0000001);
            }
            """;

    private static final String DEFERRED_FSH = """
            #version 120
            uniform sampler2D colortex0;
            uniform float viewWidth;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(colortex0, texcoord) + vec4(viewWidth * 0.0000001);
            }
            """;

    private static final String FINAL_FSH = """
            #version 120
            uniform sampler2D colortex0;
            uniform float frameTimeCounter;
            uniform float viewWidth;
            uniform vec3 cameraPositionFract;
            uniform bool is_invisible;
            uniform float packCustomGlow;
            uniform vec3 packCustomPalette[2];
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(colortex0, texcoord)
                        + vec4((frameTimeCounter + viewWidth + packCustomGlow) * 0.0000001)
                        + vec4(packCustomPalette[1] * 0.0000001, 0.0)
                        + vec4(cameraPositionFract * 0.0000001, 0.0)
                        + vec4((is_invisible ? 1.0 : 0.0) * 0.0000001);
            }
            """;

    @Test
    void fullscreenBlockOffsetsInSpirvMatchThePlanLayout(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.fsh"), DEFERRED_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.fsh"), DEFERRED_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), FINAL_FSH, StandardCharsets.UTF_8);

        CeltiumPackCompiler compiler = new CeltiumPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            PackExecutionPlan plan = compiled.executionPlan();
            PackUniformLayout layout = plan.uniformLayout();

            // The transformer-injected names and the bare spellings are plan
            // fields: presence is what gives them writers.
            for (String name : List.of(
                    "iris_ModelViewMatrix", "iris_ModelViewMatrixInverse",
                    "iris_ProjectionMatrix", "iris_ProjectionMatrixInverse",
                    "iris_NormalMatrix", "iris_LightmapTextureMatrix", "iris_TextureMatrix",
                    "textureMatrix", "normalMatrix", "cameraUp")) {
                assertTrue(layout.fieldNamed(name).isPresent(),
                        () -> "plan layout carries no field for " + name);
            }
            // Pack-declared members outside the standard set are harvested into
            // the plan (zero-written), scalar and array alike.
            assertTrue(layout.fieldNamed("packCustomGlow").isPresent(),
                    "pack-declared scalar was not harvested into the plan");
            assertTrue(layout.fieldNamed("packCustomPalette").isPresent(),
                    "pack-declared array was not harvested into the plan");
            assertEquals(32, layout.fieldNamed("packCustomPalette").orElseThrow().sizeBytes());

            // The pair's fields are written the frame's gbuffer matrices.
            ShaderFrameState state = compiled.frameState();
            state.gbufferProjection.set(new Matrix4f().translation(3f, 5f, 7f).scale(2f));
            state.gbufferModelView.set(new Matrix4f().translation(-11f, 13f, -17f));
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
                compiled.terrainPrograms().updateFrameUniforms(ubo, new FrameContext(5L, 120, 0.5f));
                assertFieldBytesEqual(ubo, layout, "iris_ProjectionMatrix", "gbufferProjection");
                assertFieldBytesEqual(ubo, layout, "iris_ModelViewMatrix", "gbufferModelView");
            }

            // The compiled fullscreen programs' blocks agree with the plan.
            OrderedPass.FinalPass finalPass = plan.passes().stream()
                    .filter(p -> p instanceof OrderedPass.FinalPass)
                    .map(p -> (OrderedPass.FinalPass) p)
                    .findFirst()
                    .orElseThrow();
            assertBlockAgreement(plan, finalPass.program().orElseThrow(), POST_VSH, FINAL_FSH);

            OrderedPass.DeferredPass deferredPass = plan.passes().stream()
                    .filter(p -> p instanceof OrderedPass.DeferredPass)
                    .map(p -> (OrderedPass.DeferredPass) p)
                    .findFirst()
                    .orElseThrow();
            assertBlockAgreement(plan, deferredPass.program().orElseThrow(), POST_VSH, DEFERRED_FSH);
        }
    }

    private static void assertFieldBytesEqual(MemorySegment ubo, PackUniformLayout layout,
                                              String fieldName, String sourceName) {
        PackUniformLayout.UniformField field = layout.fieldNamed(fieldName).orElseThrow();
        PackUniformLayout.UniformField source = layout.fieldNamed(sourceName).orElseThrow();
        assertEquals(source.sizeBytes(), field.sizeBytes(), fieldName + " size");
        MemorySegment fieldBytes = ubo.asSlice(field.offsetBytes(), field.sizeBytes());
        MemorySegment sourceBytes = ubo.asSlice(source.offsetBytes(), source.sizeBytes());
        assertEquals(-1L, fieldBytes.mismatch(sourceBytes),
                () -> fieldName + " is not written the " + sourceName + " value");
    }

    /**
     * Reproduces the lowering's emission order for one fullscreen program
     * (the same patch + lowering the compiler runs; the production compile
     * strips member names from the SPIR-V, so index i of the reflected block
     * is member i of this list) and asserts every reflected offset, both
     * stages, is the plan offset of that member.
     */
    private static void assertBlockAgreement(PackExecutionPlan plan, SpirvModuleBundle bundle,
                                             String vsh, String fsh) {
        Map<PatchShaderType, String> patched = TransformPatcher.patchComposite(vsh, null, fsh);
        assertNotNull(patched, "composite patch refused the test program");
        ModGlslTranslator.Result lowered = ModGlslTranslator.translatePack(
                patched.get(PatchShaderType.VERTEX), patched.get(PatchShaderType.FRAGMENT),
                plan.uniformLayout());
        assertTrue(lowered.ok(), () -> "layout lowering failed: " + lowered.failure());
        List<ModGlslTranslator.UniformMember> members = lowered.uniforms();
        assertFalse(members.isEmpty(), "fullscreen program carries no uniform block members");
        assertTrue(members.stream().anyMatch(m -> m.name().equals("iris_ProjectionMatrix")),
                "the injected projection matrix is not a block member");
        assertTrue(members.stream().anyMatch(m -> m.name().equals("iris_ModelViewMatrix")),
                "the injected model-view matrix is not a block member");
        // The fullscreen vertex transform is the identity: the executor's quad
        // is already in NDC, so coverage depends on no uniform value.
        assertTrue(lowered.vertex().contains("return iris_Vertex;"),
                "fullscreen ftransform is not the identity");

        assertStageAgreement(bundle.vertexWords(), members, plan, "vertex");
        assertStageAgreement(bundle.fragmentWords(), members, plan, "fragment");
    }

    private static void assertStageAgreement(int[] words, List<ModGlslTranslator.UniformMember> members,
                                             PackExecutionPlan plan, String stage) {
        SpirvReflection.ModuleInfo info = SpirvReflection.reflect(words);
        SpirvReflection.DescriptorVariable ubo = info.descriptors().stream()
                .filter(d -> d.kind() == SpirvReflection.DescriptorKind.UNIFORM_BUFFER)
                .findFirst()
                .orElseThrow(() -> new AssertionError(stage + " stage declares no uniform buffer"));
        int struct = ubo.pointeeTypeId();
        Map<Integer, Integer> reflected = info.structMemberOffsets().get(struct);
        assertNotNull(reflected, () -> stage + " stage block carries no member offsets");
        assertEquals(members.size(), reflected.size(),
                () -> stage + " stage block member count differs from the lowering's");
        for (int i = 0; i < members.size(); i++) {
            final int index = i;
            ModGlslTranslator.UniformMember member = members.get(index);
            int spirvOffset = info.memberOffset(struct, index);
            assertEquals(member.offset(), spirvOffset,
                    () -> stage + " member " + index + " (" + member.name() + ") sits at a SPIR-V offset "
                            + "other than the lowering's");
            assertEquals(plan.uniformLayout().fieldNamed(member.name()).orElseThrow().offsetBytes(),
                    spirvOffset,
                    () -> stage + " member " + index + " (" + member.name() + ") sits at a SPIR-V offset "
                            + "other than the plan's");
        }
    }

    // ------------------------------------------------------------------
    // Yardstick pack census (SOL2-PACK-UBO-2026-11-30).
    //
    // Provenance: extracted 2026-11-30 by a deterministic declaration scan
    // of every shader source in the yardstick assets BSL_v10.1.8.zip (292
    // files) and ComplementaryReimagined_r5.9.3.zip (426 files), the
    // fixture copies on the user's PC. Sampler and storage-image uniforms
    // are excluded by kind: they bind through the attachment path, not
    // this block (BSL: 31 samplers, 3 images; Complementary: 37 samplers,
    // 7 images). Every VALUE uniform a yardstick pack declares sits in
    // exactly one of three classes:
    //   WRITER_BACKED  - a field of the standard layout with a real writer;
    //   CUSTOM_DEFINED - defined by the pack itself in shaders.properties
    //     and supplied through the stareval/customs channel, so it must
    //     NOT be a builtin field of the standard layout;
    //   NAMED_REFUSALS - no writer exists anywhere in the supply path; the
    //     harvest's zero is the defined value and the reason is recorded
    //     per name. A refusal name must stay OUT of the standard layout
    //     until a real writer lands, at which point it moves classes here.
    // ------------------------------------------------------------------

    @Test
    void yardstickCensusIsFullyClassified() {
        PackUniformLayout layout = Std140UniformPacker.buildStandard(null, new ShaderFrameState()).layout();
        assertCensusClassified(layout, "BSL",
                BSL_CENSUS, BSL_WRITER_BACKED, BSL_CUSTOM_DEFINED, BSL_NAMED_REFUSALS);
        assertCensusClassified(layout, "Complementary",
                COMP_CENSUS, COMP_WRITER_BACKED, COMP_CUSTOM_DEFINED, COMP_NAMED_REFUSALS);
    }

    private static void assertCensusClassified(PackUniformLayout layout, String pack,
                                               Set<String> census, Map<String, Integer> writerBacked,
                                               Set<String> customDefined,
                                               Map<String, String> namedRefusals) {
        Set<String> classified = new HashSet<>();
        writerBacked.keySet().forEach(n -> assertTrue(classified.add(n),
                () -> pack + ": " + n + " is classified twice"));
        customDefined.forEach(n -> assertTrue(classified.add(n),
                () -> pack + ": " + n + " is classified twice"));
        namedRefusals.keySet().forEach(n -> assertTrue(classified.add(n),
                () -> pack + ": " + n + " is classified twice"));
        assertEquals(census, classified,
                () -> pack + ": the classification does not cover the declared set exactly");
        writerBacked.forEach((name, size) -> {
            PackUniformLayout.UniformField field = layout.fieldNamed(name).orElseThrow(
                    () -> new AssertionError(
                            pack + ": writer-backed " + name + " is not a standard layout field"));
            assertEquals(size.intValue(), field.sizeBytes(), () -> pack + ": " + name + " size");
        });
        for (String name : customDefined) {
            assertTrue(layout.fieldNamed(name).isEmpty(),
                    () -> pack + ": pack-defined " + name
                            + " must arrive via the customs channel, not the builtins");
        }
        namedRefusals.forEach((name, reason) -> {
            assertFalse(reason.isBlank(), () -> pack + ": refusal " + name + " carries no reason");
            assertTrue(layout.fieldNamed(name).isEmpty(),
                    () -> pack + ": refused " + name + " entered the standard layout ("
                            + reason + ")");
        });
    }

    @Test
    void eyeBrightnessSmoothIsAnIntegerPair() {
        PackUniformLayout layout = Std140UniformPacker.buildStandard(null, new ShaderFrameState()).layout();
        PackUniformLayout.UniformField field = layout.fieldNamed("eyeBrightnessSmooth").orElseThrow();
        assertEquals(PackUniformLayout.UniformType.IVEC2, field.type(),
                "the packs declare eyeBrightnessSmooth as ivec2 light levels (0..240); "
                        + "a float pair writes bit patterns the shader reads as garbage integers");
    }

    @Test
    void censusPromotionsWriteRealValues() {
        ShaderFrameState state = new ShaderFrameState();
        state.cameraPosition.set(10.25, 64.5, -3.75);
        state.previousCameraPosition.set(-0.5, 63.25, 100.0);
        state.darknessLightFactor = 0.375f;
        state.isInvisible = true;
        state.eyeBrightnessSmoothBlock = 37.0f;
        state.eyeBrightnessSmoothSky = 240.0f;
        Std140UniformPacker packer = Std140UniformPacker.buildStandard(null, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 0, 0.0f), state);
            assertEquals(0.375f, floatAt(ubo, layout, "darknessLightFactor"));
            assertVec3(ubo, layout, "cameraPositionFract", 0.25f, 0.5f, 0.25f);
            assertIVec3(ubo, layout, "cameraPositionInt", 10, 64, -4);
            assertVec3(ubo, layout, "previousCameraPositionFract", 0.5f, 0.25f, 0.0f);
            assertIVec3(ubo, layout, "previousCameraPositionInt", -1, 63, 100);
            assertEquals(1, intAt(ubo, layout, "is_invisible"));
            // The smooth pair is read back as INTEGERS: as floats, 37.0f's
            // bit pattern would be 1108738048, not 37.
            int smooth = layout.fieldNamed("eyeBrightnessSmooth").orElseThrow().offsetBytes();
            assertEquals(37, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, smooth));
            assertEquals(240, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, smooth + 4));
        }
    }

    private static float floatAt(MemorySegment ubo, PackUniformLayout layout, String name) {
        return ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED,
                layout.fieldNamed(name).orElseThrow().offsetBytes());
    }

    private static int intAt(MemorySegment ubo, PackUniformLayout layout, String name) {
        return ubo.get(ValueLayout.JAVA_INT_UNALIGNED,
                layout.fieldNamed(name).orElseThrow().offsetBytes());
    }

    private static void assertVec3(MemorySegment ubo, PackUniformLayout layout, String name,
                                   float x, float y, float z) {
        int off = layout.fieldNamed(name).orElseThrow().offsetBytes();
        assertEquals(x, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off), name + ".x");
        assertEquals(y, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4), name + ".y");
        assertEquals(z, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8), name + ".z");
    }

    private static void assertIVec3(MemorySegment ubo, PackUniformLayout layout, String name,
                                    int x, int y, int z) {
        int off = layout.fieldNamed(name).orElseThrow().offsetBytes();
        assertEquals(x, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, off), name + ".x");
        assertEquals(y, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, off + 4), name + ".y");
        assertEquals(z, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, off + 8), name + ".z");
    }

    // bsl: census=78 writer=42 custom=17 refusal=19
    private static final Set<String> BSL_CENSUS = Set.of(
            "aspectRatio",
            "atlasSize",
            "bedrockLevel",
            "blindFactor",
            "blockEntityId",
            "cameraPosition",
            "cameraPositionFract",
            "centerDepthSmooth",
            "cloudHeight",
            "darknessFactor",
            "darknessLightFactor",
            "dhFarPlane",
            "dhNearPlane",
            "dhPreviousProjection",
            "dhProjection",
            "dhProjectionInverse",
            "dhRenderDistance",
            "endFlashIntensity",
            "endFlashPosition",
            "entityColor",
            "entityId",
            "eyeBrightnessSmooth",
            "far",
            "fogColor",
            "frameCounter",
            "frameTime",
            "frameTimeCounter",
            "framemod2",
            "framemod8",
            "gbufferModelView",
            "gbufferModelViewInverse",
            "gbufferPreviousModelView",
            "gbufferPreviousProjection",
            "gbufferProjection",
            "gbufferProjectionInverse",
            "heightLimit",
            "heldBlockLightValue",
            "heldBlockLightValue2",
            "heldItemId",
            "heldItemId2",
            "isBasalt",
            "isCold",
            "isCrimson",
            "isDesert",
            "isEyeInWater",
            "isJungle",
            "isMesa",
            "isMushroom",
            "isRightHanded",
            "isSavanna",
            "isSwamp",
            "isValley",
            "isWarped",
            "moonPhase",
            "near",
            "nightVision",
            "previousCameraPosition",
            "rainStrength",
            "relativeEyePosition",
            "renderStage",
            "screenBrightness",
            "shadowFade",
            "shadowModelView",
            "shadowModelViewInverse",
            "shadowProjection",
            "shadowProjectionInverse",
            "skyColor",
            "sunPosition",
            "timeAngle",
            "timeBrightness",
            "viewHeight",
            "viewWidth",
            "vxProj",
            "vxProjInv",
            "vxProjPrev",
            "vxRenderDistance",
            "wetness",
            "worldTime"
    );
    private static final Map<String, Integer> BSL_WRITER_BACKED = Map.ofEntries(
            Map.entry("aspectRatio", 4),
            Map.entry("blockEntityId", 4),
            Map.entry("cameraPosition", 12),
            Map.entry("cameraPositionFract", 12),
            Map.entry("centerDepthSmooth", 4),
            Map.entry("darknessFactor", 4),
            Map.entry("darknessLightFactor", 4),
            Map.entry("entityColor", 16),
            Map.entry("entityId", 4),
            Map.entry("eyeBrightnessSmooth", 8),
            Map.entry("far", 4),
            Map.entry("fogColor", 12),
            Map.entry("frameCounter", 4),
            Map.entry("frameTime", 4),
            Map.entry("frameTimeCounter", 4),
            Map.entry("gbufferModelView", 64),
            Map.entry("gbufferModelViewInverse", 64),
            Map.entry("gbufferPreviousModelView", 64),
            Map.entry("gbufferPreviousProjection", 64),
            Map.entry("gbufferProjection", 64),
            Map.entry("gbufferProjectionInverse", 64),
            Map.entry("heldBlockLightValue", 4),
            Map.entry("heldBlockLightValue2", 4),
            Map.entry("heldItemId", 4),
            Map.entry("heldItemId2", 4),
            Map.entry("isEyeInWater", 4),
            Map.entry("moonPhase", 4),
            Map.entry("near", 4),
            Map.entry("nightVision", 4),
            Map.entry("previousCameraPosition", 12),
            Map.entry("rainStrength", 4),
            Map.entry("screenBrightness", 4),
            Map.entry("shadowModelView", 64),
            Map.entry("shadowModelViewInverse", 64),
            Map.entry("shadowProjection", 64),
            Map.entry("shadowProjectionInverse", 64),
            Map.entry("skyColor", 12),
            Map.entry("sunPosition", 12),
            Map.entry("viewHeight", 4),
            Map.entry("viewWidth", 4),
            Map.entry("wetness", 4),
            Map.entry("worldTime", 4)
    );
    private static final Set<String> BSL_CUSTOM_DEFINED = Set.of(
            "blindFactor",
            "framemod2",
            "framemod8",
            "isBasalt",
            "isCold",
            "isCrimson",
            "isDesert",
            "isJungle",
            "isMesa",
            "isMushroom",
            "isSavanna",
            "isSwamp",
            "isValley",
            "isWarped",
            "shadowFade",
            "timeAngle",
            "timeBrightness"
    );
    private static final Map<String, String> BSL_NAMED_REFUSALS = Map.ofEntries(
            Map.entry("atlasSize",
                    "the frame state carries no atlas extent; the value lives in the terrain atlas object and plumbing it is a separate slice"),
            Map.entry("bedrockLevel",
                    "no source in the frame state; a member of the pack's Voxy uniform set"),
            Map.entry("cloudHeight",
                    "the frame state carries no cloud height; the pack-declared initializer some packs give it is not honored by the harvest either - initializer honoring is a separate translator question"),
            Map.entry("dhFarPlane",
                    "Distant Horizons supply; DH is not integrated, so no writer exists"),
            Map.entry("dhNearPlane",
                    "Distant Horizons supply; DH is not integrated, so no writer exists"),
            Map.entry("dhPreviousProjection",
                    "Distant Horizons supply; DH is not integrated, so no writer exists"),
            Map.entry("dhProjection",
                    "Distant Horizons supply; DH is not integrated, so no writer exists"),
            Map.entry("dhProjectionInverse",
                    "Distant Horizons supply; DH is not integrated, so no writer exists"),
            Map.entry("dhRenderDistance",
                    "Distant Horizons supply; DH is not integrated, so no writer exists"),
            Map.entry("endFlashIntensity",
                    "the host tracks no End-flash state to supply"),
            Map.entry("endFlashPosition",
                    "the host tracks no End-flash state to supply"),
            Map.entry("heightLimit",
                    "declared only by the DH/Voxy terrain program family, which is not compiled without DH/Voxy"),
            Map.entry("isRightHanded",
                    "the frame state carries no handedness"),
            Map.entry("relativeEyePosition",
                    "the eye position relative to Voxy's render origin; Voxy is not integrated"),
            Map.entry("renderStage",
                    "a per-program value in Iris; the one shared frame block cannot carry per-program values"),
            Map.entry("vxProj",
                    "Voxy supply; Voxy is not integrated, so no writer exists"),
            Map.entry("vxProjInv",
                    "Voxy supply; Voxy is not integrated, so no writer exists"),
            Map.entry("vxProjPrev",
                    "Voxy supply; Voxy is not integrated, so no writer exists"),
            Map.entry("vxRenderDistance",
                    "Voxy supply; Voxy is not integrated, so no writer exists")
    );

    // comp: census=95 writer=51 custom=22 refusal=22
    private static final Set<String> COMP_CENSUS = Set.of(
            "aspectRatio",
            "atlasSize",
            "blindness",
            "blockEntityId",
            "cameraPosition",
            "cameraPositionFract",
            "cameraPositionInt",
            "centerDepthSmooth",
            "cloudHeight",
            "currentRenderedItemId",
            "darknessFactor",
            "darknessLightFactor",
            "dhPreviousProjection",
            "dhProjection",
            "dhProjectionInverse",
            "dhRenderDistance",
            "endFlashIntensityM",
            "endFlashPosition",
            "entityColor",
            "entityId",
            "eyeAltitude",
            "eyeBrightness",
            "eyeBrightnessM",
            "eyeBrightnessM2",
            "eyePosition",
            "far",
            "fogColor",
            "frameCounter",
            "frameTime",
            "frameTimeCounter",
            "frameTimeSmooth",
            "framemod2",
            "framemod4",
            "framemod600",
            "framemod8",
            "gbufferModelView",
            "gbufferModelViewInverse",
            "gbufferPreviousModelView",
            "gbufferPreviousProjection",
            "gbufferProjection",
            "gbufferProjectionInverse",
            "heavyFog",
            "heldBlockLightValue",
            "heldBlockLightValue2",
            "heldItemId",
            "heldItemId2",
            "inBasaltDeltas",
            "inCrimsonForest",
            "inDry",
            "inNetherWastes",
            "inPaleGarden",
            "inRainy",
            "inSnowy",
            "inSoulValley",
            "inSulfurCaves",
            "inWarpedForest",
            "isElytraFlying",
            "isEyeInCave",
            "isEyeInWater",
            "is_invisible",
            "lightningBoltPosition",
            "maxBlindnessDarkness",
            "moonPhase",
            "near",
            "nightVision",
            "playerLookVector",
            "playerMood",
            "previousCameraPosition",
            "previousCameraPositionFract",
            "previousCameraPositionInt",
            "rainFactor",
            "rainStrength",
            "relativeEyePosition",
            "renderStage",
            "screenBrightness",
            "shadowModelView",
            "shadowModelViewInverse",
            "shadowProjection",
            "shadowProjectionInverse",
            "skyColor",
            "starter",
            "sunAngle",
            "velocity",
            "viewHeight",
            "viewWidth",
            "vxModelView",
            "vxModelViewInv",
            "vxModelViewPrev",
            "vxProj",
            "vxProjInv",
            "vxProjPrev",
            "vxRenderDistance",
            "wetness",
            "worldDay",
            "worldTime"
    );
    private static final Map<String, Integer> COMP_WRITER_BACKED = Map.ofEntries(
            Map.entry("aspectRatio", 4),
            Map.entry("blindness", 4),
            Map.entry("blockEntityId", 4),
            Map.entry("cameraPosition", 12),
            Map.entry("cameraPositionFract", 12),
            Map.entry("cameraPositionInt", 12),
            Map.entry("centerDepthSmooth", 4),
            Map.entry("currentRenderedItemId", 4),
            Map.entry("darknessFactor", 4),
            Map.entry("darknessLightFactor", 4),
            Map.entry("entityColor", 16),
            Map.entry("entityId", 4),
            Map.entry("eyeAltitude", 4),
            Map.entry("eyeBrightness", 8),
            Map.entry("far", 4),
            Map.entry("fogColor", 12),
            Map.entry("frameCounter", 4),
            Map.entry("frameTime", 4),
            Map.entry("frameTimeCounter", 4),
            Map.entry("gbufferModelView", 64),
            Map.entry("gbufferModelViewInverse", 64),
            Map.entry("gbufferPreviousModelView", 64),
            Map.entry("gbufferPreviousProjection", 64),
            Map.entry("gbufferProjection", 64),
            Map.entry("gbufferProjectionInverse", 64),
            Map.entry("heldBlockLightValue", 4),
            Map.entry("heldBlockLightValue2", 4),
            Map.entry("heldItemId", 4),
            Map.entry("heldItemId2", 4),
            Map.entry("isEyeInWater", 4),
            Map.entry("is_invisible", 4),
            Map.entry("moonPhase", 4),
            Map.entry("near", 4),
            Map.entry("nightVision", 4),
            Map.entry("playerMood", 4),
            Map.entry("previousCameraPosition", 12),
            Map.entry("previousCameraPositionFract", 12),
            Map.entry("previousCameraPositionInt", 12),
            Map.entry("rainStrength", 4),
            Map.entry("screenBrightness", 4),
            Map.entry("shadowModelView", 64),
            Map.entry("shadowModelViewInverse", 64),
            Map.entry("shadowProjection", 64),
            Map.entry("shadowProjectionInverse", 64),
            Map.entry("skyColor", 12),
            Map.entry("sunAngle", 4),
            Map.entry("viewHeight", 4),
            Map.entry("viewWidth", 4),
            Map.entry("wetness", 4),
            Map.entry("worldDay", 4),
            Map.entry("worldTime", 4)
    );
    private static final Set<String> COMP_CUSTOM_DEFINED = Set.of(
            "endFlashIntensityM",
            "eyeBrightnessM",
            "eyeBrightnessM2",
            "frameTimeSmooth",
            "framemod2",
            "framemod4",
            "framemod600",
            "framemod8",
            "inBasaltDeltas",
            "inCrimsonForest",
            "inDry",
            "inNetherWastes",
            "inPaleGarden",
            "inRainy",
            "inSnowy",
            "inSoulValley",
            "inSulfurCaves",
            "inWarpedForest",
            "isEyeInCave",
            "maxBlindnessDarkness",
            "rainFactor",
            "starter"
    );
    private static final Map<String, String> COMP_NAMED_REFUSALS = Map.ofEntries(
            Map.entry("atlasSize",
                    "the frame state carries no atlas extent; the value lives in the terrain atlas object and plumbing it is a separate slice"),
            Map.entry("cloudHeight",
                    "the frame state carries no cloud height; the pack-declared initializer some packs give it is not honored by the harvest either - initializer honoring is a separate translator question"),
            Map.entry("dhPreviousProjection",
                    "Distant Horizons supply; DH is not integrated, so no writer exists"),
            Map.entry("dhProjection",
                    "Distant Horizons supply; DH is not integrated, so no writer exists"),
            Map.entry("dhProjectionInverse",
                    "Distant Horizons supply; DH is not integrated, so no writer exists"),
            Map.entry("dhRenderDistance",
                    "Distant Horizons supply; DH is not integrated, so no writer exists"),
            Map.entry("endFlashPosition",
                    "the host tracks no End-flash state to supply"),
            Map.entry("eyePosition",
                    "declared in the pack's central uniform file but never read by any program; the frame state carries no separate eye position"),
            Map.entry("heavyFog",
                    "the frame state carries no heavy-fog flag; the pack-declared initializer (false) is not honored by the harvest either - initializer honoring is a separate translator question"),
            Map.entry("isElytraFlying",
                    "the frame state carries no elytra-flight flag; the pack-declared initializer (false) is not honored by the harvest either - initializer honoring is a separate translator question"),
            Map.entry("lightningBoltPosition",
                    "declared but never read by any program; the host tracks no lightning bolt"),
            Map.entry("playerLookVector",
                    "its true source is the player entity's look vector, which the frame state does not carry; the camera forward coincides only in first person and is not substituted"),
            Map.entry("relativeEyePosition",
                    "the eye position relative to Voxy's render origin; Voxy is not integrated"),
            Map.entry("renderStage",
                    "a per-program value in Iris; the one shared frame block cannot carry per-program values"),
            Map.entry("velocity",
                    "declared in the pack's custom-uniform block but defined nowhere in the pack and never read as a uniform (the TAA reads of the name are locals)"),
            Map.entry("vxModelView",
                    "Voxy supply; Voxy is not integrated, so no writer exists"),
            Map.entry("vxModelViewInv",
                    "Voxy supply; Voxy is not integrated, so no writer exists"),
            Map.entry("vxModelViewPrev",
                    "Voxy supply; Voxy is not integrated, so no writer exists"),
            Map.entry("vxProj",
                    "Voxy supply; Voxy is not integrated, so no writer exists"),
            Map.entry("vxProjInv",
                    "Voxy supply; Voxy is not integrated, so no writer exists"),
            Map.entry("vxProjPrev",
                    "Voxy supply; Voxy is not integrated, so no writer exists"),
            Map.entry("vxRenderDistance",
                    "Voxy supply; Voxy is not integrated, so no writer exists")
    );
}

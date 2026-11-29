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
import org.soutalab.celtium.vulkan.pack.SpirvReflection;
import org.soutalab.celtium.vulkan.shader.ModGlslTranslator;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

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
            uniform float packCustomGlow;
            uniform vec3 packCustomPalette[2];
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(colortex0, texcoord)
                        + vec4((frameTimeCounter + viewWidth + packCustomGlow) * 0.0000001)
                        + vec4(packCustomPalette[1] * 0.0000001, 0.0);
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
}

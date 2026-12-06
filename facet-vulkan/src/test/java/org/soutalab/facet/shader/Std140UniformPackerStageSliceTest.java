package org.soutalab.facet.shader;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.core.shader.PackStageSlice;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.shader.uniforms.Std140UniformPacker;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The stage slices of diagnosis T0-4b: one frame state, three written views of the
 * pack uniform block. The fixed-function aliases (iris_ModelViewMatrix and family)
 * must read the stage's own matrices - the shadow slice the shadow pair, the
 * fullscreen slice the identity / ortho(0,1,0,1) pair - because pack programs read
 * their transform through the transformer's expansions of those names (BSL's
 * shadow vertex shader among them). The explicitly named uniforms keep their
 * global meaning in every slice, and the legacy unsliced write is the gbuffer
 * slice, byte for byte.
 */
class Std140UniformPackerStageSliceTest {

    private static final FrameContext CTX = new FrameContext(9L, 300, 0.5f);

    /** A state whose gbuffer and shadow pairs are unmistakably different. */
    private static ShaderFrameState distinctState() {
        ShaderFrameState state = new ShaderFrameState();
        state.gbufferModelView.set(new Matrix4f().translation(1f, 2f, 3f));
        state.gbufferModelViewInverse.set(new Matrix4f(state.gbufferModelView).invert());
        state.gbufferProjection.set(new Matrix4f().translation(4f, 5f, 6f));
        state.gbufferProjectionInverse.set(new Matrix4f(state.gbufferProjection).invert());
        state.shadowModelView.set(new Matrix4f().translation(7f, 8f, 9f).scale(2f, 1f, 1f));
        state.shadowModelViewInverse.set(new Matrix4f(state.shadowModelView).invert());
        state.shadowProjection.set(new Matrix4f().translation(10f, 11f, 12f));
        state.shadowProjectionInverse.set(new Matrix4f(state.shadowProjection).invert());
        state.sunPosition.set(11f, 22f, 33f);
        return state;
    }

    private static float f(MemorySegment ubo, PackUniformLayout layout, String field, int element) {
        int offset = layout.fieldNamed(field).orElseThrow().offsetBytes();
        return ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offset + element * 4L);
    }

    private static MemorySegment writeSlice(Arena arena, Std140UniformPacker packer,
                                            ShaderFrameState state, PackStageSlice slice) {
        MemorySegment ubo = arena.allocate(packer.layout().blockSizeBytes());
        packer.writeFrame(ubo, CTX, state, slice);
        return ubo;
    }

    @Test
    void lightmapTextureMatrixIsTheMinecraftStandardTransform() {
        // Diagnosis T1-1 (1d): the lightmap texture matrix maps a raw light
        // value v (0..240) to the lightmap texel centre (v + 8) / 256 - scale
        // 1/256 on both axes, bias 1/32 - and is stage-independent. It was the
        // identity, which put every pack draw's light lookup at the raw value
        // read as a UV.
        ShaderFrameState state = distinctState();
        Std140UniformPacker packer = Std140UniformPacker.buildStandard(null, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = writeSlice(arena, packer, state, PackStageSlice.GBUFFER);
            assertEquals(1.0f / 256.0f, f(ubo, layout, "iris_LightmapTextureMatrix", 0), 1e-9f);
            assertEquals(1.0f / 256.0f, f(ubo, layout, "iris_LightmapTextureMatrix", 5), 1e-9f);
            assertEquals(1.0f, f(ubo, layout, "iris_LightmapTextureMatrix", 10), 1e-9f);
            assertEquals(1.0f / 32.0f, f(ubo, layout, "iris_LightmapTextureMatrix", 12), 1e-9f);
            assertEquals(1.0f / 32.0f, f(ubo, layout, "iris_LightmapTextureMatrix", 13), 1e-9f);
            assertEquals(1.0f, f(ubo, layout, "iris_LightmapTextureMatrix", 15), 1e-9f);
            // The texture matrices proper stay identity (no host state tracked).
            assertEquals(1.0f, f(ubo, layout, "iris_TextureMatrix", 0), 1e-9f);
            assertEquals(0.0f, f(ubo, layout, "iris_TextureMatrix", 12), 1e-9f);
        }
    }

    @Test
    void matrixAliasesFollowTheSlice() {
        ShaderFrameState state = distinctState();
        Std140UniformPacker packer = Std140UniformPacker.buildStandard(null, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment gbuffer = writeSlice(arena, packer, state, PackStageSlice.GBUFFER);
            MemorySegment shadow = writeSlice(arena, packer, state, PackStageSlice.SHADOW);
            MemorySegment fullscreen = writeSlice(arena, packer, state, PackStageSlice.FULLSCREEN);

            // iris_ModelViewMatrix, translation column (elements 12..14).
            assertEquals(1f, f(gbuffer, layout, "iris_ModelViewMatrix", 12), 1e-6f);
            assertEquals(2f, f(gbuffer, layout, "iris_ModelViewMatrix", 13), 1e-6f);
            assertEquals(7f, f(shadow, layout, "iris_ModelViewMatrix", 12), 1e-6f);
            assertEquals(9f, f(shadow, layout, "iris_ModelViewMatrix", 14), 1e-6f);
            // The fullscreen model view is the identity.
            assertEquals(1f, f(fullscreen, layout, "iris_ModelViewMatrix", 0), 1e-6f);
            assertEquals(0f, f(fullscreen, layout, "iris_ModelViewMatrix", 12), 1e-6f);

            // iris_ProjectionMatrix likewise; the fullscreen projection is
            // ortho(0, 1, 0, 1, -1, 1): m00 = m11 = 2, translation (-1, -1, 0).
            assertEquals(4f, f(gbuffer, layout, "iris_ProjectionMatrix", 12), 1e-6f);
            assertEquals(10f, f(shadow, layout, "iris_ProjectionMatrix", 12), 1e-6f);
            assertEquals(12f, f(shadow, layout, "iris_ProjectionMatrix", 14), 1e-6f);
            assertEquals(2f, f(fullscreen, layout, "iris_ProjectionMatrix", 0), 1e-6f);
            assertEquals(2f, f(fullscreen, layout, "iris_ProjectionMatrix", 5), 1e-6f);
            assertEquals(-1f, f(fullscreen, layout, "iris_ProjectionMatrix", 12), 1e-6f);
            assertEquals(-1f, f(fullscreen, layout, "iris_ProjectionMatrix", 13), 1e-6f);

            // normalMatrix derives from the slice's own inverse view: the gbuffer
            // view is a pure translation (identity normal), the shadow view scales
            // x by 2, so its inverse-transpose scales x by 0.5.
            assertEquals(1f, f(gbuffer, layout, "normalMatrix", 0), 1e-6f);
            assertEquals(0.5f, f(shadow, layout, "normalMatrix", 0), 1e-6f);
            assertEquals(1f, f(fullscreen, layout, "normalMatrix", 0), 1e-6f);
        }
    }

    @Test
    void namedUniformsKeepTheirGlobalMeaningInEverySlice() {
        ShaderFrameState state = distinctState();
        Std140UniformPacker packer = Std140UniformPacker.buildStandard(null, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            for (PackStageSlice slice : PackStageSlice.values()) {
                MemorySegment ubo = writeSlice(arena, packer, state, slice);
                assertEquals(1f, f(ubo, layout, "gbufferModelView", 12), 1e-6f, slice.name());
                assertEquals(7f, f(ubo, layout, "shadowModelView", 12), 1e-6f, slice.name());
                assertEquals(10f, f(ubo, layout, "shadowProjection", 12), 1e-6f, slice.name());
                assertEquals(11f, f(ubo, layout, "sunPosition", 0), 1e-6f, slice.name());
                assertEquals(33f, f(ubo, layout, "sunPosition", 2), 1e-6f, slice.name());
            }
        }
    }

    @Test
    void cameraUpFollowsTheSlice() {
        ShaderFrameState state = new ShaderFrameState();
        // The gbuffer camera looks along +Z in view space (its inverse view carries
        // view up (0,1,0) to world (0,0,1)); the shadow camera's inverse is identity.
        state.gbufferModelViewInverse.set(new Matrix4f().rotateX((float) Math.toRadians(90.0)));
        state.shadowModelViewInverse.set(new Matrix4f());
        Std140UniformPacker packer = Std140UniformPacker.buildStandard(null, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment gbuffer = writeSlice(arena, packer, state, PackStageSlice.GBUFFER);
            assertEquals(0f, f(gbuffer, layout, "cameraUp", 0), 1e-6f);
            assertEquals(0f, f(gbuffer, layout, "cameraUp", 1), 1e-6f);
            assertEquals(1f, f(gbuffer, layout, "cameraUp", 2), 1e-6f);
            MemorySegment shadow = writeSlice(arena, packer, state, PackStageSlice.SHADOW);
            assertEquals(1f, f(shadow, layout, "cameraUp", 1), 1e-6f);
            assertEquals(0f, f(shadow, layout, "cameraUp", 2), 1e-6f);
        }
    }

    @Test
    void theUnslicedWriteIsTheGbufferSlice() {
        ShaderFrameState state = distinctState();
        Std140UniformPacker packer = Std140UniformPacker.buildStandard(null, state);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment legacy = arena.allocate(packer.layout().blockSizeBytes());
            packer.writeFrame(legacy, CTX, state);
            MemorySegment gbuffer = writeSlice(arena, packer, state, PackStageSlice.GBUFFER);
            byte[] legacyBytes = legacy.toArray(ValueLayout.JAVA_BYTE);
            byte[] gbufferBytes = gbuffer.toArray(ValueLayout.JAVA_BYTE);
            org.junit.jupiter.api.Assertions.assertArrayEquals(legacyBytes, gbufferBytes,
                    "the two-argument writeFrame no longer matches the GBUFFER slice");
        }
    }

    @Test
    void patchStageSliceMatchesFullWriteBitForBit() {
        ShaderFrameState state = distinctState();
        // Add a non-trivial rotation so normalMatrix transpose and cameraUp column extraction
        // are exercised across non-diagonal entries as well.
        state.gbufferModelView.rotateY((float) Math.toRadians(37.0)).rotateX((float) Math.toRadians(19.0));
        state.gbufferModelViewInverse.set(new Matrix4f(state.gbufferModelView).invert());
        state.shadowModelView.rotateZ((float) Math.toRadians(23.0)).scale(1.5f, 0.75f, 2.0f);
        state.shadowModelViewInverse.set(new Matrix4f(state.shadowModelView).invert());

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(null, state);
        int blockSize = packer.layout().blockSizeBytes();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment gbuffer = writeSlice(arena, packer, state, PackStageSlice.GBUFFER);
            for (PackStageSlice slice : PackStageSlice.values()) {
                MemorySegment expected = writeSlice(arena, packer, state, slice);
                MemorySegment patched = arena.allocate(blockSize);
                packer.patchStageSlice(patched, gbuffer, CTX, state, slice);
                org.junit.jupiter.api.Assertions.assertArrayEquals(
                        expected.toArray(ValueLayout.JAVA_BYTE),
                        patched.toArray(ValueLayout.JAVA_BYTE),
                        "patchStageSlice diverged from full writeFrame for slice " + slice);
            }
        }
    }
}

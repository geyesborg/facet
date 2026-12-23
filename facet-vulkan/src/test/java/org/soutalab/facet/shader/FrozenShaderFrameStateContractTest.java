package org.soutalab.facet.shader;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.shader.uniforms.Std140UniformPacker;
import org.soutalab.facet.shader.uniforms.custom.CustomUniforms;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Issue #4290: on the default-ON pack worker path the packer is built
 * against the live {@code ShaderFrameState} but {@code writeFrame} is
 * handed a frozen copy of the frame. The built-in UBO fields already read
 * the frozen state; the stareval custom uniforms must evaluate against
 * that same frozen state, not the live one the main thread has already
 * advanced to the next frame (frame N / N+1 skew and an unsynchronized
 * read of the live state).
 *
 * <p>These tests execute the production path: a packer built with one
 * state (the live stand-in) is written with a different state object
 * (the frozen stand-in) whose values differ in every input a custom
 * uniform reads, and the exported custom values in the UBO must be the
 * frozen ones.
 */
class FrozenShaderFrameStateContractTest {

    private static CustomUniforms.Builder builder() {
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("int", "framemod8", "frameCounter % 8", true);
        builder.addVariable("float", "cdsEcho", "centerDepthSmooth", true);
        builder.addVariable("mat4", "shadowViewCopy", "shadowModelView", true);
        return builder;
    }

    @Test
    void customUniformsEvaluateAgainstTheFrozenStateNotTheLiveState() {
        ShaderFrameState live = new ShaderFrameState();
        live.frameCounter = 15;
        live.centerDepthSmooth = 0.5f;
        live.shadowModelView.set(new Matrix4f().translation(1.0f, 2.0f, 3.0f));

        ShaderFrameState frozen = new ShaderFrameState();
        frozen.frameCounter = 10;
        frozen.centerDepthSmooth = 0.25f;
        frozen.shadowModelView.set(new Matrix4f().translation(9.0f, 8.0f, 7.0f));

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder(), live);
        PackUniformLayout layout = packer.layout();
        PackUniformLayout.UniformField framemod = layout.fieldNamed("framemod8").orElseThrow();
        PackUniformLayout.UniformField cds = layout.fieldNamed("cdsEcho").orElseThrow();
        PackUniformLayout.UniformField shadow = layout.fieldNamed("shadowViewCopy").orElseThrow();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 100, 0.5f), frozen);

            // 10 % 8 from the frozen frameCounter, not 15 % 8 from the live one.
            assertEquals(2, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, framemod.offsetBytes()));
            // The frozen (polled) centerDepthSmooth, not the live placeholder.
            assertEquals(0.25f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, cds.offsetBytes()), 1e-6f);
            // The frozen (rebased) shadow matrix, column 3 = its translation.
            assertEquals(9.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, shadow.offsetBytes() + 12 * 4), 1e-6f);
            assertEquals(8.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, shadow.offsetBytes() + 13 * 4), 1e-6f);
            assertEquals(7.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, shadow.offsetBytes() + 14 * 4), 1e-6f);
        }
    }

    @Test
    void activeStateFollowsEachWriteFrameCallAndIsNotStuckOnTheFrozenState() {
        ShaderFrameState live = new ShaderFrameState();
        live.frameCounter = 15;
        live.centerDepthSmooth = 0.5f;

        ShaderFrameState frozen = new ShaderFrameState();
        frozen.frameCounter = 10;
        frozen.centerDepthSmooth = 0.25f;

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder(), live);
        PackUniformLayout layout = packer.layout();
        PackUniformLayout.UniformField framemod = layout.fieldNamed("framemod8").orElseThrow();
        PackUniformLayout.UniformField cds = layout.fieldNamed("cdsEcho").orElseThrow();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 100, 0.5f), frozen);
            assertEquals(2, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, framemod.offsetBytes()));

            // A later write for the live state itself (the legacy sync
            // path) must evaluate against the live values again: the
            // holder is restored after each evaluation, not left pointing
            // at the frozen frame.
            packer.writeFrame(ubo, new FrameContext(2L, 100, 0.5f), live);
            assertEquals(7, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, framemod.offsetBytes()));
            assertEquals(0.5f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, cds.offsetBytes()), 1e-6f);
        }
    }
}

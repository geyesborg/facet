package org.soutalab.facet.shader;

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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The fogMode supply of hunt H1-09: the frame state carried a fog mode no
 * feeder ever wrote and the packer never registered, so a pack declaring
 * {@code uniform int fogMode} - in its block or through a custom uniform -
 * read the harvest's zeros, a mode no GL state ever holds. The state now
 * carries the host's GL fog mode constant itself (GL_LINEAR 9729, GL_EXP
 * 2048, GL_EXP2 2049), registered on both supply sides; the feeder's part
 * (reading the live GL state, and re-sampling it after the fog setup) is
 * pinned at its seats by the forge module's fog seat pin test.
 */
class FogModeUniformSupplyTest {

    @Test
    void theStateDefaultsToGlExpUntilAFeederReadsAFrame() {
        // GL_EXP (2048) is GL's own initial GL_FOG_MODE.
        assertEquals(2048, new ShaderFrameState().fogMode);
    }

    @Test
    void theBlockCarriesTheStatesFogMode() {
        ShaderFrameState state = new ShaderFrameState();
        state.fogMode = 9729; // GL_LINEAR

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(null, state);
        PackUniformLayout layout = packer.layout();

        PackUniformLayout.UniformField field = layout.fieldNamed("fogMode").orElseThrow(
                () -> new AssertionError("fogMode is not a standard layout field"));
        assertEquals(PackUniformLayout.UniformType.INT, field.type());
        assertEquals(4, field.sizeBytes());
        // Appended after the census group: every pre-existing member keeps
        // its offset, so fogMode sits past the previously last member.
        PackUniformLayout.UniformField cloud = layout.fieldNamed("cloudHeight").orElseThrow();
        assertTrue(field.offsetBytes() > cloud.offsetBytes(),
                "fogMode must be appended after the pre-existing members");

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 0, 0.0f), state);
            assertEquals(9729, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, field.offsetBytes()));
        }
    }

    @Test
    void theStarevalSideEvaluatesTheStatesFogMode() {
        ShaderFrameState state = new ShaderFrameState();
        state.fogMode = 2049; // GL_EXP2

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("int", "fogModeEcho", "fogMode", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        PackUniformLayout.UniformField echo = layout.fieldNamed("fogModeEcho").orElseThrow();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 0, 0.0f), state);
            assertEquals(2049, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, echo.offsetBytes()),
                    "a custom uniform over fogMode must evaluate the fed GL constant, not zero");
        }
    }
}

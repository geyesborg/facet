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

import static org.junit.jupiter.api.Assertions.*;

/**
 * Issue #434: GLSL/OptiFine's step(edge, x) was registered in IrisFunctions
 * under its first parameter's name ("edge"), so a pack custom uniform calling
 * step() failed to resolve at all. These pins run step() through the real
 * custom-uniform path (CustomUniforms + Std140UniformPacker) for both the
 * float and int forms: 0.0 when x &lt; edge, 1.0 when x &gt;= edge.
 */
class IrisFunctionsStepContractTest {

    private static float readFloat(MemorySegment ubo, PackUniformLayout layout, String field) {
        return ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED,
                layout.fieldNamed(field).orElseThrow().offsetBytes());
    }

    private static int readInt(MemorySegment ubo, PackUniformLayout layout, String field) {
        return ubo.get(ValueLayout.JAVA_INT_UNALIGNED,
                layout.fieldNamed(field).orElseThrow().offsetBytes());
    }

    @Test
    void floatStepResolvesAndFollowsGlsSemantics() {
        ShaderFrameState state = new ShaderFrameState();
        state.rainStrength = 0.25f;

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "stepBelow", "step(0.5, 0.3)", true);
        builder.addVariable("float", "stepAt", "step(0.5, 0.5)", true);
        builder.addVariable("float", "stepAbove", "step(0.5, 0.8)", true);
        builder.addVariable("float", "stepOfVariable", "step(0.5, rainStrength)", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);
            assertEquals(0.0f, readFloat(ubo, layout, "stepBelow"), 1e-6f);
            assertEquals(1.0f, readFloat(ubo, layout, "stepAt"), 1e-6f);
            assertEquals(1.0f, readFloat(ubo, layout, "stepAbove"), 1e-6f);
            assertEquals(0.0f, readFloat(ubo, layout, "stepOfVariable"), 1e-6f);
        }
    }

    @Test
    void intStepResolvesAndFollowsGlsSemantics() {
        ShaderFrameState state = new ShaderFrameState();

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("int", "stepBelow", "step(2, 1)", true);
        builder.addVariable("int", "stepAt", "step(2, 2)", true);
        builder.addVariable("int", "stepAbove", "step(2, 3)", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);
            assertEquals(0, readInt(ubo, layout, "stepBelow"));
            assertEquals(1, readInt(ubo, layout, "stepAt"));
            assertEquals(1, readInt(ubo, layout, "stepAbove"));
        }
    }
}

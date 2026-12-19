package org.soutalab.facet.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.shader.model.UniformUpdateFrequency;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.shader.uniforms.Std140UniformPacker;
import org.soutalab.facet.shader.uniforms.custom.CustomUniforms;

/**
 * A declared custom uniform named like a built-in input ({@code uniform.float.frameTime = 0.5})
 * had no collision check: the fixed-input holder won every lookup, so the declaration was never
 * read, yet it was still exported under the same name as the built-in. It is now dropped, named
 * in {@code getDroppedVariableNames()}, and the built-in is the only {@code frameTime}.
 */
class CustomUniformBuiltinCollisionContractTest {

    private static CustomUniforms build(CustomUniforms.Builder builder, ShaderFrameState state) {
        return builder.build(holder -> holder.uniform1f(UniformUpdateFrequency.PER_FRAME, "frameTime",
                () -> state.frameTime));
    }

    @Test
    void aVariableNamedLikeABuiltinIsDroppedAndNamed() {
        ShaderFrameState state = new ShaderFrameState();
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "plain", "1.5", true);
        builder.addVariable("float", "frameTime", "0.5", true);

        CustomUniforms custom = build(builder, state);

        assertEquals(List.of("frameTime"), custom.getDroppedVariableNames());
        List<String> exported = custom.getExportedUniforms().stream().map(u -> u.getName()).toList();
        assertEquals(List.of("plain"), exported, "the colliding declaration is not exported");
    }

    @Test
    void theBuiltinIsExportedOnceAndStillDrivesDependents() {
        ShaderFrameState state = new ShaderFrameState();
        state.frameTime = 0.25f;
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "frameTime", "0.5", true);
        builder.addVariable("float", "doubled", "frameTime * 2.0", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();

        long frameTimeFields = layout.fields().stream().filter(f -> f.name().equals("frameTime")).count();
        assertEquals(1L, frameTimeFields, "frameTime appears once in the layout");
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);
            float frameTime = ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED,
                    layout.fieldNamed("frameTime").orElseThrow().offsetBytes());
            float doubled = ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED,
                    layout.fieldNamed("doubled").orElseThrow().offsetBytes());
            assertEquals(0.25f, frameTime, 1e-6f, "the built-in value, not the declared 0.5");
            assertEquals(0.5f, doubled, 1e-6f, "a dependent reads the built-in");
        }
    }

    @Test
    void ordinaryVariablesAndDroppedCyclesAreUnchanged() {
        ShaderFrameState state = new ShaderFrameState();
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "a", "b + 1.0", true);
        builder.addVariable("float", "b", "a + 1.0", true);
        builder.addVariable("float", "fine", "2.0", true);

        CustomUniforms custom = build(builder, state);

        assertEquals(List.of("a", "b"), custom.getDroppedVariableNames(), "cycle members, in declaration order");
        assertTrue(custom.getExportedUniforms().stream().anyMatch(u -> u.getName().equals("fine")));
    }
}

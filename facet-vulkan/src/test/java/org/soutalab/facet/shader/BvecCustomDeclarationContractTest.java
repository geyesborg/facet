package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.shader.uniforms.Std140UniformPacker;
import org.soutalab.facet.shader.uniforms.custom.CustomUniforms;
import org.soutalab.facet.shader.uniforms.custom.cached.BooleanVectorCachedUniform;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A pack-declared bvec2/bvec3/bvec4 custom uniform or variable must resolve
 * like every other declared type: the declaration table knows the name, the
 * expression resolves to the engine's existing boolean array-vector type, and
 * the exported uniform packs into the std140 block as 0/1 ints - the same
 * integer category the pack compiler assigns a shader-declared {@code bvecN}
 * uniform. Before the fix the declaration was dropped at {@code parseType}
 * with only a log line, and even past it {@code CachedUniform.forExpression}
 * had no boolean-vector seat.
 */
class BvecCustomDeclarationContractTest {

    @Test
    void bvecCustomUniformsAreDeclaredAndWritten() {
        ShaderFrameState state = new ShaderFrameState();
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("bvec2", "pair", "bvec2(is_on_ground, is_sneaking)", true);
        builder.addVariable("bvec3", "triple", "bvec3(is_on_ground, is_sneaking, notEquals(1, 2))", true);
        builder.addVariable("bvec4", "quad",
                "bvec4(is_on_ground, is_sneaking, notEquals(0, 0), equals(2, 2))", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        PackUniformLayout.UniformField pair = layout.fieldNamed("pair").orElseThrow();
        PackUniformLayout.UniformField triple = layout.fieldNamed("triple").orElseThrow();
        PackUniformLayout.UniformField quad = layout.fieldNamed("quad").orElseThrow();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 0, 0.0f), state);
            // is_on_ground defaults true, is_sneaking false in the frame state.
            assertEquals(1, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, pair.offsetBytes()));
            assertEquals(0, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, pair.offsetBytes() + 4));
            assertEquals(1, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, triple.offsetBytes()));
            assertEquals(0, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, triple.offsetBytes() + 4));
            assertEquals(1, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, triple.offsetBytes() + 8));
            assertEquals(1, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, quad.offsetBytes()));
            assertEquals(0, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, quad.offsetBytes() + 4));
            assertEquals(0, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, quad.offsetBytes() + 8));
            assertEquals(1, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, quad.offsetBytes() + 12));
        }
    }

    @Test
    void bvecVariableFeedsExportedUniformInDependencyOrder() {
        ShaderFrameState state = new ShaderFrameState();
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        // Declared last but consumed by the uniform declared first: the
        // topological order must evaluate flags before flagsEcho.
        builder.addVariable("bvec3", "flagsEcho", "flags", true);
        builder.addVariable("bvec3", "flags",
                "bvec3(equals(worldTime, worldTime), is_sneaking, notEquals(1, 2))", false);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        PackUniformLayout.UniformField echo = layout.fieldNamed("flagsEcho").orElseThrow();
        // A variable is not exported: only the uniform lands in the block.
        assertTrue(layout.fieldNamed("flags").isEmpty());

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 0, 0.0f), state);
            assertEquals(1, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, echo.offsetBytes()));
            assertEquals(0, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, echo.offsetBytes() + 4));
            assertEquals(1, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, echo.offsetBytes() + 8));
        }
    }

    @Test
    void bvecExpressionReevaluatesOnFrameStateChange() {
        ShaderFrameState state = new ShaderFrameState();
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("bvec2", "sneakPair", "bvec2(is_sneaking, is_on_ground)", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        PackUniformLayout.UniformField field = layout.fieldNamed("sneakPair").orElseThrow();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 0, 0.0f), state);
            assertEquals(0, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, field.offsetBytes()));

            state.isSneaking = true;
            packer.writeFrame(ubo, new FrameContext(2L, 1, 0.0f), state);
            assertEquals(1, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, field.offsetBytes()));
            assertEquals(1, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, field.offsetBytes() + 4));
        }
    }

    @Test
    void bvecIfSelectsBetweenVectorBranches() {
        ShaderFrameState state = new ShaderFrameState();
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("bvec3", "pick",
                "if(is_sneaking, bvec3(is_on_ground, is_sneaking, notEquals(0, 0)), "
                        + "bvec3(is_sneaking, is_on_ground, equals(0, 0)))", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        PackUniformLayout.UniformField field = layout.fieldNamed("pick").orElseThrow();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 0, 0.0f), state);
            assertEquals(0, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, field.offsetBytes()));
            assertEquals(1, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, field.offsetBytes() + 4));
            assertEquals(1, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, field.offsetBytes() + 8));
        }
    }

    @Test
    void mismatchedTypeAndBadArityStillRefuseTheDeclaration() {
        ShaderFrameState state = new ShaderFrameState();
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("bvec3", "wrongType", "vec3(1.0)", true);
        // Two scalars for a bvec3 is under-filled and still refuses;
        // the single-scalar form is the GLSL splat (#2851) and resolves.
        builder.addVariable("bvec3", "shortArgs", "bvec3(is_sneaking, is_on_ground)", true);
        builder.addVariable("uvec2", "stillUnknown", "uvec2(1, 2)", true);
        builder.addVariable("bvec2", "good", "bvec2(is_on_ground, is_sneaking)", true);
        assertEquals(3, builder.variableCount(),
                "the three parseable declarations are kept as specs; uvec2 still fails parseType");

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        assertTrue(layout.fieldNamed("good").isPresent());
        assertTrue(layout.fieldNamed("wrongType").isEmpty());
        assertTrue(layout.fieldNamed("shortArgs").isEmpty());
        assertTrue(layout.fieldNamed("stillUnknown").isEmpty());
    }

    @Test
    void booleanVectorCachedUniformRidesTheIntegerCategory() {
        BooleanVectorCachedUniform cached = new BooleanVectorCachedUniform(
                "b", org.soutalab.facet.shader.model.UniformUpdateFrequency.CUSTOM, 3,
                () -> new boolean[]{true, false, true});
        assertEquals(PackExecutionPlan.PackUniformLayout.UniformType.IVEC3, cached.coreUniformType());
        assertEquals(VectorType.B_VEC3, cached.getType());
        cached.update();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(64);
            cached.writeStd140(segment, 16);
            assertEquals(1, segment.get(ValueLayout.JAVA_INT_UNALIGNED, 16));
            assertEquals(0, segment.get(ValueLayout.JAVA_INT_UNALIGNED, 20));
            assertEquals(1, segment.get(ValueLayout.JAVA_INT_UNALIGNED, 24));
        }
    }
}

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
 * GLSL scalar cast constructors - {@code float(x)}, {@code int(x)},
 * {@code bool(x)} - over the three primitive types in custom-uniform
 * expressions. Only the {@code toFloat}/{@code toInt} helper names were
 * registered, so a cast spelled by its GLSL type ({@code float(worldTime)})
 * could not resolve and the declared variable was dropped at pack load.
 * {@code int()} truncates toward zero and {@code bool()} tests non-zero;
 * the same-type forms are identity copies so {@code float(1.5)} keeps its
 * fraction instead of falling through {@code int()} plus the implicit
 * int-&gt;float cast.
 */
class ScalarCastConstructorContractTest {

    private static float floatField(MemorySegment ubo, PackUniformLayout layout, String name) {
        return ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED,
                layout.fieldNamed(name).orElseThrow().offsetBytes());
    }

    private static int intField(MemorySegment ubo, PackUniformLayout layout, String name) {
        return ubo.get(ValueLayout.JAVA_INT_UNALIGNED,
                layout.fieldNamed(name).orElseThrow().offsetBytes());
    }

    @Test
    void scalarCastsConvertAcrossPrimitiveTypes() {
        ShaderFrameState state = new ShaderFrameState();
        state.worldTime = 6000L;
        state.rainStrength = 0.75f;
        state.isSneaking = true;
        state.frameCounter = 0;

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "timeF", "float(worldTime)", true);
        builder.addVariable("int", "rainI", "int(rainStrength * 4.0)", true);
        builder.addVariable("bool", "rainB", "bool(rainStrength)", true);
        builder.addVariable("bool", "counterB", "bool(frameCounter)", true);
        builder.addVariable("float", "sneakF", "float(is_sneaking)", true);
        builder.addVariable("int", "sneakI", "int(is_sneaking)", true);
        builder.addVariable("bool", "sneakB", "bool(is_sneaking)", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);

            assertEquals(6000.0f, floatField(ubo, layout, "timeF"), 1e-6f);
            assertEquals(3, intField(ubo, layout, "rainI"));
            assertEquals(1, intField(ubo, layout, "rainB"));
            assertEquals(0, intField(ubo, layout, "counterB"));
            assertEquals(1.0f, floatField(ubo, layout, "sneakF"), 1e-6f);
            assertEquals(1, intField(ubo, layout, "sneakI"));
            assertEquals(1, intField(ubo, layout, "sneakB"));
        }
    }

    @Test
    void intCastTruncatesTowardZeroAndSameTypeCastsAreIdentity() {
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("int", "truncPos", "int(2.9)", true);
        builder.addVariable("int", "truncNeg", "int(-2.9)", true);
        builder.addVariable("float", "copyF", "float(1.5)", true);
        builder.addVariable("int", "copyI", "int(7)", true);
        builder.addVariable("bool", "copyB", "bool(equals(2, 2))", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, new ShaderFrameState());
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), new ShaderFrameState());

            assertEquals(2, intField(ubo, layout, "truncPos"));
            assertEquals(-2, intField(ubo, layout, "truncNeg"));
            assertEquals(1.5f, floatField(ubo, layout, "copyF"), 1e-6f);
            assertEquals(7, intField(ubo, layout, "copyI"));
            assertEquals(1, intField(ubo, layout, "copyB"));
        }
    }

    @Test
    void helperCastsAndNeighbourConstructorsAreUnchanged() {
        ShaderFrameState state = new ShaderFrameState();
        state.worldTime = 6000L;

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "helperF", "toFloat(worldTime)", true);
        builder.addVariable("int", "helperI", "toInt(2.9)", true);
        builder.addVariable("float", "implicitF", "worldTime", true);
        builder.addVariable("vec3", "one3", "vec3(1.0)", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);

            assertEquals(6000.0f, floatField(ubo, layout, "helperF"), 1e-6f);
            assertEquals(2, intField(ubo, layout, "helperI"));
            assertEquals(6000.0f, floatField(ubo, layout, "implicitF"), 1e-6f);
            int one = layout.fieldNamed("one3").orElseThrow().offsetBytes();
            for (int i = 0; i < 3; i++) {
                assertEquals(1.0f, ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, one + 4 * i), 1e-6f);
            }
        }
    }

    @Test
    void invalidArityAndTypeUsesStillRefuse() {
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "badArity", "float(1, 2)", true);
        builder.addVariable("float", "badType", "float(vec3(1.0))", true);
        builder.addVariable("int", "noArgs", "int()", true);
        builder.addVariable("float", "kept", "float(3)", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, new ShaderFrameState());
        PackUniformLayout layout = packer.layout();

        assertTrue(layout.fieldNamed("badArity").isEmpty());
        assertTrue(layout.fieldNamed("badType").isEmpty());
        assertTrue(layout.fieldNamed("noArgs").isEmpty());
        assertTrue(layout.fieldNamed("kept").isPresent());
    }
}

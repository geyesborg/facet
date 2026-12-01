package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.shader.uniforms.Std140UniformPacker;
import org.soutalab.facet.shader.uniforms.custom.CustomUniforms;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pins the two IrisFunctions defects recorded as remainders in
 * AUDIT434-STEP-FIX-2026-12-01.md:
 *
 * <p>1. The min/max fake-vararg variants (3-16 arguments) evaluated
 * {@code params[1]} on every loop iteration, so arguments from the third
 * onward were ignored (max(1, 2, 9) returned 2).
 *
 * <p>2. The JOML vector comparison ops registered both the inverted=false
 * and inverted=true variants under the name "equal" with identical
 * signatures and priority, so resolving vector equal() always hit the
 * resolver's equal-priority Ambiguity throw, and the inverted variant was
 * unreachable under any name. The inverted variants now register as
 * "notEqual".
 *
 * <p>3. (R-325, NEON-RULING-BUNDLE-2 §4.2) The same comparison ops declared
 * the vector type as their return type and wrote the result into
 * {@code objectReturn}, so a legitimate {@code Type.Boolean} context could
 * not resolve them at all and a vector context resolved into a
 * ClassCastException. They now declare {@code Type.Boolean} and write
 * {@code booleanReturn}.
 */
class IrisFunctionsVarargContractTest {

    private static final FunctionContext NO_VARIABLES = new FunctionContext() {
        @Override
        public Expression getVariable(String name) {
            return null;
        }

        @Override
        public boolean hasVariable(String name) {
            return false;
        }
    };

    private static float readFloat(MemorySegment ubo, PackUniformLayout layout, String field) {
        return ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED,
                layout.fieldNamed(field).orElseThrow().offsetBytes());
    }

    private static int readInt(MemorySegment ubo, PackUniformLayout layout, String field) {
        return ubo.get(ValueLayout.JAVA_INT_UNALIGNED,
                layout.fieldNamed(field).orElseThrow().offsetBytes());
    }

    @Test
    void multiArgumentMinMaxEvaluateEveryArgument() {
        ShaderFrameState state = new ShaderFrameState();
        state.rainStrength = 0.25f;

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        // Task-pinned examples.
        builder.addVariable("float", "maxFloat3", "max(1.0, 2.0, 9.0)", true);
        builder.addVariable("int", "maxInt3", "max(1, 2, 9)", true);
        builder.addVariable("int", "minInt3", "min(4, 2, 9)", true);
        // Discriminating cases: the deciding argument sits past index 1, so
        // the params[1] bug changes the result.
        builder.addVariable("float", "minFloatThird", "min(4.0, 2.0, 1.0)", true);
        builder.addVariable("int", "minIntThird", "min(4, 2, 1)", true);
        builder.addVariable("float", "maxFloat5", "max(1.0, 5.0, 3.0, 8.0, 2.0)", true);
        builder.addVariable("float", "maxOverVariable", "max(rainStrength, 0.5, 0.75)", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);

            assertEquals(9.0f, readFloat(ubo, layout, "maxFloat3"), 1e-6f);
            assertEquals(9, readInt(ubo, layout, "maxInt3"));
            assertEquals(2, readInt(ubo, layout, "minInt3"));
            assertEquals(1.0f, readFloat(ubo, layout, "minFloatThird"), 1e-6f);
            assertEquals(1, readInt(ubo, layout, "minIntThird"));
            assertEquals(8.0f, readFloat(ubo, layout, "maxFloat5"), 1e-6f);
            assertEquals(0.75f, readFloat(ubo, layout, "maxOverVariable"), 1e-6f);
        }
    }

    @Test
    void twoArgumentMinMaxUnchanged() {
        ShaderFrameState state = new ShaderFrameState();

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("float", "maxFloat2", "max(3.0, 7.0)", true);
        builder.addVariable("float", "minFloat2", "min(3.0, 7.0)", true);
        builder.addVariable("int", "maxInt2", "max(3, 7)", true);
        builder.addVariable("int", "minInt2", "min(3, 7)", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);

            assertEquals(7.0f, readFloat(ubo, layout, "maxFloat2"), 1e-6f);
            assertEquals(3.0f, readFloat(ubo, layout, "minFloat2"), 1e-6f);
            assertEquals(7, readInt(ubo, layout, "maxInt2"));
            assertEquals(3, readInt(ubo, layout, "minInt2"));
        }
    }

    private static Object evaluateToObject(Type targetType, String source) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> null, true);
        Expression expression = resolver.resolveExpression(targetType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(NO_VARIABLES, functionReturn);
        return functionReturn.objectReturn;
    }

    private static boolean evaluateToBoolean(String source) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> null, true);
        Expression expression = resolver.resolveExpression(Type.Boolean, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(NO_VARIABLES, functionReturn);
        return functionReturn.booleanReturn;
    }

    @Test
    void vectorEqualAndNotEqualResolveAndEvaluate() throws Exception {
        // Before the fix, equal() threw the resolver's Ambiguity error (two
        // same-priority candidates) and notEqual did not exist at all.
        assertTrue(evaluateToBoolean("equal(vec2(1.0, 2.0), vec2(1.0, 2.0))"));
        assertFalse(evaluateToBoolean("equal(vec2(1.0, 2.0), vec2(1.0, 3.0))"));
        assertTrue(evaluateToBoolean("notEqual(vec2(1.0, 2.0), vec2(1.0, 3.0))"));
        assertFalse(evaluateToBoolean("notEqual(vec2(1.0, 2.0), vec2(1.0, 2.0))"));
        assertTrue(evaluateToBoolean("equal(vec3(1.0, 2.0, 3.0), vec3(1.0, 2.0, 3.0))"));
        assertFalse(evaluateToBoolean("notEqual(vec3(1.0, 2.0, 3.0), vec3(1.0, 2.0, 3.0))"));
        assertTrue(evaluateToBoolean("notEqual(vec4(1.0, 2.0, 3.0, 4.0), vec4(1.0, 2.0, 3.0, 5.0))"));
    }

    @Test
    void vectorEqualAndNotEqualDoNotResolveInAVectorContext() {
        // R-325: the JOML comparison ops declare Type.Boolean, so asking the
        // resolver for a vector-typed equal()/notEqual() must fail outright
        // instead of resolving and handing the caller a Boolean where a
        // JOML vector was promised (the old ClassCastException seat).
        assertThrows(RuntimeException.class,
                () -> evaluateToObject(VectorType.VEC2, "equal(vec2(1.0, 2.0), vec2(1.0, 2.0))"));
        assertThrows(RuntimeException.class,
                () -> evaluateToObject(VectorType.VEC3, "notEqual(vec3(1.0, 2.0, 3.0), vec3(1.0, 2.0, 3.0))"));
        assertThrows(RuntimeException.class,
                () -> evaluateToObject(VectorType.VEC4, "equal(vec4(1.0, 2.0, 3.0, 4.0), vec4(1.0, 2.0, 3.0, 4.0))"));
    }

    @Test
    void vectorEqualAndNotEqualEvaluateThroughCustomUniforms() {
        // R-325: the production custom-uniform path declares the variable
        // type up front, so a bool uniform fed by vector equal()/notEqual()
        // resolves against Type.Boolean and packs as 1/0.
        ShaderFrameState state = new ShaderFrameState();

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("bool", "sameVec2", "equal(vec2(1.0, 2.0), vec2(1.0, 2.0))", true);
        builder.addVariable("bool", "diffVec2", "equal(vec2(1.0, 2.0), vec2(1.0, 3.0))", true);
        builder.addVariable("bool", "neqVec4",
                "notEqual(vec4(1.0, 2.0, 3.0, 4.0), vec4(1.0, 2.0, 3.0, 5.0))", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);

            assertEquals(1, readInt(ubo, layout, "sameVec2"));
            assertEquals(0, readInt(ubo, layout, "diffVec2"));
            assertEquals(1, readInt(ubo, layout, "neqVec4"));
        }
    }
}

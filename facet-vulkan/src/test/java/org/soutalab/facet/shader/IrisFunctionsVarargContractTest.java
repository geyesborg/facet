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

    @Test
    void vectorEqualAndNotEqualResolveAndEvaluate() throws Exception {
        // Before the fix, equal() threw the resolver's Ambiguity error (two
        // same-priority candidates) and notEqual did not exist at all.
        assertEquals(Boolean.TRUE,
                evaluateToObject(VectorType.VEC2, "equal(vec2(1.0, 2.0), vec2(1.0, 2.0))"));
        assertEquals(Boolean.FALSE,
                evaluateToObject(VectorType.VEC2, "equal(vec2(1.0, 2.0), vec2(1.0, 3.0))"));
        assertEquals(Boolean.TRUE,
                evaluateToObject(VectorType.VEC2, "notEqual(vec2(1.0, 2.0), vec2(1.0, 3.0))"));
        assertEquals(Boolean.FALSE,
                evaluateToObject(VectorType.VEC2, "notEqual(vec2(1.0, 2.0), vec2(1.0, 2.0))"));
        assertEquals(Boolean.TRUE,
                evaluateToObject(VectorType.VEC3, "equal(vec3(1.0, 2.0, 3.0), vec3(1.0, 2.0, 3.0))"));
        assertEquals(Boolean.FALSE,
                evaluateToObject(VectorType.VEC3, "notEqual(vec3(1.0, 2.0, 3.0), vec3(1.0, 2.0, 3.0))"));
        assertEquals(Boolean.TRUE,
                evaluateToObject(VectorType.VEC4, "notEqual(vec4(1.0, 2.0, 3.0, 4.0), vec4(1.0, 2.0, 3.0, 5.0))"));
    }
}

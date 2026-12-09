package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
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
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Contract for 0.3 #343 in the stareval evaluator (q-facet-v040-0945):
 * integer division/remainder by zero must not leak an unchecked
 * ArithmeticException out of pack custom-uniform evaluation, and logical
 * {@code &&}/{@code ||} must not evaluate the operand that cannot change
 * the result. GLSL leaves int x/0 undefined; Facet defines it as 0.
 */
class StarevalDivZeroShortCircuitContractTest {

    private static int readInt(MemorySegment ubo, PackUniformLayout layout, String field) {
        return ubo.get(ValueLayout.JAVA_INT_UNALIGNED,
                layout.fieldNamed(field).orElseThrow().offsetBytes());
    }

    private static Std140UniformPacker packerWith(ShaderFrameState state, CustomUniforms.Builder builder) {
        return Std140UniformPacker.buildStandard(builder, state);
    }

    @Test
    void intRemainderAndDivideByRuntimeZeroYieldZeroInsteadOfThrowing() {
        ShaderFrameState state = new ShaderFrameState();
        state.worldTime = 6000L;

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        // worldTime - worldTime is zero only at evaluation time, so this
        // exercises the per-frame updateAll path, not constant folding.
        builder.addVariable("int", "remGuarded", "17 % (worldTime - worldTime)", true);
        builder.addVariable("int", "divGuarded", "17 / (worldTime - worldTime)", true);

        Std140UniformPacker packer = packerWith(state, builder);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            assertDoesNotThrow(() -> packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state));
            assertEquals(0, readInt(ubo, layout, "remGuarded"));
            assertEquals(0, readInt(ubo, layout, "divGuarded"));
        }
    }

    @Test
    void intRemainderAndDivideByConstantZeroYieldZeroInsteadOfThrowing() {
        ShaderFrameState state = new ShaderFrameState();

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        // Constant forms are folded by CallExpression.partialEval while the
        // CustomUniforms constructor runs, outside its per-variable catch.
        builder.addVariable("int", "remConst", "17 % 0", true);
        builder.addVariable("int", "divConst", "17 / 0", true);

        Std140UniformPacker packer = assertDoesNotThrow(() -> packerWith(state, builder));
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            assertDoesNotThrow(() -> packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state));
            assertEquals(0, readInt(ubo, layout, "remConst"));
            assertEquals(0, readInt(ubo, layout, "divConst"));
        }
    }

    @Test
    void intDivisionKeepsIntegerSemanticsForNonZeroDivisors() {
        ShaderFrameState state = new ShaderFrameState();

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("int", "quotient", "17 / 5", true);
        builder.addVariable("int", "rest", "17 % 5", true);

        Std140UniformPacker packer = packerWith(state, builder);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);
            assertEquals(3, readInt(ubo, layout, "quotient"));
            assertEquals(2, readInt(ubo, layout, "rest"));
        }
    }

    @Test
    void intVectorRemainderGuardsZeroComponents() {
        ShaderFrameState state = new ShaderFrameState();
        state.worldTime = 6000L;

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("ivec2", "vecRem", "ivec2(17, 18) % ivec2(worldTime - worldTime, 5)", true);

        Std140UniformPacker packer = packerWith(state, builder);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            assertDoesNotThrow(() -> packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state));
            int offset = layout.fieldNamed("vecRem").orElseThrow().offsetBytes();
            assertEquals(0, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, offset));
            assertEquals(3, ubo.get(ValueLayout.JAVA_INT_UNALIGNED, offset + 4));
        }
    }

    /** A variable whose evaluation is observable and would fail the test if reached. */
    private static Expression trapExpression(AtomicBoolean evaluated) {
        return new Expression() {
            @Override
            public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
                evaluated.set(true);
                throw new AssertionError("unreachable operand was evaluated");
            }

            @Override
            public void listVariables(java.util.Collection<? super org.soutalab.facet.shader.stareval.expression.VariableExpression> variables) {
            }
        };
    }

    private static boolean evalBoolean(String source, AtomicBoolean trapEvaluated) throws Exception {
        ExpressionResolver resolver = new ExpressionResolver(
                IrisFunctions.functions,
                name -> "trap".equals(name) ? Type.Boolean : null);
        Expression expression = resolver.resolveExpression(Type.Boolean, Parser.parse(source, IrisOptions.options));
        FunctionContext context = new FunctionContext() {
            @Override
            public Expression getVariable(String name) {
                if ("trap".equals(name)) {
                    return trapExpression(trapEvaluated);
                }
                throw new RuntimeException("Unknown variable: " + name);
            }

            @Override
            public boolean hasVariable(String name) {
                return "trap".equals(name);
            }
        };
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(context, functionReturn);
        return functionReturn.booleanReturn;
    }

    @Test
    void andShortCircuitsWhenFirstOperandIsFalse() throws Exception {
        AtomicBoolean evaluated = new AtomicBoolean(false);
        assertFalse(evalBoolean("false && trap", evaluated));
        assertFalse(evaluated.get(), "&& must not evaluate its right operand when the left is false");
    }

    @Test
    void orShortCircuitsWhenFirstOperandIsTrue() throws Exception {
        AtomicBoolean evaluated = new AtomicBoolean(false);
        assertTrue(evalBoolean("true || trap", evaluated));
        assertFalse(evaluated.get(), "|| must not evaluate its right operand when the left is true");
    }

    @Test
    void andOrEvaluateRightOperandWhenNotDecided() throws Exception {
        AtomicBoolean evaluated = new AtomicBoolean(false);
        // trap throws when evaluated, so reaching it proves evaluation happened;
        // assert the throw itself rather than a boolean result.
        assertThrows(AssertionError.class, () -> evalBoolean("true && trap", evaluated));
        assertTrue(evaluated.get());
    }
}

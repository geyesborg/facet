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
    void fmodAndModByZeroAndDegenerateRandomIntBoundsDoNotThrow() {
        ShaderFrameState state = new ShaderFrameState();
        state.worldTime = 6000L;

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("int", "fmodConst", "fmod(17, 0)", true);
        builder.addVariable("int", "modConst", "mod(17, 0)", true);
        builder.addVariable("int", "fmodRuntime", "fmod(17, worldTime - worldTime)", true);
        builder.addVariable("int", "rBoundZero", "randomInt(0)", true);
        builder.addVariable("int", "rBoundNegative", "randomInt(0 - 5)", true);
        builder.addVariable("int", "rBoundRuntime", "randomInt(worldTime - worldTime)", true);
        builder.addVariable("int", "rEmpty", "randomInt(7, 7)", true);
        builder.addVariable("int", "rInverted", "randomInt(9, 3)", true);
        builder.addVariable("int", "rWide", "randomInt(0 - 2000000000, 2000000000)", true);

        Std140UniformPacker packer = assertDoesNotThrow(() -> packerWith(state, builder));
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            assertDoesNotThrow(() -> packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state));
            assertEquals(0, readInt(ubo, layout, "fmodConst"));
            assertEquals(0, readInt(ubo, layout, "modConst"));
            assertEquals(0, readInt(ubo, layout, "fmodRuntime"));
            assertEquals(0, readInt(ubo, layout, "rBoundZero"));
            assertEquals(0, readInt(ubo, layout, "rBoundNegative"));
            assertEquals(0, readInt(ubo, layout, "rBoundRuntime"));
            assertEquals(7, readInt(ubo, layout, "rEmpty"));
            assertEquals(9, readInt(ubo, layout, "rInverted"));
            int wide = readInt(ubo, layout, "rWide");
            assertTrue(wide >= -2000000000 && wide < 2000000000, "within the requested span: " + wide);
        }
    }

    @Test
    void fmodAndRandomIntKeepTheirValuesForValidArguments() {
        ShaderFrameState state = new ShaderFrameState();

        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("int", "fm", "fmod(17, 5)", true);
        builder.addVariable("int", "fmNeg", "fmod(0 - 17, 5)", true);
        builder.addVariable("int", "r1", "randomInt(1)", true);
        builder.addVariable("int", "r2", "randomInt(4, 5)", true);

        Std140UniformPacker packer = packerWith(state, builder);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, new FrameContext(1L, 1, 0.5f), state);
            assertEquals(2, readInt(ubo, layout, "fm"));
            assertEquals(3, readInt(ubo, layout, "fmNeg"));
            assertEquals(0, readInt(ubo, layout, "r1"));
            assertEquals(4, readInt(ubo, layout, "r2"));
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
    void intVectorRemainderGuardsZeroComponents() throws Exception {
        // The vectorized remainder runs the guarded scalar lambda per
        // component. This is exercised at resolver level in the array
        // vector form: a declared ivec2 uniform carries the JOML I_VEC2
        // type, which the array-form vectorized ops can never resolve to
        // (the type duality documented in IrisFunctions), so the packer
        // layout cannot carry this case.
        ExpressionElement element = Parser.parse("ivec2(17, 18) % ivec2(0, 5)", IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> null, true);
        Expression expression = resolver.resolveExpression(new VectorType.ArrayVector(Type.Int, 2), element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(new FunctionContext() {
            @Override
            public Expression getVariable(String name) {
                return null;
            }

            @Override
            public boolean hasVariable(String name) {
                return false;
            }
        }, functionReturn);
        int[] result = (int[]) functionReturn.objectReturn;
        assertEquals(0, result[0], "17 % 0 must yield the guarded 0, not throw");
        assertEquals(3, result[1]);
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

    /** A constant boolean, served as a variable: stareval has no boolean
     * literals, so {@code true}/{@code false} reach the resolver as
     * identifiers and must be declared and supplied like variables. */
    private static Expression constantBoolean(boolean value) {
        return new Expression() {
            @Override
            public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
                functionReturn.booleanReturn = value;
            }

            @Override
            public void listVariables(java.util.Collection<? super org.soutalab.facet.shader.stareval.expression.VariableExpression> variables) {
            }
        };
    }

    private static boolean evalBoolean(String source, AtomicBoolean trapEvaluated) throws Exception {
        ExpressionResolver resolver = new ExpressionResolver(
                IrisFunctions.functions,
                name -> ("trap".equals(name) || "true".equals(name) || "false".equals(name)) ? Type.Boolean : null);
        Expression expression = resolver.resolveExpression(Type.Boolean, Parser.parse(source, IrisOptions.options));
        FunctionContext context = new FunctionContext() {
            @Override
            public Expression getVariable(String name) {
                if ("trap".equals(name)) {
                    return trapExpression(trapEvaluated);
                }
                if ("true".equals(name)) {
                    return constantBoolean(true);
                }
                if ("false".equals(name)) {
                    return constantBoolean(false);
                }
                throw new RuntimeException("Unknown variable: " + name);
            }

            @Override
            public boolean hasVariable(String name) {
                return "trap".equals(name) || "true".equals(name) || "false".equals(name);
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

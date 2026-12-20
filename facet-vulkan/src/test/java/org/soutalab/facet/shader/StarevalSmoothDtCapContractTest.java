package org.soutalab.facet.shader;

import java.util.Collection;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.expression.VariableExpression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;
import org.soutalab.facet.shader.uniforms.FrameUpdateNotifier;
import org.soutalab.facet.shader.uniforms.SystemTimeUniforms;
import org.soutalab.facet.shader.uniforms.transforms.SmoothedFloat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The frame dt fed to the smoothing seats has a defined ceiling: a pause or
 * lag spike - one frame seconds long - advances the smoothed value by the
 * capped step instead of snapping to the target. The pack-facing smoothing dt
 * elsewhere in the build (the frame-state feeder's wetness / eye-brightness /
 * smoothed-time supplies) already runs on the same 0.5 s ceiling; these pins
 * drive the production path (Parser -> ExpressionResolver -> evaluateTo ->
 * SmoothFloat -> TIMER, and SmoothedFloat's FrameUpdateNotifier -> TIMER) so
 * the expression seats honour it too. A normal frame well under the cap is
 * untouched, and the first sample still initialises to the raw target.
 */
class StarevalSmoothDtCapContractTest {

    private static final double LN2 = Math.log(2.0);
    private static final float EPS = 1e-6f;

    /** Seconds of decay a 10 s half-life (fade argument 10.0, deciseconds) grants a 0.5 s step. */
    private static float cappedAlpha(float dtSeconds) {
        return (float) (1.0 - Math.exp(-LN2 * dtSeconds / 1.0));
    }

    private float target;

    private final FunctionContext targetContext = new FunctionContext() {
        @Override
        public Expression getVariable(String name) {
            return new Expression() {
                @Override
                public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
                    functionReturn.floatReturn = target;
                }

                @Override
                public void listVariables(Collection<? super VariableExpression> variables) {
                }
            };
        }

        @Override
        public boolean hasVariable(String name) {
            return "target".equals(name);
        }
    };

    @AfterEach
    void resetTimer() {
        SystemTimeUniforms.TIMER.reset();
    }

    private Expression resolveSmooth(String source) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions,
                name -> "target".equals(name) ? Type.Float : null, true);
        return resolver.resolveExpression(Type.Float, element);
    }

    private float eval(Expression expression) {
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(targetContext, functionReturn);
        return functionReturn.floatReturn;
    }

    @Test
    void smoothExpressionAdvancesByCappedStepOnHugeFrameTime() throws Exception {
        Expression smooth = resolveSmooth("smooth(target, 10.0, 10.0)");

        SystemTimeUniforms.TIMER.beginFrame(0L);
        SystemTimeUniforms.TIMER.beginFrame(16_666_667L); // one ~60 fps frame
        target = 0.0f;
        assertEquals(0.0f, eval(smooth), EPS); // first sample initialises

        target = 1.0f;
        SystemTimeUniforms.TIMER.beginFrame(10_016_666_667L); // a 10 s pause lands in one frame
        float afterSpike = eval(smooth);
        assertEquals(cappedAlpha(0.5f), afterSpike, EPS,
                "a 10 s frame must advance the smooth by the 0.5 s cap, not snap to the target");
        assertTrue(afterSpike < 1.0f, "value must still be en route, got " + afterSpike);

        // The next normal frame keeps easing from where the capped step left it.
        SystemTimeUniforms.TIMER.beginFrame(10_033_333_334L);
        float next = eval(smooth);
        assertTrue(next > afterSpike && next < 1.0f,
                "the following frame continues the approach, got " + next);
    }

    @Test
    void smoothExpressionFrameTimesBelowCapAreUnchanged() throws Exception {
        Expression smooth = resolveSmooth("smooth(target, 10.0, 10.0)");

        SystemTimeUniforms.TIMER.beginFrame(0L);
        SystemTimeUniforms.TIMER.beginFrame(16_666_667L);
        target = 0.0f;
        assertEquals(0.0f, eval(smooth), EPS);

        target = 1.0f;
        SystemTimeUniforms.TIMER.beginFrame(33_333_334L); // dt = 0.0167 s, under the cap
        assertEquals(cappedAlpha(1.0f / 60.0f), eval(smooth), 2e-4f,
                "a normal 60 fps frame keeps its uncapped smoothing factor");
    }

    @Test
    void smoothedFloatTransformAdvancesByCappedStepOnHugeFrameTime() {
        FrameUpdateNotifier notifier = new FrameUpdateNotifier();
        float[] sample = {0.0f};
        SmoothedFloat smoothed = new SmoothedFloat(10.0f, 10.0f, () -> sample[0], notifier);

        SystemTimeUniforms.TIMER.beginFrame(0L);
        SystemTimeUniforms.TIMER.beginFrame(16_666_667L);
        notifier.onNewFrame();
        assertEquals(0.0f, smoothed.getAsFloat(), EPS);

        sample[0] = 1.0f;
        SystemTimeUniforms.TIMER.beginFrame(30_016_666_667L); // a 30 s stall in one frame
        notifier.onNewFrame();
        assertEquals(cappedAlpha(0.5f), smoothed.getAsFloat(), EPS,
                "a 30 s frame must advance the smoothed uniform by the 0.5 s cap, not snap");
    }
}

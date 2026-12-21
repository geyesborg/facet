package org.soutalab.facet.shader.stareval.function;

import org.soutalab.facet.shader.stareval.expression.Expression;

@FunctionalInterface
public interface F2BFunction extends TypedFunction {
	boolean eval(float a);

	@Override
	default void evaluateTo(Expression[] params, FunctionContext context, FunctionReturn functionReturn) {
		params[0].evaluateTo(context, functionReturn);
		float a = functionReturn.floatReturn;

		functionReturn.booleanReturn = this.eval(a);
	}

	@Override
	default Type getReturnType() {
		return Type.Boolean;
	}

	@Override
	default Parameter[] getParameters() {
		return new Parameter[]{Type.FloatParameter};
	}
}

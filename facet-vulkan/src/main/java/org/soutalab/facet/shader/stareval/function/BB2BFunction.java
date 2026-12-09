package org.soutalab.facet.shader.stareval.function;

import org.soutalab.facet.shader.stareval.expression.Expression;

@FunctionalInterface
public interface BB2BFunction extends TypedFunction {
	boolean eval(boolean a, boolean b);

	/**
	 * Short-circuit hook (0.3 #343, re-found as q-facet-v040-0945): when the
	 * first operand alone decides the result, return that result and the
	 * second operand is never evaluated. Logical {@code and}/{@code or}
	 * override this; every other boolean binary op returns {@code null}
	 * (both operands always evaluated). Without this, an unreachable fault
	 * in the second operand (e.g. a remainder by zero) escaped evaluation
	 * even though the expression's value was already decided.
	 */
	default Boolean decidedByFirstOperand(boolean a) {
		return null;
	}

	@Override
	default void evaluateTo(Expression[] params, FunctionContext context, FunctionReturn functionReturn) {
		params[0].evaluateTo(context, functionReturn);
		boolean a = functionReturn.booleanReturn;

		Boolean decided = this.decidedByFirstOperand(a);
		if (decided != null) {
			functionReturn.booleanReturn = decided;
			return;
		}

		params[1].evaluateTo(context, functionReturn);
		boolean b = functionReturn.booleanReturn;

		functionReturn.booleanReturn = this.eval(a, b);
	}

	@Override
	default Type getReturnType() {
		return Type.Boolean;
	}

	@Override
	default Parameter[] getParameters() {
		return new Parameter[]{Type.BooleanParameter, Type.BooleanParameter};
	}
}

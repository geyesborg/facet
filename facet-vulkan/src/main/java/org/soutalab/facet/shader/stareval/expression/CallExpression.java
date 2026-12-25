package org.soutalab.facet.shader.stareval.expression;

import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.TypedFunction;

import java.util.Collection;
import java.util.Objects;

public class CallExpression implements Expression {
	private final TypedFunction function;
	private final Expression[] arguments;

	public CallExpression(TypedFunction function, Expression[] arguments) {
		this.function = Objects.requireNonNull(function, "function");
		// A resolved call is retained and re-evaluated for the pack's
		// lifetime, so it owns its argument table: retaining the
		// producer's array would let a later write through that array
		// rewrite the installed call's arguments (or null one out)
		// after resolution, as FunctionCall's frozen args already
		// prevent for the parse tree. Contents and order are unchanged.
		this.arguments = Objects.requireNonNull(arguments, "arguments").clone();
		for (int i = 0; i < this.arguments.length; i++) {
			Objects.requireNonNull(this.arguments[i], "arguments[" + i + "]");
		}
	}

	@Override
	public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
		this.function.evaluateTo(this.arguments, context, functionReturn);
	}

	@Override
	public void listVariables(Collection<? super VariableExpression> variables) {
		for (Expression argument : this.arguments) {
			argument.listVariables(variables);
		}
	}

	private boolean isConstant() {
		for (Expression i : arguments) {
			if (!(i instanceof ConstantExpression)) {
				return false;
			}
		}
		return true;
	}

	@Override
	public Expression partialEval(FunctionContext context, FunctionReturn functionReturn) {
		// the dirty way would be this
		/*
			try{
				this.evaluateTo(context, functionReturn);
				return this.function.getReturnType().createConstant(functionReturn);
			}catch(Exception e){
				return this;
			}
		 */

		if (this.function.isPure() && isConstant()) {
			this.evaluateTo(context, functionReturn);
			return function.getReturnType().createConstant(functionReturn);
		}

		Expression[] partialEvaluatedParams = new Expression[this.arguments.length];
		boolean allFullySimplified = true;
		boolean noneSimplified = true;
		for (int i = 0; i < this.arguments.length; i++) {
			Expression simplified = this.arguments[i].partialEval(context, functionReturn);
			if (simplified instanceof ConstantExpression) {
				noneSimplified = false;
			} else {
				allFullySimplified = false;
				if (simplified != this.arguments[i]) {
					noneSimplified = false;
				}
			}
			partialEvaluatedParams[i] = simplified;
		}

		if (this.function.isPure() && allFullySimplified) {
			this.function.evaluateTo(partialEvaluatedParams, context, functionReturn);
			return this.function.getReturnType().createConstant(functionReturn);
		}

		if (noneSimplified) {
			return this;
		}

		return new CallExpression(this.function, partialEvaluatedParams);

	}
}

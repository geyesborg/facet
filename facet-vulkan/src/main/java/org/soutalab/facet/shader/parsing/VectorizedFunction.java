package org.soutalab.facet.shader.parsing;

import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.expression.VariableExpression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.function.TypedFunction;

import java.util.Collection;

public class VectorizedFunction implements TypedFunction {
	final TypedFunction inner;
	final int size;
	final VectorType.ArrayVector returnType;
	final Parameter[] parameters;

	public VectorizedFunction(TypedFunction inner, int size) {
		this.inner = inner;
		this.size = size;

		this.returnType = new VectorType.ArrayVector(inner.getReturnType(), size);

		Parameter[] innerTypes = inner.getParameters();
		this.parameters = new Parameter[innerTypes.length];

		for (int i = 0; i < innerTypes.length; i++) {
			this.parameters[i] = new Parameter(new VectorType.ArrayVector(innerTypes[i].type(), size));
		}
	}

	@Override
	public Type getReturnType() {
		return this.returnType;
	}

	@Override
	public Parameter[] getParameters() {
		// Clone: the table is this registered function's signature;
		// handing it out live lets a caller rewrite it in place.
		return this.parameters.clone();
	}

	@Override
	public void evaluateTo(Expression[] params, FunctionContext context, FunctionReturn functionReturn) {
		// Accessors are evaluation-local (#2585): fields on the registered
		// function are overwritten when a nested operand evaluates the same
		// function while this evaluation still holds its operands.
		Parameter[] innerTypes = inner.getParameters();
		ElementAccessExpression[] vectorAccessors = new ElementAccessExpression[innerTypes.length];
		for (int i = 0; i < innerTypes.length; i++) {
			vectorAccessors[i] = new ElementAccessExpression(innerTypes[i].type());
		}

		for (int p = 0; p < params.length; p++) {
			final Expression param = params[p];
			param.evaluateTo(context, functionReturn);
			vectorAccessors[p].vector = functionReturn.objectReturn;
		}

		returnType.map(vectorAccessors, context, functionReturn, (i, accessors, ctx, fr) -> {
			for (ElementAccessExpression accessor : accessors) {
				accessor.index = i;
			}
			inner.evaluateTo(accessors, ctx, fr);
		});
	}

	static class ElementAccessExpression implements Expression {
		final Type parameterType;
		Object vector;
		int index;


		ElementAccessExpression(Type parameterType) {
			this.parameterType = parameterType;
		}

		@Override
		public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
			parameterType.getValueFromArray(vector, index, functionReturn);
		}


		@Override
		public void listVariables(Collection<? super VariableExpression> variables) {
			throw new IllegalStateException();
		}
	}
}

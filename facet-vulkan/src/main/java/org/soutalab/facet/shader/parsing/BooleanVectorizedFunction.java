package org.soutalab.facet.shader.parsing;

import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.expression.VariableExpression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.function.TypedFunction;

import java.util.Collection;

public class BooleanVectorizedFunction implements TypedFunction {
	final TypedFunction inner;
	final int size;
	// false: true only when the inner predicate holds for every
	// component (vector ==). true: true when it holds for any
	// component (vector != is any-differ, #2578).
	final boolean anyComponent;
	final Parameter[] parameters;

	private final ElementAccessExpression[] vectorAccessors;
	private int index;

	public BooleanVectorizedFunction(TypedFunction inner, int size) {
		this(inner, size, false);
	}

	public BooleanVectorizedFunction(TypedFunction inner, int size, boolean anyComponent) {
		this.inner = inner;
		this.size = size;
		this.anyComponent = anyComponent;

		Parameter[] innerTypes = inner.getParameters();
		this.parameters = new Parameter[innerTypes.length];
		this.vectorAccessors = new ElementAccessExpression[innerTypes.length];

		for (int i = 0; i < innerTypes.length; i++) {
			this.parameters[i] = new Parameter(VectorType.of((Type.Primitive) innerTypes[i].type(), size));
			this.vectorAccessors[i] = new ElementAccessExpression(innerTypes[i].type());
		}
	}

	@Override
	public Type getReturnType() {
		return Type.Boolean;
	}

	@Override
	public Parameter[] getParameters() {
		return this.parameters;
	}

	@Override
	public void evaluateTo(Expression[] params, FunctionContext context, FunctionReturn functionReturn) {
		for (int p = 0; p < params.length; p++) {
			final Expression param = params[p];
			param.evaluateTo(context, functionReturn);
			this.vectorAccessors[p].vector = functionReturn.objectReturn;
		}

		for (int i = 0; i < this.size; i++) {
			this.index = i;
			this.inner.evaluateTo(this.vectorAccessors, context, functionReturn);
			if (this.anyComponent) {
				if (functionReturn.booleanReturn)
					return; // any true -> return true
			} else if (!functionReturn.booleanReturn) {
				return; // if false -> return false
			}
		}

		// All-components mode: every component held, last one left
		// true in the return. Any-component mode: none held.
		functionReturn.booleanReturn = !this.anyComponent;
	}

	class ElementAccessExpression implements Expression {
		final Type parameterType;
		Object vector;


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

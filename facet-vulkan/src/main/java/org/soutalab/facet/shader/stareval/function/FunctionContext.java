package org.soutalab.facet.shader.stareval.function;

import org.soutalab.facet.shader.stareval.expression.Expression;

public interface FunctionContext {
	Expression getVariable(String name);

	boolean hasVariable(String name);
}

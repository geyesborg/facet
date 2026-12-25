package org.soutalab.facet.shader.stareval.element.tree;

import org.soutalab.facet.shader.stareval.element.AccessibleExpressionElement;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;

import java.util.List;

public record FunctionCall(String id, List<? extends ExpressionElement> args) implements AccessibleExpressionElement {

	public FunctionCall {
		// The parser hands over its live argument list; freeze a copy so
		// neither the producer nor a holder of args() can rewrite the
		// call's arguments after the call is built.
		args = List.copyOf(args);
	}

	@Override
	public String toString() {
		return "FunctionCall{" + this.id + " {" + this.args + "} }";
	}
}

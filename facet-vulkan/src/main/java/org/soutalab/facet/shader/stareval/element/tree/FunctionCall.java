package org.soutalab.facet.shader.stareval.element.tree;

import org.soutalab.facet.shader.stareval.element.AccessibleExpressionElement;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;

import java.util.List;
import java.util.Objects;

public record FunctionCall(String id, List<? extends ExpressionElement> args) implements AccessibleExpressionElement {

	public FunctionCall {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(args, "args");
		for (int i = 0; i < args.size(); i++) {
			Objects.requireNonNull(args.get(i), "args[" + i + "]");
		}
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

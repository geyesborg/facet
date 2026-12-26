package org.soutalab.facet.shader.stareval.element.tree;

import org.soutalab.facet.shader.stareval.element.AccessibleExpressionElement;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.parser.UnaryOp;

import java.util.Objects;

public record UnaryExpressionElement(UnaryOp op, ExpressionElement inner) implements AccessibleExpressionElement {

	public UnaryExpressionElement {
		Objects.requireNonNull(op, "op");
		Objects.requireNonNull(inner, "inner");
	}


	@Override
	public String toString() {
		return "UnaryExpr{" + this.op + " {" + this.inner + "} }";
	}
}

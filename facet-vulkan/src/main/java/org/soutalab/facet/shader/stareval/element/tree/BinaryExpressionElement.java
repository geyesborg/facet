package org.soutalab.facet.shader.stareval.element.tree;

import org.soutalab.facet.shader.stareval.element.AccessibleExpressionElement;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.parser.BinaryOp;

import java.util.Objects;

public record BinaryExpressionElement(BinaryOp op, ExpressionElement left,
									  ExpressionElement right) implements AccessibleExpressionElement {

	public BinaryExpressionElement {
		Objects.requireNonNull(op, "op");
		Objects.requireNonNull(left, "left");
		Objects.requireNonNull(right, "right");
	}


	@Override
	public String toString() {
		return "BinaryExpr{ {" + this.left + "} " + this.op + " {" + this.right + "} }";
	}
}

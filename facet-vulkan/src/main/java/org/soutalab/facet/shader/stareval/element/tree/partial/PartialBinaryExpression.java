package org.soutalab.facet.shader.stareval.element.tree.partial;

import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.element.PriorityOperatorElement;
import org.soutalab.facet.shader.stareval.element.tree.BinaryExpressionElement;
import org.soutalab.facet.shader.stareval.parser.BinaryOp;

import java.util.Objects;

public class PartialBinaryExpression extends PartialExpression implements PriorityOperatorElement {
	private final ExpressionElement left;
	private final BinaryOp op;

	public PartialBinaryExpression(ExpressionElement left, BinaryOp op) {
		this.left = Objects.requireNonNull(left, "left");
		this.op = Objects.requireNonNull(op, "op");
	}

	@Override
	public String toString() {
		return "PartialBinaryExpression{ {" + this.left + "} " + this.op + "}";
	}

	@Override
	public int getPriority() {
		return this.op.priority();
	}

	@Override
	public BinaryExpressionElement resolveWith(ExpressionElement right) {
		return new BinaryExpressionElement(this.op, this.left, Objects.requireNonNull(right, "right"));
	}
}

package org.soutalab.facet.shader.stareval.element.token;

import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.element.PriorityOperatorElement;
import org.soutalab.facet.shader.stareval.element.tree.UnaryExpressionElement;
import org.soutalab.facet.shader.stareval.parser.UnaryOp;

import java.util.Objects;

public class UnaryOperatorToken extends Token implements PriorityOperatorElement {
	private final UnaryOp op;

	public UnaryOperatorToken(UnaryOp op) {
		this.op = Objects.requireNonNull(op, "op");
	}

	@Override
	public String toString() {
		return "UnaryOp{" + this.op + "}";
	}

	@Override
	public int getPriority() {
		return -1;
	}

	@Override
	public UnaryExpressionElement resolveWith(ExpressionElement right) {
		return new UnaryExpressionElement(this.op, right);
	}
}

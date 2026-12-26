package org.soutalab.facet.shader.stareval.element.token;

import org.soutalab.facet.shader.stareval.parser.BinaryOp;

import java.util.Objects;

public class BinaryOperatorToken extends Token {
	public final BinaryOp op;

	public BinaryOperatorToken(BinaryOp op) {
		this.op = Objects.requireNonNull(op, "op");
	}

	@Override
	public String toString() {
		return "BinaryOp{" + this.op + "}";
	}
}

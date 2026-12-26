package org.soutalab.facet.shader.stareval.element.token;

import org.soutalab.facet.shader.stareval.element.ExpressionElement;

import java.util.Objects;

public class NumberToken extends Token implements ExpressionElement {
	private final String number;

	public NumberToken(String number) {
		this.number = Objects.requireNonNull(number, "number");
	}

	public String getNumber() {
		return number;
	}

	@Override
	public String toString() {
		return "Number{" + this.number + "}";
	}
}

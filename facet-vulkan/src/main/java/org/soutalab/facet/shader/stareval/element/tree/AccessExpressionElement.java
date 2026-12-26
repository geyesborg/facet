package org.soutalab.facet.shader.stareval.element.tree;

import org.soutalab.facet.shader.stareval.element.AccessibleExpressionElement;

import java.util.Objects;

public record AccessExpressionElement(AccessibleExpressionElement base,
									  String index) implements AccessibleExpressionElement {

	public AccessExpressionElement {
		Objects.requireNonNull(base, "base");
		Objects.requireNonNull(index, "index");
	}


	@Override
	public String toString() {
		return "Access{" + this.base + "[" + this.index + "]}";
	}
}

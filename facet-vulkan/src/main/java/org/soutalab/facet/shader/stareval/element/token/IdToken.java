package org.soutalab.facet.shader.stareval.element.token;

import org.soutalab.facet.shader.stareval.element.AccessibleExpressionElement;

import java.util.Objects;

public class IdToken extends Token implements AccessibleExpressionElement {
	private final String id;

	public IdToken(String id) {
		this.id = Objects.requireNonNull(id, "id");
	}

	public String getId() {
		return id;
	}

	@Override
	public String toString() {
		return "Id{" + this.id + "}";
	}
}

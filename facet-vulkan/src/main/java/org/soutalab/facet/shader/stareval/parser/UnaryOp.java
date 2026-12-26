package org.soutalab.facet.shader.stareval.parser;


public record UnaryOp(String name) {

	public UnaryOp {
		if (name == null || name.isBlank()) {
			throw new IllegalArgumentException("UnaryOp name must not be null or blank: " + name);
		}
	}


	@Override
	public String toString() {
		return this.name;
	}
}

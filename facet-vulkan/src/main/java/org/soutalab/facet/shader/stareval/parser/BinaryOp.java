package org.soutalab.facet.shader.stareval.parser;


public record BinaryOp(String name, int priority) {

	public BinaryOp {
		if (name == null || name.isBlank()) {
			throw new IllegalArgumentException("BinaryOp name must not be null or blank: " + name);
		}
	}


	@Override
	public String toString() {
		return this.name + "{" + this.priority + "}";
	}


}

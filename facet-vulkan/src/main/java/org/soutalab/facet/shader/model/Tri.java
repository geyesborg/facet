package org.soutalab.facet.shader.model;

import java.util.Objects;

public record Tri<X, Y, Z>(X first, Y second, Z third) {

	@Override
	public boolean equals(Object obj) {
		if (obj == this) return true;
		if (!(obj instanceof Tri tri)) return false;
		return Objects.equals(tri.first, this.first) && Objects.equals(tri.second, this.second) && Objects.equals(tri.third, this.third);
	}

	@Override
	public String toString() {
		// equals above is null-tolerant, so a null component is a legal
		// value; concatenation renders it as "null" instead of throwing.
		return "First: " + first + " Second: " + second + " Third: " + third;
	}
}

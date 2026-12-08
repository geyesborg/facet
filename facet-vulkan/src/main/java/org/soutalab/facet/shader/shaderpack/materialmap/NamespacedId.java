package org.soutalab.facet.shader.shaderpack.materialmap;

import java.util.Objects;

public class NamespacedId {
	private final String namespace;
	private final String name;

	public NamespacedId(String combined) {
		int colonIdx = combined.indexOf(':');

		if (colonIdx == -1) {
			namespace = "minecraft";
			name = combined;
		} else {
			namespace = combined.substring(0, colonIdx);
			name = combined.substring(colonIdx + 1);
		}
	}

	public NamespacedId(String namespace, String name) {
		this.namespace = Objects.requireNonNull(namespace);
		this.name = Objects.requireNonNull(name);
	}

	public String getNamespace() {
		return namespace;
	}

	public String getName() {
		return name;
	}

	@Override
	public boolean equals(Object o) {
		if (this == o) {
			return true;
		}

		if (o == null || getClass() != o.getClass()) {
			return false;
		}

		NamespacedId that = (NamespacedId) o;

		return namespace.equals(that.namespace) && name.equals(that.name);
	}

	@Override
	public int hashCode() {
		// Bit-identical to Objects.hash(namespace, name) (31 * (31 + ns) + name)
		// without the per-call Object[] the varargs form allocates: this hash
		// runs on every material-map lookup, several times per frame.
		return 31 * (31 + namespace.hashCode()) + name.hashCode();
	}

	@Override
	public String toString() {
		return "NamespacedId{" +
				"namespace='" + namespace + '\'' +
				", name='" + name + '\'' +
				'}';
	}
}

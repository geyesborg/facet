package org.soutalab.facet.shader.shaderpack.materialmap;

import java.util.Objects;

/**
 * A pack-declared identifier, normalised the way the registry names it:
 * registry ids are lowercase and an empty namespace means {@code minecraft}
 * (the {@code ResourceLocation} spelling), so {@code Minecraft:Stone},
 * {@code STONE} and {@code :stone} are all the one id {@code minecraft:stone}.
 * Storing the pack spelling verbatim made those entries dead keys in the
 * block/item/entity/render-type maps, and {@code Minecraft:zombie} also
 * missed the entity-flattening augmentation's exact namespace check.
 */
public class NamespacedId {
	private final String namespace;
	private final String name;

	public NamespacedId(String combined) {
		// The common pack spelling already names the default namespace
		// exactly (or leaves it empty), and both normalise to the
		// "minecraft" constant: take it directly instead of substringing
		// the namespace out and rescanning it for uppercase on every id
		// parsed at pack load. Any other namespace spelling (mixed case
		// included) takes the general path below unchanged. Each part is
		// normalised on its bounds in the combined string, so a part is
		// copied out only once (the substring itself when it is already
		// lowercase, one char[] when it folds) instead of substringing
		// first and then copying again into a builder on a fold.
		int length = combined.length();
		if (combined.startsWith("minecraft:")) {
			namespace = "minecraft";
			name = normalise(combined, "minecraft:".length(), length);
			return;
		}
		if (combined.startsWith(":")) {
			namespace = "minecraft";
			name = normalise(combined, 1, length);
			return;
		}

		int colonIdx = combined.indexOf(':');

		if (colonIdx == -1) {
			namespace = "minecraft";
			name = normalise(combined);
		} else {
			namespace = normaliseNamespace(combined, 0, colonIdx);
			name = normalise(combined, colonIdx + 1, length);
		}
	}

	public NamespacedId(String namespace, String name) {
		this.namespace = normaliseNamespace(Objects.requireNonNull(namespace));
		this.name = normalise(Objects.requireNonNull(name));
	}

	private static String normaliseNamespace(String namespace) {
		String normalised = normalise(namespace);
		return normalised.isEmpty() ? "minecraft" : normalised;
	}

	private static String normaliseNamespace(String combined, int from, int to) {
		String normalised = normalise(combined, from, to);
		return normalised.isEmpty() ? "minecraft" : normalised;
	}

	// ASCII-only lowercasing: String.toLowerCase also folds Unicode
	// case, so a Kelvin-sign spelling (minecraft:boo\u212A) landed as
	// the plain registry id instead of staying a differing name like
	// other Unicode spellings. An already-lowercase part is returned
	// as itself; a folding part is one char[] copy.
	private static String normalise(String part) {
		int firstUpper = -1;
		for (int i = 0; i < part.length(); i++) {
			char c = part.charAt(i);
			if (c >= 'A' && c <= 'Z') {
				firstUpper = i;
				break;
			}
		}
		if (firstUpper < 0) {
			return part;
		}
		char[] chars = part.toCharArray();
		foldFrom(chars, firstUpper);
		return new String(chars);
	}

	// The same ruling on the bounds [from, to) of a combined id: an
	// already-lowercase span is copied out once by the substring, a
	// folding span is one char[] copy, and neither is substringed
	// first only to be copied again. Package-private so the contract
	// test can pin the span ruling directly.
	static String normalise(String combined, int from, int to) {
		int firstUpper = -1;
		for (int i = from; i < to; i++) {
			char c = combined.charAt(i);
			if (c >= 'A' && c <= 'Z') {
				firstUpper = i;
				break;
			}
		}
		if (firstUpper < 0) {
			return combined.substring(from, to);
		}
		char[] chars = new char[to - from];
		combined.getChars(from, to, chars, 0);
		foldFrom(chars, firstUpper - from);
		return new String(chars);
	}

	private static void foldFrom(char[] chars, int from) {
		for (int i = from; i < chars.length; i++) {
			char c = chars[i];
			if (c >= 'A' && c <= 'Z') {
				chars[i] = (char) (c + ('a' - 'A'));
			}
		}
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

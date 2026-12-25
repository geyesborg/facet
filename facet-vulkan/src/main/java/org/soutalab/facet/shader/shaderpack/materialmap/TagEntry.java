package org.soutalab.facet.shader.shaderpack.materialmap;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** A block tag and the state properties its members must match for a material mapping. */
public record TagEntry(NamespacedId id, Map<String, String> propertyPredicates) {
	public TagEntry {
		// Freeze the narrowing at construction: parse hands in its live
		// HashMap and the accessor handed that same map back out, so any
		// holder could widen or narrow an installed tag after the fact
		// by mutating it. The snapshot keeps the handed-in order; a null
		// table stays null, as before.
		propertyPredicates = propertyPredicates == null ? null
				: Collections.unmodifiableMap(new LinkedHashMap<>(propertyPredicates));
	}

	public static TagEntry parse(String entry) {
		if (entry.isEmpty()) {
			throw new IllegalArgumentException("A material tag entry needs an identifier");
		}

		String tag = entry.charAt(0) == '%' ? entry.substring(1) : entry;
		String[] fields = tag.split(":", -1);
		if (fields.length > 1 && fields[fields.length - 1].isEmpty()) {
			// A trailing colon leaves an empty field the author meant to narrow
			// with; dropping it would widen the tag to every member, so the
			// whole entry is refused (IdMap logs and drops it).
			throw new IllegalArgumentException("Malformed material tag '" + entry
					+ "'. A trailing ':' needs a field after it.");
		}
		if (fields.length == 1) {
			return new TagEntry(new NamespacedId("minecraft", tag), Map.of());
		}

		// An assignment in the second field belongs to a tag in the default namespace.
		boolean namespaced = fields[1].indexOf('=') < 0;
		int firstPredicate = namespaced ? 2 : 1;
		NamespacedId id = namespaced
			? new NamespacedId(fields[0], fields[1])
			: new NamespacedId("minecraft", fields[0]);
		if (firstPredicate == fields.length) {
			return new TagEntry(id, Map.of());
		}

		Map<String, String> predicates = new HashMap<>();
		for (int i = firstPredicate; i < fields.length; i++) {
			String[] assignment = fields[i].split("=", -1);
			// An empty key (=y) is a predicate no state property can
			// match, and a repeated key (axis=y:axis=z, in any case)
			// silently overwrote the first narrowing with the second;
			// both are malformed narrowings and refuse below like the
			// neighbouring empty-value and empty-component forms.
			String key = assignment.length == 2 ? asciiLower(assignment[0]) : "";
			if (assignment.length == 2 && !key.isEmpty() && !predicates.containsKey(key)
					&& !assignment[1].isEmpty()
					&& !assignment[1].startsWith(",") && !assignment[1].endsWith(",")
					&& !assignment[1].contains(",,")) {
				// A comma lists alternate values for the property
				// (axis=y,z), resolved as a union by FlatteningMap; an
				// empty component is a malformed narrowing, refused below.
				// Lowercase like the tag id: registry state names and
				// values are lowercase, and a verbatim Persistent=False
				// misses the flattening table and widens the tag.
				predicates.put(key, asciiLower(assignment[1]));
			} else {
				// Skipping it would widen the tag to every member the author meant to
				// narrow, so the whole entry is refused (IdMap logs and drops it).
				throw new IllegalArgumentException("Malformed property filter '" + fields[i]
					+ "' in material tag '" + entry + "'. Expected key=value.");
			}
		}
		return new TagEntry(id, predicates);
	}

	// ASCII-only: String.toLowerCase also folds the Kelvin sign (U+212A)
	// to k, which would let a kelvin-spelled predicate match the plain
	// registry name instead of staying a differing predicate.
	private static String asciiLower(String value) {
		StringBuilder lowered = null;
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (c >= 'A' && c <= 'Z') {
				if (lowered == null) {
					lowered = new StringBuilder(value);
				}
				lowered.setCharAt(i, (char) (c + ('a' - 'A')));
			}
		}
		return lowered == null ? value : lowered.toString();
	}
}

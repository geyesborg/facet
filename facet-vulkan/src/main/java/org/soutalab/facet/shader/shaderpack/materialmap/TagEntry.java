package org.soutalab.facet.shader.shaderpack.materialmap;

import java.util.HashMap;
import java.util.Map;

/** A block tag and the state properties its members must match for a material mapping. */
public record TagEntry(NamespacedId id, Map<String, String> propertyPredicates) {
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
			if (assignment.length == 2 && !assignment[1].isEmpty()
					&& !assignment[1].startsWith(",") && !assignment[1].endsWith(",")
					&& !assignment[1].contains(",,")) {
				// A comma lists alternate values for the property
				// (axis=y,z), resolved as a union by FlatteningMap; an
				// empty component is a malformed narrowing, refused below.
				// Lowercase like the tag id: registry state names and
				// values are lowercase, and a verbatim Persistent=False
				// misses the flattening table and widens the tag.
				predicates.put(assignment[0].toLowerCase(java.util.Locale.ROOT),
						assignment[1].toLowerCase(java.util.Locale.ROOT));
			} else {
				// Skipping it would widen the tag to every member the author meant to
				// narrow, so the whole entry is refused (IdMap logs and drops it).
				throw new IllegalArgumentException("Malformed property filter '" + fields[i]
					+ "' in material tag '" + entry + "'. Expected key=value.");
			}
		}
		return new TagEntry(id, predicates);
	}
}

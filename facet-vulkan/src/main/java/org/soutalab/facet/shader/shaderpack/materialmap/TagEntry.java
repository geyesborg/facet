package org.soutalab.facet.shader.shaderpack.materialmap;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** A block tag and the state properties its members must match for a material mapping. */
public record TagEntry(NamespacedId id, Map<String, String> propertyPredicates) {
	public TagEntry {
		// The id is what expand() looks the tag up by and what the
		// unknown-tag warning names: a null id froze into the entry,
		// missed every table lookup, and then died unnamed in that
		// warning instead of being refused where it was built. The
		// predicate table itself may still be null, as before.
		Objects.requireNonNull(id, "A material tag entry needs an identifier");
		// Freeze the narrowing at construction: parse hands in its live
		// HashMap and the accessor handed that same map back out, so any
		// holder could widen or narrow an installed tag after the fact
		// by mutating it. The snapshot keeps the handed-in order; a null
		// table stays null, as before.
		if (propertyPredicates != null) {
			// parse() refuses an empty predicate key or value as a
			// malformed narrowing, but a directly built table froze
			// null/empty entries in unchecked: a null key or value
			// can never match a state property, and an empty one is
			// the same malformed narrowing parse() drops the entry
			// for. Refuse them where the table freezes instead of
			// installing a narrowing nothing can satisfy.
			for (Map.Entry<String, String> predicate : propertyPredicates.entrySet()) {
				if (predicate.getKey() == null || predicate.getKey().isEmpty()
						|| predicate.getValue() == null || predicate.getValue().isEmpty()) {
					throw new IllegalArgumentException(
							"A material tag predicate needs a non-empty key and value");
				}
			}
		}
		propertyPredicates = propertyPredicates == null ? null
				: Collections.unmodifiableMap(new LinkedHashMap<>(propertyPredicates));
	}

	public static TagEntry parse(String entry) {
		if (entry.isEmpty()) {
			throw new IllegalArgumentException("A material tag entry needs an identifier");
		}

		// A leading '%' is a one-character prefix, not a reason to copy
		// the whole entry: scan from its offset in the original string
		// and cut out only the id parts and predicate fields kept below.
		int start = entry.charAt(0) == '%' ? 1 : 0;
		// Scan the colon bounds in place instead of split(":", -1): the
		// fields are exactly the runs between colons, empty interior
		// fields included, and substrings are taken only for the id
		// parts and predicate key/value actually kept. The trailing
		// colon is refused first, so no empty trailing field reaches
		// the predicate walk.
		int firstColon = entry.indexOf(':', start);
		if (firstColon >= 0 && entry.charAt(entry.length() - 1) == ':') {
			// A trailing colon leaves an empty field the author meant to narrow
			// with; dropping it would widen the tag to every member, so the
			// whole entry is refused (IdMap logs and drops it).
			throw new IllegalArgumentException("Malformed material tag '" + entry
					+ "'. A trailing ':' needs a field after it.");
		}
		if (firstColon < 0) {
			return new TagEntry(new NamespacedId("minecraft", entry.substring(start)), Map.of());
		}

		int secondColon = entry.indexOf(':', firstColon + 1);
		int secondEnd = secondColon < 0 ? entry.length() : secondColon;
		// An assignment in the second field belongs to a tag in the default namespace.
		int secondEquals = entry.indexOf('=', firstColon + 1);
		boolean namespaced = secondEquals < 0 || secondEquals >= secondEnd;
		NamespacedId id = namespaced
			? new NamespacedId(entry.substring(start, firstColon),
					entry.substring(firstColon + 1, secondEnd))
			: new NamespacedId("minecraft", entry.substring(start, firstColon));
		int fieldStart = namespaced ? secondColon + 1 : firstColon + 1;
		if (namespaced && secondColon < 0) {
			return new TagEntry(id, Map.of());
		}

		Map<String, String> predicates = new HashMap<>();
		while (true) {
			int colon = entry.indexOf(':', fieldStart);
			int fieldEnd = colon < 0 ? entry.length() : colon;
			// split("=", -1) length 2 is exactly one '=' inside the field.
			int equals = entry.indexOf('=', fieldStart);
			int secondFieldEquals = equals < 0 ? -1 : entry.indexOf('=', equals + 1);
			boolean singleEquals = equals >= 0 && equals < fieldEnd
					&& (secondFieldEquals < 0 || secondFieldEquals >= fieldEnd);
			// An empty key (=y) is a predicate no state property can
			// match, and a repeated key (axis=y:axis=z, in any case)
			// silently overwrote the first narrowing with the second;
			// both are malformed narrowings and refuse below like the
			// neighbouring empty-value and empty-component forms.
			// Lower-case from the field bounds in place: cutting the key
			// and value substrings out first copied each field, and a
			// capital then copied it again through the lowering builder.
			// The comma rules read the same bounds, so no value copy is
			// taken just to test it either.
			String key = singleEquals ? asciiLower(entry, fieldStart, equals) : "";
			int valueStart = equals + 1;
			if (singleEquals && !key.isEmpty() && !predicates.containsKey(key)
					&& valueStart < fieldEnd
					&& entry.charAt(valueStart) != ',' && entry.charAt(fieldEnd - 1) != ','
					&& !containsDoubleComma(entry, valueStart, fieldEnd)) {
				// A comma lists alternate values for the property
				// (axis=y,z), resolved as a union by FlatteningMap; an
				// empty component is a malformed narrowing, refused below.
				// Lowercase like the tag id: registry state names and
				// values are lowercase, and a verbatim Persistent=False
				// misses the flattening table and widens the tag.
				predicates.put(key, asciiLower(entry, valueStart, fieldEnd));
			} else {
				// Skipping it would widen the tag to every member the author meant to
				// narrow, so the whole entry is refused (IdMap logs and drops it).
				throw new IllegalArgumentException("Malformed property filter '"
						+ entry.substring(fieldStart, fieldEnd)
						+ "' in material tag '" + entry + "'. Expected key=value.");
			}
			if (colon < 0) {
				break;
			}
			fieldStart = colon + 1;
		}
		return new TagEntry(id, predicates);
	}

	// ASCII-only: String.toLowerCase also folds the Kelvin sign (U+212A)
	// to k, which would let a kelvin-spelled predicate match the plain
	// registry name instead of staying a differing predicate.
	private static boolean containsDoubleComma(String tag, int start, int end) {
		for (int i = start; i + 1 < end; i++) {
			if (tag.charAt(i) == ',' && tag.charAt(i + 1) == ',') {
				return true;
			}
		}
		return false;
	}

	/** The bounds lower-cased: one substring, or one lowered copy when a capital is present. */
	private static String asciiLower(String value, int start, int end) {
		for (int i = start; i < end; i++) {
			char c = value.charAt(i);
			if (c >= 'A' && c <= 'Z') {
				char[] lowered = new char[end - start];
				value.getChars(start, end, lowered, 0);
				for (int j = i - start; j < lowered.length; j++) {
					char d = lowered[j];
					if (d >= 'A' && d <= 'Z') {
						lowered[j] = (char) (d + ('a' - 'A'));
					}
				}
				return new String(lowered);
			}
		}
		return value.substring(start, end);
	}
}

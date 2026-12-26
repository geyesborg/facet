package org.soutalab.facet.shader.shaderpack;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/** Supplies alternate version defines for pack properties evaluation. */
final class McVersionDefines {
	static final String MC_VERSION = "MC_VERSION";

	private McVersionDefines() {
	}

	static List<StringPair> withMcVersion(Iterable<StringPair> defines, int mcVersion) {
		Objects.requireNonNull(defines, "defines");
		List<StringPair> result = new ArrayList<>();
		int index = 0;
		for (StringPair define : defines) {
			Objects.requireNonNull(define, "defines[" + index + "]");
			if (!define.getKey().equals(MC_VERSION)) {
				result.add(define);
			}
			index++;
		}
		result.add(new StringPair(MC_VERSION, Integer.toString(mcVersion)));
		return List.copyOf(result);
	}

	static OptionalInt mcVersionOf(Iterable<StringPair> defines) {
		Objects.requireNonNull(defines, "defines");
		StringPair effective = null;
		int index = 0;
		for (StringPair define : defines) {
			Objects.requireNonNull(define, "defines[" + index + "]");
			index++;
			if (define.getKey().equals(MC_VERSION)) {
				effective = define;
			}
		}
		return effective == null ? OptionalInt.empty() : OptionalInt.of(parseVersion(effective.getValue()));
	}

	private static int parseVersion(String value) {
		try {
			return Integer.parseInt(value);
		} catch (NumberFormatException e) {
			throw new IllegalStateException("MC_VERSION define is not an integer: '" + value + "'", e);
		}
	}
}

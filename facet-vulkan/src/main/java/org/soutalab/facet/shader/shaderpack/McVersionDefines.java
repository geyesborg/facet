package org.soutalab.facet.shader.shaderpack;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/** Supplies alternate version defines for pack properties evaluation. */
final class McVersionDefines {
	static final String MC_VERSION = "MC_VERSION";

	private McVersionDefines() {
	}

	static List<StringPair> withMcVersion(Iterable<StringPair> defines, int mcVersion) {
		List<StringPair> result = new ArrayList<>();
		defines.forEach(define -> {
			if (!define.getKey().equals(MC_VERSION)) {
				result.add(define);
			}
		});
		result.add(new StringPair(MC_VERSION, Integer.toString(mcVersion)));
		return result;
	}

	static OptionalInt mcVersionOf(Iterable<StringPair> defines) {
		StringPair effective = null;
		for (StringPair define : defines) {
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

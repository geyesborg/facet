package org.soutalab.facet.shader.shaderpack.materialmap;

import java.util.Optional;

/**
 * Defines the possible render types for blocks.
 *
 * @see <a href="https://github.com/sp614x/optifine/blob/9ea6d9b7f57f20babae64f3807b00a6ca6e1d44a/OptiFineDoc/doc/shaders.txt#L662-L681">
 *     the corresponding OptiFine documentation.</a>
 */
public enum BlockRenderType {
	/**
	 * Alpha test disabled, blending disabled, mipmaps enabled.
	 */
	SOLID,
	/**
	 * Alpha test enabled, blending disabled, mipmaps disabled.
	 * Used for tall grass, normal glass, etc.
	 */
	CUTOUT,
	/**
	 * Alpha test enabled, blending disabled, mipmaps enabled.
	 * Used for leaves.
	 */
	CUTOUT_MIPPED,
	/**
	 * Alpha test enabled (w/ low cutoff), blending enabled, mipmaps enabled.
	 * Used for stained glass, nether portals, and water.
	 */
	TRANSLUCENT;

	public static Optional<BlockRenderType> fromString(String name) {
		if (name == null) {
			return Optional.empty();
		}
		// The layer name is a single token from pack text
		// (layer.SOLID in block.properties); the block ids beside it
		// are case-normalised, so recognise it stripped any-case
		// instead of warning invalid and dropping the override.
		// Strip ASCII whitespace only: String.trim also removes
		// every control at or below space, so a control-padded
		// name would land as canonical even though properties
		// whitespace is ASCII (an em-space pad already misses).
		String trimmed = asciiTrim(name);
		// Exact canonical spellings (the documented upper-case form and
		// the lower-case form callers normalise to) resolve directly:
		// lower-casing first copied every upper-case name and rescanned
		// every lower-case one. Mixed-case spellings compare in place
		// below instead of paying a lower-cased copy per layer entry.
		switch (trimmed) {
			case "SOLID":
			case "solid":
				return Optional.of(SOLID);
			case "CUTOUT":
			case "cutout":
				return Optional.of(CUTOUT);
			case "CUTOUT_MIPPED":
			case "cutout_mipped":
				return Optional.of(CUTOUT_MIPPED);
			case "TRANSLUCENT":
			case "translucent":
				return Optional.of(TRANSLUCENT);
			default:
				break;
		}
		// No render-type name contains k, the one ASCII letter a
		// non-ASCII character (the Kelvin sign) lower-cases to, so an
		// ASCII in-place compare rules every spelling exactly as the
		// lower-cased switch did: long-s, dotted-I and fullwidth
		// lookalikes still miss.
		if (asciiEqualsIgnoreCase(trimmed, "solid")) {
			return Optional.of(SOLID);
		}
		if (asciiEqualsIgnoreCase(trimmed, "cutout")) {
			return Optional.of(CUTOUT);
		}
		if (asciiEqualsIgnoreCase(trimmed, "cutout_mipped")) {
			return Optional.of(CUTOUT_MIPPED);
		}
		if (asciiEqualsIgnoreCase(trimmed, "translucent")) {
			return Optional.of(TRANSLUCENT);
		}
		return Optional.empty();
	}

	private static boolean asciiEqualsIgnoreCase(String value, String lowerCaseAscii) {
		if (value.length() != lowerCaseAscii.length()) {
			return false;
		}
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (c >= 'A' && c <= 'Z') {
				c += 'a' - 'A';
			}
			if (c != lowerCaseAscii.charAt(i)) {
				return false;
			}
		}
		return true;
	}

	private static String asciiTrim(String value) {
		int start = 0;
		int end = value.length();
		while (start < end && isAsciiWhitespace(value.charAt(start))) {
			start++;
		}
		while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
			end--;
		}
		return value.substring(start, end);
	}

	private static boolean isAsciiWhitespace(char c) {
		return c == ' ' || c == '\t' || c == '\n' || c == '\r'
				|| c == '\u000b' || c == '\f';
	}
}

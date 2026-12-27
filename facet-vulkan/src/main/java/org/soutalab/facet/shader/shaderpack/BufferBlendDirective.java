package org.soutalab.facet.shader.shaderpack;

import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.model.BlendModeFunction;
import org.soutalab.facet.shader.model.BufferBlendInformation;
import org.soutalab.facet.shader.model.GlBlendState;

/** One attachment-specific blend override from shaders.properties. */
record BufferBlendDirective(String key, String value, String program, BufferBlendInformation information) {
	private static final String PREFIX = "blend.";
	private static final String COLOR_TARGET = "colortex";
	private static final int UNKNOWN_FACTOR = -1;

	static boolean isPerBufferKey(String key) {
		return targetSeparator(key) >= 0;
	}

	static BufferBlendDirective parse(String key, String value) {
		int separator = targetSeparator(key);
		if (separator < 0) {
			throw new IllegalArgumentException("Not a per-buffer blend directive: " + key);
		}

		// blend.<program>.<target> only: a trailing segment used to be cut off and the
		// directive applied anyway, and an empty program stored overrides under "".
		if (key.indexOf('.', separator + 1) >= 0) {
			ShaderLogger.LOGGER.warn("Dropping blend directive '{}': unexpected segment after the buffer target", key);
			return null;
		}
		if (separator == PREFIX.length()) {
			ShaderLogger.LOGGER.warn("Dropping blend directive '{}': empty program name", key);
			return null;
		}
		int targetIndex = resolveTarget(key, separator + 1);
		if (targetIndex < 0) {
			return null;
		}

		GlBlendState blend = null;
		// The off spelling is ASCII-stripped and recognised in any case,
		// like the neighbouring single-token directives: OFF is the same
		// disabled blend, not a one-factor list to warn about and drop.
		if (!isOff(value)) {
			blend = parseFactors(key, value);
			if (blend == null) {
				return null;
			}
		}

		return new BufferBlendDirective(key, value, key.substring(PREFIX.length(), separator),
			new BufferBlendInformation(targetIndex, blend));
	}

	int index() {
		return information.getIndex();
	}

	private static int targetSeparator(String key) {
		// The blend. prefix is a fixed known token, recognised in any
		// case like the fixed known shaders.properties keys: a pack
		// writing BLEND.composite.colortex0 means the same directive.
		// The program segment after it keeps its case.
		return key.regionMatches(true, 0, PREFIX, 0, PREFIX.length())
				? key.indexOf('.', PREFIX.length()) : -1;
	}

	/**
	 * The buffer index for the target name at {@code targetStart} in
	 * {@code key}, or -1 (after logging) when it does not resolve. The
	 * name is matched where it sits in the key instead of being cut
	 * out first: the legacy compare and the colortex index parse both
	 * read bounds, the canonical-spelling check scans the suffix, and
	 * the name is substringed only for the unknown-target warning.
	 */
	private static int resolveTarget(String key, int targetStart) {
		// Target names are fixed known tokens too: COLORTEX0 and
		// GCOLOR name the same buffers as their canonical spellings,
		// like the off value and factor names already fold case.
		// ASCII case only: equalsIgnoreCase also folds Unicode case,
		// so a long-s or dotless-i spelling of composite landed as
		// that buffer instead of warn-and-drop as an unknown target.
		for (int i = 0; i < PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.size(); i++) {
			if (asciiEqualsIgnoreCase(PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.get(i), key, targetStart)) {
				return i;
			}
		}
		int index = -1;
		if (key.regionMatches(true, targetStart, COLOR_TARGET, 0, COLOR_TARGET.length())) {
			int suffixStart = targetStart + COLOR_TARGET.length();
			try {
				index = Integer.parseInt(key, suffixStart, key.length(), 10);
			} catch (NumberFormatException e) {
				index = -1;
			}
			// Only colortex0..colortex15, spelled canonically: colortex99 has no buffer, and
			// colortex01 or colortex+1 would alias colortex1. The suffix
			// is the canonical spelling exactly when it is ASCII digits
			// with no leading zero: a sign, a Unicode digit (which
			// parseInt accepts) or a leading zero all refuse, as the
			// Integer.toString(index) comparison refused them.
			if (index >= 0 && index < IrisLimits.MAX_COLOR_BUFFERS
					&& isCanonicalIndexSpelling(key, suffixStart)) {
				return index;
			}
		}
		ShaderLogger.LOGGER.warn("Dropping blend directive '{}': unknown buffer target '{}'",
			key, key.substring(targetStart));
		return -1;
	}

	private static boolean isCanonicalIndexSpelling(String key, int start) {
		if (key.length() - start > 1 && key.charAt(start) == '0') {
			return false;
		}
		for (int i = start; i < key.length(); i++) {
			char c = key.charAt(i);
			if (c < '0' || c > '9') {
				return false;
			}
		}
		return true;
	}

	private static boolean asciiEqualsIgnoreCase(String expected, String key, int targetStart) {
		if (expected.length() != key.length() - targetStart) {
			return false;
		}
		for (int i = 0; i < expected.length(); i++) {
			if (asciiLower(expected.charAt(i)) != asciiLower(key.charAt(targetStart + i))) {
				return false;
			}
		}
		return true;
	}

	private static char asciiLower(char c) {
		return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
	}

	private static GlBlendState parseFactors(String key, String value) {
		// Scan the factor runs in place instead of stripping a copy and
		// compiling a regex split per directive: the ASCII whitespace
		// set above is exactly the split's \\s set, so the factors are
		// the maximal non-whitespace runs, in order. Only the four kept
		// factors are matched from their bounds; a wrong count matches
		// none. The empty/all-whitespace value still reports one
		// factor, as the stripped split of "" did, and
		// Unicode/control padding stays
		// inside its token and warn-and-drops as before.
		int count = 0;
		int start0 = -1, end0 = -1, start1 = -1, end1 = -1;
		int start2 = -1, end2 = -1, start3 = -1, end3 = -1;
		int i = 0;
		while (i < value.length()) {
			while (i < value.length() && isAsciiWhitespace(value.charAt(i))) {
				i++;
			}
			if (i >= value.length()) {
				break;
			}
			int start = i;
			while (i < value.length() && !isAsciiWhitespace(value.charAt(i))) {
				i++;
			}
			switch (count) {
				case 0 -> { start0 = start; end0 = i; }
				case 1 -> { start1 = start; end1 = i; }
				case 2 -> { start2 = start; end2 = i; }
				case 3 -> { start3 = start; end3 = i; }
				default -> { }
			}
			count++;
		}
		if (count != 4) {
			ShaderLogger.LOGGER.warn("Dropping blend directive '{}': expected four factors, found {} in '{}'",
				key, count == 0 ? 1 : count, value);
			return null;
		}

		int srcRgb = factorId(key, value, start0, end0);
		if (srcRgb == UNKNOWN_FACTOR) {
			return null;
		}
		int dstRgb = factorId(key, value, start1, end1);
		if (dstRgb == UNKNOWN_FACTOR) {
			return null;
		}
		int srcAlpha = factorId(key, value, start2, end2);
		if (srcAlpha == UNKNOWN_FACTOR) {
			return null;
		}
		int dstAlpha = factorId(key, value, start3, end3);
		return dstAlpha == UNKNOWN_FACTOR ? null : new GlBlendState(srcRgb, dstRgb, srcAlpha, dstAlpha);
	}

	private static int factorId(String key, String value, int start, int end) {
		// Matched from bounds in the value: the factor run was already
		// scanned in place, so copying it out solely for the lookup
		// paid four substrings per directive. The name is cut out
		// only for the unknown-factor warning.
		BlendModeFunction factor = BlendModeFunction.fromString(value, start, end).orElse(null);
		if (factor == null) {
			ShaderLogger.LOGGER.warn("Dropping blend directive '{}': unknown factor '{}'",
					key, value.substring(start, end));
			return UNKNOWN_FACTOR;
		}
		return factor.getGlId();
	}

	// Properties whitespace is ASCII: String.strip also removes
	// em/ideographic/line-separator and other Unicode spaces and
	// FS-GS-RS-US, so a value padded with one landed as the
	// canonical off/factor list even though no properties file can
	// mean that padding. Only space/tab/CR/LF/VT/FF (the set strip
	// already removed among ASCII) is padding; Unicode/control
	// padding stays in the token and the directive warn-and-drops
	// like garbage, like the neighbouring ShaderProperties
	// directives. The bounds are scanned in place instead of
	// stripping a copy of every value (factor lists included) just
	// to test it, and regionMatches folds case exactly as the
	// equalsIgnoreCase on the stripped copy did.
	private static boolean isOff(String value) {
		int start = 0;
		int end = value.length();
		while (start < end && isAsciiWhitespace(value.charAt(start))) {
			start++;
		}
		while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
			end--;
		}
		return end - start == 3 && value.regionMatches(true, start, "off", 0, 3);
	}

	private static boolean isAsciiWhitespace(char c) {
		return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == 0x0b || c == '\f';
	}
}

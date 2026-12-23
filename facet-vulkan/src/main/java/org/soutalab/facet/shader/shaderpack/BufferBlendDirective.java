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
		String target = key.substring(separator + 1);
		int targetIndex = resolveTarget(key, target);
		if (targetIndex < 0) {
			return null;
		}

		GlBlendState blend = null;
		// The off spelling is ASCII-stripped and recognised in any case,
		// like the neighbouring single-token directives: OFF is the same
		// disabled blend, not a one-factor list to warn about and drop.
		if (!asciiStrip(value).equalsIgnoreCase("off")) {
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

	/** The buffer index for a target name, or -1 (after logging) when it does not resolve. */
	private static int resolveTarget(String key, String target) {
		// Target names are fixed known tokens too: COLORTEX0 and
		// GCOLOR name the same buffers as their canonical spellings,
		// like the off value and factor names already fold case.
		// ASCII case only: equalsIgnoreCase also folds Unicode case,
		// so a long-s or dotless-i spelling of composite landed as
		// that buffer instead of warn-and-drop as an unknown target.
		for (int i = 0; i < PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.size(); i++) {
			if (asciiEqualsIgnoreCase(PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.get(i), target)) {
				return i;
			}
		}
		int index = -1;
		if (target.regionMatches(true, 0, COLOR_TARGET, 0, COLOR_TARGET.length())) {
			try {
				index = Integer.parseInt(target, COLOR_TARGET.length(), target.length(), 10);
			} catch (NumberFormatException e) {
				index = -1;
			}
			// Only colortex0..colortex15, spelled canonically: colortex99 has no buffer, and
			// colortex01 or colortex+1 would alias colortex1.
			if (index >= 0 && index < IrisLimits.MAX_COLOR_BUFFERS
					&& target.substring(COLOR_TARGET.length()).equals(Integer.toString(index))) {
				return index;
			}
		}
		ShaderLogger.LOGGER.warn("Dropping blend directive '{}': unknown buffer target '{}'", key, target);
		return -1;
	}

	private static boolean asciiEqualsIgnoreCase(String expected, String actual) {
		if (expected.length() != actual.length()) {
			return false;
		}
		for (int i = 0; i < expected.length(); i++) {
			if (asciiLower(expected.charAt(i)) != asciiLower(actual.charAt(i))) {
				return false;
			}
		}
		return true;
	}

	private static char asciiLower(char c) {
		return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
	}

	private static GlBlendState parseFactors(String key, String value) {
		String[] factors = asciiStrip(value).split("\\s+");
		if (factors.length != 4) {
			ShaderLogger.LOGGER.warn("Dropping blend directive '{}': expected four factors, found {} in '{}'",
				key, factors.length, value);
			return null;
		}

		int srcRgb = factorId(key, factors[0]);
		if (srcRgb == UNKNOWN_FACTOR) {
			return null;
		}
		int dstRgb = factorId(key, factors[1]);
		if (dstRgb == UNKNOWN_FACTOR) {
			return null;
		}
		int srcAlpha = factorId(key, factors[2]);
		if (srcAlpha == UNKNOWN_FACTOR) {
			return null;
		}
		int dstAlpha = factorId(key, factors[3]);
		return dstAlpha == UNKNOWN_FACTOR ? null : new GlBlendState(srcRgb, dstRgb, srcAlpha, dstAlpha);
	}

	private static int factorId(String key, String name) {
		BlendModeFunction factor = BlendModeFunction.fromString(name).orElse(null);
		if (factor == null) {
			ShaderLogger.LOGGER.warn("Dropping blend directive '{}': unknown factor '{}'", key, name);
			return UNKNOWN_FACTOR;
		}
		return factor.getGlId();
	}

	// Properties whitespace is ASCII: String.strip also removes
	// em/ideographic/line-separator and other Unicode spaces and
	// FS-GS-RS-US, so a value padded with one landed as the
	// canonical off/factor list even though no properties file can
	// mean that padding. Strip space/tab/CR/LF/VT/FF only (the set
	// strip already removed among ASCII); Unicode/control padding
	// stays in the token and the directive warn-and-drops like
	// garbage, like the neighbouring ShaderProperties directives.
	private static String asciiStrip(String value) {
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
		return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == 0x0b || c == '\f';
	}
}

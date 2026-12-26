package org.soutalab.facet.shader.shaderpack.texture;

import java.util.Optional;

public enum TextureStage {
	/**
	 * The setup passes.
	 *
	 * Exclusive to Iris 1.6.
	 */
	SETUP,
	/**
	 * The begin pass.
	 *
	 * Exclusive to Iris 1.6.
	 */
	BEGIN,
	/**
	 * The shadowcomp passes.
	 *
	 * While this is not documented in shaders.txt, it is a valid stage for defining custom textures.
	 */
	SHADOWCOMP,
	/**
	 * The prepare passes.
	 *
	 * While this is not documented in shaders.txt, it is a valid stage for defining custom textures.
	 */
	PREPARE,
	/**
	 * All of the gbuffer passes, as well as the shadow passes.
	 */
	GBUFFERS_AND_SHADOW,
	/**
	 * The deferred pass.
	 */
	DEFERRED,
	/**
	 * The composite pass and final pass.
	 */
	COMPOSITE_AND_FINAL;

	public static Optional<TextureStage> parse(String name) {
		if (name == null) {
			return Optional.empty();
		}
		// Exact canonical spellings, lower or upper as packs write
		// them (texture.COMPOSITE.<name>), skip the trim scan and
		// the lower-case copy below: each label is unchanged by
		// the trim and folds to itself, so an exact hit is the
		// stage the folded switch would return. Anything else
		// (mixed case, padded, unknown) falls through unchanged.
		switch (name) {
			case "setup":
			case "SETUP":
				return Optional.of(SETUP);
			case "begin":
			case "BEGIN":
				return Optional.of(BEGIN);
			case "shadowcomp":
			case "SHADOWCOMP":
				return Optional.of(SHADOWCOMP);
			case "prepare":
			case "PREPARE":
				return Optional.of(PREPARE);
			case "gbuffers":
			case "GBUFFERS":
				return Optional.of(GBUFFERS_AND_SHADOW);
			case "deferred":
			case "DEFERRED":
				return Optional.of(DEFERRED);
			case "composite":
			case "COMPOSITE":
				return Optional.of(COMPOSITE_AND_FINAL);
			default:
				break;
		}
		// The stage is a single token from pack text
		// (texture.COMPOSITE.<name> in shaders.properties); the
		// raw-definition tokens in the same directive are
		// case-normalised, so recognise it stripped any-case
		// instead of warning unknown stage and dropping the
		// custom texture. Properties whitespace is ASCII:
		// String.trim also removes every control at or below
		// space, so a control-padded stage landed as canonical
		// even though an em-space pad already misses and warns
		// unknown stage. Trim ASCII whitespace only.
		return switch (asciiTrim(name).toLowerCase(java.util.Locale.ROOT)) {
			case "setup" -> Optional.of(SETUP);
			case "begin" -> Optional.of(BEGIN);
			case "shadowcomp" -> Optional.of(SHADOWCOMP);
			case "prepare" -> Optional.of(PREPARE);
			case "gbuffers" -> Optional.of(GBUFFERS_AND_SHADOW);
			case "deferred" -> Optional.of(DEFERRED);
			case "composite" -> Optional.of(COMPOSITE_AND_FINAL);
			default -> Optional.empty();
		};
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
		return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == 0x0b || c == '\f';
	}
}

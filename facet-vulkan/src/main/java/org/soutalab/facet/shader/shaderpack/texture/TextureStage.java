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

	// One Optional per stage, built once: parse() runs per
	// texture directive at pack load and previously allocated a
	// fresh Optional.of(...) on every hit. Optional is immutable,
	// so sharing the instance changes no result.
	private final Optional<TextureStage> asOptional = Optional.of(this);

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
				return SETUP.asOptional;
			case "begin":
			case "BEGIN":
				return BEGIN.asOptional;
			case "shadowcomp":
			case "SHADOWCOMP":
				return SHADOWCOMP.asOptional;
			case "prepare":
			case "PREPARE":
				return PREPARE.asOptional;
			case "gbuffers":
			case "GBUFFERS":
				return GBUFFERS_AND_SHADOW.asOptional;
			case "deferred":
			case "DEFERRED":
				return DEFERRED.asOptional;
			case "composite":
			case "COMPOSITE":
				return COMPOSITE_AND_FINAL.asOptional;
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
		// Compare the ASCII-trimmed bounds in place instead of
		// copying the trimmed token and then a lower-cased copy of
		// it per padded or mixed-case stage. No stage name contains
		// k, the one ASCII letter a non-ASCII character (the Kelvin
		// sign) lower-cases to, so an ASCII in-place compare rules
		// every spelling exactly as the lower-cased switch did:
		// long-s, dotted-I and fullwidth lookalikes still miss.
		int start = 0;
		int end = name.length();
		while (start < end && isAsciiWhitespace(name.charAt(start))) {
			start++;
		}
		while (end > start && isAsciiWhitespace(name.charAt(end - 1))) {
			end--;
		}
		if (asciiEqualsIgnoreCase(name, start, end, "setup")) {
			return SETUP.asOptional;
		}
		if (asciiEqualsIgnoreCase(name, start, end, "begin")) {
			return BEGIN.asOptional;
		}
		if (asciiEqualsIgnoreCase(name, start, end, "shadowcomp")) {
			return SHADOWCOMP.asOptional;
		}
		if (asciiEqualsIgnoreCase(name, start, end, "prepare")) {
			return PREPARE.asOptional;
		}
		if (asciiEqualsIgnoreCase(name, start, end, "gbuffers")) {
			return GBUFFERS_AND_SHADOW.asOptional;
		}
		if (asciiEqualsIgnoreCase(name, start, end, "deferred")) {
			return DEFERRED.asOptional;
		}
		if (asciiEqualsIgnoreCase(name, start, end, "composite")) {
			return COMPOSITE_AND_FINAL.asOptional;
		}
		return Optional.empty();
	}

	private static boolean asciiEqualsIgnoreCase(
			String value, int start, int end, String lowerCaseAscii) {
		if (end - start != lowerCaseAscii.length()) {
			return false;
		}
		for (int i = 0; i < lowerCaseAscii.length(); i++) {
			char c = value.charAt(start + i);
			if (c >= 'A' && c <= 'Z') {
				c += 'a' - 'A';
			}
			if (c != lowerCaseAscii.charAt(i)) {
				return false;
			}
		}
		return true;
	}

	private static boolean isAsciiWhitespace(char c) {
		return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == 0x0b || c == '\f';
	}
}

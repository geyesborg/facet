package org.soutalab.facet.shader.model;

import org.lwjgl.opengl.GL11;

import java.util.Optional;

public enum AlphaTestFunction {
	NEVER(GL11.GL_NEVER, null),
	LESS(GL11.GL_LESS, "<"),
	EQUAL(GL11.GL_EQUAL, "=="),
	LEQUAL(GL11.GL_LEQUAL, "<="),
	GREATER(GL11.GL_GREATER, ">"),
	NOTEQUAL(GL11.GL_NOTEQUAL, "!="),
	GEQUAL(GL11.GL_GEQUAL, ">="),
	ALWAYS(GL11.GL_ALWAYS, null);

	private final int glId;
	private final String expression;

	AlphaTestFunction(int glFormat, String expression) {
		this.glId = glFormat;
		this.expression = expression;
	}

	public static Optional<AlphaTestFunction> fromGlId(int glId) {
		return switch (glId) {
			case GL11.GL_NEVER -> Optional.of(NEVER);
			case GL11.GL_LESS -> Optional.of(LESS);
			case GL11.GL_EQUAL -> Optional.of(EQUAL);
			case GL11.GL_LEQUAL -> Optional.of(LEQUAL);
			case GL11.GL_GREATER -> Optional.of(GREATER);
			case GL11.GL_NOTEQUAL -> Optional.of(NOTEQUAL);
			case GL11.GL_GEQUAL -> Optional.of(GEQUAL);
			case GL11.GL_ALWAYS -> Optional.of(ALWAYS);
			default -> Optional.empty();
		};
	}

	public static Optional<AlphaTestFunction> fromString(String name) {
		// Blend factors accept camelCase and the neighbouring format /
		// ordering enums are uppercased by their callers, so a pack
		// spelling the function greater / Greater / gl_always means
		// that function, not an unknown-function drop. Function names
		// are ASCII, so the recognition is ASCII-only too:
		// String.toUpperCase also folds Unicode case, so a long-s
		// spelling of LESS or GL_ALWAYS landed as the canonical function
		// instead of refusing as unknown like any mistyped name.
		// Exact canonical spellings resolve directly, without first
		// scanning both ends for padding to strip.
		switch (name) {
			case "NEVER", "never" -> {
				return Optional.of(NEVER);
			}
			case "LESS", "less" -> {
				return Optional.of(LESS);
			}
			case "EQUAL", "equal" -> {
				return Optional.of(EQUAL);
			}
			case "LEQUAL", "lequal" -> {
				return Optional.of(LEQUAL);
			}
			case "GREATER", "greater" -> {
				return Optional.of(GREATER);
			}
			case "NOTEQUAL", "notequal" -> {
				return Optional.of(NOTEQUAL);
			}
			case "GEQUAL", "gequal" -> {
				return Optional.of(GEQUAL);
			}
			case "ALWAYS", "always", "GL_ALWAYS", "gl_always" -> {
				return Optional.of(ALWAYS);
			}
			default -> {
			}
		}
		// Padded and mixed-case spellings compare the ASCII-trimmed
		// bounds in place instead of paying a trimmed substring copy,
		// an ASCII-upper builder copy, and a second switch per
		// spelling at pack load. No function name contains k, the one
		// ASCII letter a non-ASCII character (the Kelvin sign)
		// lower-cases to, so an ASCII in-place compare rules every
		// spelling exactly as the upper-cased switch did: long-s,
		// dotted-I and fullwidth lookalikes still miss, and a mistyped
		// spelling refuses as unknown without throwing.
		// shaders.properties states that GL_ALWAYS is the name to
		// use, but I haven't verified that this actually matches
		// the implementation... All of the other names do not have
		// the GL_ prefix. We'll support it here just to be safe,
		// even though just a plain ALWAYS seems more likely to be
		// what it parses.
		int start = 0;
		int end = name.length();
		while (start < end && isAsciiWhitespace(name.charAt(start))) {
			start++;
		}
		while (end > start && isAsciiWhitespace(name.charAt(end - 1))) {
			end--;
		}
		if (asciiEqualsIgnoreCase(name, start, end, "never")) {
			return Optional.of(NEVER);
		}
		if (asciiEqualsIgnoreCase(name, start, end, "less")) {
			return Optional.of(LESS);
		}
		if (asciiEqualsIgnoreCase(name, start, end, "equal")) {
			return Optional.of(EQUAL);
		}
		if (asciiEqualsIgnoreCase(name, start, end, "lequal")) {
			return Optional.of(LEQUAL);
		}
		if (asciiEqualsIgnoreCase(name, start, end, "greater")) {
			return Optional.of(GREATER);
		}
		if (asciiEqualsIgnoreCase(name, start, end, "notequal")) {
			return Optional.of(NOTEQUAL);
		}
		if (asciiEqualsIgnoreCase(name, start, end, "gequal")) {
			return Optional.of(GEQUAL);
		}
		if (asciiEqualsIgnoreCase(name, start, end, "always")
				|| asciiEqualsIgnoreCase(name, start, end, "gl_always")) {
			return Optional.of(ALWAYS);
		}
		return Optional.empty();
	}

	/**
	 * Strips ASCII whitespace only (space/tab/CR/LF/VT/FF).
	 * {@code String.strip} also removes Unicode whitespace and the
	 * U+001C-U+001F separators, so an em-space or separator-padded
	 * {@code GREATER} / {@code GL_ALWAYS} was recognised as canonical
	 * instead of missing as an unknown function.
	 */
	static String asciiStrip(String text) {
		int start = 0;
		int end = text.length();
		while (start < end && isAsciiWhitespace(text.charAt(start))) {
			start++;
		}
		while (end > start && isAsciiWhitespace(text.charAt(end - 1))) {
			end--;
		}
		return text.substring(start, end);
	}

	static boolean asciiEqualsIgnoreCase(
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
		return c == ' ' || c == '\t' || c == '\n' || c == '\u000b' || c == '\f' || c == '\r';
	}

	public int getGlId() {
		return glId;
	}

	public String getExpression() {
		return expression;
	}
}

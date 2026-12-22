package org.soutalab.facet.shader.shaderpack.parsing;

import org.jetbrains.annotations.Nullable;

public class ParsedString {
	private String text;

	public ParsedString(String text) {
		this.text = text;
	}

	public boolean takeLiteral(String token) {
		if (!text.startsWith(token)) {
			return false;
		}

		text = text.substring(token.length());

		return true;
	}

	public boolean takeSomeWhitespace() {
		if (text.isEmpty() || !isAsciiWhitespace(text.charAt(0))) {
			return false;
		}

		// TODO: We do a double sided trim
		text = trimAsciiWhitespace(text);

		return true;
	}

	public boolean takeComments() {
		if (!text.startsWith("//")) {
			return false;
		}

		// Remove the initial two comment slashes
		text = text.substring(2);

		// Remove any additional comment slashes
		while (text.startsWith("/")) {
			text = text.substring(1);
		}

		return true;
	}

	public boolean currentlyContains(String text) {
		return this.text.contains(text);
	}

	public boolean isEnd() {
		return text.isEmpty();
	}

	public String takeRest() {
		return text;
	}

	private String takeCharacters(int numChars) {
		String result = text.substring(0, numChars);
		text = text.substring(numChars);

		// TODO: Audit substring calls...
		return result;
	}

	@Nullable
	public String takeWord() {
		if (isEnd()) {
			return null;
		}

		int position = 0;

		for (char character : text.toCharArray()) {
			// GLSL identifiers and option words write ASCII letters,
			// digits and underscores. Character.isDigit/isAlphabetic
			// also accept Unicode decimal digits and letters (for
			// example fullwidth forms), which would mint a phantom
			// option no shader line can reference.
			if (!isAsciiWordCharacter(character)) {
				break;
			}

			position += 1;
		}

		if (position == 0) {
			return null;
		}

		return takeCharacters(position);
	}

	@Nullable
	public String takeNumber() {
		if (isEnd()) {
			return null;
		}

		int position = 0;
		int digitsBefore = 0;

		if (text.charAt(0) == '-') {
			position += 1;
		}

		while (position < text.length() && isAsciiDigit(text.charAt(position))) {
			position += 1;
			digitsBefore += 1;
		}

		if (digitsBefore == 0) {
			return null;
		}

		// An exponent part (1e3, 1.5e-2, 2E+1) is part of the number:
		// without it the value stopped at the mantissa and the option
		// line was rejected for the trailing e3. Only consumed when
		// digits actually follow the optional sign, so a word-like
		// suffix (1e, 1else) still ends the number at the mantissa.
		int exponentEnd = exponentEnd(position);
		if (exponentEnd > position) {
			position = exponentEnd;
			if (position < text.length()
					&& (text.charAt(position) == 'f' || text.charAt(position) == 'F')) {
				position += 1;
			}
			return takeCharacters(position);
		}

		if (position < text.length()) {
			char next = text.charAt(position);

			if (next == '.') {
				position += 1;

				int digitsAfter = 0;

				while (position < text.length() && isAsciiDigit(text.charAt(position))) {
					position += 1;
					digitsAfter += 1;
				}

				if (digitsAfter == 0) {
					return null;
				}

				int fractionExponentEnd = exponentEnd(position);
				if (fractionExponentEnd > position) {
					position = fractionExponentEnd;
				}

				if (position < text.length()) {
					next = text.charAt(position);

					if (next == 'f' || next == 'F') {
						position += 1;
					}
				}
			} else if (next == 'f' || next == 'F') {
				position += 1;
			}
		}

		return takeCharacters(position);
	}

	/** End index of an exponent part starting at {@code position}, or {@code position} if there is none. */
	private int exponentEnd(int position) {
		if (position >= text.length()
				|| (text.charAt(position) != 'e' && text.charAt(position) != 'E')) {
			return position;
		}
		int end = position + 1;
		if (end < text.length() && (text.charAt(end) == '+' || text.charAt(end) == '-')) {
			end += 1;
		}
		int digitsStart = end;
		while (end < text.length() && isAsciiDigit(text.charAt(end))) {
			end += 1;
		}
		return end > digitsStart ? end : position;
	}

	@Nullable
	public String takeWordOrNumber() {
		String number = takeNumber();

		if (number == null) {
			return takeWord();
		}

		return number;
	}

	// GLSL and option numbers write ASCII digits. Character.isDigit
	// also accepts Unicode decimal digits (fullwidth, Arabic-Indic,
	// ...), which would take a value no shader line can write as a
	// number token.
	private static boolean isAsciiDigit(char character) {
		return character >= '0' && character <= '9';
	}

	// GLSL whitespace is ASCII (space/tab/CR/LF/VT/FF).
	// Character.isWhitespace also accepts the FS-GS-RS-US controls
	// and Unicode spaces, and String.trim strips those controls, so
	// a separator no shader line can write landed as the genuine
	// one between a directive and its option name.
	private static boolean isAsciiWhitespace(char character) {
		return character == ' '
			|| character == '\t'
			|| character == '\r'
			|| character == '\n'
			|| character == '\u000b'
			|| character == '\f';
	}

	private static String trimAsciiWhitespace(String value) {
		int start = 0;
		int end = value.length();
		while (start < end && isAsciiWhitespace(value.charAt(start))) {
			start += 1;
		}
		while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
			end -= 1;
		}
		return value.substring(start, end);
	}

	private static boolean isAsciiWordCharacter(char character) {
		return character == '_'
			|| (character >= '0' && character <= '9')
			|| (character >= 'a' && character <= 'z')
			|| (character >= 'A' && character <= 'Z');
	}
}

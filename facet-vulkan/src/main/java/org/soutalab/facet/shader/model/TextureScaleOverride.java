package org.soutalab.facet.shader.model;

public class TextureScaleOverride {
	public float relativeX, relativeY;
	public int sizeX, sizeY;
	public final boolean isXRelative, isYRelative;

	public TextureScaleOverride(String xValue, String yValue) {
		if (xValue.contains(".")) {
			this.relativeX = parseRelative(xValue);
			this.isXRelative = true;
			requirePositive(this.relativeX > 0.0f && Float.isFinite(this.relativeX), xValue);
		} else {
			this.sizeX = Integer.parseInt(xValue);
			this.isXRelative = false;
			requirePositive(this.sizeX > 0, xValue);
		}

		if (yValue.contains(".")) {
			this.relativeY = parseRelative(yValue);
			this.isYRelative = true;
			requirePositive(this.relativeY > 0.0f && Float.isFinite(this.relativeY), yValue);
		} else {
			this.sizeY = Integer.parseInt(yValue);
			this.isYRelative = false;
			requirePositive(this.sizeY > 0, yValue);
		}
	}

	/**
	 * {@link Float#parseFloat} trims with {@code String.trim} itself, so a
	 * control-padded relative size (FS-GS-RS-US and every other control at
	 * or below space) landed as canonical even though the integer form
	 * ({@link Integer#parseInt}, no trim) and an em-space pad already
	 * refuse. Token whitespace is ASCII: refuse a value whose edges carry
	 * a non-ASCII-whitespace pad after the ASCII trim.
	 */
	private static float parseRelative(String value) {
		String trimmed = asciiTrim(value);
		if (!trimmed.isEmpty()
				&& (isPad(trimmed.charAt(0))
						|| isPad(trimmed.charAt(trimmed.length() - 1)))) {
			throw new NumberFormatException("padded relative size: " + value);
		}
		return Float.parseFloat(trimmed);
	}

	private static boolean isPad(char c) {
		return c <= ' ' || Character.isWhitespace(c);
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
		return c == ' ' || c == '\t' || c == '\r' || c == '\n'
				|| c == '\u000b' || c == '\f';
	}

	/** A zero, negative or non-finite size can only fail later at allocation, so refuse it here. */
	private static void requirePositive(boolean valid, String value) {
		if (!valid) {
			throw new IllegalArgumentException("Buffer size must be positive and finite: " + value);
		}
	}

	public int getX(int originalX) {
		if (isXRelative) {
			// A tiny relative size must not truncate to a zero-sized buffer.
			return Math.max(1, (int) (originalX * relativeX));
		} else {
			return sizeX;
		}
	}

	public int getY(int originalY) {
		if (isYRelative) {
			return Math.max(1, (int) (originalY * relativeY));
		} else {
			return sizeY;
		}
	}
}

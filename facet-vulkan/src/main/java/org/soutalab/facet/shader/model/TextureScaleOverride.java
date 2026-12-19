package org.soutalab.facet.shader.model;

public class TextureScaleOverride {
	public float relativeX, relativeY;
	public int sizeX, sizeY;
	public final boolean isXRelative, isYRelative;

	public TextureScaleOverride(String xValue, String yValue) {
		if (xValue.contains(".")) {
			this.relativeX = Float.parseFloat(xValue);
			this.isXRelative = true;
			requirePositive(this.relativeX > 0.0f && Float.isFinite(this.relativeX), xValue);
		} else {
			this.sizeX = Integer.parseInt(xValue);
			this.isXRelative = false;
			requirePositive(this.sizeX > 0, xValue);
		}

		if (yValue.contains(".")) {
			this.relativeY = Float.parseFloat(yValue);
			this.isYRelative = true;
			requirePositive(this.relativeY > 0.0f && Float.isFinite(this.relativeY), yValue);
		} else {
			this.sizeY = Integer.parseInt(yValue);
			this.isYRelative = false;
			requirePositive(this.sizeY > 0, yValue);
		}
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

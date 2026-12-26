package org.soutalab.facet.shader.model;

public record ViewportData(float scale, float viewportX, float viewportY) {
	public ViewportData {
		// The scale.<program> grammar is "scale" or "scale offsetX offsetY",
		// each finite and 0.0 to 1.0, and the shaders.properties parser
		// already refuses anything else log-and-drop before constructing.
		// Refuse it here too, naming the field, so direct construction
		// cannot freeze a NaN or out-of-range viewport the parser would
		// never have stored. The 0.0 and 1.0 edges stay accepted.
		if (!Float.isFinite(scale) || scale < 0.0f || scale > 1.0f) {
			throw new IllegalArgumentException("scale must be finite and between 0.0 and 1.0: " + scale);
		}
		if (!Float.isFinite(viewportX) || viewportX < 0.0f || viewportX > 1.0f) {
			throw new IllegalArgumentException("viewportX must be finite and between 0.0 and 1.0: " + viewportX);
		}
		if (!Float.isFinite(viewportY) || viewportY < 0.0f || viewportY > 1.0f) {
			throw new IllegalArgumentException("viewportY must be finite and between 0.0 and 1.0: " + viewportY);
		}
	}

	private static final ViewportData DEFAULT = new ViewportData(1.0f, 0.0f, 0.0f);

	public static ViewportData defaultValue() {
		return DEFAULT;
	}
}

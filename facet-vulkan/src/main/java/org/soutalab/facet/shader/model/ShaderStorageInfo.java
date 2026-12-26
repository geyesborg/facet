package org.soutalab.facet.shader.model;

public record ShaderStorageInfo(int size, boolean relative, float scaleX, float scaleY) {
	public ShaderStorageInfo {
		// The bufferObject.<index> parser never stores size < 1 (that
		// disables/removes the buffer) and only stores finite positive
		// scales: relative scales are validated before constructing, and
		// absolute buffers are stored with 1.0/1.0. Refuse the rest here
		// too, naming the field, so direct construction cannot freeze a
		// declaration the parser would never have stored. Scales above
		// 1.0 stay accepted, as the parser accepts them.
		if (size < 1) {
			throw new IllegalArgumentException("size must be at least 1: " + size);
		}
		if (!Float.isFinite(scaleX) || scaleX <= 0.0f) {
			throw new IllegalArgumentException("scaleX must be finite and positive: " + scaleX);
		}
		if (!Float.isFinite(scaleY) || scaleY <= 0.0f) {
			throw new IllegalArgumentException("scaleY must be finite and positive: " + scaleY);
		}
	}
}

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

		int nextDot = key.indexOf('.', separator + 1);
		String target = key.substring(separator + 1, nextDot < 0 ? key.length() : nextDot);
		int targetIndex = resolveTarget(target);

		GlBlendState blend = null;
		if (!value.equals("off")) {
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
		return key.startsWith(PREFIX) ? key.indexOf('.', PREFIX.length()) : -1;
	}

	private static int resolveTarget(String target) {
		int index = PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.indexOf(target);
		if (index == -1 && target.startsWith(COLOR_TARGET)) {
			try {
				index = Integer.parseInt(target, COLOR_TARGET.length(), target.length(), 10);
			} catch (NumberFormatException e) {
				throw new RuntimeException("Failed to parse buffer blend!", e);
			}
		}
		if (index == -1) {
			throw new RuntimeException("Failed to parse buffer blend! index = " + index);
		}
		return index;
	}

	private static GlBlendState parseFactors(String key, String value) {
		String[] factors = value.split(" ");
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
}

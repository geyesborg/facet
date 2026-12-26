package org.soutalab.facet.shader.shaderpack;

import org.soutalab.facet.shader.ShaderLogger;

import java.util.Optional;

public enum ParticleRenderingSettings {
	BEFORE,
	MIXED,
	AFTER;

	public static Optional<ParticleRenderingSettings> fromString(String name) {
		return switch (name) {
			case "BEFORE" -> Optional.of(BEFORE);
			case "MIXED" -> Optional.of(MIXED);
			case "AFTER" -> Optional.of(AFTER);
			default -> {
				ShaderLogger.LOGGER.warn("Invalid particle rendering settings! " + name);
				yield Optional.empty();
			}
		};
	}
}

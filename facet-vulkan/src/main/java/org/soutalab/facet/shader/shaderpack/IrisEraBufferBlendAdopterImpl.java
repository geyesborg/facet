package org.soutalab.facet.shader.shaderpack;

import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.model.BufferBlendInformation;
import org.soutalab.facet.shader.model.BufferBlendingSupport;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;
import org.soutalab.facet.shader.shaderpack.preprocessor.PropertiesPreprocessor;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/** Reads the compatibility pass and fills gaps in the regular attachment blend configuration. */
final class IrisEraBufferBlendAdopterImpl implements IrisEraBufferBlendAdopter {
	private final BufferBlendingSupport rendererSupport;

	IrisEraBufferBlendAdopterImpl(BufferBlendingSupport rendererSupport) {
		this.rendererSupport = rendererSupport;
	}

	@Override
	public List<BufferBlendDirective> adopt(String contents, ShaderPackOptions options, Iterable<StringPair> environmentDefines,
											Map<String, ? extends List<BufferBlendInformation>> configured) {
		int version = McVersionDefines.mcVersionOf(environmentDefines).orElse(Integer.MIN_VALUE);
		if (version >= IRIS_ERA_MC_VERSION || !contents.contains(McVersionDefines.MC_VERSION)) {
			return List.of();
		}

		List<StringPair> compatibilityDefines = McVersionDefines.withMcVersion(environmentDefines, IRIS_ERA_MC_VERSION);
		String evaluated = PropertiesPreprocessor.preprocessSource(contents, options, compatibilityDefines);
		List<StringPair> candidates = readCandidates(evaluated);
		if (candidates.isEmpty()) {
			return List.of();
		}
		if (!rendererSupport.isSupported()) {
			StringJoiner keys = new StringJoiner(", ");
			for (StringPair candidate : candidates) {
				keys.add(candidate.getKey());
			}
			ShaderLogger.LOGGER.warn("Renderer lacks independent attachment blending. Skipping compatibility directives [{}]", keys);
			return List.of();
		}

		List<BufferBlendDirective> adopted = new ArrayList<>();
		for (StringPair candidate : candidates) {
			BufferBlendDirective parsed = BufferBlendDirective.parse(candidate.getKey(), candidate.getValue());
			if (parsed != null && !hasTarget(configured.get(parsed.program()), parsed.index())) {
				adopted.add(parsed);
			}
		}
		if (!adopted.isEmpty()) {
			ShaderLogger.LOGGER.info("Loaded {} additional attachment blend settings from shaders.properties at MC_VERSION {}",
				adopted.size(), IRIS_ERA_MC_VERSION);
		}
		return adopted;
	}

	private static List<StringPair> readCandidates(String evaluated) {
		OrderBackedProperties properties = new OrderBackedProperties();
		try {
			properties.load(new StringReader(evaluated));
		} catch (IllegalArgumentException e) {
			// A malformed escape surfaces as IllegalArgumentException, not IOException.
			// Keep the candidates read before the bad line, mirroring
			// ShaderProperties.loadProperties, instead of aborting the pack load.
			ShaderLogger.LOGGER.warn("Skipping shaders.properties entries after a malformed line "
					+ "in the Iris-era blend compatibility pass: {}", e.getMessage());
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}

		List<StringPair> entries = new ArrayList<>();
		properties.forEach((rawKey, rawValue) -> {
			String key = (String) rawKey;
			if (BufferBlendDirective.isPerBufferKey(key)) {
				entries.add(new StringPair(key, (String) rawValue));
			}
		});
		return entries;
	}

	private static boolean hasTarget(List<BufferBlendInformation> overrides, int index) {
		if (overrides != null) {
			for (BufferBlendInformation override : overrides) {
				if (override.getIndex() == index) {
					return true;
				}
			}
		}
		return false;
	}
}

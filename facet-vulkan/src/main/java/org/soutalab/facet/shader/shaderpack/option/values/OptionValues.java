package org.soutalab.facet.shader.shaderpack.option.values;

import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.shaderpack.OptionalBoolean;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;

import java.util.Optional;

public interface OptionValues {
	OptionalBoolean getBooleanValue(String name);
	Optional<String> getStringValue(String name);

	default boolean getBooleanValueOrDefault(String name) {
		return getBooleanValue(name).orElseGet(() -> {
			if (!getOptionSet().getBooleanOptions().containsKey(name)) {
				ShaderLogger.LOGGER.warn("Tried to get boolean value for unknown option: " + name + ", defaulting to true!");
				return true;
			}
			return getOptionSet().getBooleanOptions().get(name).getOption().getDefaultValue();
		});
	}

	default String getStringValueOrDefault(String name) {
		return getStringValue(name).orElseGet(() -> {
			if (!getOptionSet().getStringOptions().containsKey(name)) {
				// Mirror the boolean fallback: an unknown name warns and reads as empty.
				ShaderLogger.LOGGER.warn("Tried to get string value for unknown option: " + name
						+ ", defaulting to empty string!");
				return "";
			}
			return getOptionSet().getStringOptions().get(name).getOption().getDefaultValue();
		});
	}

	int getOptionsChanged();

	MutableOptionValues mutableCopy();
	ImmutableOptionValues toImmutable();
	OptionSet getOptionSet();
}

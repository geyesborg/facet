package org.soutalab.facet.shader.shaderpack.option.values;

import com.google.common.collect.ImmutableMap;
import org.soutalab.facet.shader.shaderpack.OptionalBoolean;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;

import java.util.HashMap;
import java.util.Objects;
import java.util.Optional;

public class ImmutableOptionValues implements OptionValues {
	private final OptionSet options;
	private final ImmutableMap<String, Boolean> booleanValues;
	private final ImmutableMap<String, String> stringValues;

	ImmutableOptionValues(OptionSet options, ImmutableMap<String, Boolean> booleanValues,
						  ImmutableMap<String, String> stringValues) {
		this.options = Objects.requireNonNull(options, "options");
		this.booleanValues = Objects.requireNonNull(booleanValues, "booleanValues");
		this.stringValues = Objects.requireNonNull(stringValues, "stringValues");
	}

	@Override
	public OptionalBoolean getBooleanValue(String name) {
		if (booleanValues.containsKey(name)) {
			return booleanValues.get(name) ? OptionalBoolean.TRUE : OptionalBoolean.FALSE;
		} else {
			return OptionalBoolean.DEFAULT;
		}
	}

	@Override
	public Optional<String> getStringValue(String name) {
		return Optional.ofNullable(stringValues.get(name));
	}

	@Override
	public int getOptionsChanged() {
		return this.stringValues.size() + this.booleanValues.size();
	}

	@Override
	public MutableOptionValues mutableCopy() {
		return new MutableOptionValues(options, new HashMap<>(booleanValues), new HashMap<>(stringValues));
	}

	@Override
	public ImmutableOptionValues toImmutable() {
		return this;
	}

	@Override
	public OptionSet getOptionSet() {
		return options;
	}
}

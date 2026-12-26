package org.soutalab.facet.shader.shaderpack.option;

import com.google.common.collect.ImmutableSet;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

public class MergedStringOption {
	private final StringOption option;
	private final ImmutableSet<OptionLocation> locations;

	MergedStringOption(StringOption option, ImmutableSet<OptionLocation> locations) {
		this.option = Objects.requireNonNull(option, "option");
		this.locations = Objects.requireNonNull(locations, "locations");
		if (this.locations.isEmpty()) {
			throw new IllegalArgumentException("locations must not be empty");
		}
	}

	public MergedStringOption(OptionLocation location, StringOption option) {
		this.option = Objects.requireNonNull(option, "option");
		this.locations = ImmutableSet.of(Objects.requireNonNull(location, "location"));
	}

	@Nullable
	public MergedStringOption merge(MergedStringOption other) {
		Objects.requireNonNull(other, "other");
		if (!this.option.getDefaultValue().equals(other.option.getDefaultValue())) {
			return null;
		}

		// An option defined in several files must be defined identically in all of them. The
		// same default with a different allowed-values list (or option type) used to merge and
		// keep whichever definition came first, so the menu cycled a list that depended on
		// file scan order; it is ambiguous like a differing default.
		if (this.option.getType() != other.option.getType()
				|| !this.option.getAllowedValues().equals(other.option.getAllowedValues())) {
			return null;
		}

		StringOption option;

		// TODO: Collect all known comments
		if (this.option.getComment().isPresent()) {
			option = this.option;
		} else {
			option = other.option;
		}

		ImmutableSet.Builder<OptionLocation> mergedLocations = ImmutableSet.builder();

		mergedLocations.addAll(this.locations);
		mergedLocations.addAll(other.locations);

		return new MergedStringOption(option, mergedLocations.build());
	}

	public StringOption getOption() {
		return option;
	}

	public ImmutableSet<OptionLocation> getLocations() {
		return locations;
	}
}

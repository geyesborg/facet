package org.soutalab.facet.shader.shaderpack.option;

import com.google.common.collect.ImmutableSet;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

public class MergedBooleanOption {
    private final BooleanOption option;
    private final ImmutableSet<OptionLocation> locations;

    MergedBooleanOption(BooleanOption option, ImmutableSet<OptionLocation> locations) {
        this.option = Objects.requireNonNull(option, "option");
        this.locations = Objects.requireNonNull(locations, "locations");
        if (this.locations.isEmpty()) {
            throw new IllegalArgumentException("locations must not be empty");
        }
    }

    public MergedBooleanOption(OptionLocation location, BooleanOption option) {
        this.option = Objects.requireNonNull(option, "option");
        this.locations = ImmutableSet.of(Objects.requireNonNull(location, "location"));
    }

    @Nullable
    public MergedBooleanOption merge(MergedBooleanOption other) {
        Objects.requireNonNull(other, "other");
        if (this.option.getDefaultValue() != other.option.getDefaultValue()) {
            return null;
        }

        // An option defined in several files must be defined identically in all of them. A
        // CONST bool merging with a DEFINE #define of the same name and default keeps
        // whichever definition came first - the option's edit path and its menu admission
        // then depend on file scan order; it is ambiguous like a differing default. The
        // string twin's merge already refuses a type mismatch this way.
        if (this.option.getType() != other.option.getType()) {
            return null;
        }

        BooleanOption option;

        // TODO: Collect all known comments
        if (this.option.getComment().isPresent()) {
            option = this.option;
        } else {
            option = other.option;
        }

        ImmutableSet.Builder<OptionLocation> mergedLocations = ImmutableSet.builder();

        mergedLocations.addAll(this.locations);
        mergedLocations.addAll(other.locations);

        return new MergedBooleanOption(option, mergedLocations.build());
    }

    public BooleanOption getOption() {
        return option;
    }

    public ImmutableSet<OptionLocation> getLocations() {
        return locations;
    }
}

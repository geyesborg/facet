package org.soutalab.facet.core.cem;

import java.util.List;
import java.util.Objects;

/**
 * One top-level entry in a {@code .jem} file's {@code models} array: binds a custom part tree
 * and its ordered animation update plan to a vanilla model part name.
 */
public record CemModelEntry(
        String vanillaPart,
        int vanillaPartIndex,
        boolean attach,
        CemPart customPart,
        List<CemAnimation> animations) {

    public CemModelEntry {
        Objects.requireNonNull(vanillaPart, "vanillaPart");
        Objects.requireNonNull(customPart, "customPart");
        animations = List.copyOf(animations);
    }
}

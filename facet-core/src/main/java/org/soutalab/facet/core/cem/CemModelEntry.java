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
        // The parser refuses a missing/empty 'part' and allocates the vanilla
        // slot itself, so a parsed entry always names a part at a real slot.
        // A directly built entry bypasses that: an empty name binds the custom
        // tree to no vanilla part, and a negative index names no slot in the
        // flat part table the name was allocated in.
        if (vanillaPart.isEmpty()) {
            throw new IllegalArgumentException("CemModelEntry vanillaPart must not be empty");
        }
        if (vanillaPartIndex < 0) {
            throw new IllegalArgumentException(
                    "CemModelEntry vanillaPartIndex must not be negative: " + vanillaPartIndex);
        }
        Objects.requireNonNull(customPart, "customPart");
        // The parser hands over an empty list for a part with no animations
        // and real entries otherwise, never null; a directly built entry
        // with a null table or element used to die unnamed in List.copyOf.
        Objects.requireNonNull(animations, "animations");
        for (int i = 0; i < animations.size(); i++) {
            Objects.requireNonNull(animations.get(i), "animations[" + i + "]");
        }
        animations = List.copyOf(animations);
    }
}

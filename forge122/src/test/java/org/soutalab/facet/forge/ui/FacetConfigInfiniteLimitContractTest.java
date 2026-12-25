package org.soutalab.facet.forge.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * A hand-edited entity distance limit of {@code 1e999} parses to +Infinity.
 * Sanitising must turn it into the unset value like NaN: kept as-is it never
 * culls as a limit, and Gson without special floating point values refuses
 * to write it back on the next save. Finite limits are unchanged.
 */
class FacetConfigInfiniteLimitContractTest {

    @Test
    void infiniteLimitsSanitiseToUnset() {
        FacetConfig config = new FacetConfig();
        config.elements.entityMaxDistanceBlocks = Double.POSITIVE_INFINITY;
        config.elements.entityMaxYDifferenceBlocks = Double.POSITIVE_INFINITY;
        config.elements.entityMaxDistanceByType.put("minecraft:zombie", Double.POSITIVE_INFINITY);
        FacetConfig.sanitizeValues(config);

        assertEquals(-1.0, config.elements.entityMaxDistanceBlocks);
        assertEquals(-1.0, config.elements.entityMaxYDifferenceBlocks);
        assertEquals(-1.0, config.elements.entityMaxDistanceByType.get("minecraft:zombie").doubleValue());
    }

    @Test
    void finiteLimitsAreUnchanged() {
        FacetConfig config = new FacetConfig();
        config.elements.entityMaxDistanceBlocks = 48.0;
        config.elements.entityMaxYDifferenceBlocks = 8.0;
        config.elements.entityMaxDistanceByType.put("minecraft:zombie", 32.0);
        FacetConfig.sanitizeValues(config);

        assertEquals(48.0, config.elements.entityMaxDistanceBlocks);
        assertEquals(8.0, config.elements.entityMaxYDifferenceBlocks);
        assertEquals(32.0, config.elements.entityMaxDistanceByType.get("minecraft:zombie").doubleValue());
    }
}

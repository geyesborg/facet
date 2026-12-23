package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} {@code raw:} decimal overflow: an overflowing
 * literal ({@code raw:1e999f}, {@code raw:1e999}, {@code raw:1e999d})
 * saturated to Infinity in parseFloat/parseDouble, so distinct
 * literals all canonicalised to {@code Infinityf}/{@code Infinityd}
 * and matched an infinite tag. Integral overflow already refuses
 * the rule whole ({@code raw:99999999999999999999} in
 * {@link CitNbtRawFormContractTest}); a non-finite raw scalar now
 * refuses the same way, nested in a compound/list too. Finite
 * values, however large, and plain matching are unchanged. Every
 * case runs the production refusal check or matcher.
 */
class CitNbtRawOverflowContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    @Test
    void overflowingRawDecimalsRefuseTheRule() {
        for (String form : List.of("raw:1e999f", "raw:-1e999f", "raw:2e999f",
                "raw:1e999", "raw:-1e999", "raw:1e999d",
                "raw:{n:1e999f}", "raw:[1e999d]")) {
            assertTrue(CitRule.refusal(props(ARMOR + "nbt.n=" + form + "\n")) != null,
                    form + " must refuse");
        }
    }

    @Test
    void overflowingRawDecimalsDoNotMatchInfiniteTags() {
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", Float.POSITIVE_INFINITY), "n", "raw:1e999f"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", Float.NEGATIVE_INFINITY), "n", "raw:-1e999f"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", Double.POSITIVE_INFINITY), "n", "raw:1e999"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", Double.POSITIVE_INFINITY), "n", "raw:1e999d"));
    }

    @Test
    void finiteLargeRawDecimalsStillMatch() {
        assertNull(CitRule.refusal(props(ARMOR
                + "nbt.n=raw:3.0e38f\nnbt.m=raw:1.0e308\n")));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 3.0e38f), "n", "raw:3.0e38f"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 1.0e308), "n", "raw:1.0e308"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 10.0f), "n", "raw:10.0f"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 10.0d), "n", "raw:10.0"));
    }

    @Test
    void plainMatchingUnchanged() {
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", Float.POSITIVE_INFINITY), "n", "Infinity"),
                "plain form still stringifies an infinite tag as before");
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", 64), "n", "64"));
    }
}

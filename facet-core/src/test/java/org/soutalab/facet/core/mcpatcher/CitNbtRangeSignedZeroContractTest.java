package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} {@code range:} bounds are plain integers: a
 * signed-zero bound ({@code range:-0}, {@code range:(-0)-5}) is garbled
 * and refuses the rule whole, like the signed-zero damage, weight,
 * height and list-index spellings beside it, instead of landing as the
 * plain {@code 0} form through {@code Long.parseLong}.
 */
class CitNbtRangeSignedZeroContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    private static boolean matches(Object value, String condition) {
        return CitMatcher.nbtConditionMatches(Map.of("n", value), "n", condition);
    }

    @Test
    void signedZeroRangeBoundsRefuseTheRule() {
        for (String form : new String[]{
                "range:-0", "range:-00", "range:(-0)-5", "range:(-00)-5",
                "range:(-5)-(-0)", "range:1 -0", "!range:-0"}) {
            assertNotNull(CitRule.refusal(props(ARMOR + "nbt.n=" + form + "\n")), form);
            assertFalse(matches(0, form), form);
        }
    }

    @Test
    void plainZeroAndNegativeBoundsAreUnchanged() {
        assertNull(CitRule.refusal(props(ARMOR + "nbt.n=range:0\n")));
        assertNull(CitRule.refusal(props(ARMOR + "nbt.n=range:(-9)-0\n")));
        assertTrue(matches(0, "range:0"));
        assertTrue(matches(-5, "range:-5"));
        assertTrue(matches(0, "range:(-9)-5"));
        assertFalse(matches(6, "range:(-9)-5"));
    }
}

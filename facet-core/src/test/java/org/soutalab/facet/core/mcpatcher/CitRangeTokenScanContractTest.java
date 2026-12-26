package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * {@code CitRule.refusal} validates every {@code damage=} and
 * {@code stackSize=} token with a plain in-order scan instead of a
 * stream pipeline per rule at pack load. Valid lists still pass, and
 * an invalid token anywhere in either list still refuses the whole
 * rule with the same reason.
 */
class CitRangeTokenScanContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static String refusal(String extra) {
        return CitRule.refusal(McPatcherProperties.parse(ARMOR + extra));
    }

    @Test
    void validDamageAndStackListsPass() {
        assertNull(refusal("damage=1 3 5-7 10-\n"));
        assertNull(refusal("stackSize=1 4 16-\n"));
        assertNull(refusal("damage=0-50%\n"));
        assertNull(refusal("damage=10-20\nstackSize=2-\n"));
        assertNull(refusal(""));
    }

    @Test
    void invalidDamageTokenRefusesWholeWithSameReason() {
        assertEquals("damage=1 abc 5 is not a value, range or list of them",
                refusal("damage=1 abc 5\n"));
        assertEquals("damage=abc is not a value, range or list of them",
                refusal("damage=abc\n"));
        assertEquals("damage=1 x is not a value, range or list of them",
                refusal("damage=1 x\n"));
    }

    @Test
    void invalidStackTokenRefusesWholeWithSameReason() {
        assertEquals("stackSize=1 abc 4 is not a value, range or list of them",
                refusal("stackSize=1 abc 4\n"));
        assertEquals("stackSize=abc is not a value, range or list of them",
                refusal("stackSize=abc\n"));
    }

    @Test
    void emptyAndPercentListFormsStillRefuse() {
        assertEquals("damage= is not a value, range or list of them",
                refusal("damage=\n"));
        assertEquals("stackSize= is not a value, range or list of them",
                refusal("stackSize=\n"));
        assertEquals("damage=0-50% 60-70% is not a value, range or list of them",
                refusal("damage=0-50% 60-70%\n"));
    }
}

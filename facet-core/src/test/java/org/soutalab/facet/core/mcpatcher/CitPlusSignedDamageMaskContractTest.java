package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * A plus-signed or signed-zero {@code damageMask=} used to land as the
 * plain mask through {@code Integer.parseInt} /
 * {@code Integer.parseUnsignedInt}, so {@code damageMask=+5},
 * {@code damageMask=-0} and {@code damageMask=0x+5} installed even
 * though the grammar writes plain decimal or {@code 0x} hex digits and
 * a garbled mask already refuses the rule whole. A mask must now be
 * plain digits (decimal {@code -} only before a non-zero value);
 * canonical, leading-zero, {@code -1} and {@code 0xFFFFFFFF} masks
 * are unchanged.
 */
class CitPlusSignedDamageMaskContractTest {

    private static String refusalForMask(String mask) {
        return CitRule.refusal(McPatcherProperties.parse(
                "type=armor\nitems=minecraft:iron_helmet\ntexture=iron\n"
                        + "damageMask=" + mask + "\n"));
    }

    @Test
    void plusSignedAndSignedZeroMasksRefuseWhole() {
        for (String mask : new String[] {"+5", "+0", "-0", "-00", "0x+5", "0X+FF"}) {
            assertNull(CitRule.parseMask(mask), mask);
            assertNotNull(refusalForMask(mask), mask);
        }
    }

    @Test
    void plainAndNeighbourMasksAreUnchanged() {
        assertEquals(5, CitRule.parseMask("5"));
        assertEquals(5, CitRule.parseMask("005"));
        assertEquals(0, CitRule.parseMask("0"));
        assertEquals(-1, CitRule.parseMask("-1"));
        assertEquals(255, CitRule.parseMask("0xFF"));
        assertEquals(-1, CitRule.parseMask("0xFFFFFFFF"));
        assertNull(CitRule.parseMask("0x"));
        assertNull(CitRule.parseMask("0x-1"));
        assertNull(CitRule.parseMask("garbage"));
        for (String mask : new String[] {"5", "005", "0", "-1", "0xFF", "0xFFFFFFFF"}) {
            assertNull(refusalForMask(mask), mask);
        }
    }
}

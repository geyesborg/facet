package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Numeric CIT properties: a valid 32-bit unsigned {@code damageMask} such as
 * {@code 0xFFFFFFFF} used to be refused as "not a number" (signed parse), while
 * a garbled {@code weight} or {@code damagePercentage} was silently replaced by
 * its default instead of refusing the rule like the other garbled values.
 */
class CitNumberRefusalContractTest {

    private static final String ARMOR = "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static String refusal(String extra) {
        return CitRule.refusal(McPatcherProperties.parse(ARMOR + extra + "\n"));
    }

    @Test
    void anUnsignedThirtyTwoBitHexMaskIsAccepted() {
        assertNull(refusal("damageMask=0xFFFFFFFF"));
        assertNull(refusal("damageMask=0x80000000"));
        assertNull(refusal("damageMask=0x7fffffff"));
        CitRule rule = CitRule.parse(McPatcherProperties.parse(ARMOR + "damageMask=0xFFFFFFFF\n"), "r");
        assertEquals(-1, rule.damageMask());
    }

    @Test
    void aMaskTooWideOrNotANumberIsStillRefused() {
        assertNotNull(refusal("damageMask=0x1FFFFFFFF"));
        assertNotNull(refusal("damageMask=0xZZ"));
        assertNotNull(refusal("damageMask=abc"));
        assertNull(refusal("damageMask=255"));
        assertNull(refusal("damageMask=0x00FF"));
    }

    @Test
    void aGarbledWeightRefusesTheRule() {
        for (String bad : new String[] {"weight=abc", "weight=1.5", "weight=", "weight=5x"}) {
            String reason = refusal(bad);
            assertNotNull(reason, bad);
            assertTrue(reason.contains("weight"), reason);
        }
        assertNull(refusal("weight=5"));
        assertNull(refusal("weight=-3"));
        assertNull(refusal(""));
    }

    @Test
    void aGarbledDamagePercentageRefusesTheRule() {
        for (String bad : new String[] {"damagePercentage=maybe", "damagePercentage=2", "damagePercentage="}) {
            String reason = refusal(bad);
            assertNotNull(reason, bad);
            assertTrue(reason.contains("damagePercentage"), reason);
        }
        for (String ok : new String[] {"true", "false", "on", "off", "yes", "no", "TRUE"}) {
            assertNull(refusal("damagePercentage=" + ok), ok);
        }
    }
}

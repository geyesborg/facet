package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * A plus-signed or signed-zero {@code weight=} used to land as the
 * plain weight through {@code Integer.parseInt}, so
 * {@code weight=+5} installed as 5 and {@code weight=-0} as an
 * explicit 0 even though the grammar writes plain digits with
 * {@code -} only before a non-zero value and a garbled weight
 * already refuses the rule whole. Canonical, leading-zero and
 * negative weights are unchanged.
 */
class CitPlusSignedWeightContractTest {

    private static McPatcherProperties propsForWeight(String weight) {
        return McPatcherProperties.parse(
                "type=armor\nitems=minecraft:iron_helmet\ntexture=iron\n"
                        + "weight=" + weight + "\n");
    }

    @Test
    void plusSignedAndSignedZeroWeightsRefuseWhole() {
        for (String weight : new String[] {"+5", "+0", "-0", "-00"}) {
            assertNotNull(CitRule.refusal(propsForWeight(weight)), weight);
            assertEquals(0, CitRule.parse(propsForWeight(weight), "test").weight(), weight);
        }
    }

    @Test
    void plainAndNeighbourWeightsAreUnchanged() {
        assertEquals(5, CitRule.parse(propsForWeight("5"), "test").weight());
        assertEquals(5, CitRule.parse(propsForWeight("005"), "test").weight());
        assertEquals(0, CitRule.parse(propsForWeight("0"), "test").weight());
        assertEquals(-5, CitRule.parse(propsForWeight("-5"), "test").weight());
        for (String weight : new String[] {"5", "005", "0", "-5"}) {
            assertNull(CitRule.refusal(propsForWeight(weight)), weight);
        }
        assertNotNull(CitRule.refusal(propsForWeight("garbage")));
        assertNotNull(CitRule.refusal(propsForWeight("-")));
    }
}

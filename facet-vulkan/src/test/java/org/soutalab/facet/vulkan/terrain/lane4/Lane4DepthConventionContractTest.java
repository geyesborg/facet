package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Pins the Lane 4 depth convention pair to the same ledger the other
 * main-depth seats follow: the far clear value and the compare op are twins
 * of the clip depth convention in force (forward 1.0 / LESS_OR_EQUAL,
 * reversed 0.0 / GREATER_OR_EQUAL). The Option A prepass clears the depth it
 * shares with Lane 1, so a forward-only far value here would reject every
 * Lane 1 fragment under GL_ZERO_TO_ONE.
 */
class Lane4DepthConventionContractTest {

    @Test
    void farClearMatchesTheConventionInForce() {
        assertEquals(1.0f, Lane4LodFrontend.farClearDepth(false));
        assertEquals(0.0f, Lane4LodFrontend.farClearDepth(true));
    }

    @Test
    void compareIsTheTwinOfTheFarClear() {
        assertEquals(VK10.VK_COMPARE_OP_LESS_OR_EQUAL, Lane4LodFrontend.lodDepthCompareOp(false));
        assertEquals(VK10.VK_COMPARE_OP_GREATER_OR_EQUAL, Lane4LodFrontend.lodDepthCompareOp(true));
    }
}

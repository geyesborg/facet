package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the Phase 1 GUI A-B-A second-slot gate (q-facet-v040-2579). Executes the
 * production decision functions and judges by their return values; no source scanning.
 */
final class GuiAbaMergeGateTest {

    @Test
    void keyMustMatchOnAllThreeTerms() {
        assertTrue(GuiAbaMergeGate.keyMatches(3, 7, 11L, 3, 7, 11L));
        assertFalse(GuiAbaMergeGate.keyMatches(3, 7, 11L, 4, 7, 11L));
        assertFalse(GuiAbaMergeGate.keyMatches(3, 7, 11L, 3, 8, 11L));
        assertFalse(GuiAbaMergeGate.keyMatches(3, 7, 11L, 3, 7, 12L));
        // The census's "no previous group" sentinel (-1 format) never matches a real format.
        assertFalse(GuiAbaMergeGate.keyMatches(-1, 0, 0L, 3, 7, 11L));
    }

    @Test
    void orderFreeNeedsOpaqueDepthTestedDepthWriting() {
        assertTrue(GuiAbaMergeGate.orderFree(false, true, true));
        assertFalse(GuiAbaMergeGate.orderFree(true, true, true));
        assertFalse(GuiAbaMergeGate.orderFree(false, false, true));
        assertFalse(GuiAbaMergeGate.orderFree(false, true, false));
    }

    @Test
    void touchingEdgesAreNotDisjoint() {
        float[] a = {0f, 0f, 1f, 1f};
        float[] touching = {1f, 0f, 2f, 1f};
        float[] apart = {1.5f, 0f, 2f, 1f};
        float[] inside = {0.25f, 0.25f, 0.5f, 0.5f};
        assertFalse(GuiAbaMergeGate.rectsDisjoint(a, touching));
        assertTrue(GuiAbaMergeGate.rectsDisjoint(a, apart));
        assertFalse(GuiAbaMergeGate.rectsDisjoint(a, inside));
    }

    @Test
    void emptyInterveningUnionIsDisjointFromEverything() {
        // The reopen path (q-facet-v040-2582) unions the intervening batches into a
        // rectangle that starts empty in the facet$rectEmpty form; with nothing drawn
        // in between, any offered batch is disjoint from it.
        float[] empty = {Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        float[] batch = {0.25f, 0.25f, 0.5f, 0.5f};
        assertTrue(GuiAbaMergeGate.rectsDisjoint(batch, empty));
        assertTrue(GuiAbaMergeGate.canMergeIntoSecondSlot(true, true, true, false,
                GuiAbaMergeGate.rectsDisjoint(batch, empty)));
    }

    @Test
    void gateNeedsGuiSectionSwitchKeyAndInvisibility() {
        // Order-free path.
        assertTrue(GuiAbaMergeGate.canMergeIntoSecondSlot(true, true, true, true, false));
        // Disjoint path.
        assertTrue(GuiAbaMergeGate.canMergeIntoSecondSlot(true, true, true, false, true));
        // Ordered and overlapping: the picture would change.
        assertFalse(GuiAbaMergeGate.canMergeIntoSecondSlot(true, true, true, false, false));
        // Outside the GUI section the second slot does not exist.
        assertFalse(GuiAbaMergeGate.canMergeIntoSecondSlot(false, true, true, true, true));
        // Kill switch off.
        assertFalse(GuiAbaMergeGate.canMergeIntoSecondSlot(true, false, true, true, true));
        // Not an A-B-A opening.
        assertFalse(GuiAbaMergeGate.canMergeIntoSecondSlot(true, true, false, true, true));
    }
}

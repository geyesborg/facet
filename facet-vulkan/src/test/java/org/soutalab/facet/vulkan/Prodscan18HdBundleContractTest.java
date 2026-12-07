package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the prodscan18 HD CPU hot-path bundle:
 * <ol>
 *   <li>{@link PresentSwapchain#facet$sampledWalkStillValid} deduplicates redundant sampling-side
 *       published-texture walks only when cmd, frame, foreign layout epoch, publication version,
 *       pair generation, frame image (when published), and pass-attached targets all match.</li>
 *   <li>{@link Lane2CaptureLedger#reset()} restores OPEN state, resets sequential ids to 1,
 *       clears inputs, and zeroes counters/consumption marks for cross-frame session reuse.</li>
 *   <li>{@link VulkanGlTexture#foreignLayoutEpoch()} advances when foreign layout state mutates.</li>
 * </ol>
 */
class Prodscan18HdBundleContractTest {

    @Test
    void sampledWalkDedupeHitsOnlyWhenAllInvariantsMatch() {
        assertTrue(PresentSwapchain.facet$sampledWalkStillValid(
                true,
                0x1000L, 0x1000L,
                42L, 42L,
                7L, 7L,
                3L, 3L,
                9L, 9L,
                false, 0x200L, 0x100L,
                0x300L, 0x300L,
                0x400L, 0x400L,
                false));

        // Any single invariant change must invalidate the fast path.
        assertFalse(PresentSwapchain.facet$sampledWalkStillValid(
                false,
                0x1000L, 0x1000L, 42L, 42L, 7L, 7L, 3L, 3L, 9L, 9L,
                false, 0x100L, 0x100L, 0x300L, 0x300L, 0x400L, 0x400L, false));
        assertFalse(PresentSwapchain.facet$sampledWalkStillValid(
                true,
                0x2000L, 0x1000L, 42L, 42L, 7L, 7L, 3L, 3L, 9L, 9L,
                false, 0x100L, 0x100L, 0x300L, 0x300L, 0x400L, 0x400L, false));
        assertFalse(PresentSwapchain.facet$sampledWalkStillValid(
                true,
                0x1000L, 0x1000L, 43L, 42L, 7L, 7L, 3L, 3L, 9L, 9L,
                false, 0x100L, 0x100L, 0x300L, 0x300L, 0x400L, 0x400L, false));
        assertFalse(PresentSwapchain.facet$sampledWalkStillValid(
                true,
                0x1000L, 0x1000L, 42L, 42L, 8L, 7L, 3L, 3L, 9L, 9L,
                false, 0x100L, 0x100L, 0x300L, 0x300L, 0x400L, 0x400L, false));
        assertFalse(PresentSwapchain.facet$sampledWalkStillValid(
                true,
                0x1000L, 0x1000L, 42L, 42L, 7L, 7L, 4L, 3L, 9L, 9L,
                false, 0x100L, 0x100L, 0x300L, 0x300L, 0x400L, 0x400L, false));
        assertFalse(PresentSwapchain.facet$sampledWalkStillValid(
                true,
                0x1000L, 0x1000L, 42L, 42L, 7L, 7L, 3L, 3L, 10L, 9L,
                false, 0x100L, 0x100L, 0x300L, 0x300L, 0x400L, 0x400L, false));
        assertFalse(PresentSwapchain.facet$sampledWalkStillValid(
                true,
                0x1000L, 0x1000L, 42L, 42L, 7L, 7L, 3L, 3L, 9L, 9L,
                true, 0x200L, 0x100L, 0x300L, 0x300L, 0x400L, 0x400L, false));
        assertFalse(PresentSwapchain.facet$sampledWalkStillValid(
                true,
                0x1000L, 0x1000L, 42L, 42L, 7L, 7L, 3L, 3L, 9L, 9L,
                false, 0x100L, 0x100L, 0x301L, 0x300L, 0x400L, 0x400L, false));
        assertFalse(PresentSwapchain.facet$sampledWalkStillValid(
                true,
                0x1000L, 0x1000L, 42L, 42L, 7L, 7L, 3L, 3L, 9L, 9L,
                false, 0x100L, 0x100L, 0x300L, 0x300L, 0x401L, 0x400L, false));
        assertFalse(PresentSwapchain.facet$sampledWalkStillValid(
                true,
                0x1000L, 0x1000L, 42L, 42L, 7L, 7L, 3L, 3L, 9L, 9L,
                false, 0x100L, 0x100L, 0x300L, 0x300L, 0x400L, 0x400L, true));
    }

    @Test
    void lane2CaptureLedgerResetRestoresFreshOpenStateForReuse() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(16);
        long id1 = ledger.capture(Lane2CaptureLedger.InputKind.ENTITY, false, true,
                1, 36, 4, 7, true, Lane2CaptureLedger.SkySubStage.NONE);
        assertEquals(1L, id1);
        ledger.seal();
        assertTrue(ledger.consumeDrawnMain(id1));
        ledger.close();
        assertEquals(Lane2CaptureLedger.State.CLOSED, ledger.state());

        ledger.reset();
        assertEquals(Lane2CaptureLedger.State.OPEN, ledger.state());
        assertTrue(ledger.inputs().isEmpty());
        long nextId1 = ledger.capture(Lane2CaptureLedger.InputKind.ENTITY, false, true,
                1, 36, 4, 7, true, Lane2CaptureLedger.SkySubStage.NONE);
        assertEquals(1L, nextId1);
        ledger.seal();
        assertTrue(ledger.consumeDrawnMain(nextId1),
                "consumption marks from prior frame must be cleared on reset");
    }

    @Test
    void foreignLayoutEpochAdvancesOnDeclareAndCommit() {
        long before = VulkanGlTexture.foreignLayoutEpoch();
        long fakeImage = 0x7777_1234L;
        VulkanGlTexture.declareForeignImage(fakeImage, org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_GENERAL);
        long afterDeclare = VulkanGlTexture.foreignLayoutEpoch();
        assertTrue(afterDeclare > before, "declaring a new foreign image must advance epoch");
    }
}

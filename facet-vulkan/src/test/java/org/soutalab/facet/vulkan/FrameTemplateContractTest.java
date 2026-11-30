package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the frame template machinery of plan section 2.2 as seated on
 * {@link FrameCoordinator} by S3-b, with the head pick and promotion as the Q-B
 * ruling (OPUS-PACK-RUNTIME-RULING-2026-11-29) reseats them: the frame head always
 * picks the fixed four stages - a pack frame cannot be known at the head, because
 * the pack recording has not happened yet - and the pack template is reached only
 * by promotion, at the moment a pack recording has succeeded with its final stage
 * not skipped. A mod FBO request alone never switches the template. The window the
 * promotion opens, its clear gate and its counters are pinned here too; the seats
 * that consult them are pinned by {@code PackWindowWiringCensusTest}.
 */
class FrameTemplateContractTest {

    @Test
    void templatePickIsAlwaysTheFixedTemplate() {
        assertEquals(FrameCoordinator.FrameTemplate.FIXED_FOUR_STAGE,
                FrameCoordinator.selectTemplate(false));
        // A mod custom FBO is absorbed inside the fixed template's main stage.
        assertEquals(FrameCoordinator.FrameTemplate.FIXED_FOUR_STAGE,
                FrameCoordinator.selectTemplate(true));
    }

    @Test
    void stageRecordIsPerFrame() {
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        coordinator.pickFrameTemplate(true);
        assertEquals(FrameCoordinator.FrameTemplate.FIXED_FOUR_STAGE, coordinator.frameTemplate());
        assertTrue(coordinator.frameModFboRequested());
        for (FrameCoordinator.Stage stage : FrameCoordinator.Stage.values()) {
            assertFalse(coordinator.stageEntered(stage), "no stage entered yet: " + stage);
        }
        coordinator.markStage(FrameCoordinator.Stage.UPLOAD);
        coordinator.markStage(FrameCoordinator.Stage.MAIN_RENDER);
        coordinator.markStage(FrameCoordinator.Stage.MAIN_RENDER);
        assertTrue(coordinator.stageEntered(FrameCoordinator.Stage.UPLOAD));
        assertTrue(coordinator.stageEntered(FrameCoordinator.Stage.MAIN_RENDER));
        assertFalse(coordinator.stageEntered(FrameCoordinator.Stage.HIZ_BUILD));
        assertEquals("template=FIXED_FOUR_STAGE UPLOAD MAIN_RENDER", coordinator.stageSummary());

        // The next frame's record starts clean - and its head pick is the fixed
        // template again: a pack frame is promoted mid-frame, never picked here.
        coordinator.pickFrameTemplate(false);
        assertEquals(FrameCoordinator.FrameTemplate.FIXED_FOUR_STAGE, coordinator.frameTemplate());
        assertFalse(coordinator.frameModFboRequested());
        assertFalse(coordinator.stageEntered(FrameCoordinator.Stage.UPLOAD));
    }

    /** A coordinator whose current frame is recording, as a live frame's is. */
    private static FrameCoordinator recordingCoordinator(long frameId) {
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        coordinator.frameId = frameId;
        coordinator.commandState = new VulkanCommandBufferState(1L);
        coordinator.commandState.begin();
        return coordinator;
    }

    @Test
    void promotionOpensTheWindowAndCountsTheFrame() {
        FrameCoordinator coordinator = recordingCoordinator(42L);
        assertTrue(coordinator.promoteToPackTemplate(42L));
        assertEquals(FrameCoordinator.FrameTemplate.PACK_EXECUTOR, coordinator.frameTemplate());
        assertTrue(coordinator.packWindowOpen());
        assertEquals(1L, coordinator.packTemplateFrames());
        assertEquals(0L, coordinator.packPromotionMismatch());
    }

    @Test
    void promotionIsRefusedForAnotherFrame() {
        FrameCoordinator coordinator = recordingCoordinator(42L);
        assertFalse(coordinator.promoteToPackTemplate(43L));
        assertEquals(FrameCoordinator.FrameTemplate.FIXED_FOUR_STAGE, coordinator.frameTemplate());
        assertFalse(coordinator.packWindowOpen());
        assertEquals(0L, coordinator.packTemplateFrames());
        assertEquals(1L, coordinator.packPromotionMismatch());
    }

    @Test
    void promotionIsRefusedWhenTheFrameBufferIsNotRecording() {
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        coordinator.frameId = 42L;
        coordinator.commandState = new VulkanCommandBufferState(1L);
        assertFalse(coordinator.promoteToPackTemplate(42L),
                "no recording frame buffer: the promotion precondition fails");
        assertFalse(coordinator.packWindowOpen());
        assertEquals(1L, coordinator.packPromotionMismatch());
    }

    @Test
    void anUnpromotedFrameStaysFixedAndWindowless() {
        // The failed-frame rule of the ruling: a frame nobody promotes - because its
        // pack recording failed or its final was skipped - is drawn as vanilla.
        FrameCoordinator coordinator = recordingCoordinator(7L);
        assertEquals(FrameCoordinator.FrameTemplate.FIXED_FOUR_STAGE, coordinator.frameTemplate());
        assertFalse(coordinator.packWindowOpen());
        assertEquals(0L, coordinator.packTemplateFrames());
    }

    @Test
    void windowClosesAndTheNextHeadPickResetsIt() {
        FrameCoordinator coordinator = recordingCoordinator(42L);
        assertTrue(coordinator.promoteToPackTemplate(42L));
        coordinator.closePackWindow();
        assertFalse(coordinator.packWindowOpen());
        // The template stays promoted for the rest of the frame (the post-final gate
        // below reads it); the next frame's head pick is what resets both.
        assertEquals(FrameCoordinator.FrameTemplate.PACK_EXECUTOR, coordinator.frameTemplate());
        coordinator.pickFrameTemplate(false);
        assertEquals(FrameCoordinator.FrameTemplate.FIXED_FOUR_STAGE, coordinator.frameTemplate());
        assertFalse(coordinator.packWindowOpen());
    }

    @Test
    void clearGateSuppressesInTheWindowAndCountsPostFinalColourClears() {
        FrameCoordinator coordinator = recordingCoordinator(42L);
        // No pack frame involved: every clear proceeds, nothing is counted.
        assertEquals(FrameCoordinator.PackClearGate.PROCEED, coordinator.facet$packClearGate(true));
        assertEquals(FrameCoordinator.PackClearGate.PROCEED, coordinator.facet$packClearGate(false));

        assertTrue(coordinator.promoteToPackTemplate(42L));
        assertEquals(FrameCoordinator.PackClearGate.SUPPRESS, coordinator.facet$packClearGate(true));
        assertEquals(FrameCoordinator.PackClearGate.SUPPRESS, coordinator.facet$packClearGate(false));
        assertEquals(2L, coordinator.packWindowSuppressedClear());

        coordinator.closePackWindow();
        // After the final, a colour clear is the defect the gate fails on: it is
        // counted and suppressed, so the presented final survives; a depth-only
        // clear is not counted (the ruling names colour clears).
        assertEquals(FrameCoordinator.PackClearGate.SUPPRESS, coordinator.facet$packClearGate(true));
        assertEquals(1L, coordinator.packPostFinalClears());
        assertEquals(FrameCoordinator.PackClearGate.PROCEED, coordinator.facet$packClearGate(false));
        assertEquals(1L, coordinator.packPostFinalClears());
    }

    @Test
    void suppressionCountersAccumulate() {
        FrameCoordinator coordinator = recordingCoordinator(42L);
        assertTrue(coordinator.promoteToPackTemplate(42L));
        coordinator.notePackSuppressedTerrain();
        coordinator.notePackSuppressedTerrain();
        coordinator.notePackSuppressedLane2(5L);
        coordinator.notePackSuppressedLane2(3L);
        coordinator.notePackLane3Overlay();
        assertEquals(2L, coordinator.packWindowSuppressedTerrain());
        assertEquals(8L, coordinator.packWindowSuppressedLane2());
        assertEquals(1L, coordinator.packWindowLane3Overlays());
    }

    @Test
    void staticGateReadsTheLiveCoordinator() {
        FrameCoordinator coordinator = recordingCoordinator(42L);
        assertFalse(FrameCoordinator.packWindowOpenAny());
        assertEquals(FrameCoordinator.PackClearGate.PROCEED, FrameCoordinator.packClearGateAny(true));
        assertTrue(coordinator.promoteToPackTemplate(42L));
        assertTrue(FrameCoordinator.packWindowOpenAny());
        assertEquals(FrameCoordinator.PackClearGate.SUPPRESS, FrameCoordinator.packClearGateAny(true));
        FrameCoordinator.notePackLane3OverlayAny();
        assertEquals(1L, coordinator.packWindowLane3Overlays());
    }
}

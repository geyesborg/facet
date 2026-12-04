package org.soutalab.facet.vulkan.hud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for {@link HudCacheRuntime}: the OFF guarantee, the measured cycle drive the forge
 * controller performs, and the invalidation census. Device-free: the scheduler seat is bound
 * through the test hook, so no target is ever created and allocatedBytes must read 0 throughout.
 */
class HudCacheRuntimeContractTest {

    @BeforeEach
    void setUp() {
        HudCacheRuntime.resetForTest();
        HudCacheRuntime.bindForTest(new HudScheduler(1_000L, 10_000L, 4));
    }

    @AfterEach
    void tearDown() {
        HudCacheRuntime.resetForTest();
    }

    @Test
    void disabledRuntimeIsFullyInert() {
        assertNull(HudCacheRuntime.onFrameHead(854, 480, 12));
        HudCacheRuntime.onFrameEnd(5_000L);
        HudCacheRuntime.Snapshot snapshot = HudCacheRuntime.snapshot();
        assertFalse(snapshot.enabled());
        assertEquals(0L, snapshot.allocatedBytes());
        assertEquals(0L, snapshot.cyclesCompleted());
        assertEquals(0L, snapshot.framesHeaded());
        assertFalse(HudCacheRuntime.presentable());
    }

    @Test
    void enabledCyclesFlipOnlyAtCycleEnd() {
        HudCacheRuntime.configure(true, 20);
        // 2000 groups at the scheduler's 1us fallback cost against the runtime's 1.5ms budget:
        // the partition needs two passes, so the first pass end must not flip the faces.
        HudPassPartition.Range first = HudCacheRuntime.onFrameHead(854, 480, 2000);
        assertNotNull(first);
        int frontBefore = HudCacheRuntime.snapshot().frontFace();
        HudCacheRuntime.onFrameEnd(9_000L);
        assertEquals(0L, HudCacheRuntime.snapshot().cyclesCompleted(),
                "a multi-pass cycle must not flip before its last pass");
        HudPassPartition.Range second = HudCacheRuntime.onFrameHead(854, 480, 2000);
        assertNotNull(second);
        HudCacheRuntime.onFrameEnd(9_000L);
        HudCacheRuntime.Snapshot done = HudCacheRuntime.snapshot();
        assertTrue(done.cyclesCompleted() >= 1L, "cycle completes once its passes are filed");
        assertEquals(frontBefore == HudCacheTarget.FRONT ? HudCacheTarget.BACK : HudCacheTarget.FRONT,
                done.frontFace(), "the front face flips when the cycle completes");
    }

    @Test
    void invalidateRestartsAndIsCounted() {
        HudCacheRuntime.configure(true, 20);
        assertNotNull(HudCacheRuntime.onFrameHead(854, 480, 4));
        HudCacheRuntime.invalidate(HudCacheRuntime.Invalidation.VANILLA);
        HudCacheRuntime.Snapshot snapshot = HudCacheRuntime.snapshot();
        assertEquals(1L, snapshot.invalidations());
        assertEquals(HudScheduler.StartReason.INVALIDATED, snapshot.lastStartReason());
        // The next head starts a fresh cycle immediately (zero frames of delay).
        assertNotNull(HudCacheRuntime.onFrameHead(854, 480, 4));
    }

    @Test
    void refreshHzIsClampedToTheRulingRange() {
        HudCacheRuntime.configure(true, 500);
        assertEquals(60, HudCacheRuntime.snapshot().refreshHz());
        HudCacheRuntime.configure(true, 1);
        assertEquals(10, HudCacheRuntime.snapshot().refreshHz());
    }

    @Test
    void recorderFeedMovesTheHintAndClassCounters() {
        HudCacheRuntime.noteGuiFrameGroups(23);
        assertEquals(23, HudCacheRuntime.groupCountHint());
        HudCacheRuntime.noteGuiGroupClass(HudGroupClass.Category.OVER);
        HudCacheRuntime.noteGuiGroupClass(HudGroupClass.Category.DEPTH);
        assertEquals(2L, HudCacheRuntime.groupsClassified());
        assertEquals(1L, HudCacheRuntime.groupsCacheable());
        assertTrue(HudCacheRuntime.hudCacheLine().contains("groupsClassified=2"));
    }

    @Test
    void compositeGateStaysClosedUntilTheRecorderSeatExists() {
        assertFalse(HudCacheRuntime.compositeWired(),
                "the composite seat is not implemented; the skip gate must stay closed");
    }
}

package org.soutalab.facet.vulkan.gui;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Device-free contract tests for {@link GuiItemBakeCache} and {@link GuiItemBakeRuntime}
 * (issue #429, Polydium Candidate 1).
 */
class GuiItemBakeCacheContractTest {

    @AfterEach
    void resetRuntime() {
        GuiItemBakeRuntime.registerSeat(null);
        GuiItemBakeRuntime.setEnabledOverride(null);
    }

    @Test
    void staticItemHitsAfterCommitAndComputesValidAtlasUvs() {
        GuiItemBakeCache cache = new GuiItemBakeCache(4, 4);
        GuiItemBakeCache.LookupResult out = new GuiItemBakeCache.LookupResult();
        Object model = new Object();

        cache.lookup(model, -1, 0, 2, 100, 1L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.MISS_NEW_CELL, out.outcome);
        assertEquals(0, out.slotIndex);
        assertEquals(0.0f, out.u0);
        assertEquals(0.0f, out.v0);
        assertEquals(0.25f, out.u1);
        assertEquals(0.25f, out.v1);
        assertFalse(out.atlasCleared);

        // Before commitBaked, the cell must not present as a HIT.
        cache.lookup(model, -1, 0, 2, 100, 2L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.MISS_PHASE_REBAKE, out.outcome);
        assertEquals(0, out.slotIndex);

        cache.commitBaked(0);

        cache.lookup(model, -1, 0, 2, 100, 3L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.HIT, out.outcome);
        assertEquals(0, out.slotIndex);
        assertEquals(1, cache.snapshot().hits());
    }

    @Test
    void animationPhaseAdvanceRebakesSameSlotInPlaceWithoutLeakingCells() {
        GuiItemBakeCache cache = new GuiItemBakeCache(2, 2);
        GuiItemBakeCache.LookupResult out = new GuiItemBakeCache.LookupResult();
        Object animatedModel = new Object();

        cache.lookup(animatedModel, -1, 10, 2, 7, 1L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.MISS_NEW_CELL, out.outcome);
        int slot = out.slotIndex;
        cache.commitBaked(slot);

        // Same phase -> HIT.
        cache.lookup(animatedModel, -1, 10, 2, 7, 2L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.HIT, out.outcome);
        assertEquals(slot, out.slotIndex);

        // Animation phase advances -> MISS_PHASE_REBAKE reusing the exact same slot.
        cache.lookup(animatedModel, -1, 11, 2, 7, 3L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.MISS_PHASE_REBAKE, out.outcome);
        assertEquals(slot, out.slotIndex);
        assertEquals(10, out.previousAnimationPhase);
        assertEquals(11, out.currentAnimationPhase);
        assertEquals(1, cache.snapshot().activeEntries());
        assertEquals(0, cache.snapshot().evictions());
        cache.commitBaked(slot);

        // Holding at new phase -> HIT again.
        cache.lookup(animatedModel, -1, 11, 2, 7, 4L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.HIT, out.outcome);
        assertEquals(slot, out.slotIndex);
        assertEquals(1, cache.snapshot().phaseRebakes());
    }

    @Test
    void lruEvictionRecyclesEldestSlotAtCapacity() {
        GuiItemBakeCache cache = new GuiItemBakeCache(2, 1); // capacity 2
        GuiItemBakeCache.LookupResult out = new GuiItemBakeCache.LookupResult();
        Object m1 = new Object();
        Object m2 = new Object();
        Object m3 = new Object();

        cache.lookup(m1, -1, 0, 2, 1, 1L, out);
        int slot1 = out.slotIndex;
        cache.commitBaked(slot1);

        cache.lookup(m2, -1, 0, 2, 1, 2L, out);
        int slot2 = out.slotIndex;
        cache.commitBaked(slot2);
        assertNotEquals(slot1, slot2);

        // Touch m1 so m2 becomes least recently used.
        cache.lookup(m1, -1, 0, 2, 1, 3L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.HIT, out.outcome);

        // Insert m3 -> evicts m2 and recycles slot2.
        cache.lookup(m3, -1, 0, 2, 1, 4L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.MISS_NEW_CELL, out.outcome);
        assertEquals(slot2, out.slotIndex);
        assertEquals(1, cache.snapshot().evictions());
        assertEquals(2, cache.snapshot().activeEntries());
    }

    @Test
    void resourceReloadAndGuiScaleChangeInvalidateAllEntries() {
        GuiItemBakeCache cache = new GuiItemBakeCache(4, 4);
        GuiItemBakeCache.LookupResult out = new GuiItemBakeCache.LookupResult();
        Object model = new Object();

        cache.lookup(model, -1, 0, 2, 1, 1L, out);
        cache.commitBaked(out.slotIndex);

        // GUI scale change clears atlas and flags atlasCleared.
        cache.lookup(model, -1, 0, 3, 1, 2L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.MISS_NEW_CELL, out.outcome);
        assertTrue(out.atlasCleared);
        assertEquals(3, cache.activeGuiScale());
        cache.commitBaked(out.slotIndex);

        // Resource reload bumps resourceGeneration and clears entries.
        int genBefore = cache.resourceGeneration();
        cache.invalidateAll();
        assertEquals(genBefore + 1, cache.resourceGeneration());
        assertEquals(0, cache.snapshot().activeEntries());

        cache.lookup(model, -1, 0, 3, 1, 3L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.MISS_NEW_CELL, out.outcome);
    }

    @Test
    void abortBakeReleasesSlotAndPreventsStaleHit() {
        GuiItemBakeCache cache = new GuiItemBakeCache(2, 1);
        GuiItemBakeCache.LookupResult out = new GuiItemBakeCache.LookupResult();
        Object model = new Object();

        cache.lookup(model, -1, 0, 2, 1, 1L, out);
        int slot = out.slotIndex;
        cache.abortBake(slot);
        assertEquals(0, cache.snapshot().activeEntries());

        cache.lookup(model, -1, 0, 2, 1, 2L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.MISS_NEW_CELL, out.outcome);
        assertEquals(slot, out.slotIndex);
    }

    @Test
    void runtimeDefaultsOffWithZeroAllocationAndGatesOnSeatWiring() {
        assertFalse(GuiItemBakeRuntime.isEnabled());
        assertFalse(GuiItemBakeRuntime.isActive());
        assertNull(GuiItemBakeRuntime.cacheOrNull());
        assertNull(GuiItemBakeRuntime.snapshotOrNull());

        GuiItemBakeRuntime.setEnabledOverride(Boolean.TRUE);
        assertTrue(GuiItemBakeRuntime.isEnabled());
        // Still inactive until a BakeSeat is wired.
        assertFalse(GuiItemBakeRuntime.isActive());
        assertNotNull(GuiItemBakeRuntime.cacheOrNull());

        final boolean[] cleared = { false };
        GuiItemBakeRuntime.registerSeat(new GuiItemBakeRuntime.BakeSeat() {
            @Override public boolean canBake() { return true; }
            @Override public boolean beginBakeCell(int slotIndex, int cellPixels) { return true; }
            @Override public void endBakeCell(int slotIndex) { }
            @Override public void blitBakedCell(int slotIndex, float u0, float v0, float u1, float v1,
                                                int x, int y, int width, int height) { }
            @Override public void clearAtlas() { cleared[0] = true; }
        });
        assertTrue(GuiItemBakeRuntime.isSeatWired());
        assertTrue(GuiItemBakeRuntime.isActive());

        GuiItemBakeRuntime.setEnabledOverride(Boolean.FALSE);
        assertFalse(GuiItemBakeRuntime.isActive());
        assertTrue(cleared[0]);
        assertNull(GuiItemBakeRuntime.snapshotOrNull());
    }
}

package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.SectionDesc;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SectionVisibilityBakerYBoundsTest {

    private static WorldSectionSnapshot emptySnapshot() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        Arrays.fill(snap.skyLight(), (byte) 15);
        Arrays.fill(snap.blockLight(), (byte) 0);
        return snap;
    }

    @Test
    void flatSurfaceSectionBakesTightPaddedYBounds() {
        WorldSectionSnapshot snap = emptySnapshot();
        // Ground blocks only at y=0 and y=1
        snap.states()[WorldSectionSnapshot.index(8, 1, 8)] = 1; // y=0
        snap.states()[WorldSectionSnapshot.index(8, 2, 8)] = 1; // y=1
        long[][] occl = new long[6][(WorldSectionSnapshot.VOLUME + 63) / 64];

        int flags = new SectionVisibilityBaker().bake(snap, occl);
        assertTrue((flags & SectionDesc.FLAG_Y_BOUNDS_BAKED) != 0);
        assertEquals(0, SectionDesc.tightMinY(flags));
        assertEquals(3, SectionDesc.tightMaxY(flags), "y=1 + 1-block pad -> exclusive upper bound 3");
    }

    @Test
    void midAirBlockBakesOneBlockPaddedYBand() {
        WorldSectionSnapshot snap = emptySnapshot();
        snap.states()[WorldSectionSnapshot.index(5, 11, 5)] = 1; // local y=10
        long[][] occl = new long[6][(WorldSectionSnapshot.VOLUME + 63) / 64];

        int flags = new SectionVisibilityBaker().bake(snap, occl);
        assertTrue((flags & SectionDesc.FLAG_Y_BOUNDS_BAKED) != 0);
        assertEquals(9, SectionDesc.tightMinY(flags));
        assertEquals(12, SectionDesc.tightMaxY(flags));
    }

    @Test
    void killSwitchSeamDisablesTightYBounds() {
        // The probe answer the class-init latch resolves: only an armed
        // facet.lane1.noTightYBounds probe leaves the bounds unbaked (the
        // full-height fallback itself is pinned by the empty-air case below).
        assertFalse(SectionVisibilityBaker.tightYBoundsEnabled(true));
        assertTrue(SectionVisibilityBaker.tightYBoundsEnabled(false));
    }

    @Test
    void killSwitchAnswerIsLatchedOnceNotReReadPerSectionBake() throws Exception {
        // #1822 seat 40: bake() runs per section mesh on the worker
        // threads, so the launch-time kill switch must resolve once into
        // a static-final latch instead of a synchronized
        // System.getProperty lookup plus token lookup and parse per
        // non-empty section. Structural pin (the seat is bake()): the
        // latch exists, is static final, and holds the default (probe
        // unset in this JVM) enabled answer the bake cases above rely on.
        java.lang.reflect.Field latch =
                SectionVisibilityBaker.class.getDeclaredField("TIGHT_Y_BOUNDS_ENABLED");
        int modifiers = latch.getModifiers();
        assertTrue(java.lang.reflect.Modifier.isStatic(modifiers),
                "TIGHT_Y_BOUNDS_ENABLED must be static");
        assertTrue(java.lang.reflect.Modifier.isFinal(modifiers),
                "TIGHT_Y_BOUNDS_ENABLED must be final");
        latch.setAccessible(true);
        assertTrue(latch.getBoolean(null),
                "with the probe unset the latch must leave tight Y bounds enabled");
    }

    @Test
    void emptyAirSectionFallsBackConservativelyToFullHeight() {
        WorldSectionSnapshot snap = emptySnapshot();
        long[][] occl = new long[6][(WorldSectionSnapshot.VOLUME + 63) / 64];

        int flags = new SectionVisibilityBaker().bake(snap, occl);
        assertFalse((flags & SectionDesc.FLAG_Y_BOUNDS_BAKED) != 0);
        assertEquals(0, SectionDesc.tightMinY(flags));
        assertEquals(16, SectionDesc.tightMaxY(flags));
    }
}

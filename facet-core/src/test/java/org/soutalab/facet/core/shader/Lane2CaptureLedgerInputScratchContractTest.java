package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Contract for the Lane 2 capture ledger's input slot pool (#1822 next77):
 * the production {@code capture} path is executed directly. Within one frame
 * every capture position holds a distinct slot (the frame's inputs are
 * simultaneously live in the ledger's list); after {@code reset()} the next
 * frame re-arms the same slots instead of allocating, with every component
 * overwritten; and a standalone instance keeps the former record's value
 * equality against a pooled slot carrying the same facts.
 */
class Lane2CaptureLedgerInputScratchContractTest {

    @Test
    void slotsAreDistinctWithinAFrameAndReusedAcrossFrames() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(4);
        ledger.capture(Lane2CaptureLedger.InputKind.SKY, false, false, 7, 676, 7, 0, false,
                Lane2CaptureLedger.SkySubStage.NONE);
        ledger.capture(Lane2CaptureLedger.InputKind.ENTITY, true, true, 4, 24, 7, 9, true,
                Lane2CaptureLedger.SkySubStage.NONE, true);
        var first = ledger.inputs();
        assertEquals(2, first.size());
        assertNotSame(first.get(0), first.get(1));
        Lane2CaptureLedger.Input firstSky = first.get(0);
        Lane2CaptureLedger.Input firstEntity = first.get(1);
        assertEquals("gbuffers_skybasic", firstSky.programName());
        assertEquals(Lane2CaptureLedger.Window.SHADOW, firstEntity.window());
        assertTrue(firstEntity.castsShadow());

        ledger.reset();
        assertEquals(0, ledger.inputs().size());

        // Different facts at both positions: every component must be re-armed.
        ledger.capture(Lane2CaptureLedger.InputKind.PARTICLE, true, true, 5, 4, 7, 3, true,
                Lane2CaptureLedger.SkySubStage.NONE);
        ledger.capture(Lane2CaptureLedger.InputKind.SKY, false, true, 6, 24, 7, 0, false,
                Lane2CaptureLedger.SkySubStage.SUN);
        var second = ledger.inputs();
        assertSame(firstSky, second.get(0));
        assertSame(firstEntity, second.get(1));
        assertEquals(1L, second.get(0).id());
        assertEquals(Lane2CaptureLedger.InputKind.PARTICLE, second.get(0).kind());
        assertEquals("gbuffers_particles_translucent", second.get(0).programName());
        assertEquals(Lane2CaptureLedger.Window.TRANSLUCENT_TAIL, second.get(0).window());
        assertEquals(2L, second.get(1).id());
        assertEquals("gbuffers_skytextured", second.get(1).programName());
        assertEquals(Lane2CaptureLedger.SkySubStage.SUN, second.get(1).skySubStage());
        // The shadowOnly flag of the first frame's second slot must not leak.
        assertEquals(Lane2CaptureLedger.Window.SKY, second.get(1).window());
    }

    @Test
    void standaloneInstanceKeepsValueEqualityWithAPooledSlot() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(4);
        ledger.capture(Lane2CaptureLedger.InputKind.WATER, true, false, 2, 12, 7, 5, false,
                Lane2CaptureLedger.SkySubStage.NONE);
        Lane2CaptureLedger.Input pooled = ledger.inputs().get(0);
        Lane2CaptureLedger.Input standalone = new Lane2CaptureLedger.Input(
                1L, Lane2CaptureLedger.InputKind.WATER, true, false, 2, 12, 7, 5, false,
                Lane2CaptureLedger.SkySubStage.NONE, false);
        assertEquals(standalone, pooled);
        assertEquals(standalone.hashCode(), pooled.hashCode());
        assertEquals("shadow_water", pooled.shadowProgramName());
    }

    @Test
    void countersStillAggregateOverPooledSlots() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(4);
        ledger.capture(Lane2CaptureLedger.InputKind.SKY, false, false, 7, 676, 7, 0, false,
                Lane2CaptureLedger.SkySubStage.NONE);
        ledger.capture(Lane2CaptureLedger.InputKind.SKY, false, true, 6, 24, 7, 0, false,
                Lane2CaptureLedger.SkySubStage.SUN);
        Lane2CaptureLedger.Counters counters = ledger.counters();
        assertEquals(2L, counters.captured());
        assertEquals(2L, counters.capturedByKind().get(Lane2CaptureLedger.InputKind.SKY));
        assertEquals(1L, counters.capturedByProgram().get("gbuffers_skybasic"));
        assertEquals(1L, counters.capturedByProgram().get("gbuffers_skytextured"));
    }
}

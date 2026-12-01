package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;
import org.soutalab.facet.core.shader.PackVertexRepack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The capture session's contract (Sol ruling, SOL-LANE2WINDOWS-RULING-2026-11-29,
 * acceptance 1 and 2 at the level a unit test can hold): input ids are sequential
 * and preserve their payloads, a sealed session refuses further captures, the
 * windows' consumption is exactly-once per view with duplicates counted rather
 * than drawn twice, and the shadow view's consumption is independent of the main
 * view's - the shape the fault-injection acceptance reads: a frame whose recording
 * fails settles with every input still accounted for, none promoted, none lost.
 */
class Lane2CaptureSessionTest {

    private static Lane2CaptureSession.Payload payload(int formatId, int vertices) {
        var layout = org.soutalab.facet.core.shader.GlVertexLayout.layout(formatId);
        int stride = layout == null ? 0 : layout.strideBytes();
        return new Lane2CaptureSession.Payload(new byte[vertices * stride], formatId, 7,
                new float[16], new float[16], 0L, 0L, 0, PackVertexRepack.DrawConstants.NONE,
                false, -1);
    }

    @Test
    void captureAssignsSequentialIdsAndKeepsPayloads() {
        Lane2CaptureSession session = new Lane2CaptureSession(42L);
        var sky = payload(7, 4);
        var entity = payload(1, 8);
        long skyId = session.capture(Lane2CaptureLedger.InputKind.SKY, false, true, 0, false, Lane2CaptureLedger.SkySubStage.NONE, sky);
        long entityId = session.capture(Lane2CaptureLedger.InputKind.ENTITY, false, false, 0, false, Lane2CaptureLedger.SkySubStage.NONE, entity);
        assertEquals(1L, skyId);
        assertEquals(2L, entityId);
        assertSame(sky, session.payload(skyId));
        assertSame(entity, session.payload(entityId));
        assertEquals(42L, session.frameId());
        assertEquals(2L, session.ledger().counters().captured());
    }

    @Test
    void payloadCarriesTheRenderedItemIdAndDefaultsToNone() {
        // The full form carries the id captured inside the rendered-item
        // bracket; the convenience form (model replay, tests) reads -1,
        // "no item being rendered", exactly as an empty bracket does.
        var layout = org.soutalab.facet.core.shader.GlVertexLayout.layout(1);
        int stride = layout == null ? 0 : layout.strideBytes();
        var bracketed = new Lane2CaptureSession.Payload(new byte[4 * stride], 1, 7,
                new float[16], new float[16], 0L, 0L, 0,
                PackVertexRepack.DrawConstants.NONE, false, 1234);
        assertEquals(1234, bracketed.renderedItemId());
        assertEquals(-1, payload(1, 4).renderedItemId(),
                "a payload captured outside the item bracket must read -1");
    }

    @Test
    void sealedSessionRefusesFurtherCaptures() {
        Lane2CaptureSession session = new Lane2CaptureSession(1L);
        session.capture(Lane2CaptureLedger.InputKind.ENTITY, false, false, 0, false, Lane2CaptureLedger.SkySubStage.NONE, payload(1, 4));
        session.seal();
        assertTrue(session.sealed());
        assertEquals(-1L, session.capture(
                Lane2CaptureLedger.InputKind.ENTITY, false, false, 0, false, Lane2CaptureLedger.SkySubStage.NONE, payload(1, 4)));
        assertEquals(1L, session.ledger().counters().captureAfterSeal());
        assertEquals(1L, session.ledger().counters().captured());
    }

    @Test
    void mainWindowsConsumeEachInputExactlyOnce() {
        Lane2CaptureSession session = new Lane2CaptureSession(7L);
        session.capture(Lane2CaptureLedger.InputKind.SKY, false, false, 0, false, Lane2CaptureLedger.SkySubStage.NONE, payload(7, 4));
        session.capture(Lane2CaptureLedger.InputKind.ENTITY, false, false, 0, false, Lane2CaptureLedger.SkySubStage.NONE, payload(1, 4));
        session.capture(Lane2CaptureLedger.InputKind.PARTICLE, true, false, 0, false, Lane2CaptureLedger.SkySubStage.NONE, payload(5, 4));
        session.capture(Lane2CaptureLedger.InputKind.OTHER, false, false, 0, false, Lane2CaptureLedger.SkySubStage.NONE, payload(1, 4));
        session.seal();
        Lane2CaptureLedger ledger = session.ledger();
        // The windows' own iteration shape: sky, opaque entities, then the tail.
        for (Lane2CaptureLedger.Input input : ledger.inputs()) {
            if (input.window() == Lane2CaptureLedger.Window.SKY) {
                assertTrue(ledger.consumeDrawnMain(input.id()));
            }
        }
        for (Lane2CaptureLedger.Input input : ledger.inputs()) {
            if (input.window() == Lane2CaptureLedger.Window.ENTITIES && !input.translucent()) {
                if (input.programName() == null) {
                    assertTrue(ledger.consumeSkippedMain(input.id(),
                            Lane2CaptureLedger.SkipReason.UNCLASSIFIED));
                } else {
                    assertTrue(ledger.consumeDrawnMain(input.id()));
                }
            }
        }
        for (Lane2CaptureLedger.Input input : ledger.inputs()) {
            if (input.window() == Lane2CaptureLedger.Window.TRANSLUCENT_TAIL) {
                assertTrue(ledger.consumeDrawnMain(input.id()));
            }
        }
        var counters = ledger.counters();
        assertEquals(0L, counters.unconsumedMain());
        assertEquals(3L, counters.drawnMain());
        // A second consumption of any input is refused and counted, never drawn twice.
        assertFalse(ledger.consumeDrawnMain(1L));
        assertEquals(1L, ledger.counters().duplicateConsume());
    }

    @Test
    void shadowConsumptionIsIndependentOfTheMainView() {
        Lane2CaptureSession session = new Lane2CaptureSession(9L);
        long id = session.capture(Lane2CaptureLedger.InputKind.ENTITY, false, false, 0, false, Lane2CaptureLedger.SkySubStage.NONE, payload(1, 4));
        session.capture(Lane2CaptureLedger.InputKind.SKY, false, false, 0, false, Lane2CaptureLedger.SkySubStage.NONE, payload(7, 4));
        session.seal();
        Lane2CaptureLedger ledger = session.ledger();
        assertTrue(ledger.consumeDrawnShadow(id));
        assertTrue(ledger.consumeDrawnMain(id));
        var counters = ledger.counters();
        assertEquals(1L, counters.drawnShadow());
        assertEquals(1L, counters.drawnMain());
        // The sky input casts nothing: it is not a shadow candidate by kind.
        assertFalse(ledger.inputs().get(1).castsShadow());
    }

    @Test
    void consumptionBeforeSealIsRefusedAndCounted() {
        Lane2CaptureSession session = new Lane2CaptureSession(3L);
        long id = session.capture(Lane2CaptureLedger.InputKind.ENTITY, false, false, 0, false, Lane2CaptureLedger.SkySubStage.NONE, payload(1, 4));
        assertFalse(session.ledger().consumeDrawnMain(id));
        assertEquals(1L, session.ledger().counters().consumeBeforeSeal());
        session.seal();
        assertTrue(session.ledger().consumeDrawnMain(id));
    }

    @Test
    void shadowGatherCensusIsSeparateFromCapturedInputs() {
        Lane2CaptureSession session = new Lane2CaptureSession(5L);
        session.noteShadowGatheredBlockEntities(12);
        session.noteShadowGatheredBlockEntities(3);
        assertEquals(15L, session.shadowGatheredBlockEntities());
        assertEquals(0L, session.ledger().counters().captured());
    }

    @Test
    void shadowBlockEntityCastersDrawnIsTheGatherPairsDrawnHalf() {
        // Diagnosis T1-1 (1f): the gather census alone only proved the shadow
        // block entities were counted; the drawn half of the pair is kept
        // beside it, separately from the ledger's own draw counts.
        Lane2CaptureSession session = new Lane2CaptureSession(7L);
        session.noteShadowGatheredBlockEntities(4);
        session.noteShadowBlockEntityCasterDrawn();
        session.noteShadowBlockEntityCasterDrawn();
        assertEquals(4L, session.shadowGatheredBlockEntities());
        assertEquals(2L, session.shadowBlockEntityCastersDrawn());
        assertEquals(0L, session.ledger().counters().drawnShadow());
    }
}

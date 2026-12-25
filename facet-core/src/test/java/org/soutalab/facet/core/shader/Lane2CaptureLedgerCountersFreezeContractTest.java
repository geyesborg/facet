package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.Lane2CaptureLedger.Counters;
import org.soutalab.facet.core.shader.Lane2CaptureLedger.InputKind;
import org.soutalab.facet.core.shader.Lane2CaptureLedger.SkipReason;
import org.soutalab.facet.core.shader.Lane2CaptureLedger.SkySubStage;

/**
 * A Counters snapshot is frozen at construction. counters() already handed
 * over fresh wrapped maps, but the record retained whatever a direct caller
 * passed: mutating the producer's maps after the snapshot moved the held
 * counters, and the accessors handed those same mutable tables back out, so
 * a holder could rewrite the numbers the verification summary prints. The
 * freeze preserves the producer's iteration order (EnumMap ordinal order for
 * the kind/sub-stage/reason tables, first-seen order for programs), which
 * the summary's printed reading depends on.
 */
class Lane2CaptureLedgerCountersFreezeContractTest {

    private static Counters counters(
            Map<InputKind, Long> byKind,
            Map<String, Long> byProgram,
            Map<SkySubStage, Long> bySkySubStage,
            Map<SkipReason, Long> skippedMain,
            Map<SkipReason, Long> skippedShadow) {
        // capturedMain 10, drawnMain 3, skippedMain total 2 -> unconsumedMain 5;
        // shadowEligible 4, drawnShadow 1, skippedShadow total 1 -> unconsumedShadow 2.
        return new Counters(12, byKind, byProgram, bySkySubStage,
                3, 1, skippedMain, skippedShadow,
                0, 0, 0, 0, 10, 2, 4);
    }

    @Test
    void producerMutationAfterConstructionDoesNotMoveTheSnapshot() {
        Map<InputKind, Long> byKind = new LinkedHashMap<>();
        byKind.put(InputKind.SKY, 2L);
        byKind.put(InputKind.ENTITY, 10L);
        Map<String, Long> byProgram = new LinkedHashMap<>();
        byProgram.put("gbuffers_skybasic", 2L);
        byProgram.put("gbuffers_entities", 10L);
        Map<SkySubStage, Long> bySkySubStage = new LinkedHashMap<>();
        bySkySubStage.put(SkySubStage.NONE, 2L);
        Map<SkipReason, Long> skippedMain = new LinkedHashMap<>();
        skippedMain.put(SkipReason.NO_PROGRAM, 2L);
        Map<SkipReason, Long> skippedShadow = new LinkedHashMap<>();
        skippedShadow.put(SkipReason.UNCLASSIFIED, 1L);

        Counters counters = counters(byKind, byProgram, bySkySubStage, skippedMain, skippedShadow);

        byKind.put(InputKind.SKY, 99L);
        byKind.put(InputKind.HAND, 1L);
        byProgram.clear();
        bySkySubStage.remove(SkySubStage.NONE);
        skippedMain.put(SkipReason.NO_PROGRAM, 50L);
        skippedShadow.clear();

        assertEquals(Map.of(InputKind.SKY, 2L, InputKind.ENTITY, 10L), counters.capturedByKind());
        assertEquals(List.of(InputKind.SKY, InputKind.ENTITY),
                List.copyOf(counters.capturedByKind().keySet()));
        assertEquals(List.of("gbuffers_skybasic", "gbuffers_entities"),
                List.copyOf(counters.capturedByProgram().keySet()));
        assertEquals(Map.of(SkySubStage.NONE, 2L), counters.capturedBySkySubStage());
        assertEquals(Map.of(SkipReason.NO_PROGRAM, 2L), counters.skippedMain());
        assertEquals(Map.of(SkipReason.UNCLASSIFIED, 1L), counters.skippedShadow());
        assertEquals(5L, counters.unconsumedMain());
        assertEquals(2L, counters.unconsumedShadow());
    }

    @Test
    void accessorsHandOutUnmodifiableTables() {
        Counters counters = counters(
                new LinkedHashMap<>(Map.of(InputKind.ENTITY, 1L)),
                new LinkedHashMap<>(Map.of("gbuffers_entities", 1L)),
                new LinkedHashMap<>(Map.of(SkySubStage.SUN, 1L)),
                new LinkedHashMap<>(Map.of(SkipReason.NO_PROGRAM, 2L)),
                new LinkedHashMap<>(Map.of(SkipReason.UNCLASSIFIED, 1L)));

        assertThrows(UnsupportedOperationException.class,
                () -> counters.capturedByKind().put(InputKind.SKY, 1L));
        assertThrows(UnsupportedOperationException.class,
                () -> counters.capturedByProgram().remove("gbuffers_entities"));
        assertThrows(UnsupportedOperationException.class,
                () -> counters.capturedBySkySubStage().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> counters.skippedMain().put(SkipReason.NO_PROGRAM, 99L));
        assertThrows(UnsupportedOperationException.class,
                () -> counters.skippedShadow().remove(SkipReason.UNCLASSIFIED));
    }

    @Test
    void emptyTablesStayEmptyAndUnmodifiable() {
        Counters counters = counters(
                new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>(),
                new LinkedHashMap<>(), new LinkedHashMap<>());

        assertTrue(counters.capturedByKind().isEmpty());
        assertTrue(counters.capturedByProgram().isEmpty());
        assertTrue(counters.capturedBySkySubStage().isEmpty());
        assertTrue(counters.skippedMain().isEmpty());
        assertTrue(counters.skippedShadow().isEmpty());
        assertThrows(UnsupportedOperationException.class,
                () -> counters.capturedByKind().put(InputKind.SKY, 1L));
        assertThrows(UnsupportedOperationException.class,
                () -> counters.skippedMain().put(SkipReason.NO_PROGRAM, 1L));
    }
}

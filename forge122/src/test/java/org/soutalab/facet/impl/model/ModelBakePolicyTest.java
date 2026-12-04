package org.soutalab.facet.impl.model;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #429 section 6 conditions, pinned as a matrix: neither the parallel bake (6b) nor the quad
 * dedup (6c) may be permitted by a wish alone - each needs its measurement condition, and a
 * missing measurement is a zero share/rate, so the answer stays false ("no census, no feature").
 */
class ModelBakePolicyTest {

    /**
     * The gates read the one consolidated probe switch ({@code -Dfacet.debug.probes}) through
     * {@code FacetDebugFlags.probeBool}, so no new direct {@code -Dfacet.*} property exists and
     * the whole matrix is driven from this single property.
     */
    private static final String PROBES = "facet.debug.probes";

    @AfterEach
    void clearFlags() {
        System.clearProperty(PROBES);
    }

    private static void set(String flag, boolean value) {
        java.util.List<String> tokens = new java.util.ArrayList<>();
        String current = System.getProperty(PROBES);
        if (current != null) {
            for (String token : current.split(",")) {
                if (!token.isBlank() && !token.startsWith(flag + "=")) {
                    tokens.add(token.trim());
                }
            }
        }
        tokens.add(flag + "=" + value);
        System.setProperty(PROBES, String.join(",", tokens));
    }

    @Test
    void defaultStatePermitsNothing() {
        assertFalse(ModelBakePolicy.parallelBakePermitted(900_000_000L, 1_000_000_000L),
                "no flags: the parallel bake stays off even when the measurement would allow it");
        assertFalse(ModelBakePolicy.quadDedupPermitted(1_000L, 500L),
                "no flags: the dedup stays off even when the census would allow it");
    }

    @Test
    void optInAloneIsNotEnough() {
        set("modelParallelBake", true);
        set("modelQuadDedup", true);
        assertFalse(ModelBakePolicy.parallelBakePermitted(900_000_000L, 1_000_000_000L),
                "wanting it is not the measurement");
        assertFalse(ModelBakePolicy.quadDedupPermitted(1_000L, 500L),
                "wanting it is not the census");
    }

    @Test
    void declarationWithoutADominantMeasurementIsRefused() {
        set("modelParallelBake", true);
        set("modelBakeDominanceConfirmed", true);
        assertFalse(ModelBakePolicy.parallelBakePermitted(0L, 0L),
                "no measurement at all: zero share, refused");
        assertFalse(ModelBakePolicy.parallelBakePermitted(100_000_000L, 1_000_000_000L),
                "a 10 % bake phase is not dominance");
    }

    @Test
    void theEntryMeasurementAndTheDeclarationPermitTheParallelBake() {
        set("modelParallelBake", true);
        set("modelBakeDominanceConfirmed", true);
        assertTrue(ModelBakePolicy.parallelBakePermitted(300_000_000L, 1_000_000_000L),
                "a 30 % bake phase, opted in and confirmed, is permitted");
        assertFalse(ModelBakePolicy.parallelBakePermitted(240_000_000L, 1_000_000_000L),
                "below the 25 % threshold the answer is still no");
    }

    @Test
    void theQuadCensusAndTheDeclarationPermitTheDedup() {
        set("modelQuadDedup", true);
        set("modelQuadCensusConfirmed", true);
        assertTrue(ModelBakePolicy.quadDedupPermitted(1_000L, 50L),
                "5 % duplicates justify the dedup");
        assertFalse(ModelBakePolicy.quadDedupPermitted(1_000L, 49L),
                "below 5 % the entry is dropped rather than implemented (#429 section 6c)");
        assertFalse(ModelBakePolicy.quadDedupPermitted(0L, 0L), "an empty pool proves nothing");
    }

    @Test
    void theCensusLineCarriesTheNumbersAndTheReasonItIsOff() {
        String off = ModelBakePolicy.censusLine(1_000L, 12L, 100_000_000L, 1_000_000_000L);
        assertTrue(off.contains("FACET_BAKE_CENSUS"), off);
        assertTrue(off.contains("totalQuads=1000") && off.contains("duplicateQuads=12"), off);
        assertTrue(off.contains("duplicateRate=0.012"), off);
        assertTrue(off.contains("bakeShare=0.100"), off);
        assertTrue(off.contains("parallelBake=off:bake-share-below-threshold"), off);
        assertTrue(off.contains("quadDedup=off:duplicate-rate-below-threshold"), off);

        set("modelParallelBake", true);
        set("modelBakeDominanceConfirmed", true);
        set("modelQuadDedup", true);
        set("modelQuadCensusConfirmed", true);
        String on = ModelBakePolicy.censusLine(1_000L, 50L, 400_000_000L, 1_000_000_000L);
        assertTrue(on.contains("parallelBake=permitted"), on);
        assertTrue(on.contains("quadDedup=permitted"), on);
    }

    @Test
    void theSmokeSlotsDeclareTheVintageFixCompanion() {
        // #429 section 6a: the action is the smoke slot, not a model-path change.
        assertEquals(2, ModelSmokeSlots.slots().size());
        assertTrue(ModelSmokeSlots.slots().contains(ModelSmokeSlots.Slot.VINTAGEFIX_COMPANION));
        String absent = ModelSmokeSlots.marker(ModelSmokeSlots.Slot.VINTAGEFIX_COMPANION, false, "");
        assertTrue(absent.contains("id=vintagefix-companion") && absent.contains("present=false"),
                "a companion leg without VintageFix must read as not having run: " + absent);
        assertTrue(absent.contains("companion=none"), absent);
        String present = ModelSmokeSlots.marker(ModelSmokeSlots.Slot.VINTAGEFIX_COMPANION, true, "0.7.2");
        assertTrue(present.contains("present=true") && present.contains("companion=0.7.2"), present);
        assertTrue(ModelSmokeSlots.marker(ModelSmokeSlots.Slot.BASE, true, null).contains("present=true"),
                "the base slot always ran with the pack");
    }

    @Test
    void resetModelPhaseTraceProducesUnmeasuredZeroShare() {
        ModelPhaseTrace.reset();
        assertEquals(0L, ModelPhaseTrace.lastBakeNanos());
        assertEquals(0L, ModelPhaseTrace.lastModelTotalNanos());
        set("modelParallelBake", true);
        set("modelBakeDominanceConfirmed", true);
        assertFalse(ModelBakePolicy.parallelBakePermitted(
                        ModelPhaseTrace.lastBakeNanos(), ModelPhaseTrace.lastModelTotalNanos()),
                "after reset, unmeasured ModelPhaseTrace must refuse parallel bake even when opted in");
    }
}

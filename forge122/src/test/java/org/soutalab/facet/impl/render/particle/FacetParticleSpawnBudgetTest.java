package org.soutalab.facet.impl.render.particle;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The particle spawn throttle's arithmetic (issue #429 section 12). The class is deterministic by design, so
 * the pins here are exact counts rather than statistical bounds: a rate of 0.25 admits exactly every fourth
 * request, and the admitted total after any number of requests is {@code floor(n * rate)} or one more.
 */
class FacetParticleSpawnBudgetTest {

    @Test
    void theDefaultConfigurationAdmitsEverything() {
        FacetParticleSpawnBudget budget = new FacetParticleSpawnBudget();
        budget.configure(1.0, Map.of());

        for (int i = 0; i < 100; i++) {
            assertTrue(budget.allow(3), "rate 1.0 is the vanilla path");
        }
        assertEquals(100, budget.admitted());
        assertEquals(0, budget.dropped());
        assertFalse(budget.isThrottlingAnything());
    }

    @Test
    void aQuarterRateAdmitsExactlyEveryFourthRequest() {
        FacetParticleSpawnBudget budget = new FacetParticleSpawnBudget();
        budget.configure(0.25, Map.of());

        int admitted = 0;
        for (int i = 0; i < 40; i++) {
            if (budget.allow(7)) {
                admitted++;
                assertEquals(3, i % 4, "admitted request " + i + " is the fourth of its group");
            }
        }
        assertEquals(10, admitted);
        assertEquals(40, budget.requested());
        assertEquals(30, budget.dropped());
    }

    @Test
    void aZeroRateDropsEverything() {
        FacetParticleSpawnBudget budget = new FacetParticleSpawnBudget();
        budget.configure(0.0, Map.of());

        for (int i = 0; i < 5; i++) {
            assertFalse(budget.allow(0));
        }
        assertEquals(5, budget.dropped());
        assertEquals(0, budget.admitted());
    }

    @Test
    void aPerTypeRateOverridesTheDefaultForThatTypeOnly() {
        Map<Integer, Double> rates = new LinkedHashMap<>();
        rates.put(9, 0.0);
        FacetParticleSpawnBudget budget = new FacetParticleSpawnBudget();
        budget.configure(1.0, rates);

        assertFalse(budget.allow(9), "the overridden type is dropped");
        assertTrue(budget.allow(10), "every other type keeps the default");
        assertEquals(List.of(9), budget.throttledTypes());
        assertTrue(budget.isThrottlingAnything());
    }

    @Test
    void theCarryIsPerTypeSoOneTypesDebtDoesNotStarveAnother() {
        FacetParticleSpawnBudget budget = new FacetParticleSpawnBudget();
        budget.configure(0.5, Map.of());

        assertFalse(budget.allow(1));
        assertFalse(budget.allow(2));
        assertTrue(budget.allow(1));
        assertTrue(budget.allow(2));
    }

    @Test
    void ratesOutsideTheUnitIntervalAreClamped() {
        FacetParticleSpawnBudget budget = new FacetParticleSpawnBudget();
        budget.configure(4.0, Map.of());
        assertTrue(budget.allow(1));

        budget.configure(1.0, null);
        assertTrue(budget.allow(1));
        assertFalse(budget.isThrottlingAnything(), "the default is back to 1.0 and no overrides remain");
        budget.configure(-3.0, Map.of());
        assertFalse(budget.allow(1));
    }

    @Test
    void reconfiguringResetsTheCarriesButKeepsTheCounters() {
        FacetParticleSpawnBudget budget = new FacetParticleSpawnBudget();
        budget.configure(0.5, Map.of());
        assertFalse(budget.allow(1));
        long dropped = budget.dropped();

        budget.configure(0.5, Map.of());
        assertEquals(dropped, budget.dropped(), "a leg's window is not silently reset by a settings edit");
        assertFalse(budget.allow(1), "the carry starts clean, so the next request is the first half of a pair");
    }

    @Test
    void theSummaryNamesEveryTypeWithTraffic() {
        FacetParticleSpawnBudget budget = new FacetParticleSpawnBudget();
        budget.configure(0.5, Map.of(4, 0.0));
        budget.allow(3);
        budget.allow(3);
        budget.allow(4);

        String summary = budget.summary();
        assertTrue(summary.contains("defaultRate=0.5"), summary);
        assertTrue(summary.contains("3:1/1"), summary);
        assertTrue(summary.contains("4:0/1"), summary);
        assertEquals(1, budget.perType().get(3)[0]);
        assertEquals(1, budget.perType().get(3)[1]);
    }

    @Test
    void resetCountersDropsTheWindowButKeepsTheRate() {
        FacetParticleSpawnBudget budget = new FacetParticleSpawnBudget();
        budget.configure(0.0, Map.of());
        budget.allow(1);
        budget.resetCounters();

        assertEquals(0, budget.requested());
        assertEquals(0, budget.dropped());
        assertFalse(budget.allow(1), "the configured rate survives the reset");
    }
}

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
    void theThrottleGateFollowsEveryReconfiguration() {
        FacetParticleSpawnBudget budget = new FacetParticleSpawnBudget();
        assertFalse(budget.isThrottlingAnything(), "a fresh budget is the vanilla path");

        Map<Integer, Double> clampedToVanilla = new LinkedHashMap<>();
        clampedToVanilla.put(5, 4.0);
        clampedToVanilla.put(6, Double.NaN);
        clampedToVanilla.put(7, null);
        budget.configure(1.0, clampedToVanilla);
        assertFalse(budget.isThrottlingAnything(), "overrides clamped (or NaN-mapped) to 1.0 throttle nothing");
        assertEquals(List.of(), budget.throttledTypes());

        budget.configure(1.0, Map.of(5, 0.5));
        assertTrue(budget.isThrottlingAnything(), "one override below 1.0 wakes the gate");

        budget.configure(0.75, null);
        assertTrue(budget.isThrottlingAnything(), "a default below 1.0 wakes the gate with no overrides");

        budget.configure(1.0, Map.of());
        assertFalse(budget.isThrottlingAnything(), "back to vanilla, the gate sleeps again");

        budget.resetCounters();
        assertFalse(budget.isThrottlingAnything(), "a counter reset is not a configuration change");
        budget.configure(0.0, Map.of());
        budget.resetCounters();
        assertTrue(budget.isThrottlingAnything(), "a counter reset keeps a throttling configuration");
    }

    @Test
    void theThrottleGateAllocatesNothingPerSpawnRequest() {
        // The spawn seat (ParticleSpawnThrottleMixin) asks the gate on every spawn request, throttle off or on.
        java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        org.junit.jupiter.api.Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");

        FacetParticleSpawnBudget budget = new FacetParticleSpawnBudget();
        budget.configure(1.0, Map.of(9, 1.0));
        long thread = Thread.currentThread().threadId();
        int requests = 100_000;
        boolean any = false;
        for (int i = 0; i < requests; i++) {
            any |= budget.isThrottlingAnything();
        }
        long before = accounting.getThreadAllocatedBytes(thread);
        for (int i = 0; i < requests; i++) {
            any |= budget.isThrottlingAnything();
        }
        long allocated = accounting.getThreadAllocatedBytes(thread) - before;

        assertFalse(any);
        // A per-call list would cost at least 16 bytes per request (1.6 MB here); the bound only leaves
        // room for the accounting calls themselves.
        assertTrue(allocated < 64 * 1024, "the gate allocated " + allocated + " bytes over " + requests
                + " requests");
    }

    @Test
    void perTypeAndSummaryStayOrderedById() {
        FacetParticleSpawnBudget budget = new FacetParticleSpawnBudget();
        budget.configure(0.5, Map.of(1000, 0.0));
        budget.allow(1000);
        budget.allow(47);
        budget.allow(3);
        budget.allow(47);

        assertEquals(List.of(3, 47, 1000), List.copyOf(budget.perType().keySet()),
                "diagnostics order by id even though the counters no longer live in a TreeMap");
        String summary = budget.summary();
        assertTrue(summary.indexOf("3:") < summary.indexOf("47:")
                && summary.indexOf("47:") < summary.indexOf("1000:"), summary);
        assertEquals(0.0, budget.rateFor(1000));
        assertEquals(0.5, budget.rateFor(12345), "an unconfigured mod id takes the default rate");
    }

    @Test
    void allowAllocatesNothingPerSpawnWhileThrottling() {
        // The class contract is no allocation on the admit path; the boxed maps this replaced
        // allocated ~24 bytes per request for a vanilla id and ~112 for a mod id above the
        // Integer cache (probe, JDK 25). Both ids are exercised so neither boxing can return.
        java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        org.junit.jupiter.api.Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");

        FacetParticleSpawnBudget budget = new FacetParticleSpawnBudget();
        budget.configure(0.5, Map.of(1000, 0.25));
        int requests = 100_000;
        int admitted = 0;
        for (int i = 0; i < requests; i++) {
            if (budget.allow(7)) {
                admitted++;
            }
            if (budget.allow(1000)) {
                admitted++;
            }
        }
        long thread = Thread.currentThread().threadId();
        long before = accounting.getThreadAllocatedBytes(thread);
        for (int i = 0; i < requests; i++) {
            if (budget.allow(7)) {
                admitted++;
            }
            if (budget.allow(1000)) {
                admitted++;
            }
        }
        long allocated = accounting.getThreadAllocatedBytes(thread) - before;

        assertEquals(150_000, admitted, "0.5 admits half of 200k, 0.25 a quarter of 200k");
        assertTrue(allocated < 64 * 1024, "allow allocated " + allocated + " bytes over "
                + (2 * requests) + " throttled requests");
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

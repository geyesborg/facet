package org.soutalab.facet.impl.render.particle;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Issue #1822 seat 33: {@code FacetParticleLightCache.lookup} probes its stripe
 * map once per particle per render pass. The hit path previously paid
 * {@code containsKey} plus {@code get} inside the stripe lock; the stripes
 * already use {@code defaultReturnValue(MISS)} and {@code store}/{@code prefetch}
 * reject negative values, so a single {@code get} returning {@link
 * FacetParticleLightCache#MISS} is exactly "absent" and a stored {@code 0}
 * (fully dark cell) stays a hit. The behavioural tests below pin that sentinel
 * premise on the production path; the source pin holds {@code lookup} to the
 * single probe.
 * <p>
 * Structural-pin label (AGENTS.md): probe count per lookup is a source shape;
 * the sentinel behaviour it relies on is driven directly by the other tests
 * here and by {@code FacetParticleLightCacheLookupStoreTest} /
 * {@code FacetParticleLightCachePrimitiveContractTest}.
 */
class FacetParticleLightCacheSingleProbeContractTest {

    private static String particleLightCache() throws IOException {
        Path[] candidates = {
                Paths.get("forge122/src/main/java/org/soutalab/facet/impl/render/particle/FacetParticleLightCache.java"),
                Paths.get("src/main/java/org/soutalab/facet/impl/render/particle/FacetParticleLightCache.java"),
                Paths.get("../forge122/src/main/java/org/soutalab/facet/impl/render/particle/FacetParticleLightCache.java"),
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate).replace("\r\n", "\n");
            }
        }
        return Files.readString(candidates[0]);
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    @Test
    void lookupProbesTheStripeMapOnce() throws IOException {
        String source = particleLightCache();
        assertEquals(1, occurrences(source, "stripes[stripe].get(key)"),
                "lookup must read the stripe map with a single get");
        // Seat 65 removed the last containsKey (putIfAbsent on the store
        // path, once per cell per tick) the same way, so none remain.
        assertEquals(0, occurrences(source, "containsKey"),
                "containsKey must not return to the lookup or store path");
        assertEquals(1, occurrences(source, "defaultReturnValue(MISS)"),
                "the MISS default the single probe relies on must stay");
    }

    @Test
    void missSentinelCanNeverBeStored() {
        FacetParticleLightCache cache = new FacetParticleLightCache(4);
        cache.store(1, 64, 1, FacetParticleLightCache.MISS);
        cache.prefetch(2, 64, 2, -5);
        assertEquals(0, cache.size());
        assertEquals(FacetParticleLightCache.MISS, cache.lookup(1, 64, 1));
        assertEquals(FacetParticleLightCache.MISS, cache.lookup(2, 64, 2));
        assertEquals(0, cache.hits());
        assertEquals(2, cache.misses());
    }

    @Test
    void storedZeroAndValuesStillHitWithSameCounters() {
        FacetParticleLightCache cache = new FacetParticleLightCache(4);
        cache.store(5, 64, 5, 0);
        cache.store(6, 64, 6, 0x00F000A0);
        assertEquals(0, cache.lookup(5, 64, 5));
        assertEquals(0x00F000A0, cache.lookup(6, 64, 6));
        assertEquals(FacetParticleLightCache.MISS, cache.lookup(7, 64, 7));
        assertEquals(2, cache.hits());
        assertEquals(1, cache.misses());
    }
}

package org.soutalab.facet.impl.render.particle;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Issue #1822 seat 65: {@code FacetParticleLightCache}'s store path probes its
 * stripe map once on insert. {@code putIfAbsent} previously paid
 * {@code containsKey} plus {@code put} for every first store of a cell in a
 * tick (the production caller stores only after a {@link
 * FacetParticleLightCache#lookup} miss); seat 33 single-probed the lookup and
 * left this one. The stripes default to {@link FacetParticleLightCache#MISS}
 * and {@code store}/{@code prefetch} refuse negative values, so {@code put}
 * answering {@code MISS} is exactly "was absent", and a duplicate store
 * restores the first value under the stripe lock every reader takes. The
 * behavioural tests pin first-value-wins (including a stored 0) on the
 * production path; the source pin holds the insert to the single probe.
 * <p>
 * Structural-pin label (AGENTS.md): probe count per store is a source shape;
 * the sentinel and first-wins behaviour it relies on is driven directly by
 * the other tests here.
 */
class FacetParticleLightCacheStoreSingleProbeContractTest {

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

    @Test
    void storeInsertsWithASinglePutAndNoContainsKey() throws IOException {
        String source = particleLightCache();
        assertEquals(0, source.split("containsKey", -1).length - 1,
                "the store path must not probe containsKey before put");
        assertEquals(1, source.split("int previous = map\\.put\\(key, value\\);", -1).length - 1,
                "insert must read the previous value from the single put");
        assertEquals(1, source.split("map\\.put\\(key, previous\\);", -1).length - 1,
                "a duplicate store must restore the first value");
    }

    @Test
    void firstStoreWinsIncludingZeroAndDuplicatesDoNotGrowSize() {
        FacetParticleLightCache cache = new FacetParticleLightCache(16);
        cache.store(5, 64, 5, 0);
        cache.store(5, 64, 5, 0x00F000A0);
        cache.prefetch(5, 64, 5, 0x00A000F0);
        cache.store(6, 64, 6, 0x00F000A0);
        cache.prefetch(6, 64, 6, 0);
        assertEquals(2, cache.size(), "duplicate stores must not grow the cache");
        assertEquals(0, cache.lookup(5, 64, 5), "stored 0 is a real first value, not absent");
        assertEquals(0x00F000A0, cache.lookup(6, 64, 6), "first value wins over later stores");
        assertEquals(2, cache.hits());
        assertEquals(0, cache.misses());
    }

    @Test
    void randomStoresMatchFirstWinsModel() {
        FacetParticleLightCache cache = new FacetParticleLightCache(4096);
        Map<Long, Integer> model = new HashMap<>();
        Random random = new Random(0x1822_65L);
        for (int i = 0; i < 2000; i++) {
            int bx = random.nextInt(24) - 12;
            int by = random.nextInt(16);
            int bz = random.nextInt(24) - 12;
            int value = random.nextInt(0x01000000);
            if (random.nextBoolean()) {
                cache.store(bx, by, bz, value);
            } else {
                cache.prefetch(bx, by, bz, value);
            }
            model.putIfAbsent(FacetParticleLightCache.packBlockPos(bx, by, bz), value);
        }
        assertEquals(model.size(), cache.size());
        for (Map.Entry<Long, Integer> entry : model.entrySet()) {
            long packed = entry.getKey();
            int bx = (int) (packed >> 38);
            int by = (int) ((packed >> 26) & 0xFFFL);
            int bz = (int) ((packed << 38) >> 38);
            assertEquals(entry.getValue().intValue(), cache.lookup(bx, by, bz),
                    "cell " + bx + "," + by + "," + bz);
        }
        cache.advanceTick();
        assertEquals(0, cache.size());
        cache.store(5, 64, 5, 0x00F000A0);
        assertEquals(0x00F000A0, cache.lookup(5, 64, 5),
                "a cell stored again after the tick boundary takes the new value");
    }
}

package org.soutalab.facet.forge.nativecomp;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.nativecomp.PanoramaNativeWiring.FacesCache;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The six panorama faces are probed through the resource manager once per
 * resource generation, not once per menu frame (#1561: the per-frame probe
 * was ~15% of the client thread in ZipFile/JarFile entry lookup).
 */
class PanoramaFacesCacheTest {

    @Test
    void probesOncePerGenerationAndReprobesAfterReload() {
        FacesCache cache = new FacesCache();
        AtomicInteger probes = new AtomicInteger();
        assertEquals(6, cache.get(1L, () -> {
            probes.incrementAndGet();
            return 6;
        }));
        assertEquals(6, cache.get(1L, () -> {
            probes.incrementAndGet();
            return 0;
        }));
        assertEquals(1, probes.get(), "same generation must not re-probe");
        assertEquals(3, cache.get(2L, () -> {
            probes.incrementAndGet();
            return 3;
        }));
        assertEquals(2, probes.get(), "a reload (new generation) must re-probe");
        assertEquals(3, cache.get(2L, () -> {
            probes.incrementAndGet();
            return 6;
        }));
        assertEquals(2, probes.get());
    }

    @Test
    void generationMovingMidProbeIsNotCached() {
        FacesCache cache = new FacesCache();
        AtomicInteger probes = new AtomicInteger();
        assertEquals(0, cache.get(1L, () -> {
            probes.incrementAndGet();
            return -1;
        }), "a mid-probe reload reports no faces for that frame");
        assertEquals(6, cache.get(2L, () -> {
            probes.incrementAndGet();
            return 6;
        }));
        assertEquals(2, probes.get(), "the stale probe must not be cached");
    }
}

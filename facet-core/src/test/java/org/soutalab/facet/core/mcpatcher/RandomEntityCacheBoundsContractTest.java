package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * The constructor validates its bounds ({@code highWater >= 1},
 * {@code 0 <= lowWater <= highWater}) and then sized the backing map from
 * {@code highWater + 16} unchecked, so a bound the validation had just
 * accepted near {@link Integer#MAX_VALUE} overflowed that sum to a negative
 * initial capacity and construction died inside {@code LinkedHashMap}
 * instead. The capacity is only a sizing hint - the bound is enforced by
 * the size check in {@code put} - so it is capped and the map grows as
 * entries arrive. These pins cover the accepted-boundary shapes: the
 * largest bounds construct and answer, ordinary bounds keep their exact
 * trimming behaviour, and the refused bounds stay refused.
 */
class RandomEntityCacheBoundsContractTest {

    @Test
    void largestAcceptedBoundsConstructAndAnswer() {
        // highWater + 16 overflows for every bound above MAX_VALUE - 16;
        // each of these died in the map constructor on the original code.
        for (int highWater : new int[] {
                Integer.MAX_VALUE - 15, Integer.MAX_VALUE - 1, Integer.MAX_VALUE}) {
            RandomEntityCache<String, String> cache = new RandomEntityCache<>(highWater, highWater);
            cache.put("mob/z.png", 51, "z51");
            assertEquals("z51", cache.get("mob/z.png", 51));
            assertEquals(1, cache.size());
            cache.clear();
            assertEquals(0, cache.size());
            assertNull(cache.get("mob/z.png", 51));
        }
    }

    @Test
    void largeBoundStillTrimsAtItsOwnHighWater() {
        // A bound above the capped sizing hint still grows and trims by
        // size, not by table capacity: 2000 entries into a 1500/1400 cache
        // trim oldest-first down to the low water.
        RandomEntityCache<String, String> cache = new RandomEntityCache<>(1500, 1400);
        for (int i = 0; i < 1501; i++) {
            cache.put("mob/" + i + ".png", i, "v" + i);
        }
        assertEquals(1400, cache.size());
        assertNull(cache.get("mob/0.png", 0));
        assertNull(cache.get("mob/100.png", 100));
        assertEquals("v101", cache.get("mob/101.png", 101));
        assertEquals("v1500", cache.get("mob/1500.png", 1500));
    }

    @Test
    void ordinaryAndRefusedBoundsKeepTheirAnswers() {
        RandomEntityCache<String, String> cache = new RandomEntityCache<>(3, 2);
        cache.put("a.png", 1, "a1");
        cache.put("b.png", 2, "b2");
        cache.put("c.png", 3, "c3");
        cache.put("d.png", 4, "d4");
        assertEquals(2, cache.size());
        assertNull(cache.get("a.png", 1));
        assertEquals("d4", cache.get("d.png", 4));

        // The smallest accepted bound and a zero low water stay valid.
        RandomEntityCache<String, String> tiny = new RandomEntityCache<>(1, 0);
        tiny.put("a.png", 1, "a1");
        assertEquals("a1", tiny.get("a.png", 1));
        tiny.put("b.png", 2, "b2");
        assertEquals(0, tiny.size());

        assertThrows(IllegalArgumentException.class, () -> new RandomEntityCache<>(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new RandomEntityCache<>(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> new RandomEntityCache<>(2, -1));
        assertThrows(IllegalArgumentException.class, () -> new RandomEntityCache<>(2, 3));
        assertThrows(IllegalArgumentException.class,
                () -> new RandomEntityCache<>(Integer.MAX_VALUE - 1, Integer.MAX_VALUE));
    }
}

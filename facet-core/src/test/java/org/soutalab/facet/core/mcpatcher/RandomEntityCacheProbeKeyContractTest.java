package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * The cache is probed by the {@code (texture, entityId)} pair through a
 * reusable probe key, so the per-entity per-frame hit path builds no
 * {@code texture + ":" + entityId} string. These pins cover the answers the
 * old string key gave: equality is by texture value and entity id together,
 * replacement keeps the entry's FIFO place, trimming evicts oldest-first,
 * and {@code evictEntity} removes exactly that entity's textures.
 */
class RandomEntityCacheProbeKeyContractTest {

    @Test
    void probeAnswersByTextureValueAndEntityIdTogether() {
        RandomEntityCache<String, String> cache = new RandomEntityCache<>();
        cache.put("mob/z.png", 51, "z51");
        cache.put("mob/z.png", 52, "z52");
        cache.put("mob/z_eyes.png", 51, "eyes51");

        // An equal-but-distinct texture instance hits the same entry.
        assertEquals("z51", cache.get(new String("mob/z.png"), 51));
        assertEquals("z52", cache.get("mob/z.png", 52));
        assertEquals("eyes51", cache.get("mob/z_eyes.png", 51));
        assertNull(cache.get("mob/z.png", 53));
        assertNull(cache.get("mob/cow.png", 51));
        assertEquals(3, cache.size());
    }

    @Test
    void replacementKeepsFifoPlaceAndTrimEvictsOldestFirst() {
        RandomEntityCache<String, String> cache = new RandomEntityCache<>(3, 2);
        cache.put("a.png", 1, "a1");
        cache.put("b.png", 2, "b2");
        cache.put("c.png", 3, "c3");
        // Replacing a1 must not refresh its insertion order.
        cache.put("a.png", 1, "a1-new");
        assertEquals("a1-new", cache.get("a.png", 1));
        assertEquals(3, cache.size());

        // The 4th distinct entry trims oldest-first down to the low water:
        // a1 (oldest, despite the replacement) and b2 go, c3 and d4 stay.
        cache.put("d.png", 4, "d4");
        assertEquals(2, cache.size());
        assertNull(cache.get("a.png", 1));
        assertNull(cache.get("b.png", 2));
        assertEquals("c3", cache.get("c.png", 3));
        assertEquals("d4", cache.get("d.png", 4));
    }

    @Test
    void evictEntityRemovesExactlyThatEntityAndProbeStaysUsable() {
        RandomEntityCache<String, String> cache = new RandomEntityCache<>();
        cache.put("mob/z.png", 51, "z51");
        cache.put("mob/z_eyes.png", 51, "eyes51");
        cache.put("mob/z.png", 511, "z511");
        cache.put("mob/z.png", 5, "z5");

        cache.evictEntity(51);
        assertNull(cache.get("mob/z.png", 51));
        assertNull(cache.get("mob/z_eyes.png", 51));
        assertEquals("z511", cache.get("mob/z.png", 511));
        assertEquals("z5", cache.get("mob/z.png", 5));

        // Reinserting an evicted pair and clearing both keep answering.
        cache.put("mob/z.png", 51, "z51-again");
        assertEquals("z51-again", cache.get("mob/z.png", 51));
        cache.clear();
        assertEquals(0, cache.size());
        assertNull(cache.get("mob/z.png", 51));

        assertThrows(IllegalArgumentException.class, () -> new RandomEntityCache<>(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new RandomEntityCache<>(2, 3));
    }
}

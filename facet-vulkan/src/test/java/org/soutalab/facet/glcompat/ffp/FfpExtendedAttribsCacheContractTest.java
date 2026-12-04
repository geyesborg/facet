package org.soutalab.facet.glcompat.ffp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Contract tests for LRU eviction in {@link FfpExtendedAttribs} caches (DS-5 / DS-23).
 */
class FfpExtendedAttribsCacheContractTest {

    @AfterEach
    void tearDown() {
        FfpExtendedAttribs.reset();
    }

    @Test
    void eboPatternCacheEvictsOnlyEldestEntryAtCapacity() {
        FfpExtendedAttribs.reset();
        for (int i = 1; i <= 1024; i++) {
            FfpExtendedAttribs.putEboPatternForTest(i, 0L, 6, GL11.GL_UNSIGNED_SHORT, (i & 1) == 0);
        }
        assertEquals(1024, FfpExtendedAttribs.eboPatternCacheSizeForTest());

        // Touch entry 1 so entry 2 becomes the least-recently-used key.
        assertEquals(Boolean.FALSE, FfpExtendedAttribs.getCachedEboPatternForTest(1, 0L, 6, GL11.GL_UNSIGNED_SHORT));

        // Adding entry 1025 evicts only entry 2 (not the whole cache).
        FfpExtendedAttribs.putEboPatternForTest(1025, 0L, 6, GL11.GL_UNSIGNED_SHORT, true);
        assertEquals(1024, FfpExtendedAttribs.eboPatternCacheSizeForTest());
        assertNull(FfpExtendedAttribs.getCachedEboPatternForTest(2, 0L, 6, GL11.GL_UNSIGNED_SHORT));
        assertNotNull(FfpExtendedAttribs.getCachedEboPatternForTest(1, 0L, 6, GL11.GL_UNSIGNED_SHORT));
        assertEquals(Boolean.TRUE, FfpExtendedAttribs.getCachedEboPatternForTest(1025, 0L, 6, GL11.GL_UNSIGNED_SHORT));
    }

    @Test
    void extAttribCacheEvictsOnlyEldestEntryWithoutClearingEboCache() {
        FfpExtendedAttribs.reset();
        FfpExtendedAttribs.putEboPatternForTest(77, 0L, 6, GL11.GL_UNSIGNED_SHORT, true);
        for (int i = 1; i <= 1024; i++) {
            FfpExtendedAttribs.putExtCacheEntryForTest(i);
        }
        assertEquals(1024, FfpExtendedAttribs.extCacheSizeForTest());

        // Touch entry 1 so entry 2 is LRU.
        assertEquals(true, FfpExtendedAttribs.containsExtCacheEntryForTest(1));

        // Adding entry 1025 evicts only entry 2 and preserves eboPatternCache.
        FfpExtendedAttribs.putExtCacheEntryForTest(1025);
        assertEquals(1024, FfpExtendedAttribs.extCacheSizeForTest());
        assertEquals(false, FfpExtendedAttribs.containsExtCacheEntryForTest(2));
        assertEquals(true, FfpExtendedAttribs.containsExtCacheEntryForTest(1));
        assertEquals(true, FfpExtendedAttribs.containsExtCacheEntryForTest(1025));
        assertEquals(Boolean.TRUE, FfpExtendedAttribs.getCachedEboPatternForTest(77, 0L, 6, GL11.GL_UNSIGNED_SHORT));
    }
}

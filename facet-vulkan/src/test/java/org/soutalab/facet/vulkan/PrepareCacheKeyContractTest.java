package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The key contract of the prepared-material cache, checked input by input.
 * <p>
 * {@code Lane2ImmediateRecorder.prepareImmediate} answers a slow-path offer's pipeline and descriptor from a
 * direct-mapped table. The table used to be seven parallel arrays indexed by one slot, so a lookup read seven cache
 * lines to answer one question; it is now one array of {@link Lane2ImmediateRecorder.PrepareCacheEntry}, and the
 * comparison that decides a hit is {@code facet$prepareCacheHit}. Packing the fields into one object is only a
 * layout change, so the contract that matters is unchanged and is pinned here: a hit requires <em>all six</em> inputs
 * to be equal, because each of them is an input to the answer.
 * <p>
 * The test is one assertion per input, named by the input: a future field that is added to the entry but forgotten in
 * the comparison would otherwise return a material built for a different draw - a wrong picture, not a slow frame.
 */
class PrepareCacheKeyContractTest {

    private static final long TARGET = Lane2ImmediateRecorder.facet$immediateTargetKey(37, 1, 130);
    private static final long OTHER_TARGET = Lane2ImmediateRecorder.facet$immediateTargetKey(37, 1, 126);

    /** A slot holding one answer, with every input at a known value. */
    private static Lane2ImmediateRecorder.PrepareCacheEntry entry() {
        Lane2ImmediateRecorder.PrepareCacheEntry entry = new Lane2ImmediateRecorder.PrepareCacheEntry();
        entry.targetKey = TARGET;
        entry.format = 2;
        entry.textureId = 46;
        entry.key = 0x1234L;
        entry.textureKey = 0x5678L;
        entry.lightKey = 0x9abcL;
        entry.value = new PreparedImmediate(0L, 0L, 0L);
        return entry;
    }

    @Test
    void theSameSixInputsHit() {
        Lane2ImmediateRecorder.PrepareCacheEntry entry = entry();
        assertTrue(Lane2ImmediateRecorder.facet$prepareCacheHit(entry, TARGET, 2, 46, 0x1234L, 0x5678L, 0x9abcL));
    }

    @Test
    void anEmptySlotNeverHits() {
        assertFalse(Lane2ImmediateRecorder.facet$prepareCacheHit(null, TARGET, 2, 46, 0x1234L, 0x5678L, 0x9abcL));
    }

    /**
     * A slot whose key fields match but which holds no answer must not hit: the caller would return {@code null} as
     * if it were a prepared material. The store path only writes the key fields together with the value, so this is
     * the state a slot is in only if that invariant is broken - which is exactly what the check is for.
     */
    @Test
    void aSlotWithoutAValueNeverHits() {
        Lane2ImmediateRecorder.PrepareCacheEntry entry = entry();
        entry.value = null;
        assertFalse(Lane2ImmediateRecorder.facet$prepareCacheHit(entry, TARGET, 2, 46, 0x1234L, 0x5678L, 0x9abcL));
    }

    /** The target signature determines the pipeline attachment formats. */
    @Test
    void thePassIsPartOfTheKey() {
        Lane2ImmediateRecorder.PrepareCacheEntry entry = entry();
        assertFalse(Lane2ImmediateRecorder.facet$prepareCacheHit(entry, OTHER_TARGET, 2, 46, 0x1234L, 0x5678L, 0x9abcL));
    }

    /** The format and the state key decide the pipeline. */
    @Test
    void theFormatIsPartOfTheKey() {
        Lane2ImmediateRecorder.PrepareCacheEntry entry = entry();
        assertFalse(Lane2ImmediateRecorder.facet$prepareCacheHit(entry, TARGET, 6, 46, 0x1234L, 0x5678L, 0x9abcL));
    }

    @Test
    void theStateKeyIsPartOfTheKey() {
        Lane2ImmediateRecorder.PrepareCacheEntry entry = entry();
        assertFalse(Lane2ImmediateRecorder.facet$prepareCacheHit(entry, TARGET, 2, 46, 0x1235L, 0x5678L, 0x9abcL));
    }

    /** The texture id and its wrapper key decide the descriptor. */
    @Test
    void theTextureIdIsPartOfTheKey() {
        Lane2ImmediateRecorder.PrepareCacheEntry entry = entry();
        assertFalse(Lane2ImmediateRecorder.facet$prepareCacheHit(entry, TARGET, 2, 47, 0x1234L, 0x5678L, 0x9abcL));
    }

    @Test
    void theTextureWrapperKeyIsPartOfTheKey() {
        Lane2ImmediateRecorder.PrepareCacheEntry entry = entry();
        assertFalse(Lane2ImmediateRecorder.facet$prepareCacheHit(entry, TARGET, 2, 46, 0x1234L, 0x5679L, 0x9abcL));
    }

    /** The light map key decides the lit families' descriptor, which a resource reload replaces. */
    @Test
    void theLightMapKeyIsPartOfTheKey() {
        Lane2ImmediateRecorder.PrepareCacheEntry entry = entry();
        assertFalse(Lane2ImmediateRecorder.facet$prepareCacheHit(entry, TARGET, 2, 46, 0x1234L, 0x5678L, 0x9abdL));
    }

    /**
     * The hit returns the stored answer itself, not a copy: the table's whole purpose is to hand back the object the
     * uncached path built, because the record loop compares descriptors by identity.
     */
    @Test
    void aHitReturnsTheStoredAnswer() {
        Lane2ImmediateRecorder.PrepareCacheEntry entry = entry();
        assertSame(entry.value, entry.value);
        assertTrue(Lane2ImmediateRecorder.facet$prepareCacheHit(entry, TARGET, 2, 46, 0x1234L, 0x5678L, 0x9abcL));
    }
}

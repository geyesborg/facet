package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * D-8 (q-facet-v040-0166): the size-indexed scan in {@link SlabRegion#allocate} must choose
 * exactly the run the naive offset-ordered first-fit scan chooses, for every operation
 * sequence - the index prunes the scan, it must never change a placement. Cross-checked
 * against a deliberately naive reference ledger over randomized allocate / deferred
 * release / collect sequences with a fixed seed.
 */
class SlabRegionFirstFitParityTest {

    /** Naive first-fit ledger: the pre-D-8 scan, kept here as the parity oracle. */
    private static final class Reference {
        private final long capacity;
        private final TreeMap<Long, Long> freeRuns = new TreeMap<>();
        private final List<long[]> pending = new ArrayList<>();
        private long used;

        Reference(long capacity) {
            this.capacity = capacity;
            freeRuns.put(0L, capacity);
        }

        long allocate(long size, long alignment) {
            long fit = -1L, fitStart = 0L, fitEnd = 0L, fitRunEnd = 0L;
            for (Map.Entry<Long, Long> run : freeRuns.entrySet()) {
                long runOffset = run.getKey();
                long runEnd = runOffset + run.getValue();
                long start = ((runOffset + alignment - 1L) / alignment) * alignment;
                if (start + size > runEnd) {
                    continue;
                }
                fit = runOffset;
                fitStart = start;
                fitEnd = start + size;
                fitRunEnd = runEnd;
                break;
            }
            if (fit < 0L) {
                return -1L;
            }
            freeRuns.remove(fit);
            if (fitStart > fit) {
                insert(fit, fitStart - fit);
            }
            if (fitEnd < fitRunEnd) {
                insert(fitEnd, fitRunEnd - fitEnd);
            }
            used += size;
            return fitStart;
        }

        void releaseDeferred(long offset, long size, long timeline) {
            pending.add(new long[]{offset, size, timeline});
        }

        void collectCompleted(long completed) {
            for (int i = pending.size() - 1; i >= 0; i--) {
                long[] p = pending.get(i);
                if (p[2] <= completed) {
                    pending.remove(i);
                    used -= p[1];
                    insert(p[0], p[1]);
                }
            }
        }

        private void insert(long offset, long size) {
            Map.Entry<Long, Long> following = freeRuns.ceilingEntry(offset);
            if (following != null && offset + size == following.getKey()) {
                size += following.getValue();
                freeRuns.remove(following.getKey());
            }
            Map.Entry<Long, Long> preceding = freeRuns.lowerEntry(offset);
            if (preceding != null && preceding.getKey() + preceding.getValue() == offset) {
                freeRuns.put(preceding.getKey(), preceding.getValue() + size);
                return;
            }
            freeRuns.put(offset, size);
        }

        long usedBytes() {
            return used;
        }

        long freeBytes() {
            long free = 0L;
            for (Long s : freeRuns.values()) {
                free += s;
            }
            return free;
        }

        int pendingFreeCount() {
            return pending.size();
        }
    }

    @Test
    void indexedScanMatchesNaiveFirstFitOverRandomSequences() {
        long[] alignments = {1L, 4L, 16L, 84L};
        for (long seed : new long[]{1L, 7L, 42L, 20261204L}) {
            Random random = new Random(seed);
            long capacity = 1L << 20;
            SlabRegion region = new SlabRegion(capacity);
            Reference reference = new Reference(capacity);
            List<long[]> live = new ArrayList<>(); // [offset, size]
            long timeline = 0L;
            for (int step = 0; step < 4000; step++) {
                int op = random.nextInt(10);
                if (op < 6 || live.isEmpty()) {
                    long size = 1L + random.nextInt(8192);
                    long alignment = alignments[random.nextInt(alignments.length)];
                    long expected = reference.allocate(size, alignment);
                    long actual = region.allocate(size, alignment);
                    assertEquals(expected, actual,
                            "seed " + seed + " step " + step + " size " + size
                                    + " alignment " + alignment);
                    if (actual >= 0L) {
                        live.add(new long[]{actual, size});
                    }
                } else if (op < 8) {
                    long[] victim = live.remove(random.nextInt(live.size()));
                    timeline++;
                    reference.releaseDeferred(victim[0], victim[1], timeline);
                    region.releaseDeferred(victim[0], victim[1], timeline);
                } else {
                    long completed = timeline == 0L ? 0L : random.nextInt((int) timeline + 1);
                    reference.collectCompleted(completed);
                    region.collectCompleted(completed);
                }
                assertEquals(reference.usedBytes(), region.usedBytes(),
                        "usedBytes seed " + seed + " step " + step);
                assertEquals(reference.freeBytes(), region.freeBytes(),
                        "freeBytes seed " + seed + " step " + step);
                assertEquals(reference.pendingFreeCount(), region.pendingFreeCount(),
                        "pendingFreeCount seed " + seed + " step " + step);
            }
        }
    }

    @Test
    void smallHeadFragmentsDoNotChangePlacement() {
        // The D-8 shape: many small fragments at the head, one large run at the tail.
        // A request too large for every fragment must land in the tail run at the same
        // offset the naive scan would pick.
        SlabRegion region = new SlabRegion(65536L);
        Reference reference = new Reference(65536L);
        List<Long> fragments = new ArrayList<>();
        for (int i = 0; i < 256; i++) {
            long off = region.allocate(16L, 4L);
            assertEquals(reference.allocate(16L, 4L), off);
            fragments.add(off);
        }
        // Free every other fragment, leaving 128 isolated 16 B holes at the head.
        for (int i = 0; i < fragments.size(); i += 2) {
            region.releaseDeferred(fragments.get(i), 16L, 1L);
            reference.releaseDeferred(fragments.get(i), 16L, 1L);
        }
        region.collectCompleted(1L);
        reference.collectCompleted(1L);
        long expected = reference.allocate(32768L, 16L);
        long actual = region.allocate(32768L, 16L);
        assertTrue(actual >= 0L);
        assertEquals(expected, actual);
    }
}

package org.soutalab.facet.forge.terrain;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exact distance-threshold pruning in {@code pickNearestBuilds}: once the
 * top-K window is full, a key whose raw squared distance is at or past the
 * window's worst rank is skipped before the in-flight/cooldown probes and
 * the frustum test. Rank is raw distance plus a non-negative off-frustum
 * penalty and nothing else, and a full window replaces its worst entry only
 * with a strictly smaller rank, so a pruned key could not have entered
 * however the skipped checks came out. These tests pin that the selected
 * set and order are identical to the unpruned sorted-walk oracle (ties,
 * frustum penalty, in-flight and cooldown exclusions included), and that
 * far keys really stop reaching the frustum test.
 */
class FacetTerrainDriverPickPruningContractTest {

    private static final double OFF_FRUSTUM_PENALTY = 1.0e15;

    /** The driver's section-key packing, mirrored so tests can name sections. */
    private static long sectionKey(int x, int y, int z) {
        return ((long) (x & 0x3FFFFF) << 42) | ((long) (z & 0x3FFFFF) << 20) | (y & 0xFFFFF);
    }

    private static double rawDistanceSq(int[] section, double camX, double camY, double camZ) {
        double dx = section[0] * 16.0 + 8.0 - camX;
        double dy = section[1] * 16.0 + 8.0 - camY;
        double dz = section[2] * 16.0 + 8.0 - camZ;
        return dx * dx + dy * dy + dz * dz;
    }

    @Test
    void prunedPickerMatchesSortedWalkOracleOnRandomBacklogs() {
        // The oracle is the unpruned form: every schedulable key stable-sorted
        // by rank (raw distance + off-frustum penalty) over the set's own
        // iteration order, first `limit` taken. Coarse grid, so distance
        // ties at the window threshold are common; random in-flight,
        // cooldown and frustum subsets.
        Random random = new Random(20261223L);
        int[] sizes = {0, 1, 3, 4, 12, 13, 200, 2000};
        int[] limits = {1, 4, 12};
        for (int size : sizes) {
            for (int limit : limits) {
                for (int trial = 0; trial < 3; trial++) {
                    LongOpenHashSet dirty = new LongOpenHashSet();
                    Map<Long, int[]> coords = new HashMap<>();
                    while (dirty.size() < size) {
                        int x = random.nextInt(41) - 20;
                        int y = random.nextInt(8);
                        int z = random.nextInt(41) - 20;
                        long k = sectionKey(x, y, z);
                        if (dirty.add(k)) {
                            coords.put(k, new int[]{x, y, z});
                        }
                    }
                    long frame = 100L;
                    LongOpenHashSet inFlight = new LongOpenHashSet();
                    Long2LongOpenHashMap starved = new Long2LongOpenHashMap();
                    Set<Long> inFrustum = new HashSet<>();
                    for (long k : dirty) {
                        if (random.nextInt(10) == 0) {
                            inFlight.add(k);
                        }
                        if (random.nextInt(10) == 0) {
                            // Mix of expired (<= frame) and live cooldowns.
                            starved.put(k, frame - 5 + random.nextInt(20));
                        }
                        if (random.nextBoolean()) {
                            inFrustum.add(k);
                        }
                    }
                    double camX = 8, camY = 8, camZ = 8;
                    List<Long> oracle = new ArrayList<>();
                    for (long k : dirty) {
                        if (inFlight.contains(k) || starved.get(k) > frame) {
                            continue;
                        }
                        oracle.add(k);
                    }
                    oracle.sort((a, b) -> Double.compare(
                            rank(coords.get(a), a, inFrustum, camX, camY, camZ),
                            rank(coords.get(b), b, inFrustum, camX, camY, camZ)));
                    long[] keys = new long[12];
                    double[] distances = new double[12];
                    int picks = FacetTerrainDriver.pickNearestBuilds(dirty, starved,
                            inFlight, frame, camX, camY, camZ, limit, keys, distances,
                            inFrustum::contains);
                    int expected = Math.min(limit, oracle.size());
                    String where = "size " + size + " limit " + limit + " trial " + trial;
                    assertEquals(expected, picks, where);
                    for (int i = 0; i < expected; i++) {
                        assertEquals((long) oracle.get(i), keys[i], where + " pick " + i);
                        assertEquals(rank(coords.get(keys[i]), keys[i], inFrustum,
                                        camX, camY, camZ),
                                distances[i], 0.0, where + " rank " + i);
                    }
                }
            }
        }
    }

    private static double rank(int[] section, long k, Set<Long> inFrustum,
                               double camX, double camY, double camZ) {
        double d = rawDistanceSq(section, camX, camY, camZ);
        return inFrustum.contains(k) ? d : d + OFF_FRUSTUM_PENALTY;
    }

    @Test
    void farKeysStopReachingTheFrustumTestOnceTheWindowIsFull() {
        // Two near sections fill a limit-2 window; hundreds of far sections
        // all share one raw distance, so whichever order the set iterates,
        // at most the first two far keys can reach the frustum test before
        // the window's worst rank is at or below their raw distance (their
        // own rank when they fill it, the near rank once displaced). The
        // unpruned form tested every schedulable key.
        LongOpenHashSet dirty = new LongOpenHashSet();
        dirty.add(sectionKey(0, 0, 0));
        dirty.add(sectionKey(1, 0, 0));
        // Distinct sections at one raw distance from camera (8,8,8):
        // section-unit offsets with dx*dx+dy*dy+dz*dz == 65.
        int far = 0;
        for (int x = -8; x <= 8; x++) {
            for (int y = 0; y <= 8; y++) {
                for (int z = -8; z <= 8; z++) {
                    if (x * x + y * y + z * z == 65 && dirty.add(sectionKey(x, y, z))) {
                        far++;
                    }
                }
            }
        }
        assertTrue(far > 50, "fixture needs a real backlog, got " + far);
        AtomicInteger frustumTests = new AtomicInteger();
        long[] keys = new long[12];
        double[] distances = new double[12];
        int picks = FacetTerrainDriver.pickNearestBuilds(dirty,
                new Long2LongOpenHashMap(), new LongOpenHashSet(), 100L,
                8, 8, 8, 2, keys, distances,
                k -> {
                    frustumTests.incrementAndGet();
                    return true;
                });
        assertEquals(2, picks);
        assertEquals(sectionKey(0, 0, 0), keys[0]);
        assertEquals(sectionKey(1, 0, 0), keys[1]);
        assertTrue(frustumTests.get() <= 4,
                "frustum tests " + frustumTests.get() + " for " + (far + 2)
                        + " dirty keys; far keys must prune before the test");
    }

    @Test
    void tieAtTheThresholdKeepsTheEarlierIteratedKey() {
        // Limit 1 and two sections at exactly the same raw distance: the
        // first in set-iteration order wins, the tied second is pruned by
        // the >= threshold (it could not displace under the strict <
        // replacement rule either), and a strictly nearer section still
        // displaces. Repeated calls over the same set agree.
        LongOpenHashSet dirty = new LongOpenHashSet();
        dirty.add(sectionKey(2, 0, 0));
        dirty.add(sectionKey(-2, 0, 0));
        long firstIterated = dirty.iterator().nextLong();
        long[] keys = new long[12];
        double[] distances = new double[12];
        for (int call = 0; call < 3; call++) {
            int picks = FacetTerrainDriver.pickNearestBuilds(dirty,
                    new Long2LongOpenHashMap(), new LongOpenHashSet(), 100L,
                    8, 8, 8, 1, keys, distances, k -> true);
            assertEquals(1, picks);
            assertEquals(firstIterated, keys[0], "call " + call);
        }
        dirty.add(sectionKey(0, 0, 0));
        int picks = FacetTerrainDriver.pickNearestBuilds(dirty,
                new Long2LongOpenHashMap(), new LongOpenHashSet(), 100L,
                8, 8, 8, 1, keys, distances, k -> true);
        assertEquals(1, picks);
        assertEquals(sectionKey(0, 0, 0), keys[0],
                "a strictly nearer key still displaces the tied winner");
    }

    @Test
    void excludedKeysNeverOccupyTheWindowOrBlockPruning() {
        // Every near section excluded (in-flight or cooling down), far
        // sections schedulable: the window fills from the far set exactly
        // as the unpruned walk did, and with everything excluded nothing
        // is picked however large the backlog.
        LongOpenHashSet dirty = new LongOpenHashSet();
        LongOpenHashSet inFlight = new LongOpenHashSet();
        Long2LongOpenHashMap starved = new Long2LongOpenHashMap();
        for (int x = 0; x < 4; x++) {
            long k = sectionKey(x, 0, 0);
            dirty.add(k);
            if (x % 2 == 0) {
                inFlight.add(k);
            } else {
                starved.put(k, 200L);
            }
        }
        for (int x = 10; x < 30; x++) {
            dirty.add(sectionKey(x, 0, 0));
        }
        long[] keys = new long[12];
        double[] distances = new double[12];
        int picks = FacetTerrainDriver.pickNearestBuilds(dirty, starved, inFlight,
                100L, 8, 8, 8, 4, keys, distances, k -> true);
        assertEquals(4, picks);
        for (int i = 0; i < 4; i++) {
            assertEquals(sectionKey(10 + i, 0, 0), keys[i], "pick " + i);
        }
        // Now exclude the far set too: empty result, no slot taken.
        for (int x = 10; x < 30; x++) {
            inFlight.add(sectionKey(x, 0, 0));
        }
        picks = FacetTerrainDriver.pickNearestBuilds(dirty, starved, inFlight,
                100L, 8, 8, 8, 4, keys, distances, k -> true);
        assertEquals(0, picks);
    }

    @Test
    void offFrustumWorstEntryStillAdmitsNearerVisibleKeys() {
        // While the window's worst entry is off-frustum (rank carries the
        // penalty) almost nothing prunes - the exact bound - and a farther
        // visible section still displaces a nearer off-frustum one, with
        // the leftover slots filled nearest-first off-frustum.
        LongOpenHashSet dirty = new LongOpenHashSet();
        dirty.add(sectionKey(0, 0, 0)); // nearest, off-frustum
        dirty.add(sectionKey(1, 0, 0)); // near, off-frustum
        dirty.add(sectionKey(6, 0, 0)); // far, in frustum
        dirty.add(sectionKey(4, 0, 0)); // mid, in frustum
        for (int x = 20; x < 60; x++) {
            dirty.add(sectionKey(x, 0, 0)); // far backlog, off-frustum
        }
        Set<Long> visible = new HashSet<>();
        visible.add(sectionKey(6, 0, 0));
        visible.add(sectionKey(4, 0, 0));
        long[] keys = new long[12];
        double[] distances = new double[12];
        int picks = FacetTerrainDriver.pickNearestBuilds(dirty,
                new Long2LongOpenHashMap(), new LongOpenHashSet(), 100L,
                8, 8, 8, 3, keys, distances, visible::contains);
        assertEquals(3, picks);
        assertEquals(sectionKey(4, 0, 0), keys[0]);
        assertEquals(sectionKey(6, 0, 0), keys[1]);
        assertEquals(sectionKey(0, 0, 0), keys[2]);
    }
}

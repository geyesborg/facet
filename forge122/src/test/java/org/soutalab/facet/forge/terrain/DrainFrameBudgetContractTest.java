package org.soutalab.facet.forge.terrain;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.terrain.lane1.SectionGeometryRaw;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CH-1 (S3 tail hunt, audit seats C1/C2 in S3TAIL-AUDIT-CHUNK-2026-12-09): the
 * per-frame budget contract of {@code FacetTerrainDriver.drainFinishedBuilds}.
 *
 * <p>Before CH-1 the drain counted only accepted uploads - against the count
 * cap and a wall budget consulted as {@code uploads > 0 && elapsed >= budget}
 * - so one frame's rebuild landings were not bounded as a whole: the frame's
 * first upload never faced the wall budget at all (C1), and under slab
 * pressure a frame could pay the toRaw + allocation-scan cost of refusal
 * after refusal, up to the whole pending cap, without either cap firing
 * because no attempt ever succeeded (C2). The contract pinned here:
 *
 * <ul>
 *   <li>every build the drain processes in a frame - accepted upload, slab
 *       refusal, stale drop, cancelled or exceptional completion - advances
 *       the same processed counter, and the drain stops starting new work
 *       once that counter reaches the per-frame cap (24) or the frame's
 *       wall budget (400us) is spent, whichever comes first;</li>
 *   <li>builds the budget leaves behind stay in pending whole and are
 *       processed by later frames' drains - deferred, never dropped.</li>
 * </ul>
 */
class DrainFrameBudgetContractTest {

    /** A backend whose store accepts (or refuses) every upload, for the drain. */
    private static final class BudgetBackend implements org.soutalab.facet.vulkan.FacetBackend {
        private final boolean accept;

        BudgetBackend(boolean accept) {
            this.accept = accept;
        }

        @Override
        public String getName() {
            return "drain-budget-test";
        }

        @Override
        public void updateTimings() {
        }

        @Override
        public String getTransferQueueDebugString() {
            return "";
        }

        @Override
        public void delete() {
        }

        @Override
        public boolean facet$lane1UploadSectionRaw(int x, int y, int z, SectionGeometryRaw raw) {
            return accept;
        }

        @Override
        public boolean facet$lane1HasSection(int x, int y, int z) {
            return accept;
        }
    }

    @Test
    void frameBudgetCountsProcessedBuildsAgainstCountAndWallCaps() {
        assertTrue(FacetTerrainDriver.drainWithinFrameBudget(0, 0L));
        assertTrue(FacetTerrainDriver.drainWithinFrameBudget(23, 399_999L));
        // The count cap is the uploads cap (24): the 25th processed build of a
        // frame waits for the next frame, whatever its outcome would have been.
        assertFalse(FacetTerrainDriver.drainWithinFrameBudget(24, 0L));
        // The wall budget (400us) binds from the first build on: there is no
        // uploads > 0 exemption left for a build to slip past it.
        assertFalse(FacetTerrainDriver.drainWithinFrameBudget(0, 400_000L));
        assertFalse(FacetTerrainDriver.drainWithinFrameBudget(1, 400_000L));
    }

    @Test
    void uploadsPastTheFrameCapAreDeferredWholeAndLandNextFrame() throws Exception {
        // 30 completed builds queued at once: one frame's drain may land at
        // most the cap (24); the other 6 stay pending and land next frame.
        FacetTerrainDriver driver = new FacetTerrainDriver();
        TerrainBuildScheduler scheduler = new TerrainBuildScheduler(2);
        org.soutalab.facet.vulkan.FacetBackend previous =
                org.soutalab.facet.vulkan.FacetBackends.current();
        org.soutalab.facet.vulkan.FacetBackends.install(new BudgetBackend(true));
        try {
            setFieldValue(driver, "scheduler", scheduler);
            setFieldValue(driver, "faceDataGeneration", Integer.valueOf(2));
            for (int i = 0; i < 30; i++) {
                long k = key(i, 0, i);
                longSet(driver, "present").add(k);
                queueCompleted(driver, k, new MeshBuffers());
            }
            // Wall-budget decoupling (q-facet-v040-0989): how many builds one
            // drain actually processes is bounded by the count cap AND the
            // 400us wall budget, so the exact per-frame count is a function of
            // machine speed (on a slow CI runner the wall budget can cut a
            // drain to a single build, and the CI rerun of PR #901 measured
            // a whole drain processing zero refusals). The wall budget
            // itself is pinned
            // deterministically by frameBudgetCountsProcessedBuildsAgainst-
            // CountAndWallCaps above; this test pins the count side only:
            // every drain lands at most the cap, accounts for exactly the
            // builds it landed, and leaves the rest pending whole until a
            // later drain lands them.
            int landed = 0;
            for (int frame = 0; frame < 200 && !pending(driver).isEmpty(); frame++) {
                drain(driver);
                int thisFrame = intField(driver, "frameUploads");
                assertTrue(thisFrame >= 0 && thisFrame <= 24,
                        "one frame's drain lands between 0 and the per-frame cap, was " + thisFrame);
                landed += thisFrame;
                assertEquals(landed, longSet(driver, "resident").size());
                assertEquals(30 - landed, pending(driver).size(),
                        "the builds over the budget stay pending, neither dropped nor half-removed");
            }
            assertEquals(30, landed, "the deferred builds landed, not starved");
            assertEquals(30, longSet(driver, "resident").size());
            assertTrue(pending(driver).isEmpty(), "the deferred builds landed, not starved");
        } finally {
            org.soutalab.facet.vulkan.FacetBackends.install(previous);
            scheduler.close();
        }
    }

    @Test
    void refusalsConsumeTheFrameBudgetInsteadOfLoopingInsideOneFrame() throws Exception {
        // C2: a refused upload pays toRaw + the slab allocation scans and then
        // re-dirties the section. 40 refused builds queued at once must not all
        // be paid inside one frame: the processed cap (24) leaves the rest
        // pending for later frames.
        FacetTerrainDriver driver = new FacetTerrainDriver();
        TerrainBuildScheduler scheduler = new TerrainBuildScheduler(2);
        org.soutalab.facet.vulkan.FacetBackend previous =
                org.soutalab.facet.vulkan.FacetBackends.current();
        org.soutalab.facet.vulkan.FacetBackends.install(new BudgetBackend(false));
        try {
            setFieldValue(driver, "scheduler", scheduler);
            setFieldValue(driver, "faceDataGeneration", Integer.valueOf(2));
            for (int i = 0; i < 40; i++) {
                long k = key(i, 0, i);
                longSet(driver, "present").add(k);
                queueCompleted(driver, k, new MeshBuffers());
            }
            // Same wall-budget decoupling as the uploads test: per-frame
            // refusal counts vary with machine speed, so pin the invariants
            // instead - each drain pays at most the processed cap, every
            // refusal is accounted against pending, and later drains process
            // the rest. frameRefusals is cumulative between setupTerrain
            // resets (only frameUploads is reassigned per drain).
            for (int frame = 0; frame < 200 && !pending(driver).isEmpty(); frame++) {
                int refusalsBefore = intField(driver, "frameRefusals");
                drain(driver);
                int thisFrame = intField(driver, "frameRefusals") - refusalsBefore;
                assertTrue(thisFrame >= 0 && thisFrame <= 24,
                        "one frame pays between 0 and the processed cap of refusals, was " + thisFrame);
                assertEquals(40 - intField(driver, "frameRefusals"), pending(driver).size(),
                        "the unprocessed refusals stay pending for later frames");
            }
            assertEquals(40, intField(driver, "frameRefusals"),
                    "the remaining refusals are processed by later frames");
            assertTrue(pending(driver).isEmpty());
        } finally {
            org.soutalab.facet.vulkan.FacetBackends.install(previous);
            scheduler.close();
        }
    }

    @Test
    void cancelledBuildsConsumeTheFrameBudgetToo() throws Exception {
        // The silent-drop paths were the other half of C2: a cancelled
        // completion used to be dropped with a bare continue, counted by no
        // budget at all.
        FacetTerrainDriver driver = new FacetTerrainDriver();
        TerrainBuildScheduler scheduler = new TerrainBuildScheduler(2);
        org.soutalab.facet.vulkan.FacetBackend previous =
                org.soutalab.facet.vulkan.FacetBackends.current();
        org.soutalab.facet.vulkan.FacetBackends.install(new BudgetBackend(true));
        try {
            setFieldValue(driver, "scheduler", scheduler);
            setFieldValue(driver, "faceDataGeneration", Integer.valueOf(2));
            @SuppressWarnings("unchecked")
            Map<Long, CompletableFuture<MeshBuffers>> pending =
                    (Map<Long, CompletableFuture<MeshBuffers>>) field(driver, "pending");
            Long2LongOpenHashMap stamps = (Long2LongOpenHashMap) field(driver, "pendingSinceMillis");
            Long2IntOpenHashMap generations =
                    (Long2IntOpenHashMap) field(driver, "pendingBuildGenerations");
            for (int i = 0; i < 40; i++) {
                long k = key(i, 0, i);
                CompletableFuture<MeshBuffers> cancelled = new CompletableFuture<>();
                cancelled.cancel(false);
                pending.put(k, cancelled);
                stamps.put(k, System.currentTimeMillis());
                generations.put(k, 2);
            }
            // Same wall-budget decoupling as the uploads test: per-frame
            // drop counts vary with machine speed, so pin the invariants -
            // each drain drops at most the cap, the census counts exactly
            // the builds dropped so far, and later drains drop the rest.
            for (int frame = 0; frame < 200 && !pending.isEmpty(); frame++) {
                int pendingBefore = pending.size();
                drain(driver);
                int dropped = pendingBefore - pending.size();
                assertTrue(dropped >= 0 && dropped <= 24,
                        "cancelled drops are processed builds: one frame drops between 0 and the cap, was "
                                + dropped);
                int cancelledTotal = 40 - pending.size();
                assertTrue(driver.censusLine().contains("buildFailuresCancelled=" + cancelledTotal),
                        driver.censusLine());
            }
            assertTrue(pending.isEmpty(),
                    "the remaining cancelled builds are dropped by later frames");
            assertTrue(driver.censusLine().contains("buildFailuresCancelled=40"),
                    driver.censusLine());
        } finally {
            org.soutalab.facet.vulkan.FacetBackends.install(previous);
            scheduler.close();
        }
    }

    // ---- fixtures ----------------------------------------------------------------

    private static void queueCompleted(FacetTerrainDriver driver, long k, MeshBuffers buffers) {
        pending(driver).put(k, CompletableFuture.completedFuture(buffers));
        ((Long2LongOpenHashMap) field(driver, "pendingSinceMillis"))
                .put(k, System.currentTimeMillis());
        ((Long2IntOpenHashMap) field(driver, "pendingBuildGenerations")).put(k, 2);
    }

    private static void drain(FacetTerrainDriver driver) throws Exception {
        Method drain = FacetTerrainDriver.class.getDeclaredMethod("drainFinishedBuilds");
        drain.setAccessible(true);
        drain.invoke(driver);
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFF) << 42) | ((long) (z & 0x3FFFFF) << 20) | (y & 0xFFFFF);
    }

    @SuppressWarnings("unchecked")
    private static Long2ObjectMap<CompletableFuture<MeshBuffers>> pending(FacetTerrainDriver driver) {
        return (Long2ObjectMap<CompletableFuture<MeshBuffers>>) field(driver, "pending");
    }

    private static LongOpenHashSet longSet(FacetTerrainDriver driver, String name) {
        return (LongOpenHashSet) field(driver, name);
    }

    private static int intField(Object target, String fieldName) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            return field.getInt(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Object field(Object target, String fieldName) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void setFieldValue(Object target, String fieldName, Object value) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}

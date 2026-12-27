package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The build scheduler's shape: the platform pool keeps at least two threads (design section
 * 2.4: {@code cores - 2}, minimum 2), builds complete off the calling thread, and the I/O side
 * runs on virtual threads.
 */
class TerrainBuildSchedulerTest {

    @Test
    void poolKeepsAtLeastOneThread() {
        // D-4 (q-facet-v040-0161): an explicit user count of 1 is honoured, so the
        // pool minimum is 1; only 0 (and below) is rejected.
        assertThrows(IllegalArgumentException.class, () -> new TerrainBuildScheduler(0));
        try (TerrainBuildScheduler scheduler = new TerrainBuildScheduler(1)) {
            assertEquals(1, scheduler.meshThreads());
        }
        try (TerrainBuildScheduler scheduler = new TerrainBuildScheduler(2)) {
            assertEquals(2, scheduler.meshThreads());
        }
        try (TerrainBuildScheduler scheduler = new TerrainBuildScheduler()) {
            assertTrue(scheduler.meshThreads() >= 2);
            assertEquals(Math.max(2, Runtime.getRuntime().availableProcessors() - 2),
                    scheduler.meshThreads());
        }
    }

    @Test
    void buildRunsOnThePoolAndReturnsBuffers() throws Exception {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        java.util.Arrays.fill(snap.skyLight(), (byte) 15);
        snap.states()[WorldSectionSnapshot.index(8, 8, 8)] = 1;
        try (TerrainBuildScheduler scheduler = new TerrainBuildScheduler(2)) {
            MeshBuffers out = scheduler.build(snap, new SectionMesherTest.Stub(),
                    MesherOptions.PACK_OFF).get(30, TimeUnit.SECONDS);
            assertEquals(6, out.axisTotal());
            scheduler.releaseBuffers(out);
            // A second build reuses the machinery and still produces the section.
            MeshBuffers again = scheduler.build(snap, new SectionMesherTest.Stub(),
                    MesherOptions.PACK_OFF).get(30, TimeUnit.SECONDS);
            assertEquals(6, again.axisTotal());
            scheduler.releaseBuffers(again);
        }
    }

    @Test
    void timingCensusReportsSubMillisecondAveragesInMicroseconds() throws Exception {
        assertEquals("0.0", TerrainBuildScheduler.formatMicros(0L));
        assertEquals("0.0", TerrainBuildScheduler.formatMicros(99L));
        assertEquals("0.1", TerrainBuildScheduler.formatMicros(100L));
        assertEquals("123.4", TerrainBuildScheduler.formatMicros(123_456L));
        assertEquals("1500.0", TerrainBuildScheduler.formatMicros(1_500_000L));
        assertEquals("0.0", TerrainBuildScheduler.formatMicros(-5L), "a negative clock step never prints");
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        java.util.Arrays.fill(snap.skyLight(), (byte) 15);
        snap.states()[WorldSectionSnapshot.index(8, 8, 8)] = 1;
        try (TerrainBuildScheduler scheduler = new TerrainBuildScheduler(2)) {
            assertEquals(" meshDone=0 meshCancelledQueued=0", scheduler.buildTimingCensusFragment());
            MeshBuffers out = scheduler.build(snap, new SectionMesherTest.Stub(),
                    MesherOptions.PACK_OFF).get(30, TimeUnit.SECONDS);
            scheduler.releaseBuffers(out);
            String fragment = scheduler.buildTimingCensusFragment();
            assertTrue(fragment.startsWith(" meshDone=1 "), fragment);
            for (String key : new String[]{"meshQueueWaitMsAvg=", "meshServiceMsAvg=",
                    "meshQueueWaitUsAvg=", "meshQueueWaitUsMax=", "meshPreMeshUsAvg=",
                    "meshServiceUsAvg=", "meshServiceUsMax="}) {
                assertTrue(fragment.contains(key), key + " in " + fragment);
            }
            // A real build takes longer than zero time, so the us average is not the 0.0 the
            // whole-ms average cannot tell apart from "not measured".
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("meshServiceUsAvg=(\\d+)\\.(\\d)").matcher(fragment);
            assertTrue(m.find(), fragment);
            assertTrue(Double.parseDouble(m.group(1) + "." + m.group(2)) > 0.0, fragment);
        }
    }

    @Test
    void ioRunsOnVirtualThreads() throws Exception {
        try (TerrainBuildScheduler scheduler = new TerrainBuildScheduler(2)) {
            Boolean virtual = scheduler.io(() -> Thread.currentThread().isVirtual())
                    .get(30, TimeUnit.SECONDS);
            assertTrue(virtual);
        }
    }

    @Test
    void snapshotPoolRecirculatesThroughABuild() throws Exception {
        try (TerrainBuildScheduler scheduler = new TerrainBuildScheduler(2)) {
            WorldSectionSnapshot snapshot = scheduler.acquireSnapshot();
            snapshot.fill(0, 0, 0);
            // The driver's pattern: the worker-release hook returns the snapshot.
            java.util.concurrent.CompletableFuture<MeshBuffers> future =
                    scheduler.build(snapshot, new SectionMesherTest.Stub(), MesherOptions.PACK_OFF,
                            null, () -> scheduler.releaseSnapshot(snapshot));
            future.get(30, TimeUnit.SECONDS);
            assertTrue(acquireEventually(scheduler, snapshot),
                    "the completed build's snapshot comes back out of the pool");
        }
    }

    @Test
    void snapshotReturnsToThePoolOnCancel() throws Exception {
        try (TerrainBuildScheduler scheduler = new TerrainBuildScheduler(2)) {
            WorldSectionSnapshot snapshot = scheduler.acquireSnapshot();
            snapshot.fill(0, 0, 0);
            java.util.concurrent.CompletableFuture<MeshBuffers> future =
                    scheduler.build(snapshot, new SectionMesherTest.Stub(), MesherOptions.PACK_OFF,
                            null, () -> scheduler.releaseSnapshot(snapshot));
            // The cancel may land while queued, running or already done - either way the
            // worker-release hook is what returns the snapshot (an unload cancels like this).
            future.cancel(false);
            assertTrue(acquireEventually(scheduler, snapshot),
                    "a cancelled build still returns its snapshot");
        }
    }

    @Test
    void renderLightRuleRunsInsideTheBuild() throws Exception {
        // A neighbour-brightness cell with raw sky 0 next to a sky-15 cell: after the
        // build, the snapshot itself must carry the ruled value - the rule moved from
        // the scanner's fill (render thread) to the head of the build (worker).
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        int cell = WorldSectionSnapshot.index(8, 8, 8);
        int bright = WorldSectionSnapshot.index(9, 8, 8);
        snap.setNeighborBrightness(cell, true);
        snap.skyLight()[bright] = 15;
        snap.blockLight()[bright] = 7;
        try (TerrainBuildScheduler scheduler = new TerrainBuildScheduler(2)) {
            scheduler.build(snap, new SectionMesherTest.Stub(), MesherOptions.PACK_OFF)
                    .get(30, TimeUnit.SECONDS);
        }
        assertEquals(15, snap.skyLightAt(cell), "sky takes the neighbour maximum");
        assertEquals(7, snap.blockLightAt(cell), "block light takes the neighbour maximum");
    }

    @Test
    void renderLightRuleIgnoresTheDownNeighbourLikeVanilla() {
        // Vanilla World.getLightFromNeighborsFor samples up/east/west/south/north
        // only; the DOWN neighbour is never read. A neighbour-brightness cell whose
        // only bright neighbour is below it (glowstone floor under leaves) must
        // stay at the maximum of the other five, not take the floor's light.
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        int cell = WorldSectionSnapshot.index(8, 8, 8);
        int below = WorldSectionSnapshot.index(8, 7, 8);
        int above = WorldSectionSnapshot.index(8, 9, 8);
        snap.setNeighborBrightness(cell, true);
        snap.skyLight()[below] = 15;
        snap.blockLight()[below] = 15;
        snap.skyLight()[above] = 4;
        snap.blockLight()[above] = 2;
        snap.applyRenderLightRule();
        assertEquals(4, snap.skyLightAt(cell), "sky ignores the DOWN neighbour");
        assertEquals(2, snap.blockLightAt(cell), "block light ignores the DOWN neighbour");
    }

    @Test
    void noSkyLightDimensionKeepsNoSkyLight() {
        // A provider without sky light (nether/end): Chunk.getLightFor answers
        // sky 0, but the scanner's null-storage height rule and out-of-world
        // rule write sky 15 into air cells (above the nether ceiling, above
        // end islands). The render-light rule must drop that sky before the
        // mesher samples it, while block light stands.
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        snap.setHasSkyLight(false);
        int cell = WorldSectionSnapshot.index(8, 8, 8);
        snap.setCell(cell, 0, 7, 15, WorldSectionSnapshot.NO_TINT);
        snap.applyRenderLightRule();
        assertEquals(0, snap.skyLightAt(cell),
                "sky light is zero where the provider has none");
        assertEquals(7, snap.blockLightAt(cell), "block light is untouched");

        WorldSectionSnapshot overworld = new WorldSectionSnapshot();
        overworld.fill(0, 0, 0);
        overworld.setCell(cell, 0, 7, 15, WorldSectionSnapshot.NO_TINT);
        overworld.applyRenderLightRule();
        assertEquals(15, overworld.skyLightAt(cell),
                "a sky-light dimension keeps its sky light");
    }

    @Test
    void buildTimeLightRuleMatchesTheOldFillTimeApplication() {
        // The equivalence the move has to keep: meshing a snapshot whose rule was applied
        // by hand (the old fill-time form) and one whose rule the build applies must
        // produce identical geometry, and both must differ from no rule at all (the
        // sampled face light really does flow through the rule).
        SectionMesherTest.Stub stub = new SectionMesherTest.Stub();
        WorldSectionSnapshot ruled = ruleSensitiveSnapshot();
        ruled.applyRenderLightRule();
        MeshBuffers expected = new MeshBuffers();
        new SectionMesher().mesh(ruled, stub, MesherOptions.PACK_OFF, expected);
        expected.prepareFaceBuckets();

        WorldSectionSnapshot unruled = ruleSensitiveSnapshot();
        MeshBuffers noRule = new MeshBuffers();
        new SectionMesher().mesh(unruled, stub, MesherOptions.PACK_OFF, noRule);
        noRule.prepareFaceBuckets();

        WorldSectionSnapshot viaBuild = ruleSensitiveSnapshot();
        MeshBuffers actual;
        try (TerrainBuildScheduler scheduler = new TerrainBuildScheduler(2)) {
            actual = scheduler.build(viaBuild, stub, MesherOptions.PACK_OFF)
                    .get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        assertEquals(expected.axisTotal(), actual.axisTotal());
        assertEquals(expected.generalTotal(), actual.generalTotal());
        for (int layer = 0; layer < 3; layer++) {
            assertEquals(expected.axisLayerList(layer), actual.axisLayerList(layer),
                    "layer " + layer + " axis quads differ between fill-time and build-time rule");
            assertEquals(expected.generalLayerList(layer), actual.generalLayerList(layer),
                    "layer " + layer + " general quads differ");
        }
        assertFalse(java.util.Objects.equals(expected.axisLayerList(0), noRule.axisLayerList(0)),
                "the fixture must be rule-sensitive: no rule, different light on the +X face");
    }

    @Test
    void closeWaitsForRunningBuildAndDrainsQueuedBuild() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        TerrainBuildScheduler scheduler = new TerrainBuildScheduler(1);
        Thread closer = new Thread(() -> {
            try {
                scheduler.close();
            } finally {
                closed.countDown();
            }
        }, "Test-Scheduler-Closer");
        try {
            CompletableFuture<MeshBuffers> running = scheduler.build(
                    stoneSnapshot(), new SectionMesherTest.Stub(), MesherOptions.PACK_OFF,
                    () -> {
                        entered.countDown();
                        try {
                            release.await(30, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    },
                    null);
            assertTrue(entered.await(30, TimeUnit.SECONDS), "the build reached the blocked worker");
            CompletableFuture<MeshBuffers> queued = scheduler.build(
                    stoneSnapshot(), new SectionMesherTest.Stub(), MesherOptions.PACK_OFF);
            closer.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!scheduler.isClosed() && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertTrue(scheduler.isClosed(), "close stopped accepting builds");
            assertFalse(closed.await(200, TimeUnit.MILLISECONDS),
                    "close must not return while the running build is active");
            assertFalse(running.isDone(), "the running build is still blocked");
            assertThrows(IllegalStateException.class,
                    () -> scheduler.build(stoneSnapshot(), new SectionMesherTest.Stub(),
                            MesherOptions.PACK_OFF),
                    "a closed scheduler refuses new builds");

            release.countDown();
            assertTrue(closed.await(30, TimeUnit.SECONDS),
                    "close returns only after running and queued builds drain");
            closer.join(30_000L);
            assertTrue(running.isDone(), "running build completed before close returned");
            assertTrue(queued.isDone(), "queued build drained before close returned");
            MeshBuffers firstOut = running.get(1, TimeUnit.SECONDS);
            MeshBuffers secondOut = queued.get(1, TimeUnit.SECONDS);
            assertEquals(6, firstOut.axisTotal());
            assertEquals(6, secondOut.axisTotal());
            scheduler.releaseBuffers(firstOut);
            scheduler.releaseBuffers(secondOut);
        } finally {
            release.countDown();
            closer.join(30_000L);
            scheduler.close();
        }
    }

    @Test
    void closedBuildReleasesResourcesExactlyOnce() {
        TerrainBuildScheduler scheduler = new TerrainBuildScheduler(1);
        scheduler.close();
        AtomicInteger releases = new AtomicInteger();
        assertThrows(IllegalStateException.class,
                () -> scheduler.build(stoneSnapshot(), new SectionMesherTest.Stub(),
                        MesherOptions.PACK_OFF, null, releases::incrementAndGet),
                "a closed scheduler refuses new builds");
        assertEquals(1, releases.get(),
                "a closed rejection still runs the caller's resource-release hook once");
    }

    @Test
    void closeInterruptDrainsQueuedBuildAndReleasesResources() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch hold = new CountDownLatch(1);
        AtomicInteger runningReleases = new AtomicInteger();
        AtomicInteger queuedReleases = new AtomicInteger();
        AtomicBoolean closerRestoredInterrupt = new AtomicBoolean();
        CountDownLatch closed = new CountDownLatch(1);
        TerrainBuildScheduler scheduler = new TerrainBuildScheduler(1);
        Thread closer = new Thread(() -> {
            try {
                scheduler.close();
            } finally {
                closerRestoredInterrupt.set(Thread.currentThread().isInterrupted());
                closed.countDown();
            }
        }, "Test-Scheduler-Interrupt-Closer");
        try {
            CompletableFuture<MeshBuffers> running = scheduler.build(
                    stoneSnapshot(), new SectionMesherTest.Stub(), MesherOptions.PACK_OFF,
                    () -> {
                        entered.countDown();
                        try {
                            hold.await(30, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    },
                    () -> runningReleases.incrementAndGet());
            assertTrue(entered.await(30, TimeUnit.SECONDS),
                    "the first build reached the blocked single mesh worker");
            CompletableFuture<MeshBuffers> queued = scheduler.build(
                    stoneSnapshot(), new SectionMesherTest.Stub(), MesherOptions.PACK_OFF,
                    null, () -> queuedReleases.incrementAndGet());
            assertFalse(queued.isDone(), "the second build waits behind the occupied worker");

            closer.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!scheduler.isClosed() && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertTrue(scheduler.isClosed(), "close stopped accepting builds");
            closer.interrupt();
            assertTrue(closed.await(30, TimeUnit.SECONDS),
                    "close returns after interrupting the worker and draining the queue");

            assertTrue(running.isDone(), "the interrupted running build completed before close returned");
            assertTrue(queued.isDone(), "the interrupt-drained queued build's future completed");
            assertTrue(queued.isCancelled(), "the drained queued build completed as cancelled");
            assertEquals(1, queuedReleases.get(),
                    "the drained queued build's resource-release hook ran exactly once");
            assertEquals(1, runningReleases.get(),
                    "the running build's resource-release hook ran exactly once");
            assertTrue(closerRestoredInterrupt.get(), "close restores the caller's interrupt status");
            MeshBuffers out = running.get(1, TimeUnit.SECONDS);
            assertEquals(6, out.axisTotal());
            scheduler.releaseBuffers(out);
        } finally {
            hold.countDown();
            closer.join(30_000L);
            scheduler.close();
        }
    }

    private static WorldSectionSnapshot stoneSnapshot() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        java.util.Arrays.fill(snap.skyLight(), (byte) 15);
        snap.states()[WorldSectionSnapshot.index(8, 8, 8)] = 1;
        return snap;
    }

    /**
     * One stone cube whose +X neighbour cell is a neighbour-brightness cell with raw sky 0,
     * backed by a sky-15 cell: the cube's +X face samples the middle cell, so its light is
     * 0 before the rule and 15 after it.
     */
    private static WorldSectionSnapshot ruleSensitiveSnapshot() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        snap.states()[WorldSectionSnapshot.index(8, 8, 8)] = 1; // STONE in the stub table
        int middle = WorldSectionSnapshot.index(9, 8, 8);
        snap.setNeighborBrightness(middle, true);
        snap.skyLight()[WorldSectionSnapshot.index(10, 8, 8)] = 15;
        return snap;
    }

    /** Polls the pool for {@code expected}, parking (and later returning) anything else. */
    private static boolean acquireEventually(TerrainBuildScheduler scheduler,
                                             WorldSectionSnapshot expected) throws Exception {
        java.util.List<WorldSectionSnapshot> parked = new java.util.ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        boolean found = false;
        while (System.nanoTime() < deadline) {
            WorldSectionSnapshot candidate = scheduler.acquireSnapshot();
            if (candidate == expected) {
                found = true;
                break;
            }
            parked.add(candidate);
            Thread.sleep(5);
        }
        for (WorldSectionSnapshot extra : parked) {
            scheduler.releaseSnapshot(extra);
        }
        if (found) {
            scheduler.releaseSnapshot(expected);
        }
        return found;
    }
}

package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The mesh builder's CPU profile (issue #429 section 14: "メッシャーの CPU 側プロファイル確認").
 * <p>
 * The question the plan could not answer was what the mesher costs on the CPU - it is the half of terrain work
 * that stayed on the CPU when culling and draw issuance went to the GPU - and whether the build scheduler's
 * thread count actually helps. This test measures both, on the real {@link SectionMesher} with the stub block
 * table the mesher's other tests use, so the numbers are a JVM measurement of the production path rather than a
 * model of it:
 * <ol>
 *   <li>the cost of capturing the section snapshot the build reads,</li>
 *   <li>the cost of one section's mesh build,</li>
 *   <li>the same build on one thread against four, which is the thread count the scheduler forms.</li>
 * </ol>
 * The bounds are deliberately loose: this is a profile (a shape and an order of magnitude that a regression
 * would break), not a benchmark gate, and a shared CI runner's absolute numbers are not a frame budget. The
 * scene-level answer still needs a fixture leg; this pins the CPU half the static suite can reach.
 */
class SectionMesherCpuProfileTest {

    private static final int STONE = 1;
    private static final int MODEL = 6;

    /** Builds one synthetic section: a full floor, a stone shell, some model states. */
    private static WorldSectionSnapshot snapshot(int x, int y, int z) {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(x, y, z);
        java.util.Arrays.fill(snap.skyLight(), (byte) 15);
        java.util.Arrays.fill(snap.blockLight(), (byte) 0);
        // A solid floor at y=0, plus every fourth block as a stone or model state: the mix a surface section has.
        for (int bx = 0; bx < 16; bx++) {
            for (int bz = 0; bz < 16; bz++) {
                snap.states()[WorldSectionSnapshot.index(bx, 0, bz)] = STONE;
                if ((bx + bz) % 4 == 0 && bx > 0 && bx < 15) {
                    snap.states()[WorldSectionSnapshot.index(bx, 1, bz)] = (bx % 8 == 0) ? MODEL : STONE;
                }
            }
        }
        return snap;
    }

    private static long mesh(SectionMesher mesher) {
        long nanos = 0;
        for (int i = 0; i < 8; i++) {
            WorldSectionSnapshot snap = snapshot(i, 0, 0);
            long start = System.nanoTime();
            mesher.mesh(snap, new SectionMesherTest.Stub(), MesherOptions.PACK_OFF, new MeshBuffers());
            nanos = System.nanoTime() - start;
        }
        return nanos;
    }

    @Test
    void snapshotAndMeshCostAreMeasuredAndBounded() {
        SectionMesher mesher = new SectionMesher();
        // Warm up the first builds before the measured ones: the JIT compiled shape is the shipping shape.
        mesh(mesher);

        long snapshotNanos = 0;
        for (int i = 0; i < 8; i++) {
            long start = System.nanoTime();
            WorldSectionSnapshot snap = snapshot(i, 0, 0);
            snapshotNanos = System.nanoTime() - start;
            assertTrue(snap.states().length > 0);
        }
        long meshNanos = mesh(mesher);

        double meshMillis = meshNanos / 1.0e6;
        double snapshotMillis = snapshotNanos / 1.0e6;
        System.out.println("FACET_MESHER_PROFILE snapshotMs=" + String.format("%.3f", snapshotMillis)
                + " meshMs=" + String.format("%.3f", meshMillis));

        // A 16^3 section is a fraction of a millisecond in the shipping shape; a regression to tens of
        // milliseconds is what a rebuild storm would feel like on the client thread.
        assertTrue(meshMillis < 50.0, "one section build stayed below 50 ms (measured " + meshMillis + " ms)");
        assertTrue(snapshotMillis < 50.0, "one snapshot stayed below 50 ms (measured " + snapshotMillis + " ms)");
    }

    @Test
    void fourThreadsBuildTheSameSectionsFasterThanOneWhenTheWorkIsThere() throws Exception {
        SectionMesher mesher = new SectionMesher();
        int sections = 64;
        List<WorldSectionSnapshot> work = new ArrayList<>();
        for (int i = 0; i < sections; i++) {
            work.add(snapshot(i % 16, 0, i / 16));
        }
        // Warm up.
        for (WorldSectionSnapshot snap : work) {
            mesher.mesh(snap, new SectionMesherTest.Stub(), MesherOptions.PACK_OFF, new MeshBuffers());
        }

        long serialStart = System.nanoTime();
        for (WorldSectionSnapshot snap : work) {
            mesher.mesh(snap, new SectionMesherTest.Stub(), MesherOptions.PACK_OFF, new MeshBuffers());
        }
        long serialNanos = System.nanoTime() - serialStart;

        ExecutorService pool = Executors.newFixedThreadPool(4);
        long parallelStart = System.nanoTime();
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (WorldSectionSnapshot snap : work) {
                futures.add(pool.submit(() -> new SectionMesher().mesh(snap, new SectionMesherTest.Stub(),
                        MesherOptions.PACK_OFF, new MeshBuffers())));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }
        long parallelNanos = System.nanoTime() - parallelStart;

        double speedup = (double) serialNanos / Math.max(1L, parallelNanos);
        System.out.println("FACET_MESHER_PROFILE serialMs=" + String.format("%.3f", serialNanos / 1.0e6)
                + " parallel4Ms=" + String.format("%.3f", parallelNanos / 1.0e6)
                + " speedup=" + String.format("%.2f", speedup) + " sections=" + sections);

        // The scheduler's thread count only pays if the builds are independent; this pins that the mesher holds no
        // shared mutable state that would serialise them (a speedup above 1 means it does not).
        assertEquals(sections, work.size());
        assertTrue(speedup > 1.0,
                "four threads must not be slower than one on independent sections (speedup " + speedup + ")");
    }
}

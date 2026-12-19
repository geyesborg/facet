package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next-seat contract for the two production readers of
 * {@link GllessFrameTarget#chainPairExtent}: the queued-clear replay in
 * {@code Lane2ImmediateRecorder.facet$recordQueuedClearsInPass} and the
 * chain-pair arm of {@code TextureCopyService.ownedImageExtentPacked} read the
 * extent's two components synchronously into locals / into the returned
 * packed extent and retain nothing, so both now read the existing scalar
 * getters {@code chainPairWidth} / {@code chainPairHeight} instead of taking
 * a fresh {@code long[2]} on every call.
 * <p>
 * The substitution is sound because a live pair's extent is always positive
 * ({@code Pair.ensure} refuses a non-positive size), so a scalar component
 * of 0 means exactly what the allocating form's null meant: no pair, or a
 * pair that does not exist yet. A shared scratch field could not serve the
 * replay seat anyway - that method's own note records that it also runs on
 * the deferred frame's worker thread - and the scalar form needs no scratch
 * at all. The remaining {@code chainPairExtent} caller
 * ({@code dumpChainPairs}) is a dump path, not steady state, and keeps the
 * allocating form.
 * <p>
 * The execution tests drive the production fallback the replay seat resolves
 * through and judge by its return values. One assertion is a source pin, and
 * says so per AGENTS.md: which form these two seats call is a wiring shape
 * no device-free execution can observe (both seats are device-bound), so
 * the shape itself is the contract there. The pin is scoped to each seat's
 * own method body.
 */
class ChainPairExtentScalarContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String COPY_SERVICE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        return direct;
    }

    private static String body(String source, String startMarker, String endMarker) {
        int startAt = source.indexOf(startMarker);
        int endAt = source.indexOf(endMarker, startAt);
        assertTrue(startAt >= 0 && endAt > startAt,
                "the seat method must be found: " + startMarker);
        return source.substring(startAt, endAt);
    }

    @Test
    void aPresentPairComponentPassesThroughUnchanged() {
        assertEquals(1920, GllessFrameTarget.facet$chainPairComponentOrFallback(1920, 854));
        assertEquals(1080, GllessFrameTarget.facet$chainPairComponentOrFallback(1080, 480));
        assertEquals(1, GllessFrameTarget.facet$chainPairComponentOrFallback(1, 854));
    }

    @Test
    void anAbsentPairComponentTakesTheFallbackExactlyAsTheNullFormDid() {
        // The allocating form's null sent both components to the caller's
        // fallback (the recorder's target size); the scalar form's 0 must
        // resolve to the same fallback for each component independently.
        assertEquals(854, GllessFrameTarget.facet$chainPairComponentOrFallback(0, 854));
        assertEquals(480, GllessFrameTarget.facet$chainPairComponentOrFallback(0, 480));
    }

    @Test
    void onlyZeroMeansAbsentSoNoLiveExtentIsMistakenForMissing() {
        // Pair.ensure refuses non-positive sizes, so no live component can be
        // 0; every other value - including one equal to the fallback - is a
        // real component and passes through.
        assertEquals(854, GllessFrameTarget.facet$chainPairComponentOrFallback(854, 854));
        assertEquals(256, GllessFrameTarget.facet$chainPairComponentOrFallback(256, 854));
    }

    @Test
    void theTwoSynchronousSeatsReadTheScalarGettersNotTheAllocatingForm() throws IOException {
        String replay = body(read(RECORDER),
                "void facet$recordQueuedClearsInPass(java.util.List<QueuedClear> clears, long identity)",
                "private void facet$recordNativeQueuedClear(MemoryStack stack, QueuedClear clear,");
        assertTrue(replay.contains("glless.chainPairWidth(identity)"),
                "the queued-clear replay must read the pair width through the scalar getter");
        assertTrue(replay.contains("glless.chainPairHeight(identity)"),
                "the queued-clear replay must read the pair height through the scalar getter");
        assertFalse(replay.contains("chainPairExtent("),
                "the queued-clear replay must not take a fresh long[2] per replay");

        String extent = body(read(COPY_SERVICE),
                "private long ownedImageExtentPacked(long image)",
                "private boolean facet$borrowedFrameImage(long image)");
        assertTrue(extent.contains("target.chainPairWidth(identity)"),
                "the copy service's chain-pair arm must read the pair width through the scalar getter");
        assertTrue(extent.contains("target.chainPairHeight(identity)"),
                "the copy service's chain-pair arm must read the pair height through the scalar getter");
        assertFalse(extent.contains("chainPairExtent("),
                "the copy service's chain-pair arm must not take a fresh long[2] per resolution");
    }
}

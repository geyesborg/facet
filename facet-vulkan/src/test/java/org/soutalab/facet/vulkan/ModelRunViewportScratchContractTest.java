package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next55 scratch contract for the deferred model-run flush
 * ({@link Lane2ImmediateRecorder#facet$flushPendingModelRun}): the viewport/scissor
 * rectangle the flush hands to {@code facet$issueViewportScissor} is the recorder's
 * reused {@code viewportRectScratch} refilled in place through
 * {@code facet$viewportScissorRectInto}, not a fresh {@code int[8]} from the allocating
 * {@code facet$viewportScissorRect} form on every flush.
 * <p>
 * The execution tests drive the production into-form the flush now calls and judge by
 * the returned state: the same array instance comes back, its length stays exactly
 * eight, every component is overwritten on a refill (including the clipped and the
 * empty-intersection paths, which take different branches), and the values equal the
 * allocating form's for the same inputs, so the swap is an equivalence transform.
 * That is sound because the consumer reads the rectangle synchronously:
 * {@code facet$issueViewportScissor} copies all eight components into locals at its
 * head and retains nothing, and no other user of the scratch runs between the fill
 * and that read - the group path and the donor-segment flush, the scratch's other
 * users, each consume their own fill the same way before returning.
 * <p>
 * One assertion is a source pin, and says so per AGENTS.md: which overload the flush
 * calls is a wiring shape no device-free execution can observe (the flush itself is
 * device-bound), so the shape itself is the contract there. The pin is scoped to the
 * flush method body only; the allocating form stays for the pure-form tests.
 */
class ModelRunViewportScratchContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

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

    @Test
    void theFillReturnsTheScratchCarryingTheSameRectangleAsTheAllocatingForm() {
        int[] scratch = new int[8];
        int[] filled = Lane2ImmediateRecorder.facet$viewportScissorRectInto(
                new int[] {0, 0, 1280, 720}, new int[] {0, 276, 639, 84}, true, 1280, 720, scratch);
        assertSame(scratch, filled);
        assertEquals(8, filled.length);
        assertArrayEquals(new int[] {0, 0, 1280, 720, 0, 276, 639, 84}, filled);
        assertArrayEquals(
                Lane2ImmediateRecorder.facet$viewportScissorRect(
                        new int[] {0, 0, 1280, 720}, new int[] {0, 276, 639, 84}, true, 1280, 720),
                filled);
    }

    @Test
    void aSecondFillLeavesNothingOfTheFirstRectangle() {
        int[] scratch = new int[8];
        Lane2ImmediateRecorder.facet$viewportScissorRectInto(
                new int[] {0, 0, 1280, 720}, null, false, 1280, 720, scratch);
        assertArrayEquals(new int[] {0, 0, 1280, 720, 0, 0, 1280, 720}, scratch);
        // A disjoint clip takes the zero-extent branch: every component of the first
        // rectangle must be gone, not just the scissor half.
        int[] filled = Lane2ImmediateRecorder.facet$viewportScissorRectInto(
                new int[] {0, 0, 100, 100}, new int[] {500, 500, 10, 10}, true, 1280, 720, scratch);
        assertSame(scratch, filled);
        assertArrayEquals(new int[] {0, 0, 100, 100, 500, 500, 0, 0}, filled);
    }

    @Test
    void theFlushFillsTheRecorderScratchThroughTheIntoForm() throws IOException {
        String recorder = read(RECORDER);
        int flushAt = recorder.indexOf("void facet$flushPendingModelRun()");
        int endAt = recorder.indexOf("facet$siblingSetEvicted", flushAt);
        assertTrue(flushAt >= 0 && endAt > flushAt, "the flush method must be found");
        String flush = recorder.substring(flushAt, endAt);
        assertTrue(flush.contains("facet$viewportScissorRectInto(runViewport, this.pendingModelScissorBox,"),
                "the flush must compute its rectangle through the into-form");
        assertTrue(flush.contains("this.viewportRectScratch"),
                "the flush must fill the recorder's reused scratch");
        assertFalse(flush.contains("facet$viewportScissorRect(runViewport"),
                "the flush must not allocate a fresh int[8] through the allocating form");
    }
}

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
 * The #1822 next64 scratch contract for the pair-clear colour arrays in
 * {@link Lane2ImmediateRecorder#recordImmediateOnlyPass} (next57 census candidate 3;
 * the census named the enclosing method as {@code flushImmediateWindow}, the arms
 * actually sit in {@code recordImmediateOnlyPass}, the window-open path it delegates
 * into - the same correction next58 recorded for candidate 1). Three arms allocated
 * a fresh {@code float[4]} per pair clear: the shared-depth handoff arm's depth-only
 * array, the latched arm's pending-clear colour, and the standalone arm's live
 * clear-colour read target. All three now go through the recorder's reused
 * {@code pairClearColourScratch}.
 * <p>
 * The execution tests drive the production fill the handoff and latched arms call
 * ({@code fillRoutedClearColour}) and judge by the returned state: the same array
 * instance comes back, its length stays exactly four, and every component is
 * overwritten, including the handoff arm's all-zero refill, which reproduces the
 * fresh array it replaces (that arm's mask {@code 0x0100} has no colour bit, so
 * {@code Pair.clearWith} never reads the components). The standalone arm writes the
 * same scratch through {@code FramebufferClearState.clearColor(float[])}, which
 * fills all four components by the same contract. Equivalence rests on the arms
 * running sequentially inside one window record: each consumer
 * ({@code applyGameClearToChainPair} into {@code Pair.clearWith}, which copies the
 * components into the recorded clear values synchronously, and the pair-clear audit
 * print) reads the array before any later arm can refill it, and nothing on the
 * clear path re-enters {@code recordImmediateOnlyPass}.
 * <p>
 * One assertion is a source pin, and says so per AGENTS.md: which array the arms
 * pass is a wiring shape no device-free execution can observe (the window record
 * itself is device-bound), so the shape itself is the contract there. The pin is
 * scoped to the {@code recordImmediateOnlyPass} body.
 */
class PairClearColourScratchContractTest {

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
    void theFillReturnsTheScratchCarryingOnlyTheNewColour() {
        float[] scratch = {9.0f, 8.0f, 7.0f, 6.0f};
        float[] filled = Lane2ImmediateRecorder.fillRoutedClearColour(scratch, 0.25f, 0.5f, 0.75f, 1.0f);
        assertSame(scratch, filled);
        assertEquals(4, filled.length);
        assertArrayEquals(new float[] {0.25f, 0.5f, 0.75f, 1.0f}, filled);
    }

    @Test
    void theHandoffArmsZeroRefillReproducesTheFreshArray() {
        float[] scratch = {1.0f, 0.5f, 0.25f, 1.0f};
        float[] filled = Lane2ImmediateRecorder.fillRoutedClearColour(scratch, 0.0f, 0.0f, 0.0f, 0.0f);
        assertSame(scratch, filled);
        assertArrayEquals(new float[4], filled);
    }

    @Test
    void theWindowRecordPassesItsOwnScratchToEveryPairClearArm() throws IOException {
        String recorder = read(RECORDER);
        int at = recorder.indexOf("void recordImmediateOnlyPass(");
        int end = recorder.indexOf("boolean frameRingMeshFailed;", at);
        assertTrue(at >= 0 && end > at, "the window record must be found");
        String body = recorder.substring(at, end);
        assertTrue(body.contains("fillRoutedClearColour(pairClearColourScratch, 0.0f, 0.0f, 0.0f, 0.0f)"),
                "the handoff arm must refill the scratch with zeros");
        assertTrue(body.contains("fillRoutedClearColour(pairClearColourScratch,"),
                "the latched arm must fill the scratch with the latched colour");
        assertTrue(body.contains("pairClearAuditRgba = pairClearColourScratch;"),
                "the standalone arm must read the live clear colour into the scratch");
        assertFalse(body.contains("new float[4]"),
                "the window record must not allocate a fresh pair-clear colour");
        assertFalse(body.contains("new float[]"),
                "the window record must not allocate a fresh pair-clear colour");
    }
}

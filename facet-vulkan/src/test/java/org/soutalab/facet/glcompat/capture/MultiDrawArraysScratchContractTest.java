package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next86 scratch contract for the {@code glMultiDrawArrays}
 * marshalling sites (fresh census on main aaa2010d4, after the
 * next76-next85 seats landed; this is the seat next85 recorded as
 * unproven and left behind). Both sites - the transformer's
 * {@code multiDrawArraysRoute} in {@link DirectGlCaptureEntry} and the
 * {@code glMultiDrawArrays} case of the SEM_NOOP name router in
 * {@link DirectGlCaptureNoopRouter} - allocated a fresh
 * {@code int[drawcount]} firsts/counts pair on every call; they now
 * refill a thread-local grow-only scratch pair owned by the entry.
 * <p>
 * The consumer proof, from the originals: {@code GLSMDraws} reads only
 * the live count and delegates, {@code DirectGlExecutor} hands the
 * arrays to the draw assembler, and
 * {@code DirectGlDrawAssembler.multiDrawArrays} loops
 * {@code drawArrays(mode, firsts[i], counts[i])} synchronously. No
 * consumer retains the arrays, stores them in a field, or re-enters a
 * marshalling site, so the shared pair is equivalence-only. The pair is
 * thread-local because capture arrivals are not confined to one thread
 * (the {@code ClientArrayRange} precedent in this package).
 * <p>
 * The draw count must travel explicitly: the scratch arrays may be
 * longer than the live range, and the count-explicit overloads added
 * along the whole chain (GLSMDraws, DirectGlExecutor,
 * DirectGlDrawAssembler) size the draw from the count, never from the
 * array length - the same discipline as the next65/next84/next85
 * uniform scratches.
 * <p>
 * The execution tests drive the production grow and fill helpers. One
 * assertion set is a source pin, and says so per AGENTS.md: which
 * arrays the two marshalling sites pass is a wiring shape no
 * device-free execution can observe (the routes need a live capture
 * dispatch), so the shape itself is the contract there.
 */
class MultiDrawArraysScratchContractTest {

    private static final String ENTRY =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java";
    private static final String ROUTER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureNoopRouter.java";
    private static final String DRAWS =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMDraws.java";
    private static final String EXECUTOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlExecutor.java";
    private static final String ASSEMBLER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java";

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
    void theScratchPairIsReusedAndGrowsOnlyWhenNeeded() {
        DirectGlCaptureEntry.MultiDrawScratch scratch = DirectGlCaptureEntry.facet$multiDrawScratch(4);
        int[] firsts = scratch.firsts;
        int[] counts = scratch.counts;
        assertEquals(4, firsts.length);
        assertEquals(4, counts.length);
        assertSame(scratch, DirectGlCaptureEntry.facet$multiDrawScratch(2));
        assertSame(firsts, scratch.firsts, "a smaller request must reuse the grown array");
        assertSame(counts, scratch.counts, "a smaller request must reuse the grown array");
        DirectGlCaptureEntry.facet$multiDrawScratch(9);
        assertEquals(9, scratch.firsts.length);
        assertEquals(9, scratch.counts.length);
    }

    @Test
    void theFillReadsTheNativePairsInOrder() {
        ByteBuffer nativeFirsts = MemoryUtil.memAlloc(16);
        ByteBuffer nativeCounts = MemoryUtil.memAlloc(16);
        try {
            for (int i = 0; i < 4; i++) {
                nativeFirsts.putInt(i * 4, 100 + i);
                nativeCounts.putInt(i * 4, 7 - i);
            }
            int[] firstOut = new int[4];
            int[] countOut = new int[4];
            DirectGlCaptureEntry.facet$fillMultiDrawArrays(
                    MemoryUtil.memAddress(nativeFirsts), MemoryUtil.memAddress(nativeCounts),
                    3, firstOut, countOut);
            assertEquals(100, firstOut[0]);
            assertEquals(101, firstOut[1]);
            assertEquals(102, firstOut[2]);
            assertEquals(0, firstOut[3], "the fill must stop at the explicit draw count");
            assertEquals(7, countOut[0]);
            assertEquals(6, countOut[1]);
            assertEquals(5, countOut[2]);
            assertEquals(0, countOut[3], "the fill must stop at the explicit draw count");
        } finally {
            MemoryUtil.memFree(nativeFirsts);
            MemoryUtil.memFree(nativeCounts);
        }
    }

    @Test
    void theMarshallingSitesRefillTheScratchAndPassExplicitCounts() throws IOException {
        String entry = read(ENTRY);
        assertFalse(entry.contains("int[] firstValues = new int[bounded];"),
                "the transformer route must not allocate its firsts array per call");
        assertTrue(entry.contains(
                "GLSMDraws.glMultiDrawArrays(mode, scratch.firsts, scratch.counts, bounded);"),
                "the transformer route must pass the scratch pair with its explicit count");
        String router = read(ROUTER);
        assertFalse(router.contains("int[] firsts = new int[drawcount];"),
                "the name router must not allocate its firsts array per call");
        assertTrue(router.contains(
                "GLSMDraws.glMultiDrawArrays((int) c[0], scratch.firsts, scratch.counts, drawcount);"),
                "the name router must pass the scratch pair with its explicit count");
        assertTrue(read(DRAWS).contains(
                "EXECUTOR.multiDrawArrays(mode, firsts, counts, drawcount);"),
                "GLSMDraws must forward the explicit count to the executor");
        assertTrue(read(EXECUTOR).contains(
                "this.runtime.drawAssembler.multiDrawArrays(mode, firsts, counts, drawcount);"),
                "the executor must forward the explicit count to the assembler");
        assertTrue(read(ASSEMBLER).contains(
                "int n = Math.min(drawcount, Math.min(firsts.length, counts.length));"),
                "the assembler must clamp the explicit count to both array lengths");
    }
}

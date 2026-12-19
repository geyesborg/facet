package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next94 scratch contract for the indexed buffer range resolution
 * (fresh census on main 6adb27d8f6, after the next76-next92 seats landed,
 * next92 = PR #2146 merged). {@code DirectGlBlockBuffers.resolve} runs for
 * every block of every direct-GL draw (both {@code DirectGlDrawAssembler}
 * call sites) and resolved each block's binding range through the copying
 * getter {@code DirectGlResourceStore.getIndexedBufferRange}, paying one
 * {@code long[2]} clone per block per draw. That sole production caller
 * reads {@code range[0]} / {@code range[1]} synchronously immediately after
 * the call, never retains the array, and cannot re-enter the resolution
 * between the call and the reads, so it now reads the store's shared refill
 * scratch; the copying getter keeps its copy semantics for every other
 * caller.
 * <p>
 * The execution tests drive the production store. One assertion is a
 * source pin, and says so per AGENTS.md: which getter form
 * {@code DirectGlBlockBuffers.resolve} calls is a wiring shape no
 * device-free execution can observe (a full resolve needs a compiled
 * program and a live sink), so the shape itself is the contract there.
 */
final class DirectGlIndexedRangeScratchContractTest {

    private static final int GL_UNIFORM_BUFFER = 0x8A11;
    private static final int GL_SHADER_STORAGE_BUFFER = 0x90D2;

    private static final String BLOCK_BUFFERS =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlBlockBuffers.java";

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

    private static DirectGlResourceStore store() {
        return new DirectGlResourceStore(new DirectGlRuntime());
    }

    @Test
    void theScratchIsOneSharedInstancePerStore() {
        DirectGlResourceStore store = store();
        store.bindBufferRange(GL_UNIFORM_BUFFER, 0, 7, 16L, 64L);
        store.bindBufferRange(GL_UNIFORM_BUFFER, 1, 8, 32L, 128L);
        assertSame(store.indexedBufferRangeScratch(GL_UNIFORM_BUFFER, 0),
                store.indexedBufferRangeScratch(GL_UNIFORM_BUFFER, 1),
                "the range scratch must be one shared instance");
    }

    @Test
    void theScratchRefillResolvesExactlyLikeTheCopyingGetter() {
        DirectGlResourceStore store = store();
        store.bindBufferRange(GL_UNIFORM_BUFFER, 2, 7, 24L, 96L);
        assertArrayEquals(store.getIndexedBufferRange(GL_UNIFORM_BUFFER, 2),
                store.indexedBufferRangeScratch(GL_UNIFORM_BUFFER, 2));
        store.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 0, 9, 8L, 40L);
        assertArrayEquals(new long[]{8L, 40L},
                store.indexedBufferRangeScratch(GL_SHADER_STORAGE_BUFFER, 0));
    }

    @Test
    void theScratchIsRefilledOnEveryCallAndNeverHandsOutTheRecord() {
        DirectGlResourceStore store = store();
        store.bindBufferRange(GL_UNIFORM_BUFFER, 0, 7, 16L, 64L);
        long[] first = store.indexedBufferRangeScratch(GL_UNIFORM_BUFFER, 0);
        assertArrayEquals(new long[]{16L, 64L}, first);
        store.bindBufferRange(GL_UNIFORM_BUFFER, 0, 7, 48L, 12L);
        long[] second = store.indexedBufferRangeScratch(GL_UNIFORM_BUFFER, 0);
        assertSame(first, second, "a refill reuses the same scratch instance");
        assertArrayEquals(new long[]{48L, 12L}, second,
                "the refill must fully overwrite the previous range");
        assertNotSame(second, store.boundIndexedRanges.values().iterator().next(),
                "the recorded array itself must never be handed out");
    }

    @Test
    void theBaseFormAndUnboundPointsResolveToNullOnBothForms() {
        DirectGlResourceStore store = store();
        assertNull(store.indexedBufferRangeScratch(GL_UNIFORM_BUFFER, 3));
        assertNull(store.getIndexedBufferRange(GL_UNIFORM_BUFFER, 3));
        store.bindBufferRange(GL_UNIFORM_BUFFER, 3, 7, 16L, 64L);
        store.bindBufferBase(GL_UNIFORM_BUFFER, 3, 7);
        assertNull(store.indexedBufferRangeScratch(GL_UNIFORM_BUFFER, 3),
                "the base form carries no range, on the scratch form too");
    }

    @Test
    void theCopyingGetterStillReturnsAFreshCopyPerCall() {
        DirectGlResourceStore store = store();
        store.bindBufferRange(GL_UNIFORM_BUFFER, 0, 7, 16L, 64L);
        long[] a = store.getIndexedBufferRange(GL_UNIFORM_BUFFER, 0);
        long[] b = store.getIndexedBufferRange(GL_UNIFORM_BUFFER, 0);
        assertNotSame(a, b, "the copying getter keeps copy semantics");
        assertNotSame(a, store.indexedBufferRangeScratch(GL_UNIFORM_BUFFER, 0));
        a[0] = -1L;
        assertArrayEquals(new long[]{16L, 64L},
                store.getIndexedBufferRange(GL_UNIFORM_BUFFER, 0),
                "mutating a returned copy must not disturb the record");
    }

    @Test
    void resolveReadsTheRangeThroughTheScratchForm() throws IOException {
        String source = read(BLOCK_BUFFERS);
        int start = source.indexOf("static BlockBufferDesc[] resolve(");
        int end = source.indexOf("\n    private DirectGlBlockBuffers()");
        assertTrue(start >= 0 && end > start, "resolve body window must be found");
        String body = source.substring(start, end);
        assertTrue(body.contains("store.indexedBufferRangeScratch(target, point)"),
                "resolve must resolve ranges through the scratch form");
        assertTrue(!body.contains("store.getIndexedBufferRange("),
                "resolve must not pay the copying getter per block per draw");
    }
}

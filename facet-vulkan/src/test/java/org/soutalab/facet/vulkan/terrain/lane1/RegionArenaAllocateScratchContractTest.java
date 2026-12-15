package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

/**
 * Contract for perfnext census #14: {@link RegionArena#allocateInPage} used to
 * allocate a fresh {@code int[8]} scratch on every call - once per slab range
 * of every section upload (up to six ranges per upload in
 * TerrainSectionStore's doUpload) - even though the scratch (page indices that
 * refused the request, restored to their class stacks before return) is dead
 * on return and the ledger is thread-confined with no re-entry into
 * allocateInPage. The scratch is now one reusable field grown geometrically.
 *
 * <p>The no-per-call-allocation seat is a shape contract (checked by
 * reflection over the field plus a source-shape check on the method body,
 * per AGENTS.md: the code's shape - allocating nothing per call - is itself
 * the contract); the semantics seat executes the arena directly: a request
 * that sweeps more stacked pages than the initial scratch capacity must
 * restore every refused page exactly once and keep byte accounting exact.
 */
class RegionArenaAllocateScratchContractTest {

    private static final String ARENA =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/RegionArena.java";

    /** Locates a repo-relative file from the test working directory (module dir or repo root). */
    private static String read(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return Files.readString(direct).replace("\r\n", "\n");
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return Files.readString(fromModule).replace("\r\n", "\n");
        }
        Path cursor = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 6 && cursor != null; i++) {
            Path candidate = cursor.resolve(repoRelative);
            if (Files.exists(candidate)) {
                return Files.readString(candidate).replace("\r\n", "\n");
            }
            cursor = cursor.getParent();
        }
        throw new IOException("repo file not found: " + repoRelative
                + " from " + Paths.get("").toAbsolutePath());
    }

    private static int[] scratchOf(RegionArena arena) throws Exception {
        Field field = RegionArena.class.getDeclaredField("allocateScratch");
        field.setAccessible(true);
        return (int[]) field.get(arena);
    }

    @Test
    void allocateInPageAllocatesNoScratchPerCall() throws Exception {
        String source = read(ARENA);
        int start = source.indexOf("private long allocateInPage");
        int end = source.indexOf("private long allocatePageRun", start);
        assertTrue(start >= 0 && end > start, "allocateInPage must exist");
        String body = source.substring(start, end);
        assertTrue(!body.contains("new int["),
                "allocateInPage must not allocate a scratch array per call");
        assertTrue(body.contains("allocateScratch"),
                "allocateInPage must run on the reusable allocateScratch field");
    }

    /**
     * Builds one page whose only free space is a 4096-byte run at in-page
     * offset 16, so a 4096-byte request with 4096 alignment refuses it (the
     * aligned start inside the run leaves too little room, and the bump tail
     * is full), yet the page is stacked under the 4096 size class. The three
     * tiling allocations for every page happen before any release, so a later
     * page's first allocation can never carve into an earlier page's run.
     */
    private static long buildTiledPage(RegionArena arena) {
        long a = arena.allocate(16L, 1L);
        long b = arena.allocate(4096L, 1L);
        long c = arena.allocate(RegionArena.PAGE_BYTES - 4112L, 1L);
        assertTrue(a >= 0L && b == a + 16L && c == b + 4096L,
                "the three allocations must tile one page contiguously");
        return b;
    }

    @Test
    void refusedPagesAreRestoredAndScratchIsReusedAcrossCalls() throws Exception {
        int pages = 20;
        RegionArena arena = new RegionArena(pages * RegionArena.PAGE_BYTES);
        long[] middles = new long[12];
        for (int i = 0; i < 12; i++) {
            middles[i] = buildTiledPage(arena);
        }
        for (int i = 0; i < 12; i++) {
            arena.releaseDeferred(middles[i], 4096L, 1L + i);
            arena.collectCompleted(1L + i);
        }
        assertEquals(12, arena.activePageCount());
        long usedBefore = arena.usedBytes();
        assertEquals(12L * (RegionArena.PAGE_BYTES - 4096L), usedBefore);

        // 4096 @ 4096 alignment refuses all 12 stacked pages: the scratch
        // sweep exceeds its initial capacity of 8, grows once, restores all
        // 12 pages, and the request is then served by a fresh page.
        long offset = arena.allocate(4096L, 4096L);
        assertTrue(offset >= 0L && offset % 4096L == 0L,
                "the swept request must still be served, aligned");
        assertEquals(usedBefore + 4096L, arena.usedBytes());
        int[] grown = scratchOf(arena);
        assertTrue(grown.length >= 12,
                "the scratch must have grown past the 12 refused pages, was " + grown.length);

        // A second identical sweep fits the grown scratch: the array instance
        // must be the very same object (no per-call allocation, no regrowth).
        long offset2 = arena.allocate(4096L, 4096L);
        assertTrue(offset2 >= 0L && offset2 != offset,
                "the second swept request must land on a distinct range");
        assertSame(grown, scratchOf(arena),
                "repeated allocateInPage calls must reuse the same scratch array");
        assertEquals(usedBefore + 8192L, arena.usedBytes());
        assertEquals(0, arena.pendingFreeCount());
    }
}

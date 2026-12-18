package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The #1822 next71 contract for {@code PackFrameExecutor.stageWindowVertices}' placement
 * seat. The method runs on every pack window draw and it allocated a fresh
 * {@code StagingPlacement} record on every call, only for {@code stageWindowVertices}
 * itself to read the five values synchronously inside that call and discard it. The seat
 * now refills the executor's single scratch through
 * {@code facet$placeWindowStagingIntoScratch}: the first placement of the executor's life
 * allocates, and every later placement reuses the same scratch in place.
 * <p>
 * The reuse is equivalence-only: the sole production consumer stores nothing and reads
 * nothing after the producing call returns, so a refilled scratch is never observed by a
 * live reader, and the values it carries are exactly the values a fresh record would have
 * carried. {@code placeWindowStaging} keeps the allocating form for device-free callers
 * that hold placements across calls. The execution tests drive the production helper
 * directly. One assertion set is a source pin, and says so per AGENTS.md: that
 * {@code stageWindowVertices} itself routes through the scratch helper is a wiring shape
 * no device-free execution can observe (the entry point needs a live device), so the
 * shape itself is the contract there.
 */
class StagingPlacementScratchContractTest {

    private static final long STAGING_BUFFER_BYTES = 16L * 1024L * 1024L;

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }

    @Test
    void emptyScratchAllocatesWithTheResolvedValues() {
        var made = PackFrameExecutor.facet$placeWindowStagingIntoScratch(
                null, List.of(), 0, 0L, 100);
        assertEquals(0, made.bufferIndex());
        assertEquals(0L, made.offset());
        assertEquals(STAGING_BUFFER_BYTES, made.appendSize());
        assertEquals(0, made.nextCurrent());
        assertEquals(100L, made.nextCursor());
        var fresh = PackFrameExecutor.facet$placeWindowStagingIntoScratch(
                null, List.of(), 0, 0L, 100);
        assertNotSame(made, fresh, "an empty scratch must allocate a fresh placement");
    }

    @Test
    void refillReusesTheScratchAndCarriesTheNewValues() {
        var prev = PackFrameExecutor.facet$placeWindowStagingIntoScratch(
                null, List.of(), 0, 0L, 100);
        var refilled = PackFrameExecutor.facet$placeWindowStagingIntoScratch(
                prev, List.of(STAGING_BUFFER_BYTES), 0, 10L, 100);
        assertSame(prev, refilled, "a refill must reuse the scratch, not allocate");
        assertEquals(0, refilled.bufferIndex());
        assertEquals(16L, refilled.offset());
        assertEquals(0L, refilled.appendSize());
        assertEquals(0, refilled.nextCurrent());
        assertEquals(116L, refilled.nextCursor());
    }

    @Test
    void refillAcrossEveryBranchCarriesTheFreshRecordValues() {
        var scratch = PackFrameExecutor.facet$placeWindowStagingIntoScratch(
                null, List.of(100L, 100L), 0, 95L, 16);
        assertEquals(1, scratch.bufferIndex());
        assertEquals(0L, scratch.appendSize());
        var appended = PackFrameExecutor.facet$placeWindowStagingIntoScratch(
                scratch, List.of(100L), 0, 100L, 50);
        assertSame(scratch, appended, "the append branch must reuse the scratch too");
        assertEquals(1, appended.bufferIndex());
        assertEquals(0L, appended.offset());
        assertEquals(STAGING_BUFFER_BYTES, appended.appendSize());
        assertEquals(1, appended.nextCurrent());
        assertEquals(50L, appended.nextCursor());
        // The allocating form still returns an independent placement per call.
        var held = PackFrameExecutor.placeWindowStaging(List.of(100L), 0, 100L, 50);
        PackFrameExecutor.placeWindowStaging(List.of(), 0, 0L, 7);
        assertEquals(1, held.bufferIndex());
        assertEquals(STAGING_BUFFER_BYTES, held.appendSize());
    }

    @Test
    void stageWindowVerticesRoutesThroughTheScratch() throws IOException {
        String source = source("org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        int helperCalls = source.split(
                "facet\\$placeWindowStagingIntoScratch\\(this\\.windowStagingPlacementScratch", -1).length - 1;
        assertEquals(1, helperCalls, "stageWindowVertices must refill through the scratch helper");
    }
}

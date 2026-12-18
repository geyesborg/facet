package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The #1822 next70 contract for {@code VulkanDirectGlSink.snapshotUniformBytes}' snapshot
 * seat. The method runs on every draw and compute dispatch carrying uniforms, and it
 * allocated a fresh {@code UniformSnapshot} record on every call, only for its two
 * consumers ({@code snapshotUniforms} and {@code allocateProgramSet}) to read the three
 * values synchronously inside that call and discard it. The seat now refills the sink's
 * single scratch through {@code facet$fillUniformSnapshot}: the first snapshot of the
 * sink's life allocates, and every later snapshot reuses the same scratch in place.
 * <p>
 * The reuse is equivalence-only: neither consumer stores the snapshot or reads it after
 * the producing call returns, so a refilled scratch is never observed by a live reader,
 * and the values it carries are exactly the values a fresh record would have carried.
 * The execution tests drive the production helper directly. One assertion set is a
 * source pin, and says so per AGENTS.md: that {@code snapshotUniformBytes} itself routes
 * through the helper and the scratch field is a wiring shape no device-free execution
 * can observe (the entry point needs a live device and a frame ring), so the shape
 * itself is the contract there.
 */
class UniformSnapshotScratchContractTest {

    private static final Path SOURCE_ROOT = locateSourceRoot();

    private static Path locateSourceRoot() {
        Path dir = Path.of("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++) {
            Path candidate = dir.resolve("src/main/java");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("src/main/java not found above the working directory");
    }

    private static String read(String relative) throws IOException {
        return Files.readString(SOURCE_ROOT.resolve(relative)).replace("\r\n", "\n");
    }

    @Test
    void emptyScratchAllocatesWithTheResolvedValues() {
        var made = VulkanDirectGlSink.facet$fillUniformSnapshot(null, 0x1122L, 256, 64);
        assertEquals(0x1122L, made.ringBuffer());
        assertEquals(256, made.offset());
        assertEquals(64, made.bytes());
        var fresh = VulkanDirectGlSink.facet$fillUniformSnapshot(null, 0x1122L, 256, 64);
        assertNotSame(made, fresh, "an empty scratch must allocate a fresh snapshot");
    }

    @Test
    void refillReusesTheScratchAndCarriesTheNewValues() {
        var prev = VulkanDirectGlSink.facet$fillUniformSnapshot(null, 0x1122L, 256, 64);
        var refilled = VulkanDirectGlSink.facet$fillUniformSnapshot(prev, 0x3344L, 512, 128);
        assertSame(prev, refilled, "a refill must reuse the scratch, not allocate");
        assertEquals(0x3344L, refilled.ringBuffer());
        assertEquals(512, refilled.offset());
        assertEquals(128, refilled.bytes());
    }

    @Test
    void refillWithUnchangedValuesStillReusesTheScratch() {
        var prev = VulkanDirectGlSink.facet$fillUniformSnapshot(null, 0x1122L, 256, 64);
        var refilled = VulkanDirectGlSink.facet$fillUniformSnapshot(prev, 0x1122L, 256, 64);
        assertSame(prev, refilled, "an unchanged snapshot must reuse the scratch too");
        assertEquals(0x1122L, refilled.ringBuffer());
        assertEquals(256, refilled.offset());
        assertEquals(64, refilled.bytes());
    }

    @Test
    void snapshotUniformBytesRoutesThroughTheScratch() throws IOException {
        String source = read("org/soutalab/facet/vulkan/VulkanDirectGlSink.java");
        int helperCalls = source.split("facet\\$fillUniformSnapshot\\(this\\.uniformSnapshotScratch", -1).length - 1;
        assertEquals(1, helperCalls, "snapshotUniformBytes must refill through the scratch helper");
        int recordNews = source.split("new UniformSnapshot\\(ring\\.buffer", -1).length - 1;
        assertEquals(0, recordNews, "snapshotUniformBytes must not allocate a snapshot directly any more");
    }
}

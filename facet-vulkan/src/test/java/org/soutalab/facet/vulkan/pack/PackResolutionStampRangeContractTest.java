package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The K-11 contract (bug-scout sweep 6): the U-2 resolution stamp must fold
 * every component of the write it stands for. The terrain fetch write in
 * {@code resolveWrites} carries both halves of a
 * {@code TerrainFetchBuffers.BufferRange} - the buffer handle and the range
 * (the full buffer capacity the descriptor covers) - but the stamp
 * originally folded only {@code .buffer()} for all five fetch ranges. A
 * capacity-only change (same handle, re-declared range) would then leave
 * the stamp untouched and the cached snapshot would keep serving the stale
 * range. The stamp is private and device-bound in shape, so the fold is
 * pinned in source form, in the manner of
 * {@link PackSsboArenaContractTest}.
 */
class PackResolutionStampRangeContractTest {

    private static final String ROOT = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/";
    private static final String EXECUTOR = ROOT + "pack/PackFrameExecutor.java";

    private static final String[] FETCH_ACCESSORS = {
            "descs", "axisQuads", "generalQuads", "auxColumn", "textureRects"
    };

    @Test
    @DisplayName("fetch write: resolveWrites carries the range alongside the handle")
    void fetchWriteCarriesRange() throws IOException {
        String body = methodBody(read(EXECUTOR),
                "private List<PackDescriptorManager.Write> resolveWrites(");
        assertTrue(body.contains(
                        ".setStorageBuffer(binding.binding(), range.buffer(), 0L, range.range())"),
                "the fetch write is built from both halves of the BufferRange");
    }

    @Test
    @DisplayName("stamp: every fetch range folds its range next to its buffer handle")
    void stampFoldsFetchRanges() throws IOException {
        String body = methodBody(read(EXECUTOR), "private long resolutionStamp(");
        for (String accessor : FETCH_ACCESSORS) {
            int buffer = body.indexOf("fetchBuffers." + accessor + "().buffer()");
            assertTrue(buffer >= 0, "the stamp folds the " + accessor + " handle");
            int range = body.indexOf("fetchBuffers." + accessor + "().range()");
            assertTrue(range > buffer,
                    "the stamp folds the " + accessor + " range right after its handle");
        }
    }

    // ------------------------------------------------------------ source helpers

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    /** The body of one method: from its signature to the method-closing brace line after it. */
    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "the method exists: " + signature);
        int end = source.indexOf("\n    }\n", start);
        assertTrue(end > start, "the method body closes: " + signature);
        return source.substring(start, end);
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
        Path fromNested = Paths.get("../..").resolve(repoRelative);
        if (Files.exists(fromNested)) {
            return fromNested;
        }
        return direct;
    }
}

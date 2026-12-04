package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the statically safe half of D-5 (q-facet-v040-0157): the axis and general
 * device-local slab spaces must not keep a persistent full-capacity CPU shadow mirror
 * (192 MiB + 96 MiB). Their ranges are always 4-byte aligned (16 B axis quads, 84 B general
 * quads), written in full, optionally read back within the same upload (face bucketing, the
 * watched census), flushed and never read again, so {@code DeviceLocalSlabSpace} backs them
 * with per-segment transient staging dropped at {@code flushRange}. The aux space keeps the
 * mirror: its 2-byte aligned columns rely on flushRange expanding into neighbour bytes the
 * mirror holds, and its columns are materialized from retained arrays at requirement
 * switches. Pinned by source shape because the space needs a live device to instantiate.
 */
class DeviceLocalSlabTransientStagingContractTest {

    private static final String SPACE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/DeviceLocalSlabSpace.java";
    private static final String FRONTEND =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java";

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
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    @Test
    void transientSpacesDoNotAllocateTheMirrorUpFront() throws IOException {
        String space = read(SPACE);
        assertTrue(space.contains("if (!transientStaging) {"),
                "the persistent shadow is allocated eagerly only for non-transient spaces");
        assertTrue(space.contains("private MemorySegment shadow() {"),
                "a transient space allocates its fallback shadow lazily, on first fallback use");
    }

    @Test
    void transientPathIsTakenOnlyForFourByteAlignedRanges() throws IOException {
        String space = read(SPACE);
        assertTrue(space.contains("(offset & 3L) == 0L && (length & 3L) == 0L"),
                "per-segment staging requires the alignment that makes flush expansion the identity");
        assertTrue(space.contains("alignedStart == offset && alignedEnd == offset + length"),
                "a chunk is dropped at flush only when no neighbour bytes are involved");
        assertTrue(space.contains("shadow().address() + alignedStart"),
                "any other shape falls back to the persistent shadow path, unchanged");
    }

    @Test
    void axisAndGeneralUseTransientStagingAuxKeepsTheMirror() throws IOException {
        String frontend = read(FRONTEND);
        assertTrue(frontend.contains("new DeviceLocalSlabSpace(context, AXIS_SLAB_BYTES, true)"),
                "axis space uses transient staging");
        assertTrue(frontend.contains("new DeviceLocalSlabSpace(context, GENERAL_SLAB_BYTES, true)"),
                "general space uses transient staging");
        assertTrue(frontend.contains("new DeviceLocalSlabSpace(context, AUX_SLAB_BYTES)"),
                "aux space keeps the persistent mirror (2-byte aligned columns, neighbour bytes)");
    }
}

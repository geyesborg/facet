package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for D-5 (q-facet-v040-0157) and its aux residual (q-facet-v040-0189): no
 * device-local slab space keeps a persistent full-capacity CPU shadow mirror
 * (96 + 192 + 160 = 448 MiB). Every space's ranges are 4-byte aligned with 4-byte-multiple
 * sizes (16 B axis quads, 84 B general quads, and - since the aux residual - every aux
 * column too: light 8 B/quad @4, mid 8 B/quad @8, mid-block 16 B/quad @4, and the mc_Entity
 * column allocated 4-aligned with its size rounded up by TerrainSectionStore), written in
 * full, optionally read back within the same upload (face bucketing, the watched census),
 * flushed and never read again, so {@code DeviceLocalSlabSpace} backs them with per-segment
 * transient staging dropped at {@code flushRange}. Pinned by source shape because the space
 * needs a live device to instantiate.
 */
class DeviceLocalSlabTransientStagingContractTest {

    private static final String SPACE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/DeviceLocalSlabSpace.java";
    private static final String FRONTEND =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java";
    private static final String STORE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java";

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
    void allThreeSpacesUseTransientStaging() throws IOException {
        String frontend = read(FRONTEND);
        assertTrue(frontend.contains("new DeviceLocalSlabSpace(context, AXIS_SLAB_BYTES, true)"),
                "axis space uses transient staging");
        assertTrue(frontend.contains("new DeviceLocalSlabSpace(context, GENERAL_SLAB_BYTES, true)"),
                "general space uses transient staging");
        assertTrue(frontend.contains("new DeviceLocalSlabSpace(context, AUX_SLAB_BYTES, true)"),
                "aux space uses transient staging too (q-0189: all aux columns are 4-byte disciplined)");
    }

    @Test
    void mcEntityColumnIsAllocatedInsideTheFourByteDiscipline() throws IOException {
        String store = read(STORE);
        assertTrue(store.contains("private static final long AUX_ALIGNMENT = 4L;"),
                "the mc_Entity column allocates 4-byte aligned");
        assertTrue(store.contains("return (rawBytes + 3L) & ~3L;"),
                "the mc_Entity allocation size rounds up to a 4-byte multiple");
        assertTrue(store.contains("auxRegion.allocate(auxAllocBytes, AUX_ALIGNMENT)"),
                "both the upload path and the requirement-switch path allocate the rounded size");
        assertTrue(store.contains("resident.auxBytes = auxAllocBytes;"),
                "the resident records the rounded size so every deferred release matches");
    }
}

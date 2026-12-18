package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next59 scratch contract for the mirror refresh extents
 * ({@code CopyReadSide.refreshAtlasMirror} / {@code refreshLightmapMirror}):
 * the atlas establishment extent, the atlas record extent and the lightmap
 * extent are this side's reused {@code atlasEstablishExtentScratch} /
 * {@code atlasRecordExtentScratch} / {@code lightmapExtentScratch}, refilled
 * in place through {@code CopyReadSide.textureSizeInto}, not a fresh
 * {@code int[2]} from {@code CopyReadSide.textureSize} on every refresh -
 * the lightmap branch runs every frame.
 * <p>
 * The execution tests drive the production into-form against the real
 * {@link TextureCaptureStore} and judge by the returned state: the same
 * array instance comes back, the values equal what the allocating form
 * computed, both components are overwritten on every fill - the texture-0
 * path included, where the allocating form reads as {0, 0} - and the three
 * scratches stay independent of each other. Three separate scratches are
 * part of the contract: the atlas establishment extent is read as scalars
 * by {@code imageFor} before the atlas record extent is ever filled, so the
 * two atlas reads must not share one array. That is sound because every
 * consumer reads its extent synchronously as scalars and retains nothing:
 * the establishment extent only until {@code imageFor} has consumed it, the
 * record extent only until its report line is built, and the lightmap
 * extent only until the change comparison has copied its components into
 * the {@code lastLightmapRecorded*} fields - and no call between a fill and
 * its last read can re-enter the same refresh and refill that site's
 * scratch mid-read.
 * <p>
 * One assertion is a source pin, and says so per AGENTS.md: which scratches
 * the refreshes pass is a wiring shape no device-free execution can observe
 * (the refreshes themselves are device-bound), so the shape itself is the
 * contract there. The pins are scoped to the two refresh bodies; the
 * allocating form stays for this test's own reference reads and for the
 * colder call sites elsewhere.
 */
class MirrorExtentScratchContractTest {

    private static final String READ_SIDE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/CopyReadSide.java";

    // GL names no other test in this suite records level-0 extents for.
    private static final int TEX_WIDE = 0x5EED_5901;
    private static final int TEX_TALL = 0x5EED_5902;
    private static final int TEX_SMALL = 0x5EED_5903;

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

    private static void recordExtent(int texture, int width, int height) {
        TextureCaptureStore store = VulkanTextureRegistry.captureStore();
        store.putTexLevel(texture, 0, TextureCaptureStore.texLevelKey(texture, 0),
                new int[] {width, height, 0x1908});
    }

    private static void forgetExtent(int texture) {
        TextureCaptureStore store = VulkanTextureRegistry.captureStore();
        store.removeTexLevel(texture, 0, TextureCaptureStore.texLevelKey(texture, 0));
    }

    @Test
    void theFillReturnsTheScratchCarryingTheAllocatingFormsValues() {
        recordExtent(TEX_WIDE, 1024, 1024);
        try {
            int[] scratch = new int[2];
            Arrays.fill(scratch, -1);
            int[] filled = CopyReadSide.textureSizeInto(TEX_WIDE, scratch);
            assertSame(scratch, filled);
            assertArrayEquals(new int[] {1024, 1024}, filled);
            assertArrayEquals(CopyReadSide.textureSize(TEX_WIDE), filled);
        } finally {
            forgetExtent(TEX_WIDE);
        }
    }

    @Test
    void aRefillOverwritesBothComponentsAndTheThreeScratchesStayIndependent() {
        recordExtent(TEX_WIDE, 1024, 1024);
        recordExtent(TEX_TALL, 256, 512);
        recordExtent(TEX_SMALL, 16, 16);
        try {
            int[] atlasEstablish = new int[2];
            int[] atlasRecord = new int[2];
            int[] lightmap = new int[2];
            CopyReadSide.textureSizeInto(TEX_WIDE, atlasEstablish);
            CopyReadSide.textureSizeInto(TEX_TALL, atlasRecord);
            CopyReadSide.textureSizeInto(TEX_SMALL, lightmap);
            // Filling one site's scratch must not disturb another's: the
            // establishment extent is still live when later fills happen.
            assertArrayEquals(new int[] {1024, 1024}, atlasEstablish);
            assertArrayEquals(new int[] {256, 512}, atlasRecord);
            assertArrayEquals(new int[] {16, 16}, lightmap);
            // A refill for texture 0 reads as {0, 0} in the allocating form,
            // so the into-form must zero both components rather than leave
            // the previous frame's extent behind.
            int[] refilled = CopyReadSide.textureSizeInto(0, lightmap);
            assertSame(lightmap, refilled);
            assertArrayEquals(new int[] {0, 0}, refilled);
            assertArrayEquals(CopyReadSide.textureSize(0), refilled);
            assertArrayEquals(new int[] {1024, 1024}, atlasEstablish);
        } finally {
            forgetExtent(TEX_WIDE);
            forgetExtent(TEX_TALL);
            forgetExtent(TEX_SMALL);
        }
    }

    @Test
    void theRefreshesFillTheirOwnScratchesThroughTheIntoForm() throws IOException {
        String readSide = read(READ_SIDE);
        int atlasAt = readSide.indexOf("private void refreshAtlasMirror()");
        int atlasEnd = readSide.indexOf("private void refreshAtlasPbrCompanions", atlasAt);
        assertTrue(atlasAt >= 0 && atlasEnd > atlasAt, "the atlas refresh must be found");
        String atlas = readSide.substring(atlasAt, atlasEnd);
        assertTrue(atlas.contains("textureSizeInto(atlasId, this.atlasEstablishExtentScratch)"),
                "the atlas establishment must fill its own extent scratch");
        assertTrue(atlas.contains("textureSizeInto(atlasId, this.atlasRecordExtentScratch)"),
                "the atlas record line must fill its own extent scratch");
        assertFalse(atlas.contains("textureSize(atlasId)"),
                "the atlas refresh must not take a fresh extent array");

        int lightmapAt = readSide.indexOf("private void refreshLightmapMirror()");
        int lightmapEnd = readSide.indexOf("static int[] textureSize(int texture)", lightmapAt);
        assertTrue(lightmapAt >= 0 && lightmapEnd > lightmapAt, "the lightmap refresh must be found");
        String lightmap = readSide.substring(lightmapAt, lightmapEnd);
        assertTrue(lightmap.contains("textureSizeInto(lightmapId, this.lightmapExtentScratch)"),
                "the lightmap refresh must fill its own extent scratch");
        assertFalse(lightmap.contains("textureSize(lightmapId)"),
                "the lightmap refresh must not take a fresh extent array");
    }
}

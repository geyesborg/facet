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
 * The #1822 next58 scratch contract for a window's depth record
 * ({@link Lane2ImmediateRecorder#facet$depthTextureForTarget}): the record a
 * window open resolves for its bound framebuffer's depth texture is the
 * recorder's reused {@code windowDepthRecordScratch}, refilled in place by
 * {@code facet$depthRecordInto} with the extent asked through
 * {@code windowDepthExtentScratch}, not a fresh {@code int[4]} plus a fresh
 * {@code int[2]} extent from {@code CopyReadSide.textureSize} on every window.
 * <p>
 * The execution tests drive the production fill against the real
 * {@link TextureCaptureStore} and judge by the returned state: the same array
 * instance comes back carrying {@code {texture, width, height, source}}, the
 * values equal what the allocating form computed, and a refill overwrites all
 * four components - the no-positive-extent arm included, where the allocating
 * form read as {@code {texture, 0, 0, source}} rather than leaving the
 * previous window's extent behind. That is sound because the one caller (the
 * window open in {@code recordImmediateOnlyPass}) reads all four components
 * synchronously into locals and retains nothing, and no call between the
 * return and the last read (the shared-depth ensure and its census line) can
 * re-enter {@code facet$depthTextureForTarget}, which has no other call site.
 * <p>
 * One assertion is a source pin, and says so per AGENTS.md: which scratches
 * the resolver passes is a wiring shape no device-free execution can observe
 * (the identity resolution itself is device-bound), so the shape itself is
 * the contract there. The pin is scoped to the resolver body; the allocating
 * form stays for this test's own reference reads and for the recorder's
 * other, colder call sites.
 */
class DepthRecordScratchContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

    // GL names no other test in this suite records level-0 extents for.
    private static final int TEX_WIDE = 0x5EED_5801;
    private static final int TEX_FLAT = 0x5EED_5802;
    private static final int TEX_UNRECORDED = 0x5EED_5803;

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
    void theFillReturnsTheRecordScratchCarryingTheAllocatingFormsValues() {
        recordExtent(TEX_WIDE, 640, 360);
        try {
            int[] extentScratch = new int[2];
            int[] record = new int[4];
            Arrays.fill(record, -1);
            int[] filled = Lane2ImmediateRecorder.facet$depthRecordInto(
                    TEX_WIDE, 7, extentScratch, record);
            assertSame(record, filled);
            int[] allocatingSize = CopyReadSide.textureSize(TEX_WIDE);
            assertArrayEquals(
                    new int[] {TEX_WIDE, allocatingSize[0], allocatingSize[1], 7}, filled);
            assertArrayEquals(new int[] {TEX_WIDE, 640, 360, 7}, filled);
        } finally {
            forgetExtent(TEX_WIDE);
        }
    }

    @Test
    void aRefillOverwritesEveryComponentIncludingTheZeroExtentArm() {
        recordExtent(TEX_WIDE, 640, 360);
        recordExtent(TEX_FLAT, 200, 0);
        try {
            int[] extentScratch = new int[2];
            int[] record = new int[4];
            Lane2ImmediateRecorder.facet$depthRecordInto(TEX_WIDE, 7, extentScratch, record);
            assertArrayEquals(new int[] {TEX_WIDE, 640, 360, 7}, record);
            // A texture with no positive height reads as {texture, 0, 0, source}
            // in the allocating form: the zero arm must overwrite the previous
            // width too, not leave 640 standing next to the new texture.
            int[] refilled = Lane2ImmediateRecorder.facet$depthRecordInto(
                    TEX_FLAT, 3, extentScratch, record);
            assertSame(record, refilled);
            assertArrayEquals(new int[] {TEX_FLAT, 0, 0, 3}, refilled);
            // A texture the store has never recorded has extent {0, 0} and
            // takes the same arm.
            int[] unrecorded = Lane2ImmediateRecorder.facet$depthRecordInto(
                    TEX_UNRECORDED, 0, extentScratch, record);
            assertSame(record, unrecorded);
            assertArrayEquals(new int[] {TEX_UNRECORDED, 0, 0, 0}, unrecorded);
        } finally {
            forgetExtent(TEX_WIDE);
            forgetExtent(TEX_FLAT);
        }
    }

    @Test
    void theResolverFillsTheRecorderScratchesThroughTheIntoHelper() throws IOException {
        String recorder = read(RECORDER);
        int resolveAt = recorder.indexOf("int[] facet$depthTextureForTarget(long identity)");
        int helperAt = recorder.indexOf("static int[] facet$depthRecordInto", resolveAt);
        assertTrue(resolveAt >= 0 && helperAt > resolveAt, "the resolver and its fill helper must be found");
        String resolver = recorder.substring(resolveAt, helperAt);
        assertTrue(resolver.contains(
                        "facet$depthRecordInto(depthTexture, source, this.windowDepthExtentScratch"),
                "the resolver must fill the recorder's extent scratch");
        assertTrue(resolver.contains("this.windowDepthRecordScratch"),
                "the resolver must return the recorder's record scratch");
        assertFalse(resolver.contains("new int[] {depthTexture"),
                "the resolver must not take a fresh record array per window");
        assertFalse(resolver.contains("textureSize(depthTexture)"),
                "the resolver must not take a fresh extent array per window");
    }
}

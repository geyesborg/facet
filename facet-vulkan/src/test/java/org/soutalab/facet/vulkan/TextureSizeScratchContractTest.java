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
 * The #1822 next57 scratch contract for raw framebuffer registration
 * ({@link Lane2ImmediateRecorder#facet$registerRawFramebuffer}): the colour and
 * depth extents the registration gates on are the recorder's reused
 * {@code rawColorExtentScratch} / {@code rawDepthExtentScratch} refilled in place
 * through {@code textureSizeInto}, not a fresh {@code int[2]} from
 * {@code CopyReadSide.textureSize} on every registration.
 * <p>
 * The execution tests drive the production into-form against the real
 * {@link TextureCaptureStore} and judge by the returned state: the same array
 * instance comes back, both components are overwritten on every fill - the
 * texture-0 path included, where the allocating form reads as {0, 0} - and the
 * values equal the allocating form's for the same texture. Two separate
 * scratches are part of the contract: both extents stay live across the whole
 * registration (the change tuple compares all four components after the publish
 * calls), so colour and depth must not share one array. That is sound because
 * every consumer reads the extents synchronously as scalars and retains
 * nothing, and no call between the fills and the last reads can re-enter a
 * registration or ask for an extent.
 * <p>
 * One assertion is a source pin, and says so per AGENTS.md: which form the
 * registration calls is a wiring shape no device-free execution can observe
 * (registration itself is device-bound), so the shape itself is the contract
 * there. The pin is scoped to the registration body up to the colour-publish
 * section; the allocating form stays for this test's own reference reads and
 * for the recorder's other, colder call sites.
 */
class TextureSizeScratchContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

    // GL names no other test in this suite records level-0 extents for.
    private static final int TEX_WIDE = 0x5EED_5701;
    private static final int TEX_TALL = 0x5EED_5702;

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
    void theFillReturnsTheScratchCarryingTheSameExtentAsTheAllocatingForm() {
        recordExtent(TEX_WIDE, 640, 360);
        try {
            int[] scratch = new int[2];
            Arrays.fill(scratch, -1);
            int[] filled = Lane2ImmediateRecorder.textureSizeInto(TEX_WIDE, scratch);
            assertSame(scratch, filled);
            assertArrayEquals(new int[] {640, 360}, filled);
            assertArrayEquals(CopyReadSide.textureSize(TEX_WIDE), filled);
        } finally {
            forgetExtent(TEX_WIDE);
        }
    }

    @Test
    void aRefillOverwritesBothComponentsAndSeparateScratchesStayIndependent() {
        recordExtent(TEX_WIDE, 640, 360);
        recordExtent(TEX_TALL, 200, 900);
        try {
            int[] colorScratch = new int[2];
            int[] depthScratch = new int[2];
            Lane2ImmediateRecorder.textureSizeInto(TEX_WIDE, colorScratch);
            Lane2ImmediateRecorder.textureSizeInto(TEX_TALL, depthScratch);
            // The depth fill must not disturb the colour extent: both stay live
            // until the registration's change tuple has compared all four.
            assertArrayEquals(new int[] {640, 360}, colorScratch);
            assertArrayEquals(new int[] {200, 900}, depthScratch);
            // A refill for texture 0 reads as {0, 0} in the allocating form, so
            // the into-form must zero both components rather than leave the
            // previous extent behind.
            int[] refilled = Lane2ImmediateRecorder.textureSizeInto(0, colorScratch);
            assertSame(colorScratch, refilled);
            assertArrayEquals(new int[] {0, 0}, refilled);
            assertArrayEquals(CopyReadSide.textureSize(0), refilled);
            assertArrayEquals(new int[] {200, 900}, depthScratch);
        } finally {
            forgetExtent(TEX_WIDE);
            forgetExtent(TEX_TALL);
        }
    }

    @Test
    void theRegistrationFillsTwoRecorderScratchesThroughTheIntoForm() throws IOException {
        String recorder = read(RECORDER);
        int registerAt = recorder.indexOf(
                "void facet$registerRawFramebuffer(int framebuffer, boolean selectTarget)");
        int endAt = recorder.indexOf(
                "// Publish the colour name over the pair image at registration", registerAt);
        assertTrue(registerAt >= 0 && endAt > registerAt, "the registration method must be found");
        String registration = recorder.substring(registerAt, endAt);
        assertTrue(registration.contains("textureSizeInto(color, this.rawColorExtentScratch)"),
                "the registration must fill the colour extent scratch through the into-form");
        assertTrue(registration.contains("textureSizeInto(depth, this.rawDepthExtentScratch)"),
                "the registration must fill the depth extent scratch through the into-form");
        assertFalse(registration.contains("textureSize(color)"),
                "the registration must not take a fresh colour extent array");
        assertFalse(registration.contains("textureSize(depth)"),
                "the registration must not take a fresh depth extent array");
    }
}

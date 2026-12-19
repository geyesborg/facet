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
 * The #1822 next scratch contract for the recorder's remaining synchronous
 * {@code textureSize} readers: the announced-fallback arm of
 * {@code facet$establishAtlasImage}, {@code facet$adoptRawFramebufferColorTexture},
 * the extra-slot arm of {@code facet$publishFramebufferColorTexture} and
 * {@code facet$noteMirrorDeferred} refill the recorder's reused
 * {@code supplyExtentScratch} through {@code textureSizeInto} instead of taking
 * a fresh {@code int[2]} from {@code CopyReadSide.textureSize} on every call.
 * <p>
 * The execution tests drive the production into-form against the real
 * {@link TextureCaptureStore} and judge by the returned state: the same array
 * instance comes back, both components are overwritten on every fill - the
 * texture-0 path included, where the allocating form reads as {0, 0} - and the
 * values equal the allocating form's for the same texture. One shared scratch
 * is sound for these four seats because each reads both components
 * synchronously - as call arguments or into locals - in the statements right
 * after its fill and retains nothing, and no call between a fill and its last
 * read asks for another extent. The seats that hold an extent across further
 * calls (the lightmap supply's stub size) and the one that waits for the
 * full-frame worker between fill and read (the lazy mirror supply) keep the
 * allocating form, and the pin below leaves them alone.
 * <p>
 * One assertion is a source pin, and says so per AGENTS.md: which form these
 * seats call is a wiring shape no device-free execution can observe (the seats
 * themselves are device-bound), so the shape itself is the contract there. The
 * pin is scoped to each seat's own method body; the allocating form stays for
 * this test's own reference reads and for the colder call sites named above.
 */
class TextureSizeSupplyScratchContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

    // GL names no other test in this suite records level-0 extents for.
    private static final int TEX_A = 0x5EED_5711;
    private static final int TEX_B = 0x5EED_5712;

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

    private static String body(String recorder, String startMarker, String endMarker) {
        int startAt = recorder.indexOf(startMarker);
        int endAt = recorder.indexOf(endMarker, startAt);
        assertTrue(startAt >= 0 && endAt > startAt,
                "the seat method must be found: " + startMarker);
        return recorder.substring(startAt, endAt);
    }

    @Test
    void theFillReturnsTheScratchCarryingTheSameExtentAsTheAllocatingForm() {
        recordExtent(TEX_A, 512, 288);
        try {
            int[] scratch = new int[2];
            Arrays.fill(scratch, -1);
            int[] filled = Lane2ImmediateRecorder.textureSizeInto(TEX_A, scratch);
            assertSame(scratch, filled);
            assertArrayEquals(new int[] {512, 288}, filled);
            assertArrayEquals(CopyReadSide.textureSize(TEX_A), filled);
        } finally {
            forgetExtent(TEX_A);
        }
    }

    @Test
    void aRefillOverwritesBothComponentsSoNoEarlierExtentSurvives() {
        recordExtent(TEX_A, 512, 288);
        recordExtent(TEX_B, 96, 1024);
        try {
            int[] scratch = new int[2];
            Lane2ImmediateRecorder.textureSizeInto(TEX_A, scratch);
            assertArrayEquals(new int[] {512, 288}, scratch);
            Lane2ImmediateRecorder.textureSizeInto(TEX_B, scratch);
            assertArrayEquals(new int[] {96, 1024}, scratch);
            // A refill for texture 0 reads as {0, 0} in the allocating form, so
            // the into-form must zero both components rather than leave the
            // previous extent behind for a seat that reads them unconditionally.
            int[] refilled = Lane2ImmediateRecorder.textureSizeInto(0, scratch);
            assertSame(scratch, refilled);
            assertArrayEquals(new int[] {0, 0}, refilled);
            assertArrayEquals(CopyReadSide.textureSize(0), refilled);
        } finally {
            forgetExtent(TEX_A);
            forgetExtent(TEX_B);
        }
    }

    @Test
    void theFourSynchronousSeatsFillTheSupplyScratchThroughTheIntoForm() throws IOException {
        String recorder = read(RECORDER);
        String establish = body(recorder,
                "boolean facet$establishAtlasImage(int glTextureId, VulkanGlTexture image, String what)",
                "void facet$noteDirectSupply(String what, int glTextureId, VulkanGlTexture image, String arm)");
        assertTrue(establish.contains("textureSizeInto(glTextureId, this.supplyExtentScratch)"),
                "the announced-fallback arm must fill the supply scratch through the into-form");
        assertFalse(establish.contains("textureSize(glTextureId)"),
                "the announced-fallback arm must not take a fresh extent array");

        String adopt = body(recorder,
                "boolean facet$adoptRawFramebufferColorTexture(int glTextureName)",
                "boolean facet$publishFramebufferColorTexture(int glTextureName)");
        assertTrue(adopt.contains("textureSizeInto(glTextureName, this.supplyExtentScratch)"),
                "the raw framebuffer adoption must fill the supply scratch through the into-form");
        assertFalse(adopt.contains("textureSize(glTextureName)"),
                "the raw framebuffer adoption must not take a fresh extent array");

        String publish = body(recorder,
                "boolean facet$publishFramebufferColorTexture(int glTextureName)",
                "boolean facet$publishFramebufferColorTexture(int glTextureName, long knownIdentity, long[] knownReported)");
        assertTrue(publish.contains("textureSizeInto(glTextureName, this.supplyExtentScratch)"),
                "the extra-slot publication must fill the supply scratch through the into-form");
        assertFalse(publish.contains("textureSize(glTextureName)"),
                "the extra-slot publication must not take a fresh extent array");

        String note = body(recorder,
                "void facet$noteMirrorDeferred(int glTextureId, String why)",
                "long groupClosesForcingStart;");
        assertTrue(note.contains("textureSizeInto(glTextureId, this.supplyExtentScratch)"),
                "the deferred-mirror notice must fill the supply scratch through the into-form");
        assertFalse(note.contains("textureSize(glTextureId)"),
                "the deferred-mirror notice must not take a fresh extent array");
    }
}

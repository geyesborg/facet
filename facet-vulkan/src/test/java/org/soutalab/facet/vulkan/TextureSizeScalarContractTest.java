package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next-seat contract for the two remaining production readers of the
 * allocating {@link CopyReadSide#textureSize}: the lazy mirror supply
 * ({@code Lane2ImmediateRecorder.facet$supplyMirror}) and the lightmap supply
 * ({@code Lane2ImmediateRecorder.ensureLightmapMirror}). Both hold the extent
 * across further calls - the mirror supply waits for the full-frame worker
 * between the ask and the last read, the lightmap supply holds it across the
 * resolve, the logging and the mirror creation - so a shared scratch a refill
 * could clobber cannot serve either seat. The scalar getters
 * {@link CopyReadSide#textureWidth} / {@link CopyReadSide#textureHeight} need
 * no scratch at all, so both seats now read the components as locals.
 * <p>
 * The execution tests drive the production scalar getters against the real
 * {@link TextureCaptureStore} and judge by their return values: each
 * component equals the allocating form's for the same texture, the two
 * components of two textures stay independent, and texture 0 reads as 0 in
 * both components exactly as the allocating form's {0, 0}. One assertion is a
 * source pin, and says so per AGENTS.md: which form these two seats call is
 * a wiring shape no device-free execution can observe (both seats are
 * device-bound), so the shape itself is the contract there. The pin is
 * scoped to each seat's own method body.
 */
class TextureSizeScalarContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

    // GL names no other test in this suite records level-0 extents for.
    private static final int TEX_WIDE = 0x5EED_5711;
    private static final int TEX_TALL = 0x5EED_5712;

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

    private static String body(String source, String startMarker, String endMarker) {
        int startAt = source.indexOf(startMarker);
        int endAt = source.indexOf(endMarker, startAt);
        assertTrue(startAt >= 0 && endAt > startAt,
                "the seat method must be found: " + startMarker);
        return source.substring(startAt, endAt);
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
    void theScalarComponentsEqualTheAllocatingFormsForTheSameTexture() {
        recordExtent(TEX_WIDE, 640, 360);
        try {
            int[] allocating = CopyReadSide.textureSize(TEX_WIDE);
            assertEquals(allocating[0], CopyReadSide.textureWidth(TEX_WIDE));
            assertEquals(allocating[1], CopyReadSide.textureHeight(TEX_WIDE));
            assertEquals(640, Lane2ImmediateRecorder.textureWidth(TEX_WIDE));
            assertEquals(360, Lane2ImmediateRecorder.textureHeight(TEX_WIDE));
        } finally {
            forgetExtent(TEX_WIDE);
        }
    }

    @Test
    void theComponentsOfTwoTexturesStayIndependent() {
        recordExtent(TEX_WIDE, 640, 360);
        recordExtent(TEX_TALL, 200, 900);
        try {
            // Reading the second texture's components must not move the
            // first's: the seats hold both components as locals across
            // further calls, which is exactly what a shared scratch breaks.
            assertEquals(640, CopyReadSide.textureWidth(TEX_WIDE));
            assertEquals(200, CopyReadSide.textureWidth(TEX_TALL));
            assertEquals(900, CopyReadSide.textureHeight(TEX_TALL));
            assertEquals(360, CopyReadSide.textureHeight(TEX_WIDE));
        } finally {
            forgetExtent(TEX_WIDE);
            forgetExtent(TEX_TALL);
        }
    }

    @Test
    void textureZeroReadsAsZeroInBothComponentsExactlyAsTheAllocatingForm() {
        assertEquals(0, CopyReadSide.textureWidth(0));
        assertEquals(0, CopyReadSide.textureHeight(0));
        assertEquals(CopyReadSide.textureSize(0)[0], CopyReadSide.textureWidth(0));
        assertEquals(CopyReadSide.textureSize(0)[1], CopyReadSide.textureHeight(0));
    }

    @Test
    void theTwoSupplySeatsReadTheScalarGettersNotTheAllocatingForm() throws IOException {
        String recorder = read(RECORDER);

        String supply = body(recorder,
                "boolean facet$supplyMirror(int glTextureId, VulkanGlTexture existing)",
                "void facet$noteMirrorDeferred(int glTextureId, String why)");
        assertTrue(supply.contains("textureWidth(glTextureId)"),
                "the lazy mirror supply must read the width through the scalar getter");
        assertTrue(supply.contains("textureHeight(glTextureId)"),
                "the lazy mirror supply must read the height through the scalar getter");
        assertFalse(supply.contains("textureSize(glTextureId)"),
                "the lazy mirror supply must not take a fresh int[2] per supply attempt");

        String lightmap = body(recorder,
                "void ensureLightmapMirror()",
                "boolean facet$uploadLightmapOwnerPixels");
        assertTrue(lightmap.contains("textureWidth(this.lightmapGlId)"),
                "the lightmap supply must read the stub width through the scalar getter");
        assertTrue(lightmap.contains("textureHeight(this.lightmapGlId)"),
                "the lightmap supply must read the stub height through the scalar getter");
        assertFalse(lightmap.contains("textureSize(this.lightmapGlId)"),
                "the lightmap supply must not take a fresh int[2] per supply attempt");
    }
}

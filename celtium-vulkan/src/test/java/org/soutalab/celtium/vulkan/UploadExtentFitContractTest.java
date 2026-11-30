package org.soutalab.celtium.vulkan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * The upload-extent refusal of {@link VulkanGlTexture#copyToImage} (rewrite-regression
 * audit, pre-0.2 extension, row Y3).
 * <p>
 * A level-0 copy wider or taller than the mirror image writes past the image allocation;
 * on RADV that is a GPUVM fault at a fixed address - the 4096x4224 font atlas upload the
 * black-screen logs end on. The refusal was present verbatim in the current code but had
 * no detector: nothing would notice if the comparison lost a term or an axis. The fit
 * condition now lives in {@link VulkanGlTexture#level0UploadFits} so it can be pinned
 * behaviourally; the source half pins that the level-0 seat still refuses through the
 * predicate, by name, with the {@code CELTIUM_UPLOAD_EXTENT} sighting printed beside it.
 */
class UploadExtentFitContractTest {

    private static final String TEXTURE_SOURCE =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java";

    @Test
    void anExactFitPasses() {
        assertTrue(VulkanGlTexture.level0UploadFits(256, 256, 0, 0, 256, 256));
        assertTrue(VulkanGlTexture.level0UploadFits(16, 16, 240, 240, 256, 256),
                "an offset copy whose far edge lands exactly on the image edge fits");
    }

    @Test
    void oneTexelOverOnEitherAxisIsRefused() {
        assertFalse(VulkanGlTexture.level0UploadFits(257, 256, 0, 0, 256, 256));
        assertFalse(VulkanGlTexture.level0UploadFits(256, 257, 0, 0, 256, 256));
        assertFalse(VulkanGlTexture.level0UploadFits(16, 16, 241, 240, 256, 256),
                "the offset is part of the extent: 241 + 16 reaches past 256");
        assertFalse(VulkanGlTexture.level0UploadFits(16, 16, 240, 241, 256, 256));
    }

    @Test
    void theFontAtlasShapeIsRefusedAgainstASmallerMirror() {
        // The measured fault: a 4096x4224 font atlas upload against a mirror that is not
        // that large. Height is the axis that disagrees even when the width matches.
        assertFalse(VulkanGlTexture.level0UploadFits(4096, 4224, 0, 0, 4096, 4096));
        assertFalse(VulkanGlTexture.level0UploadFits(4096, 4224, 0, 0, 2048, 2048));
        assertTrue(VulkanGlTexture.level0UploadFits(4096, 4224, 0, 0, 4096, 4224),
                "the same upload is legitimate against a mirror that actually holds it");
    }

    @Test
    void hugeExtentsCannotWrapIntoAPass() {
        assertFalse(VulkanGlTexture.level0UploadFits(
                Integer.MAX_VALUE, 16, 16, 0, 256, 256));
        assertFalse(VulkanGlTexture.level0UploadFits(
                16, 16, Integer.MAX_VALUE - 8, 0, 256, 256),
                "offset + extent is compared in long, so a near-max offset cannot wrap");
    }

    @Test
    void theLevel0SeatRefusesThroughThePredicate() throws IOException {
        String body = methodBody(textureSource(),
                "private void copyToImage(ByteBuffer pixels, int pixelWidth, int pixelHeight,"
                        + " int level, int offsetX, int offsetY)",
                "private void ensureStaging(");
        int gate = body.indexOf("level == 0 && !level0UploadFits(");
        assertTrue(gate >= 0, "the level-0 refusal goes through the fit predicate");
        int refusal = body.indexOf("throw new IllegalStateException", gate);
        assertTrue(refusal > gate, "a misfit is refused by name, before any staging write");
        assertTrue(body.indexOf("CELTIUM_UPLOAD_EXTENT") >= 0,
                "the extent sighting is still printed beside the refusal");
    }

    // ------------------------------------------------------------ source access

    private static String textureSource() throws IOException {
        return Files.readString(findRepoFile(TEXTURE_SOURCE));
    }

    private static String methodBody(String source, String declaration, String nextMember) {
        int start = source.indexOf(declaration);
        assertTrue(start >= 0, "declaration present: " + declaration);
        int end = source.indexOf(nextMember, start);
        assertTrue(end > start, "next member present after " + declaration + ": " + nextMember);
        return source.substring(start, end);
    }

    private static Path findRepoFile(String relative) throws IOException {
        Path path = Paths.get(relative);
        for (int i = 0; i < 6 && !Files.exists(path); i++) {
            path = Paths.get("..").resolve(path);
        }
        if (!Files.exists(path)) {
            throw new IOException("repo file not found from the working directory: " + relative);
        }
        return path;
    }
}

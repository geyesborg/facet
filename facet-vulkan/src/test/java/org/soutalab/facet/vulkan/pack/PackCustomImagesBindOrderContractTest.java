package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The bind-order contract of the Run 4-2 device-lost chain (seat 1,
 * PACK42-SEATS-2026-12-03): a non-sparse image must be completely bound
 * to device memory before any view of it is created
 * (VUID-VkImageViewCreateInfo-image-01020). {@code PackCustomImages}
 * created every view in its first pass and bound the memory in its
 * second, so each declared {@code image.*} fired 01020 exactly once -
 * four hits in Complementary VERYHIGH, whose colored-lighting set
 * declares four images, and zero in BSL, whose image set is empty under
 * its default profile. The class now mirrors the {@code PackAttachments}
 * two-pass shape: creation and memory requirements in the first pass,
 * the view created inside the bind step, after
 * {@code vkBindImageMemory}. The same fix carries the seat's companion
 * finding: the two barriers that order accesses to these images (the
 * UNDEFINED -&gt; GENERAL transition and the per-frame clear) name the
 * vertex stage among their destination stages, because the pack's
 * shadow vertex shader stores into the voxel and puddle images.
 *
 * <p>These are source-shape pins: the class drives a real device, so the
 * order it issues native calls in is read from its source, the same
 * shape the clip/cull gate contract pins for the context wiring.
 */
class PackCustomImagesBindOrderContractTest {

    private static String source() throws IOException {
        String relative = "org/soutalab/facet/vulkan/pack/PackCustomImages.java";
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }

    /** The text of one method: from its signature marker to the next marker. */
    private static String methodBody(String source, String from, String to) {
        int start = source.indexOf(from);
        assertTrue(start >= 0, "method present: " + from);
        int end = source.indexOf(to, start);
        assertTrue(end > start, "method body ends at: " + to);
        return source.substring(start, end);
    }

    @Test
    void createImageCreatesNoView() throws IOException {
        // The body ends at its own return: the bind step's javadoc sits
        // between the two signatures and names the view call it explains.
        String createImage = methodBody(source(),
                "private Owned createImage(",
                "return owned;");
        assertFalse(createImage.contains("vkCreateImageView"),
                "the first pass creates the image and reads its requirements only;"
                        + " the view belongs to the bind step, after the memory bind");
        assertTrue(createImage.contains("vkCreateImage"),
                "the first pass still creates the image");
        assertTrue(createImage.contains("vkGetImageMemoryRequirements"),
                "the first pass still reads the memory requirements the slab sizing sums");
    }

    @Test
    void bindImageCreatesTheViewAfterTheMemoryBind() throws IOException {
        String bindImage = methodBody(source(),
                "private void bindImage(",
                "private void transitionToGeneral(");
        int bind = bindImage.indexOf("vkBindImageMemory");
        int view = bindImage.indexOf("vkCreateImageView");
        assertTrue(bind >= 0, "the bind step binds the image memory");
        assertTrue(view > bind,
                "the view is created after vkBindImageMemory, never before it");
    }

    @Test
    void theTransitionBarrierNamesTheVertexStage() throws IOException {
        String transition = methodBody(source(),
                "private void transitionToGeneral(",
                "private void clear(");
        assertTrue(transition.contains("VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT"),
                "the UNDEFINED -> GENERAL transition orders the vertex stage's"
                        + " image stores (the shadow voxelization writes)");
    }

    @Test
    void theFrameClearBarrierNamesTheVertexStage() throws IOException {
        String clearFrame = methodBody(source(),
                "void clearFrameImages(",
                "static void requireSamplerNamesUnique");
        assertTrue(clearFrame.contains("VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT"),
                "the per-frame clear barrier orders the vertex stage's image"
                        + " stores behind the clear, like the fragment and compute stages");
    }
}

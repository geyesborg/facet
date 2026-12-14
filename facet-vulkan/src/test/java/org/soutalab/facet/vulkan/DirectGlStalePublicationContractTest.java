package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

/**
 * The stale-publication rule of {@link VulkanDirectGlSink#resolveSamplers}
 * (#1560, GTCEu Unreal Bloom recurrence): a framebuffer colour name published
 * once over the frame target's owned image stays live and external while later
 * frames draw the world into a borrowed direct-present image, so the name must
 * be re-published before it is sampled - otherwise the composite reads the
 * owned image nothing draws into (black) and overwrites the world with it.
 * <p>
 * The first form of the gate exempted a wrapper whose image names the draw
 * target; the 3b49d5f36 confirmation leg showed that exemption closing the
 * gate permanently for the main name (it fired on the first bloom frame and
 * never again while the presented world stayed black), because an FboRec
 * realized from the stale publication names the stale image as its own
 * attachment. The rule therefore carries no draw-target exemption; the
 * feedback case is refused by the dedicated FEEDBACK check on the resolved
 * image later in {@code resolveSamplers}, pinned in source order below.
 * <p>
 * The behavioural half needs a live device and belongs to the confirmation
 * leg; this test executes the device-free pure extraction the gate is built
 * from and judges by its return values.
 */
class DirectGlStalePublicationContractTest {

    private static final long OWNED_FRAME_IMAGE = 0x280000000028L;
    private static final long BORROWED_PRESENT_IMAGE = 0x3bd00000003bdL;

    private static final String SINK_SOURCE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java";

    @Test
    void startupPublicationIsStaleOnceFramesBorrowThePresentImage() {
        assertTrue(VulkanDirectGlSink.facet$staleFramebufferPublication(
                OWNED_FRAME_IMAGE, BORROWED_PRESENT_IMAGE));
    }

    @Test
    void publicationNamingTheLiveMainImageIsNotStale() {
        assertFalse(VulkanDirectGlSink.facet$staleFramebufferPublication(
                OWNED_FRAME_IMAGE, OWNED_FRAME_IMAGE));
    }

    @Test
    void feedbackRefusalStillFollowsThePublishBranch() throws IOException {
        String body = methodBody(sinkSource(),
                "private ResolvedSampler[] resolveSamplers(", "private long allocateSamplerSet");
        int publish = body.indexOf("publishFramebufferColorTexture((int) id)");
        assertTrue(publish >= 0, "the stale gate re-runs the framebuffer colour publication");
        int feedback = body.indexOf("refuseDraw(FEEDBACK", publish);
        assertTrue(feedback > publish,
                "the FEEDBACK refusal on the resolved image stays after the publish branch,"
                        + " so a name re-published onto the draw target's own attachment"
                        + " is refused there instead of being exempted at the gate");
    }

    @Test
    void absentImagesAreNotStale() {
        assertFalse(VulkanDirectGlSink.facet$staleFramebufferPublication(
                0L, BORROWED_PRESENT_IMAGE));
        assertFalse(VulkanDirectGlSink.facet$staleFramebufferPublication(
                OWNED_FRAME_IMAGE, 0L));
    }

    // ------------------------------------------------------------ source access

    private static String sinkSource() throws IOException {
        return Files.readString(findRepoFile(SINK_SOURCE));
    }

    private static String methodBody(String source, String declaration, String nextMember) {
        int start = source.indexOf(declaration);
        assertTrue(start >= 0, "declaration present: " + declaration);
        int end = source.indexOf(nextMember, start);
        assertTrue(end > start, "next member present after " + declaration + ": " + nextMember);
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
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}

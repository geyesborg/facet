package org.soutalab.facet.vulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 K18 instruments (facet-1494k18impl-1218,
 * design in facet-1494k18trace-1218/RESULT.md, verdict bands pre-registered
 * in PREREG-K18 on issue #1494 and unchanged here): K18a censuses
 * post-content transfer touches on the presented image (the K17b clear
 * census's blind spot, branch (a) of the K18 trace), K18b reports the entry
 * census of the batch that followed the content batch, and K18c records the
 * content window's effective draw area (branch (b): a draw that writes no
 * pixels). Pure production decisions, no device required.
 *
 * <p>The wiring tests below are source-shape contracts (the code's shape
 * is the contract, per the repository rule): the seats only exist as wiring
 * inside device-bound recording bodies, so no device-free call can execute
 * them.
 */
class Discrim1494K18ContractTest {

    @Test
    void k18PostContentTouchGate() {
        assertTrue(Discrim1494PresentProbe.k18IsPostContentTouch(433L, 0x2d0L, 0x2d0L, 432L),
                "a later batch's transfer into the presented image is a post-content touch");
        assertFalse(Discrim1494PresentProbe.k18IsPostContentTouch(432L, 0x2d0L, 0x2d0L, 432L),
                "the content batch itself is not post-content");
        assertFalse(Discrim1494PresentProbe.k18IsPostContentTouch(431L, 0x2d0L, 0x2d0L, 432L),
                "an earlier batch is not post-content");
        assertFalse(Discrim1494PresentProbe.k18IsPostContentTouch(433L, 0x99L, 0x2d0L, 432L),
                "a transfer into another image does not count");
        assertFalse(Discrim1494PresentProbe.k18IsPostContentTouch(433L, 0L, 0x2d0L, 432L),
                "an unrecorded destination does not count");
        assertFalse(Discrim1494PresentProbe.k18IsPostContentTouch(433L, 0x2d0L, 0x2d0L, 0L),
                "no content batch means no post-content touch");
    }

    @Test
    void k18KindNames() {
        assertEquals("copy", Discrim1494PresentProbe.k18KindName(
                Discrim1494PresentProbe.K18_TOUCH_COPY));
        assertEquals("blit", Discrim1494PresentProbe.k18KindName(
                Discrim1494PresentProbe.K18_TOUCH_BLIT));
        assertEquals("resolve", Discrim1494PresentProbe.k18KindName(
                Discrim1494PresentProbe.K18_TOUCH_RESOLVE));
        assertEquals("bufToImg", Discrim1494PresentProbe.k18KindName(
                Discrim1494PresentProbe.K18_TOUCH_BUFFER_TO_IMAGE));
    }

    @Test
    void k18CensusTextLookup() {
        long[] serials = {432L, 433L};
        int[] entries = {3, 5};
        int[] frame = {1, 2};
        int[] external = {0, 1};
        int[] deferred = {2, 2};
        assertEquals("entries:5,frame:2,external:1,deferred:2",
                Discrim1494PresentProbe.k18CensusText(serials, entries, frame, external, deferred, 2, 433L));
        assertEquals("NA",
                Discrim1494PresentProbe.k18CensusText(serials, entries, frame, external, deferred, 2, 434L));
    }

    @Test
    void k18EffectiveAreaClips() {
        assertEquals(100L, Discrim1494PresentProbe.k18EffectiveArea(400L, 100L),
                "the scissor clips the viewport");
        assertEquals(100L, Discrim1494PresentProbe.k18EffectiveArea(100L, 400L));
        assertEquals(400L, Discrim1494PresentProbe.k18EffectiveArea(400L, 0L),
                "an unknown scissor leaves the viewport area");
        assertEquals(0L, Discrim1494PresentProbe.k18EffectiveArea(0L, 0L),
                "nothing recorded means zero effective area");
    }

    private static String sourceOf(String relative) throws IOException {
        Path here = Paths.get("").toAbsolutePath();
        Path p = here.resolve("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/" + relative);
        if (!Files.exists(p)) {
            p = here.resolve("src/main/java/org/soutalab/facet/vulkan/" + relative);
        }
        return Files.readString(p);
    }

    @Test
    void k18aSeatWiredAtOpaqueCopy() throws IOException {
        String s = sourceOf("VulkanOpaqueCopy.java");
        assertTrue(s.contains("noteK18TransferTouch"),
                "the opaque copy's vkCmdCopyImage seat reports its destination to K18a");
    }

    @Test
    void k18bSeatWiredAtSubmitBatch() throws IOException {
        String s = sourceOf("VulkanContext.java");
        assertTrue(s.contains("noteK18BatchCensus"),
                "submitBatch reports each batch's entry census to K18b");
    }

    @Test
    void k18cSeatWiredAtLane2WindowBegin() throws IOException {
        String s = sourceOf("Lane2ImmediateRecorder.java");
        assertTrue(s.contains("noteK18WindowDrawState"),
                "the Lane2 window begin seat reports its draw state to K18c");
    }

    @Test
    void bandBFunnelBeginEstablishesViewportScissorAndReportsIt() throws IOException {
        // Source-shape contract (see the class header): the funnel begin only
        // exists inside device-bound recording, so its shape is the contract.
        // The K18 leg's content window was a funnel window (seat OTHER): the
        // funnel must establish the full-area viewport/scissor at its begin
        // and report that area to K18c, or a funnel content draw can again
        // rasterize under a zero-area rectangle inherited in the buffer.
        String s = sourceOf("hal/VulkanDynamicRendering.java");
        assertTrue(s.contains("vkCmdSetViewport"),
                "the funnel begin establishes a viewport for its window");
        assertTrue(s.contains("vkCmdSetScissor"),
                "the funnel begin establishes a scissor for its window");
        assertTrue(s.contains("noteK18WindowDrawState"),
                "the funnel begin reports its draw state to K18c");
    }
}

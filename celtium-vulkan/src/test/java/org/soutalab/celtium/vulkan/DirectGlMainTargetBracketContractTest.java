package org.soutalab.celtium.vulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.soutalab.celtium.core.frame.ActiveRenderTargets;
import org.soutalab.celtium.core.glcompat.DirectGlDrawState;
import org.soutalab.celtium.core.glcompat.DirectGlVulkanSink;
import org.soutalab.celtium.core.glcompat.DrawCommand;
import org.soutalab.celtium.core.glcompat.PrimitiveTopology;
import org.soutalab.celtium.core.glcompat.VertexBindingSpan;
import org.soutalab.celtium.core.state.RenderStateKey;
import org.soutalab.celtium.glcompat.backend.DirectGlRefusalCensus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The main-target bracket contract of the production sink {@link VulkanDirectGlSink}: a
 * converter recording that names the frame's main target must open that target's rendering
 * instance (LOAD, the resume construction), record inside it, and end it in a finally.
 *
 * <p>Why this contract exists: the frame bridge publishes a recording buffer, not an open
 * instance - the stage machinery opens and closes its own instances around its own recording
 * and never re-enters the converter while one is open (the converter's only entrance is the
 * runtime's interception of game GL calls, which arrive in game phases). The main path once
 * recorded {@code vkCmdDrawIndexed} with no begin/end pair at all, on a doc-only premise that
 * the owner's main rendering was active; the acceptance leg measured the result as
 * VUID-vkCmdDrawIndexed-renderpass with every probe family at zero. The frame-gate contract
 * test could not see it, because it only ever asserts the gate.
 *
 * <p>What this proves, in two halves. The wiring half is a source contract (the idiom of
 * {@link BoundTargetRoutedClearTest}): in {@code submitDraw} every refusal precedes the begin,
 * the begin precedes the draw commands, and the end sits after them; {@code
 * recordFramebufferClear} brackets {@code vkCmdClearAttachments} the same way; and the begin
 * is the resume construction, not a second begin builder. The behavioural half drives the real
 * sink against the address-only dummy buffer of {@link DirectGlFrameGateContractTest}: a
 * main-target draw refused at the program check must produce its refusal without any native
 * call - if the bracket ever moved ahead of the refusals, the begin's barrier would be the
 * first native call and this test would fault instead of passing. What neither half proves:
 * that a real device rasterises the draw inside the bracket. That is the confirmation leg's
 * evidence, not a unit test's.
 */
class DirectGlMainTargetBracketContractTest {

    private static final String SINK_SOURCE =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanDirectGlSink.java";

    private static final String COORDINATOR_SOURCE =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java";

    @BeforeEach
    void unbindBefore() {
        DirectGlFrameBridge.unbindFrame();
    }

    @AfterEach
    void unbindAfter() {
        DirectGlFrameBridge.unbindFrame();
    }

    // -- source contract ------------------------------------------------------

    @Test
    void submitDrawBracketsTheMainTargetRecording() throws IOException {
        String body = methodBody(sinkSource(), "void submitDraw(", "private VulkanGlTexture[] resolveSamplers");
        int begin = body.indexOf("beginMainRendering(cmd, stack, main)");
        assertTrue(begin >= 0, "the main branch opens the main target's instance");
        // Every refusal inside the method precedes the begin: the bracket wraps only a
        // recording that has already passed the gate, the target check and the pipeline.
        assertTrue(body.lastIndexOf("refuseDraw(") < begin,
                "no refusal may sit inside or after the bracket");
        int bindPipeline = body.indexOf("VK10.vkCmdBindPipeline");
        int drawIndexed = body.indexOf("VK10.vkCmdDrawIndexed(cmd");
        int draw = body.indexOf("VK10.vkCmdDraw(cmd");
        assertTrue(begin < bindPipeline && bindPipeline < drawIndexed && bindPipeline < draw,
                "the begin precedes the recorded draw");
        int end = body.indexOf("VulkanDynamicRendering.endRendering(cmd)");
        assertTrue(end > drawIndexed && end > draw,
                "the main branch ends the instance after the draw (the finally)");
        // The side path's bracket is untouched and still paired.
        assertTrue(body.contains("beginSideRendering(cmd, stack, fbo)")
                && body.contains("finishSideRendering(cmd, stack, fbo, main)"),
                "the side bracket stays as it was");
    }

    @Test
    void framebufferClearBracketsTheMainTargetRecording() throws IOException {
        String body = methodBody(sinkSource(), "private void recordFramebufferClear(",
                "private static int vkAspects");
        int begin = body.indexOf("beginMainRendering(cmd, stack, main)");
        int clear = body.indexOf("VK10.vkCmdClearAttachments");
        int end = body.indexOf("VulkanDynamicRendering.endRendering(cmd)");
        assertTrue(begin >= 0 && begin < clear && clear < end,
                "a main-target clear is recorded inside the same begin/end bracket");
        assertTrue(body.contains("beginSideRendering(cmd, stack, fbo)")
                && body.contains("finishSideRendering(cmd, stack, fbo, main)"),
                "the side bracket stays as it was");
    }

    @Test
    void theBeginIsTheResumeConstructionAndHasExactlyThreeCallSites() throws IOException {
        String source = sinkSource();
        String helper = methodBody(source, "private void beginMainRendering(", "\n    }");
        assertTrue(helper.contains("resumeMain(cmd, stack, main)"),
                "the main begin reuses the resume's barrier-plus-LOAD construction");
        int calls = source.split("beginMainRendering\\(cmd, stack, main\\)", -1).length - 1;
        // The third seat is the Lane 2 capture's held-draw emit (Sol ruling,
        // SOL-LANE2WINDOWS-RULING-2026-11-29): a main-target draw held during the
        // capture is emitted at the settle through the same bracket, so the count
        // names the draw, the clear and the held emit - and nothing else.
        assertEquals(3, calls,
                "exactly the draw, the clear and the capture's held emit open the main target");
    }

    @Test
    void thePublishedMainImagesCarryTheRenderLayoutsUnconditionally() throws IOException {
        String source = Files.readString(findRepoFile(COORDINATOR_SOURCE));
        int start = source.indexOf("// Lane 3 frame publication");
        assertTrue(start >= 0, "the frame publication seat is present");
        int end = source.indexOf("VulkanGlTexture.beginLayoutRecording", start);
        assertTrue(end > start, "the publication block ends before layout recording begins");
        String seat = source.substring(start, end);
        assertTrue(seat.contains("frameTarget.colorImage(), GllessFrameTarget.COLOR_RENDER_LAYOUT"),
                "the published colour layout is the owner's render layout");
        assertTrue(seat.contains("frameTarget.depthImage(), GllessFrameTarget.DEPTH_RENDER_LAYOUT"),
                "the published depth layout is the owner's render layout");
        // The defect this pins: the seat once read the frame-head tracked snapshot and
        // substituted VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL whenever it differed,
        // declaring at every resume a layout the main colour image never has - the owner
        // holds it in GENERAL at all times. The confirmation leg measured that as
        // VUID-vkCmdBeginRendering-pRenderingInfo-09592, and the probe families recorded
        // under the invalid begin never landed in the image. The published pair therefore
        // derives from the owner's render layouts, never from the tracked snapshot.
        assertTrue(!seat.contains("colorImageLayout()") && !seat.contains(".depthLayout()"),
                "the published pair does not derive from the tracked snapshot");
        assertTrue(!seat.contains("VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL"),
                "no substitution toward an attachment-optimal layout at the publication seat");
    }

    // -- behavioural half -------------------------------------------------------

    @Test
    void aRefusedMainTargetDrawNeverReachesTheBracket() throws Exception {
        VulkanContext context = newContext();
        var sink = new VulkanDirectGlSink(context, null, null);
        context.setDirectGlFrameSlot(0);
        DirectGlFrameBridge.bindFrame(dummyCommandBuffer(), mainTargets());

        long incompatibleBefore = DirectGlRefusalCensus.count(DirectGlRefusalCensus.Reason.TARGET_INCOMPATIBLE);
        sink.submitDraw(mainTargetDraw(), new VertexBindingSpan(3, 0, 16, 3), null, DrawCommand.draw(3, 0));

        // The refusal returned before the bracket: had the begin been recorded first, its
        // barrier would have been a native call on the address-only buffer and this test
        // would have faulted instead of reaching the assertion.
        assertEquals(incompatibleBefore + 1,
                DirectGlRefusalCensus.count(DirectGlRefusalCensus.Reason.TARGET_INCOMPATIBLE));
    }

    @Test
    void clearEntrancesReturnBeforeTheBracketWhenNothingIsBound() throws Exception {
        VulkanContext context = newContext();
        var sink = new VulkanDirectGlSink(context, null, null);
        var spec = new DirectGlVulkanSink.ClearSpec(DirectGlVulkanSink.COLOR_ASPECT,
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0, false, 0, 0, 0, 0);

        // Unpublished: the clear drops at the head, before any target resolution or begin.
        sink.framebufferOps().clearFramebuffer(0L, spec);
        // Published, but the named framebuffer does not exist: its targets resolve to null
        // and the clear returns the same way.
        DirectGlFrameBridge.bindFrame(dummyCommandBuffer(), mainTargets());
        sink.framebufferOps().clearFramebuffer(999L, spec);
    }

    // -- helpers ----------------------------------------------------------------

    private static String sinkSource() throws IOException {
        return Files.readString(findRepoFile(SINK_SOURCE));
    }

    /** The slice of {@code source} from the method's declaration to the next member's. */
    private static String methodBody(String source, String declaration, String nextMember) {
        int start = source.indexOf(declaration);
        assertTrue(start >= 0, "declaration present: " + declaration);
        int end = source.indexOf(nextMember, start);
        assertTrue(end > start, "next member present after " + declaration + ": " + nextMember);
        return source.substring(start, end);
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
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

    private static VulkanContext newContext() throws Exception {
        var constructor = VulkanContext.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static VkCommandBuffer dummyCommandBuffer() throws Exception {
        // The idiom of DirectGlFrameGateContractTest: a device allocated without its
        // constructor, so the buffer's constructor only stores the reference and nothing on
        // the paths asserted here ever calls natively on it.
        var unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        var unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        VkDevice device = (VkDevice) unsafe.allocateInstance(VkDevice.class);
        return new VkCommandBuffer(1L, device);
    }

    private static ActiveRenderTargets mainTargets() {
        return new ActiveRenderTargets(
                List.of(new ActiveRenderTargets.RenderTargetView(11L, 44,
                        ActiveRenderTargets.LoadOp.LOAD, ActiveRenderTargets.StoreOp.STORE)),
                null, 4, 4);
    }

    private static DirectGlDrawState mainTargetDraw() {
        // Program handle 5 is registered nowhere: the draw refuses at the program check,
        // ahead of the bracket - the proof of placement.
        return new DirectGlDrawState(RenderStateKey.DEFAULT, 5, PrimitiveTopology.TRIANGLES, 0);
    }
}

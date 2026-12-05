package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The executor-wiring halves of hunt bundle L-F (ledger R-200), pinned by
 * source shape because both seats need a live Vulkan device to exercise
 * behaviourally: O-1's both-side clear arming in
 * {@link PackAttachments#beginFrame()} and O-3's translucent feedback
 * snapshot in {@code PackFrameExecutor.runGBufferStage}. The plan-level
 * halves are pinned behaviourally in {@code PackCompositionOrderContractTest}
 * and {@code PackFlipDirectivesContractTest}.
 */
class PackCompositionOrderWiringContractTest {

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        String text = Files.isRegularFile(direct)
                ? Files.readString(direct)
                : Files.readString(Path.of("facet-vulkan").resolve(direct));
        return text.replace("\r\n", "\n");
    }

    private static String attachments() throws IOException {
        return source("org/soutalab/facet/vulkan/pack/PackAttachments.java");
    }

    @Test
    void beginFrameArmsEveryImageOfAClearingTarget() throws IOException {
        String source = attachments();
        int begin = source.indexOf("void beginFrame()");
        assertTrue(begin >= 0, "beginFrame exists");
        String body = source.substring(begin, source.indexOf("\n    }", begin));
        assertTrue(body.contains("for (TargetImage image : target.images)"),
                "the frame head arms BOTH sides of a ping-pong pair: a pass may "
                        + "write either side first, and arming only the write side "
                        + "left ordinary read-side draws loading stale content "
                        + "forever (hunt O-1)");
        assertTrue(body.contains("image.clearArmed = true"),
                "each image of a clearing target is armed");
        assertFalse(body.contains("target.write().clearArmed = true"),
                "the old write-side-only arming must not return");
    }

    @Test
    void attachmentsExposeTheOwnWriteSnapshot() throws IOException {
        String source = attachments();
        assertTrue(source.contains("void copyReadToOwnWrite(VkCommandBuffer cmd, String name)"),
                "the read-to-own-write snapshot seat exists");
        int seat = source.indexOf("void copyReadsToOwnWrites");
        assertTrue(seat >= 0, "the batched read-to-own-write snapshot seat exists");
        String body = source.substring(seat, source.indexOf("\n    }", seat));
        assertTrue(body.contains("vkCmdCopyImage"),
                "the snapshot is a level-0 image copy");
        assertTrue(body.contains("VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL"),
                "the read image returns to the sampled layout the pass flow expects");
    }

    @Test
    void translucentHalfSnapshotsFeedbackTargetsBeforeAttaching() throws IOException {
        String executor = source("org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        int stage = executor.indexOf("private void runGBufferStage");
        assertTrue(stage >= 0, "runGBufferStage exists");
        String body = executor.substring(stage, executor.indexOf("\n    }", stage));
        int guard = body.indexOf("if (pass.translucent())");
        int snapshot = body.indexOf("attachments.copyReadsToOwnWrites(cmd, alternateOutputs)");
        int attach = body.indexOf("attachments.transitionToAttachment(cmd, output");
        assertTrue(guard >= 0, "the snapshot is translucent-half only - the opaque "
                + "half builds the frame's picture from scratch");
        assertTrue(snapshot > guard, "the snapshot runs under the translucent guard");
        assertTrue(attach > snapshot, "feedback write sides are seeded from the read "
                + "side before they are attached for drawing (hunt O-3)");
    }
}

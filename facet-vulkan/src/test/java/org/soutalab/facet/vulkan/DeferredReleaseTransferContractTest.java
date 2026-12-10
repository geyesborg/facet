package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for W2-16 remainder (q-facet-v040-1032): the window path's release barrier pair is deferred
 * into an obligation on the target and discharged exactly once - at the frame boundary (main seat) or before
 * the next acquire of the same target (guard seat). Seat design: W216-TRANSFER-SEAT-EMPW6-2026-12-10.md.
 */
class DeferredReleaseTransferContractTest {

    private static String source(String file) throws Exception {
        return Files.readString(
                Path.of("src/main/java/org/soutalab/facet/vulkan/" + file), StandardCharsets.UTF_8);
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "missing method: " + signature);
        int brace = source.indexOf('{', start);
        int depth = 0;
        for (int i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return source.substring(brace, i + 1);
            }
        }
        throw new AssertionError("unterminated method: " + signature);
    }

    @Test
    void mainSeatDischargesAtFinishFrameBuffer() throws Exception {
        String coordinator = source("FrameCoordinator.java");
        String body = methodBody(coordinator, "void facet$finishFrameBuffer()");
        assertTrue(body.contains("dischargeDeferredRelease(this.commandBuffer)"),
                "finishFrameBuffer must discharge the deferred release before the buffer ends");
        int discharge = body.indexOf("dischargeDeferredRelease(this.commandBuffer)");
        int hiZ = body.indexOf("facet$recordHiZBuild()");
        assertTrue(hiZ < 0 || discharge < hiZ,
                "the discharge is the head seat: after the last window's records, before the boundary stages");
    }

    @Test
    void guardSeatDischargesBeforeAcquireBarriers() throws Exception {
        String target = source("GllessFrameTarget.java");
        String body = methodBody(target,
                "public void recordAcquireBarriers(VkCommandBuffer commandBuffer, boolean frameImageAttached)");
        int discharge = body.indexOf("dischargeDeferredRelease(commandBuffer);");
        int barriers = body.indexOf("recordLayoutBarriers(commandBuffer, false)");
        assertTrue(discharge >= 0 && barriers > discharge,
                "an owed deferred release must be recorded before the acquire's own barriers");
    }

    @Test
    void directPathNeverDefers() throws Exception {
        String recorder = source("Lane2ImmediateRecorder.java");
        int defer = recorder.indexOf("gllessTarget.deferReleaseBarriers(this.frame.windowFrameImageAttached);");
        assertTrue(defer >= 0, "window path must defer the glless release");
        String before = recorder.substring(Math.max(0, defer - 400), defer);
        assertTrue(before.contains("if (this.frame.frameBufferOpen)"),
                "deferral is gated on frameBufferOpen: the direct path keeps the immediate release");
        assertTrue(recorder.contains("gllessTarget.recordReleaseBarriers(this.frame.commandBuffer,"),
                "the immediate release remains for the direct path");
    }

    @Test
    void endFrameDoesNotEvaporateTheObligation() throws Exception {
        String target = source("GllessFrameTarget.java");
        String endFrame = methodBody(target, "public void endFrame()");
        assertFalse(endFrame.contains("deferredRelease"),
                "endFrame runs per window and must not clear the deferred release obligation");
        assertTrue(target.contains("public void deferReleaseBarriers(boolean frameImageAttached)"),
                "the obligation flag lives on the target");
        assertTrue(target.contains("snapshot.deferredReleaseOwed = this.deferredReleaseOwed;")
                        && target.contains("this.deferredReleaseOwed = snapshot.deferredReleaseOwed;"),
                "a rolled-back recording restores the obligation it saw (BH-26 pairing)");
    }
}

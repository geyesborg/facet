package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for item 14-kei's second seat (FTB custom-menu background
 * missing, leg legcamp-e-ftb1211f): CustomMainMenu draws its background and
 * icons with raw glBegin/glEnd, which bottoms out in the direct-GL sink. In
 * the menu phase the GUI draws before any window flush opens the frame's
 * recording, so those draws were refused NO_FRAME every frame
 * (no_frame=1547 by world join) while Lane 2 text presented over white. The
 * sink must open the recording on demand - draining queued Lane 2 groups
 * first so earlier-offered geometry keeps its order - instead of refusing.
 */
class DirectGlFrameOpenContractTest {

    @Test
    void sinkOpensFrameRecordingBeforeRefusingNoFrame() throws Exception {
        String source = Files.readString(
                Path.of("src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java"),
                StandardCharsets.UTF_8);
        int opener = source.indexOf("private int frameSlotOpeningIfNeeded()");
        assertTrue(opener > 0, "the sink must try to open the frame recording on demand");
        int submit = source.indexOf("public void submitDraw(");
        int use = source.indexOf("int slot = frameSlotOpeningIfNeeded();", submit);
        assertTrue(use > submit, "submitDraw must open the recording before the NO_FRAME refusal");
        int refuse = source.indexOf("refuseDraw(NO_FRAME", use);
        assertTrue(refuse > use, "the NO_FRAME refusal stays, but only after the open attempt");
    }

    @Test
    void funnelInstallsOpenerThatDrainsLane2First() throws Exception {
        String source = Files.readString(
                Path.of("src/main/java/org/soutalab/facet/vulkan/CopyReadSide.java"),
                StandardCharsets.UTF_8);
        int install = source.indexOf("setFrameRecordingOpener(");
        assertTrue(install > 0, "the funnel must install the frame-recording opener on the sink");
        int drain = source.indexOf("funnel.flushPendingBeforeGlDraw();", install);
        int open = source.indexOf("return funnel.facet$ensureFrameRecording();", install);
        assertTrue(drain > install && open > drain,
                "queued Lane 2 groups must drain before the recording opens for the direct draw");
    }
}

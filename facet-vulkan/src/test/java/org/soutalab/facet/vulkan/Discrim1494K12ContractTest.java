package org.soutalab.facet.vulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 K12 instrument (facet-1494k12-1218, PREREG in
 * facet-1494k12-1218/PREREG.md): the pre-registered verdict bands over the
 * per-writer target/timing attribution sums. Pure production decisions, no
 * device required.
 *
 * <p>The two wiring tests below are source-shape contracts (the code's shape
 * is the contract, per the repository rule): the seats they pin - the K12
 * HUD note's position relative to the #1608 readback gate, and the frame
 * generation in the Lane 3 sink's held-instance join key - only exist as
 * wiring in device-bound recording paths, so no device-free call can
 * execute them.
 */
class Discrim1494K12ContractTest {

    @Test
    void k12BandFollowsThePreregisteredBands() {
        // No writer events at all: the instrument saw nothing, do not judge.
        assertEquals("INSTRUMENT_FAIL", Discrim1494PresentProbe.k12Band(0, 0, 0, 0, 0));
        // A writer hit the presented image in a CB submitted by the fold.
        assertEquals("WRITER_TARGET_BYFOLD", Discrim1494PresentProbe.k12Band(1, 0, 0, 0, 0));
        assertEquals("WRITER_TARGET_BYFOLD", Discrim1494PresentProbe.k12Band(3, 2, 1, 9, 9));
        // Target writers exist but none was submitted by the fold.
        assertEquals("WRITER_TARGET_UNSUBMITTED", Discrim1494PresentProbe.k12Band(0, 1, 0, 0, 0));
        assertEquals("WRITER_TARGET_UNSUBMITTED", Discrim1494PresentProbe.k12Band(0, 0, 2, 5, 0));
        // Writers fired only at other or unknown targets: overwrite rejected.
        assertEquals("WRITER_OVERWRITE_REJECTED", Discrim1494PresentProbe.k12Band(0, 0, 0, 1, 0));
        assertEquals("WRITER_OVERWRITE_REJECTED", Discrim1494PresentProbe.k12Band(0, 0, 0, 0, 7));
    }

    @Test
    void k12WriterKindsAreDistinct() {
        assertEquals(1, Discrim1494PresentProbe.K12_WRITER_LANE3);
        assertEquals(2, Discrim1494PresentProbe.K12_WRITER_HUD);
    }

    private static String sourceOf(String fileName) throws IOException {
        Path here = Paths.get("").toAbsolutePath();
        Path p = here.resolve("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/" + fileName);
        if (!Files.exists(p)) {
            p = here.resolve("src/main/java/org/soutalab/facet/vulkan/" + fileName);
        }
        return Files.readString(p);
    }

    @Test
    void k12HudNoteIsNotBehindThe1608ReadbackGate() throws IOException {
        String src = sourceOf("Lane2ImmediateRecorder.java");
        int seat = src.indexOf("facet$captureHudCompositeDstIdentity()");
        assertTrue(seat >= 0, "HUD composite identity seat must exist");
        String body = src.substring(seat, Math.min(src.length(), seat + 2600));
        int note = body.indexOf("noteK12HudComposite");
        int gate = body.indexOf("hudFrontFaceReadbackPostFrame != this.frame.frameId");
        assertTrue(note >= 0, "the composite seat must note the K12 HUD event");
        assertTrue(gate > note,
                "the K12 HUD note must precede the #1608 readback arming gate, "
                        + "or an unarmed readback silently swallows the composite's attribution");
    }

    @Test
    void lane3HeldMainInstanceJoinIsKeyedByFrameGeneration() throws IOException {
        String src = sourceOf("VulkanDirectGlSink.java");
        assertTrue(src.contains("openMainGeneration == DirectGlFrameBridge.frameGeneration()"),
                "the held main instance must only be joined inside the frame generation that opened it");
        assertTrue(src.contains("this.openMainGeneration = DirectGlFrameBridge.frameGeneration();"),
                "opening the held main instance must stamp the current frame generation");
    }
}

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
 * Contract test for the #1494 K17 instruments (facet-1494k17impl-1218,
 * design in facet-1494k17design-1218/K17-DESIGN.md, verdict bands
 * pre-registered in PREREG-K17.md and unchanged here): RB-A reads the
 * presented image back immediately before the direct present inside a
 * leg-fixed present window and censuses its pure-black pixels; K17a joins
 * the content window's CB to its submission batch and timeline values on
 * the BLACK_AUDIT text; K17b counts presented-image-only post-content
 * clears and UNDEFINED barriers. Pure production decisions, no device
 * required.
 *
 * <p>The wiring tests below are source-shape contracts (the code's shape
 * is the contract, per the repository rule): the RB-A seat only exists as
 * wiring inside the device-bound present body, so no device-free call can
 * execute it.
 */
class Discrim1494K17ContractTest {

    @Test
    void k17WindowGate() {
        assertFalse(Discrim1494PresentProbe.k17InWindow(10, 0, 0),
                "no window armed means RB-A never fires");
        assertTrue(Discrim1494PresentProbe.k17InWindow(10, 5, 15));
        assertTrue(Discrim1494PresentProbe.k17InWindow(5, 5, 15));
        assertTrue(Discrim1494PresentProbe.k17InWindow(15, 5, 15));
        assertFalse(Discrim1494PresentProbe.k17InWindow(4, 5, 15));
        assertFalse(Discrim1494PresentProbe.k17InWindow(16, 5, 15));
        assertTrue(Discrim1494PresentProbe.k17InWindow(99, 5, 0),
                "an open-ended window fires from its start on");
        assertTrue(Discrim1494PresentProbe.k17InWindow(3, 0, 5),
                "an open-start window fires up to its end");
    }

    @Test
    void k17BlackCensusUsesTheBlackAuditDefinition() {
        // Pure black is RGB all zero; alpha does not rescue a pixel.
        assertEquals(2L, Discrim1494PresentProbe.k17CountBlackPixels(
                new int[]{0x00000000, 0xFF000000, 0xFF000001, 0xFFFFFFFF}));
        assertEquals(0L, Discrim1494PresentProbe.k17CountBlackPixels(null));
        assertEquals(0L, Discrim1494PresentProbe.k17CountBlackPixels(new int[0]));
    }

    @Test
    void k17RbaLineForm() {
        assertEquals("FACET_K17_RBA present=94 frame=1234 image=0x2ce blackPixels=921600/921600",
                Discrim1494PresentProbe.k17RbaText(94, 1234L, 0x2ceL, 921600L, 921600L));
    }

    @Test
    void k17ContentWindowIsTheLastContentWindowOnThePresentedImage() {
        long[] draws = {0L, 3L, 0L, 7L, 2L};
        long[] images = {0x10L, 0x20L, 0x20L, 0x30L, 0x20L};
        assertEquals(4, Discrim1494PresentProbe.k17ContentWindowIndex(draws, images, 5, 0x20L));
        assertEquals(3, Discrim1494PresentProbe.k17ContentWindowIndex(draws, images, 5, 0x30L));
        assertEquals(-1, Discrim1494PresentProbe.k17ContentWindowIndex(draws, images, 5, 0x40L));
        assertEquals(-1, Discrim1494PresentProbe.k17ContentWindowIndex(
                new long[]{0L, 0L}, new long[]{0x20L, 0x20L}, 2, 0x20L),
                "windows without draws are not content windows");
        assertEquals(-1, Discrim1494PresentProbe.k17ContentWindowIndex(
                new long[]{5L}, new long[]{0L}, 1, 0x20L),
                "an unrecorded window image is not on the presented image");
        assertTrue(Discrim1494PresentProbe.k17AnyContentOnPresented(draws, images, 5, 0x20L));
        assertFalse(Discrim1494PresentProbe.k17AnyContentOnPresented(draws, images, 5, 0L));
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
    void rbaSeatIsInsidePresentFrameBodyBeforePresentDirect() throws IOException {
        String src = sourceOf("PresentSwapchain.java");
        int body = src.indexOf("facet$presentFrameBody()");
        int rba = src.indexOf("k17ShouldReadback", body);
        int direct = src.indexOf("presentDirect(funnel.frameTarget)", rba);
        assertTrue(body >= 0 && rba > body, "RB-A must be wired inside the present body");
        assertTrue(direct > rba, "RB-A must read back before presentDirect serves the image");
        String seat = src.substring(rba, direct);
        assertTrue(seat.contains("facet$readImageRectangle(presentedCandidateImage"),
                "RB-A must read the image the present is about to serve");
        assertTrue(seat.contains("logK17Readback"),
                "RB-A must emit its census through the probe");
    }

    @Test
    void auditTextCarriesK17Fields() throws IOException {
        String src = sourceOf("Discrim1494PresentProbe.java");
        assertTrue(src.contains("k17ContentBatch="), "K17a batch must ride the audit text");
        assertTrue(src.contains("k17ContentTimelineDone="), "K17a timeline must ride the audit text");
        assertTrue(src.contains("k17PostContentClearOnPresented="),
                "K17b clear census must ride the audit text");
        assertTrue(src.contains("k17PostContentUndefinedOnPresented="),
                "K17b undefined census must ride the audit text");
        assertTrue(src.contains("k17CbHandles"), "the ledger must carry each window's CB handle");
    }
}

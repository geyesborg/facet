package org.soutalab.facet.vulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 K19 instruments (facet-1494k19impl-1219,
 * PREREG in facet-1494k19leg-1219/PREREG-K19.md, posted as issue #1494
 * comment 7847159893; verdict bands pre-registered there and unchanged
 * here): K19a records every recorded draw's identity (pipeline, sampled
 * image/view, counts, writer class) under its DrawCounters census ordinal
 * so the audit can name the content window's single draw; K19b/K19c take
 * the post-content readback of the presented image and the census of the
 * content draw's sampled source at the direct-present seat, immediately
 * before the K17 RB-A readback (the PREREG's declared fallback seat).
 * Pure production decisions, no device required.
 *
 * <p>The wiring tests below are source-shape contracts (the code's shape
 * is the contract, per the repository rule): the readback seats only exist
 * as wiring inside the device-bound present body, so no device-free call
 * can execute them.
 */
class Discrim1494K19ContractTest {

    @Test
    void k19ClassNames() {
        assertEquals("LANE1", Discrim1494PresentProbe.k19ClassName(
                Discrim1494PresentProbe.K19_CLASS_LANE1));
        assertEquals("LANE2", Discrim1494PresentProbe.k19ClassName(
                Discrim1494PresentProbe.K19_CLASS_LANE2));
        assertEquals("PACK", Discrim1494PresentProbe.k19ClassName(
                Discrim1494PresentProbe.K19_CLASS_PACK));
        assertEquals("NONE", Discrim1494PresentProbe.k19ClassName(
                Discrim1494PresentProbe.K19_CLASS_NONE));
        assertEquals("NONE", Discrim1494PresentProbe.k19ClassName(99));
    }

    @Test
    void k19SeatNames() {
        // facet-1494sinkfix-1219: the bandb2 PREREG seat tags - the audit
        // names the issuing seat directly (k19DrawSeat=) instead of leaving
        // the seat to be inferred from per-window draw counts.
        assertEquals("GPUCULL", Discrim1494PresentProbe.k19SeatName(
                Discrim1494PresentProbe.K19_SEAT_GPUCULL));
        assertEquals("SINK_INDIRECT", Discrim1494PresentProbe.k19SeatName(
                Discrim1494PresentProbe.K19_SEAT_SINK_INDIRECT));
        assertEquals("SINK_DIRECT", Discrim1494PresentProbe.k19SeatName(
                Discrim1494PresentProbe.K19_SEAT_SINK_DIRECT));
        assertEquals("NONE", Discrim1494PresentProbe.k19SeatName(
                Discrim1494PresentProbe.K19_SEAT_NONE));
        assertEquals("NONE", Discrim1494PresentProbe.k19SeatName(99));
    }

    @Test
    void auditTextCarriesSeatTagAndSinkIdentity() throws IOException {
        String src = sourceOf("Discrim1494PresentProbe.java");
        assertTrue(src.contains("k19DrawSeat="), "the seat tag must ride the audit text");
        assertTrue(src.contains("k19SinkIndexCount="),
                "the sink seat's first staged indexCount must ride the audit text");
        assertTrue(src.contains("k19SinkFirstInstance="),
                "the sink seat's first staged firstInstance must ride the audit text");
    }

    @Test
    void k19DrawJoinPicksTheDrawInsideTheWindowOnItsOwnCb() {
        // Census ordinals 11 and 13 were recorded into the content CB,
        // 12 into another CB; the window covers ordinals (10, 12].
        long[] ordinals = {11L, 12L, 13L};
        long[] cbs = {0xAL, 0xBL, 0xAL};
        assertEquals(0, Discrim1494PresentProbe.k19DrawIndexInWindow(
                ordinals, cbs, 3, 0xAL, 10L, 12L));
        assertEquals(2, Discrim1494PresentProbe.k19DrawIndexInWindow(
                ordinals, cbs, 3, 0xAL, 12L, 20L),
                "the begin ordinal is exclusive: a later range picks the later draw");
        assertEquals(1, Discrim1494PresentProbe.k19DrawIndexInWindow(
                ordinals, cbs, 3, 0xBL, 10L, 12L),
                "the end ordinal is inclusive and the CB must match");
        assertEquals(-1, Discrim1494PresentProbe.k19DrawIndexInWindow(
                ordinals, cbs, 3, 0L, 10L, 12L),
                "a zero CB never joins");
        assertEquals(-1, Discrim1494PresentProbe.k19DrawIndexInWindow(
                ordinals, cbs, 0, 0xAL, 10L, 12L));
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
    void k19bSeatIsInsidePresentFrameBodyBeforeRba() throws IOException {
        String src = sourceOf("PresentSwapchain.java");
        int body = src.indexOf("facet$presentFrameBody()");
        int k19 = src.indexOf("k19bDue", body);
        int rba = src.indexOf("logK17Readback", k19);
        assertTrue(body >= 0 && k19 > body, "K19b must be wired inside the present body");
        assertTrue(rba > k19, "K19b/K19c must read back before the RB-A readback");
        String seat = src.substring(k19, rba);
        assertTrue(seat.contains("logK19PostContentReadback"),
                "K19b must store its census through the probe");
        assertTrue(seat.contains("logK19SourceCensus"),
                "K19c must store its census through the probe");
        assertTrue(seat.contains("k19SampledImage"),
                "K19c must read the content draw's sampled source");
    }

    @Test
    void auditTextCarriesK19Fields() throws IOException {
        String src = sourceOf("Discrim1494PresentProbe.java");
        assertTrue(src.contains("k19DrawPipeline="), "K19a pipeline must ride the audit text");
        assertTrue(src.contains("k19DrawSampledImage="), "K19a sampled image must ride the audit text");
        assertTrue(src.contains("k19DrawSampledView="), "K19a sampled view must ride the audit text");
        assertTrue(src.contains("k19DrawVertices="), "K19a counts must ride the audit text");
        assertTrue(src.contains("k19DrawClass="), "K19a class must ride the audit text");
        assertTrue(src.contains("k19PostContentBlackPixels="),
                "K19b census must ride the audit text");
        assertTrue(src.contains("k19SourceBlackPixels="), "K19c census must ride the audit text");
        assertTrue(src.contains("k19bFollowedByWindow="),
                "the audit must disclose whether a window followed the content window");
        assertTrue(src.contains("auditK19Text"), "the K19 text must join the audit snapshot");
    }

    @Test
    void drawSeatsNoteK19Identity() throws IOException {
        String lane2 = sourceOf("Lane2ImmediateRecorder.java");
        assertTrue(lane2.contains("noteK19Draw"), "Lane 2 draw seats must note K19 identity");
        String lane1 = sourceOf("terrain/lane1/Lane1TerrainFrontend.java");
        assertTrue(lane1.contains("noteK19Draw"), "Lane 1 draw seats must note K19 identity");
        String pack = sourceOf("pack/PackFrameExecutor.java");
        assertTrue(pack.contains("noteK19Draw"), "pack draw seats must note K19 identity");
    }
}

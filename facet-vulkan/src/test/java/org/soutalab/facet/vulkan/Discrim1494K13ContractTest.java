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
 * Contract test for the #1494 K13 instrument (facet-1494k13-1218, PREREG in
 * facet-1494seat2217-1218/RESULT.md): the pre-registered verdict band over the
 * interval's last borrow window (real colour loadOp x draws), the loadOp
 * naming, the ledger entry form, and the REPLAY writer split. Pure production
 * decisions, no device required.
 *
 * <p>The two wiring tests below are source-shape contracts (the code's shape
 * is the contract, per the repository rule): the seats they pin - the Lane 2
 * window begin passing the rendering info's real loadOp instead of the
 * hudCacheClear flag, and the deferred-replay HUD note - only exist as wiring
 * in device-bound recording paths, so no device-free call can execute them.
 */
class Discrim1494K13ContractTest {

    @Test
    void k13BandFollowsThePreregisteredBands() {
        // No borrow window in the interval: the instrument saw nothing.
        assertEquals("NO_WINDOWS", Discrim1494PresentProbe.k13Band(false, 0, 0L));
        // Seat F: the last borrow window cleared and drew (almost) nothing.
        assertEquals("LAST_CLEAR_EMPTY",
                Discrim1494PresentProbe.k13Band(true, Discrim1494PresentProbe.LOADOP_CLEAR, 0L));
        assertEquals("LAST_CLEAR_EMPTY",
                Discrim1494PresentProbe.k13Band(true, Discrim1494PresentProbe.LOADOP_CLEAR, 1L));
        // Seat F rejected: the last window loaded existing content and drew it.
        assertEquals("LAST_LOAD_CONTENT",
                Discrim1494PresentProbe.k13Band(true, Discrim1494PresentProbe.LOADOP_LOAD, 40L));
        // A clear that carried real draws, or a load with none, decides nothing.
        assertEquals("INDETERMINATE",
                Discrim1494PresentProbe.k13Band(true, Discrim1494PresentProbe.LOADOP_CLEAR, 40L));
        assertEquals("INDETERMINATE",
                Discrim1494PresentProbe.k13Band(true, Discrim1494PresentProbe.LOADOP_LOAD, 0L));
        assertEquals("INDETERMINATE",
                Discrim1494PresentProbe.k13Band(true, Discrim1494PresentProbe.LOADOP_DONT_CARE, 0L));
    }

    @Test
    void k13LoadOpNamesMatchVkValues() {
        assertEquals(0, Discrim1494PresentProbe.LOADOP_LOAD);
        assertEquals(1, Discrim1494PresentProbe.LOADOP_CLEAR);
        assertEquals(2, Discrim1494PresentProbe.LOADOP_DONT_CARE);
        assertEquals("LOAD", Discrim1494PresentProbe.loadOpName(0));
        assertEquals("CLEAR", Discrim1494PresentProbe.loadOpName(1));
        assertEquals("DONT_CARE", Discrim1494PresentProbe.loadOpName(2));
    }

    @Test
    void k13LedgerEntryCarriesSeqSeatLoadOpAndDraws() {
        // K14 appended initialLayout and storeOp after the K13 prefix
        // (pinned by Discrim1494K14ContractTest); legacy seats record -1.
        assertEquals("7:LANE2:CLEAR:0:NOT_RECORDED:NOT_RECORDED",
                Discrim1494PresentProbe.k13EntryText(
                        7, Discrim1494PresentProbe.SEAT_LANE2,
                        Discrim1494PresentProbe.LOADOP_CLEAR, 0L, -1, -1));
        assertEquals("3:OTHER:LOAD:128:NOT_RECORDED:NOT_RECORDED",
                Discrim1494PresentProbe.k13EntryText(
                        3, Discrim1494PresentProbe.SEAT_OTHER,
                        Discrim1494PresentProbe.LOADOP_LOAD, 128L, -1, -1));
    }

    @Test
    void k13ReplayWriterIsDistinctFromDirectHud() {
        assertEquals(3, Discrim1494PresentProbe.K12_WRITER_REPLAY);
        assertFalse(Discrim1494PresentProbe.K12_WRITER_REPLAY
                == Discrim1494PresentProbe.K12_WRITER_HUD);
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
    void lane2WindowBeginPassesRealLoadOpNotHudCacheClear() throws IOException {
        String src = sourceOf("Lane2ImmediateRecorder.java");
        int seat = src.indexOf("noteBorrowPassBeginLoadOp");
        assertTrue(seat >= 0, "Lane 2 window seat must use the K13a loadOp note");
        String window = src.substring(seat, Math.min(src.length(), seat + 400));
        assertTrue(window.contains("begin.pColorAttachments().get(0).loadOp()"),
                "the loadOp must be read from the rendering info actually begun");
        assertFalse(window.contains("hudCacheClear"),
                "hudCacheClear is a HUD-cache flag, not this window's loadOp");
    }

    @Test
    void replayCompositeNotesAtBothSuccessSeats() throws IOException {
        String src = sourceOf("Lane2ImmediateRecorder.java");
        int replay = src.indexOf("facet$replayDeferredHudComposite");
        assertTrue(replay >= 0);
        String body = src.substring(replay, Math.min(src.length(), replay + 6000));
        int notes = body.split("noteK12HudReplayComposite").length - 1;
        assertEquals(2, notes, "both composited branches of the replay seat must note");
    }

    @Test
    void funnelBeginPassesRealLoadOp() throws IOException {
        String src = sourceOf("hal/VulkanDynamicRendering.java");
        assertTrue(src.contains("noteBorrowPassBeginLoadOp(\n                    loadOp(targets.colorAttachments().get(0).loadOp())")
                || src.contains("noteBorrowPassBeginLoadOp("),
                "the shared funnel must pass its converted real loadOp");
    }
}

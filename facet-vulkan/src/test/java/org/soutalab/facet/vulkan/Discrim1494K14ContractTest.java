package org.soutalab.facet.vulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 K14 instrument (facet-1494k14-1218, PREREG in
 * facet-1494k13follow-1218/RESULT.md): every K13 ledger window also carries
 * the attachment's initialLayout and storeOp, and the interval-total
 * borrowPassClearOnly count rides on the K13 audit text that BLACK_AUDIT
 * lines append, so the revised LAST_LOAD_EMPTY band (seat F rejected when
 * the last window is LOAD with at most one draw AND the interval saw zero
 * CLEAR begins) can be read off the BLACK_AUDIT line itself. The verdict
 * bands themselves are unchanged from K13. Pure production decisions, no
 * device required.
 *
 * <p>The wiring tests below are source-shape contracts (the code's shape is
 * the contract, per the repository rule): both borrow-begin seats only exist
 * as wiring in device-bound recording paths, so no device-free call can
 * execute them.
 */
class Discrim1494K14ContractTest {

    @Test
    void k14EntryAppendsInitialLayoutAndStoreOp() {
        assertEquals("341:LANE2:LOAD:0:UNDEFINED:STORE",
                Discrim1494PresentProbe.k13EntryText(
                        341, Discrim1494PresentProbe.SEAT_LANE2,
                        Discrim1494PresentProbe.LOADOP_LOAD, 0L, 0, 0));
        assertEquals("12:OTHER:LOAD:57:COLOR_ATTACHMENT_OPTIMAL:DONT_CARE",
                Discrim1494PresentProbe.k13EntryText(
                        12, Discrim1494PresentProbe.SEAT_OTHER,
                        Discrim1494PresentProbe.LOADOP_LOAD, 57L, 2, 1));
    }

    @Test
    void k14LayoutNamesMatchVkValues() {
        assertEquals("UNDEFINED", Discrim1494PresentProbe.layoutName(0));
        assertEquals("GENERAL", Discrim1494PresentProbe.layoutName(1));
        assertEquals("COLOR_ATTACHMENT_OPTIMAL", Discrim1494PresentProbe.layoutName(2));
        assertEquals("PRESENT_SRC_KHR", Discrim1494PresentProbe.layoutName(1000001002));
        assertEquals("NOT_RECORDED", Discrim1494PresentProbe.layoutName(-1));
    }

    @Test
    void k14StoreOpNamesMatchVkValues() {
        assertEquals("STORE", Discrim1494PresentProbe.storeOpName(0));
        assertEquals("DONT_CARE", Discrim1494PresentProbe.storeOpName(1));
        assertEquals("NONE", Discrim1494PresentProbe.storeOpName(1000161000));
        assertEquals("NOT_RECORDED", Discrim1494PresentProbe.storeOpName(-1));
    }

    @Test
    void k14BandsAreUnchangedFromK13() {
        // The K14 instrument widens the ledger only; the pre-registered
        // bands (including the revised LAST_LOAD_EMPTY reading, which pairs
        // the band with borrowPassClearOnly=0) are not redefined here.
        assertEquals("LAST_CLEAR_EMPTY",
                Discrim1494PresentProbe.k13Band(true, Discrim1494PresentProbe.LOADOP_CLEAR, 1L));
        assertEquals("LAST_LOAD_CONTENT",
                Discrim1494PresentProbe.k13Band(true, Discrim1494PresentProbe.LOADOP_LOAD, 40L));
        assertEquals("INDETERMINATE",
                Discrim1494PresentProbe.k13Band(true, Discrim1494PresentProbe.LOADOP_LOAD, 0L));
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
    void lane2WindowBeginPassesLayoutAndStoreOp() throws IOException {
        String src = sourceOf("Lane2ImmediateRecorder.java");
        int seat = src.indexOf("noteBorrowPassBeginLoadOp");
        assertTrue(seat >= 0, "Lane 2 window seat must use the K14 note");
        String window = src.substring(seat, Math.min(src.length(), seat + 400));
        assertTrue(window.contains("begin.pColorAttachments().get(0).imageLayout()"),
                "initialLayout must be read from the rendering info actually begun");
        assertTrue(window.contains("begin.pColorAttachments().get(0).storeOp()"),
                "storeOp must be read from the rendering info actually begun");
    }

    @Test
    void funnelBeginPassesLayoutAndStoreOp() throws IOException {
        String src = sourceOf("hal/VulkanDynamicRendering.java");
        int seat = src.indexOf("noteBorrowPassBeginLoadOp");
        assertTrue(seat >= 0, "the shared funnel must use the K14 note");
        String window = src.substring(seat, Math.min(src.length(), seat + 400));
        assertTrue(window.contains("colorLayout"),
                "the funnel must pass the layout it wrote into the rendering info");
        assertTrue(window.contains("storeOp(targets.colorAttachments().get(0).storeOp())"),
                "the funnel must pass its converted real storeOp");
    }

    @Test
    void auditTextCarriesBorrowPassClearOnly() throws IOException {
        String src = sourceOf("Discrim1494PresentProbe.java");
        assertTrue(src.contains("k14BorrowPassClearOnly="),
                "the K13 audit text (appended to BLACK_AUDIT lines) must carry borrowPassClearOnly");
    }
}

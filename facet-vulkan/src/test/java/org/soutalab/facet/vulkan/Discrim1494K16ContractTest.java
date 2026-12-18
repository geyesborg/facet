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
 * Contract test for the #1494 K16 instrument (facet-1494k16instr-1218,
 * PREREG in facet-1494k15seat-1218/PREREG-K16.md): every K13 ledger window
 * also carries the target image handle its colour attachment named at
 * window begin, and the K13 audit text appended to BLACK_AUDIT lines also
 * carries the interval's on/off-presented window counts
 * (k16WindowsOnPresented / k16WindowsOffPresented /
 * k16ContentWindowsOffPresented, a content window being one with at least
 * one recorded draw), so the pre-registered K16 bands A/B can be read off
 * the BLACK_AUDIT line itself. The verdict bands themselves are unchanged
 * from the PREREG. Pure production decisions, no device required.
 *
 * <p>The wiring tests below are source-shape contracts (the code's shape is
 * the contract, per the repository rule): both borrow-begin seats only exist
 * as wiring in device-bound recording paths, so no device-free call can
 * execute them.
 */
class Discrim1494K16ContractTest {

    @Test
    void k16EntryAppendsTargetImageHandle() {
        assertEquals("341:LANE2:LOAD:0:UNDEFINED:STORE:0x1a2b",
                Discrim1494PresentProbe.k13EntryText(
                        341, Discrim1494PresentProbe.SEAT_LANE2,
                        Discrim1494PresentProbe.LOADOP_LOAD, 0L, 0, 0, 0x1a2bL));
        assertEquals("12:OTHER:LOAD:57:COLOR_ATTACHMENT_OPTIMAL:DONT_CARE:0x0",
                Discrim1494PresentProbe.k13EntryText(
                        12, Discrim1494PresentProbe.SEAT_OTHER,
                        Discrim1494PresentProbe.LOADOP_LOAD, 57L, 2, 1, 0L));
    }

    @Test
    void k16LegacyEntryFormIsUnchanged() {
        // The K13/K14 six-field form stays the prefix the K16 form appends to.
        assertEquals("341:LANE2:LOAD:0:UNDEFINED:STORE",
                Discrim1494PresentProbe.k13EntryText(
                        341, Discrim1494PresentProbe.SEAT_LANE2,
                        Discrim1494PresentProbe.LOADOP_LOAD, 0L, 0, 0));
    }

    @Test
    void k16OnOffPresentedClassification() {
        assertTrue(Discrim1494PresentProbe.k16WindowOnPresented(0x100L, 0x100L));
        assertFalse(Discrim1494PresentProbe.k16WindowOnPresented(0x100L, 0x200L));
        assertFalse(Discrim1494PresentProbe.k16WindowOnPresented(0L, 0x100L),
                "an unrecorded window is neither on nor off");
        assertFalse(Discrim1494PresentProbe.k16WindowOnPresented(0x100L, 0L),
                "no presented image means nothing is on-presented");
        assertTrue(Discrim1494PresentProbe.k16WindowOffPresented(0x100L, 0x200L));
        assertTrue(Discrim1494PresentProbe.k16WindowOffPresented(0x100L, 0L),
                "a recorded image cannot be the (absent) presented image");
        assertFalse(Discrim1494PresentProbe.k16WindowOffPresented(0x100L, 0x100L));
        assertFalse(Discrim1494PresentProbe.k16WindowOffPresented(0L, 0x200L),
                "an unrecorded window is neither on nor off");
    }

    @Test
    void k16BandsAreUnchangedFromK13() {
        // The K16 instrument widens the ledger only; the pre-registered
        // verdict bands are not redefined here.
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
    void lane2WindowBeginPassesTargetImage() throws IOException {
        String src = sourceOf("Lane2ImmediateRecorder.java");
        int seat = src.indexOf("noteBorrowPassBeginLoadOp");
        assertTrue(seat >= 0, "Lane 2 window seat must use the ledger note");
        String window = src.substring(seat, Math.min(src.length(), seat + 500));
        assertTrue(window.contains("this.frameTarget.borrowedPresentImage().image()"),
                "the Lane 2 seat must pass the image its window attached");
    }

    @Test
    void funnelBeginPassesTargetImage() throws IOException {
        String src = sourceOf("hal/VulkanDynamicRendering.java");
        int seat = src.indexOf("noteBorrowPassBeginLoadOp");
        assertTrue(seat >= 0, "the shared funnel must use the ledger note");
        String window = src.substring(seat, Math.min(src.length(), seat + 500));
        assertTrue(window.contains("facet$borrowedColorImage()"),
                "the funnel must pass the borrowed image its gate matched");
    }

    @Test
    void auditTextCarriesK16Counts() throws IOException {
        String src = sourceOf("Discrim1494PresentProbe.java");
        assertTrue(src.contains("k16WindowsOnPresented="),
                "the K13 audit text (appended to BLACK_AUDIT lines) must carry the on count");
        assertTrue(src.contains("k16WindowsOffPresented="),
                "the K13 audit text must carry the off count");
        assertTrue(src.contains("k16ContentWindowsOffPresented="),
                "the K13 audit text must carry the content off count");
    }
}

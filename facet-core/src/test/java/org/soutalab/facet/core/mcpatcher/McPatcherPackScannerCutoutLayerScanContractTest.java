package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The CTM {@code layer=} value was recognised by an {@code asciiTrim}
 * substring plus a {@code toLowerCase} copy per rule, only to compare
 * against {@code cutout} / {@code cutout_mipped}. It is now compared
 * in place over the trimmed span; the rulings are unchanged, padding
 * and lookalikes included.
 */
class McPatcherPackScannerCutoutLayerScanContractTest {

    @Test
    void absentAndCutoutNamesInAnyCase() {
        assertTrue(McPatcherPackScanner.isCutoutLayer(null));
        assertTrue(McPatcherPackScanner.isCutoutLayer("cutout"));
        assertTrue(McPatcherPackScanner.isCutoutLayer("CUTOUT"));
        assertTrue(McPatcherPackScanner.isCutoutLayer("CutOut"));
        assertTrue(McPatcherPackScanner.isCutoutLayer("cutout_mipped"));
        assertTrue(McPatcherPackScanner.isCutoutLayer("CUTOUT_MIPPED"));
        assertTrue(McPatcherPackScanner.isCutoutLayer("Cutout_Mipped"));
    }

    @Test
    void asciiWhitespacePaddingStillStripped() {
        assertTrue(McPatcherPackScanner.isCutoutLayer(" cutout "));
        assertTrue(McPatcherPackScanner.isCutoutLayer("\t\r\ncutout_mipped\f\u000B"));
        // A control pad is not ASCII whitespace and still misses, as
        // the asciiTrim ruling had it.
        assertFalse(McPatcherPackScanner.isCutoutLayer("\u001Ccutout"));
        assertFalse(McPatcherPackScanner.isCutoutLayer("cutout\u001C"));
        // An em-space pad likewise still misses.
        assertFalse(McPatcherPackScanner.isCutoutLayer("\u2003cutout"));
    }

    @Test
    void otherLayersAndLookalikesStillMiss() {
        assertFalse(McPatcherPackScanner.isCutoutLayer(""));
        assertFalse(McPatcherPackScanner.isCutoutLayer("   "));
        assertFalse(McPatcherPackScanner.isCutoutLayer("solid"));
        assertFalse(McPatcherPackScanner.isCutoutLayer("translucent"));
        assertFalse(McPatcherPackScanner.isCutoutLayer("cutou"));
        assertFalse(McPatcherPackScanner.isCutoutLayer("cutouts"));
        assertFalse(McPatcherPackScanner.isCutoutLayer("cutout_mippe"));
        assertFalse(McPatcherPackScanner.isCutoutLayer("cutout_mippedd"));
        assertFalse(McPatcherPackScanner.isCutoutLayer("cutout mipped"));
        assertFalse(McPatcherPackScanner.isCutoutLayer("cutout-mipped"));
        // Unicode lookalikes the lower-cased copy also refused: dotless
        // i and dotted capital I in the mipped name, fullwidth letters.
        assertFalse(McPatcherPackScanner.isCutoutLayer("cutout_m\u0131pped"));
        assertFalse(McPatcherPackScanner.isCutoutLayer("CUTOUT_M\u0130PPED"));
        assertFalse(McPatcherPackScanner.isCutoutLayer("\uFF43utout"));
    }
}

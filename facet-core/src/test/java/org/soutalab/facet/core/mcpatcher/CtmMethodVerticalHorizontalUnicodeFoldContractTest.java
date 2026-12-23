package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a dotless-i spelling of the CTM
 * {@code method=vertical+horizontal} value is not {@code verticalFirst}
 * instead of folding onto it because {@code equalsIgnoreCase} folded
 * U+0131 to {@code i}. Drives the pure seat the scanner reads.
 */
class CtmMethodVerticalHorizontalUnicodeFoldContractTest {

    @Test
    void unicodeSpellingMisses() {
        assertFalse(McPatcherPackScanner.verticalFirstMethod("vert\u0131cal+hor\u0131zontal"));
    }

    @Test
    void canonicalAsciiAnyCaseMethodIsUnchanged() {
        assertTrue(McPatcherPackScanner.verticalFirstMethod("vertical+horizontal"));
        assertTrue(McPatcherPackScanner.verticalFirstMethod("VERTICAL+HORIZONTAL"));
        assertTrue(McPatcherPackScanner.verticalFirstMethod("Vertical+Horizontal"));
        assertFalse(McPatcherPackScanner.verticalFirstMethod("horizontal+vertical"));
        assertFalse(McPatcherPackScanner.verticalFirstMethod("vertical"));
        assertFalse(McPatcherPackScanner.verticalFirstMethod(null));
    }
}

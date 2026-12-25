package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 204 (under #1822): {@code IdMap.collapseBlankContinuations}
 * ran both blank-continuation regex scans over the whole properties text
 * on every load, including the common text with no blank continuation at
 * all. Both patterns require a backslash directly before a line feed
 * followed by a blank line, so the collapse now returns the text
 * untouched when that exact necessary condition is absent, and present
 * cases are still decided by the original patterns unchanged.
 */
class IdMapAbsentBlankContinuationScanContractTest {

    @Test
    void noBlankContinuationIsUntouched() {
        String plain = "block.100 = minecraft:fern\n\nblock.101 = minecraft:stone\n";
        assertSame(plain, IdMap.collapseBlankContinuations(plain),
                "blank lines without a continuation never matched");
        String intoText = "a = x \\\nbranch\nb = y \\\n  cont\n";
        assertSame(intoText, IdMap.collapseBlankContinuations(intoText),
                "a continuation straight into text is not a blank continuation");
        String crlf = "a = x \\\r\n\r\nb = y\r\n";
        assertSame(crlf, IdMap.collapseBlankContinuations(crlf),
                "CRLF continuations never matched the LF patterns");
        String spaced = "a = x \\ \n\nb = y\n";
        assertSame(spaced, IdMap.collapseBlankContinuations(spaced),
                "a backslash not directly before the line feed never matched");
        String nbsp = "a = x \\\n\u00A0\nb = y\n";
        assertSame(nbsp, IdMap.collapseBlankContinuations(nbsp),
                "a non-breaking space is not blank-line whitespace for the patterns");
        String atEnd = "a = x \\";
        assertSame(atEnd, IdMap.collapseBlankContinuations(atEnd));
    }

    @Test
    void blankContinuationStillCollapses() {
        assertEquals("block.100 = minecraft:fern \nblock.101 = minecraft:stone\n",
                IdMap.collapseBlankContinuations(
                        "block.100 = minecraft:fern \\\n\nblock.101 = minecraft:stone\n"),
                "a blank run reaching the next key still ends the continuation there");
        assertEquals("block.10001 = fern  short_grass\n",
                IdMap.collapseBlankContinuations(
                        "block.10001 = fern \\\n\nshort_grass\n"),
                "a blank run reaching branch text still collapses to one space");
        assertEquals("a = x  branch\n",
                IdMap.collapseBlankContinuations("a = x \\\n\t\r\nbranch\n"),
                "tab/CR blank lines still count as blank");
        assertEquals("a = x \\\ncont  branch\n",
                IdMap.collapseBlankContinuations("a = x \\\ncont \\\n\nbranch\n"),
                "a later blank continuation still collapses after an into-text one");
    }
}

package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Integer values and unicode escapes are read from bounds in the
 * stored string instead of copying the trimmed value, the sign-less
 * body, or the four hex digits out first. The rulings are unchanged:
 * plain integers with an optional {@code -}, escaped padding trimmed
 * the same way, garbled and overflowing forms falling back, and a
 * unicode escape decoding only from exactly four hex digits.
 */
class McPatcherPropertiesNumberBoundsParseContractTest {

    @Test
    void paddedAndNegativeIntegersReadFromBounds() {
        McPatcherProperties p = McPatcherProperties.parse(
                "a=\\ 42\\ \nb=\\ -7\\ \nc=-0\nd=0005\ne=2147483647\nf=-2147483648\n");

        assertEquals(42, p.getInt("a", -1));
        assertEquals(-7, p.getInt("b", -1));
        assertEquals(0, p.getInt("c", -1));
        assertEquals(5, p.getInt("d", -1));
        assertEquals(Integer.MAX_VALUE, p.getInt("e", -1));
        assertEquals(Integer.MIN_VALUE, p.getInt("f", -1));
    }

    @Test
    void garbledAndOverflowingIntegersStillFallBack() {
        McPatcherProperties p = McPatcherProperties.parse(
                "a=+5\nb=-\nc=--5\nd=5-\ne=2147483648\nf=-2147483649\ng=\\ \nh=5x\ni=-\\u0665\n");

        assertEquals(-1, p.getInt("a", -1));
        assertEquals(-1, p.getInt("b", -1));
        assertEquals(-1, p.getInt("c", -1));
        assertEquals(-1, p.getInt("d", -1));
        assertEquals(-1, p.getInt("e", -1));
        assertEquals(-1, p.getInt("f", -1));
        assertEquals(-1, p.getInt("g", -1));
        assertEquals(-1, p.getInt("h", -1));
        assertEquals(-1, p.getInt("i", -1));
        assertEquals(-1, p.getInt("missing", -1));
    }

    @Test
    void unicodeEscapesDecodeFromBounds() {
        McPatcherProperties p = McPatcherProperties.parse(
                "a=\\u0041\nb=x\\u00e9y\nc=\\uFFFF\nd=\\u0000e\n"
                        + "e=x\\u+123y\nf=x\\u041\ng=x\\uZZZZy\n");

        assertEquals("A", p.get("a"));
        assertEquals("x\u00e9y", p.get("b"));
        assertEquals("\uFFFF", p.get("c"));
        assertEquals("\u0000e", p.get("d"));
        assertEquals("xu+123y", p.get("e"));
        assertEquals("xu041", p.get("f"));
        assertEquals("xuZZZZy", p.get("g"));
    }
}

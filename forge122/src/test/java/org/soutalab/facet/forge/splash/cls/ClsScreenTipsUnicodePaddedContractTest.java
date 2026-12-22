package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A Unicode or separator-padded tip keeps its pad, and a padded comment
 * line is not a comment, instead of {@code String.strip} removing the pad
 * so a padded tip is shown canonical.
 */
class ClsScreenTipsUnicodePaddedContractTest {

    @Test
    void unicodeAndSeparatorPaddedTipsKeepTheirPad() {
        List<String> tips = ClsScreen.parseTips(
                "\u2003Lead tip\n"
                        + "Trail tip\u2003\n"
                        + "\u001cSeparator tip\n"
                        + "Tail tip\u001d\n"
                        + "\u2003#not a comment\n");
        assertEquals(List.of("\u2003Lead tip", "Trail tip\u2003", "\u001cSeparator tip",
                "Tail tip\u001d", "\u2003#not a comment"), tips);
    }

    @Test
    void canonicalAndAsciiPaddedTipLinesAreUnchanged() {
        List<String> tips = ClsScreen.parseTips(
                "# a comment\n"
                        + "  # indented comment\n"
                        + "\n"
                        + "   \n"
                        + "Plain tip\n"
                        + " \tPadded tip\t \n"
                        + "\u000b\u000cVertical tip\u000c\r\n");
        assertEquals(List.of("Plain tip", "Padded tip", "Vertical tip"), tips);
        assertTrue(tips.stream().noneMatch(tip -> tip.contains("comment")));
        assertEquals("x", ClsScreen.asciiStrip("\u000b\u000cx\u000c\r"));
        assertEquals("\u2003", ClsScreen.asciiStrip("\u2003"));
    }
}

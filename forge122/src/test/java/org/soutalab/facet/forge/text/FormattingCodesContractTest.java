package org.soutalab.facet.forge.text;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.util.text.TextFormatting;
import org.junit.jupiter.api.Test;

/** {@link FormattingCodes#hasNone} may only say yes where the game's own stripping gives the same string back. */
class FormattingCodesContractTest {
    @Test
    void textWithoutTheMarkerIsWhatTheGameReturns() {
        String[] plain = {"", "Sheep", "Dinnerbone", "Grumm", "& a", "\u00c2", "\u7f8a", "\ud83d\udc11 k"};
        for (String text : plain) {
            assertTrue(FormattingCodes.hasNone(text), text);
            assertSame(text, TextFormatting.getTextWithoutFormattingCodes(text), text);
        }
    }

    @Test
    void anyMarkerIsLeftToTheGame() {
        String[] marked = {"\u00a7", "\u00a7cDinnerbone", "Dinnerbone\u00a7r", "a\u00a7zb", "\u00a7\u00a7K"};
        for (String text : marked) {
            assertFalse(FormattingCodes.hasNone(text), text);
        }
        assertFalse(FormattingCodes.hasNone(null));
    }
}

package org.soutalab.facet.forge.text;

/** The cheap half of {@code TextFormatting.getTextWithoutFormattingCodes}: whether there is anything to strip. */
public final class FormattingCodes {
    /** The section sign every formatting code starts with. */
    private static final char MARKER = '\u00a7';

    private FormattingCodes() {
    }

    /**
     * {@return whether {@code text} certainly has no formatting code}, so stripping it gives {@code text} back.
     * {@code null} answers false: what to do with it stays the game's decision.
     */
    public static boolean hasNone(String text) {
        return text != null && text.indexOf(MARKER) < 0;
    }
}

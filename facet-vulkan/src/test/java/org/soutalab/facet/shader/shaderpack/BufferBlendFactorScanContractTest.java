package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.GlBlendState;

/**
 * The per-buffer blend factor list is scanned in place: the factors are
 * the maximal non-ASCII-whitespace runs (space/tab/CR/LF/VT/FF, the old
 * regex split's {@code \s} set), in order, with only the four kept
 * factors substringed. Every ASCII separator and edge run lands as the
 * canonical list, a wrong factor count (including the empty and
 * all-whitespace values) warn-and-drops, and Unicode/control padding
 * stays inside its token and refuses like garbage.
 */
class BufferBlendFactorScanContractTest {

    private static GlBlendState blend(String value) {
        BufferBlendDirective directive =
                BufferBlendDirective.parse("blend.composite.colortex0", value);
        return directive == null ? null : directive.information().getBlendMode();
    }

    @Test
    void everyAsciiSeparatorLandsAsCanonical() {
        GlBlendState canonical = blend("SRC_ALPHA ONE_MINUS_SRC_ALPHA ZERO ONE");
        assertNotNull(canonical);
        for (String separator : new String[] {" ", "\t", "\r", "\n", "\u000b", "\f",
                "  ", " \t\r\n\u000b\f "}) {
            String value = "SRC_ALPHA" + separator + "ONE_MINUS_SRC_ALPHA" + separator
                    + "ZERO" + separator + "ONE";
            assertEquals(canonical, blend(value), value);
        }
        for (String value : new String[] {
                " SRC_ALPHA ONE_MINUS_SRC_ALPHA ZERO ONE",
                "\t\r\nSRC_ALPHA ONE_MINUS_SRC_ALPHA ZERO ONE\f\u000b ",
                "srcAlpha oneMinusSrcAlpha zero one"}) {
            assertEquals(canonical, blend(value), value);
        }
    }

    @Test
    void wrongFactorCountsDrop() {
        for (String value : new String[] {
                "", " ", " \t\r\n\u000b\f",
                "ONE", "ONE ZERO", "ONE ZERO ONE",
                "ONE ZERO ONE ZERO ONE", "ONE ZERO ONE ZERO ONE ZERO"}) {
            assertNull(blend(value), value);
        }
    }

    @Test
    void unicodeAndControlPaddingStaysInToken() {
        for (String value : new String[] {
                "\u2003ONE ZERO ONE ZERO",
                "ONE ZERO ONE ZERO\u3000",
                "ONE\u2003ZERO ONE ZERO",
                "\u001cONE ZERO ONE ZERO",
                "ONE ZERO ONE ZERO\u001d",
                "ONE ZERO ONE NOPE"}) {
            assertNull(blend(value), value);
        }
    }

    @Test
    void offSpellingIsUnchanged() {
        BufferBlendDirective directive =
                BufferBlendDirective.parse("blend.composite.colortex0", " OFF ");
        assertNotNull(directive);
        assertNull(directive.information().getBlendMode());
    }
}

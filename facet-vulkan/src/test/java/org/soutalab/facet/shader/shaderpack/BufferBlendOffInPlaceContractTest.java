package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * The per-buffer blend {@code off} test scanned the ASCII-whitespace
 * bounds and then substringed a stripped copy of every value (factor
 * lists included) just to compare it against {@code "off"}. The bounds
 * are now tested in place with {@code regionMatches}, which folds case
 * exactly as the {@code equalsIgnoreCase} on the copy did: any-case
 * {@code off} with ASCII padding still disables blending, the factor
 * form is unchanged, and near misses and Unicode/control padding still
 * warn-and-drop.
 */
class BufferBlendOffInPlaceContractTest {

    @Test
    void anyCaseOffWithAsciiPaddingDisablesBlend() {
        for (String value : new String[] {
                "off", "OFF", "Off", "oFf", " off", "off ", "  OFF  ",
                "\toff\t", "\roff\n", "\u000boff\u000c", " \t\r\n\u000b\u000cOff\f"}) {
            BufferBlendDirective directive =
                    BufferBlendDirective.parse("blend.composite.colortex0", value);

            assertNotNull(directive, value);
            assertEquals(0, directive.index(), value);
            assertNull(directive.information().getBlendMode(),
                    value + " disables blending");
        }
    }

    @Test
    void factorFormIsUnchanged() {
        BufferBlendDirective directive = BufferBlendDirective.parse(
                "blend.composite.colortex1", "SRC_ALPHA ONE SRC_ALPHA ONE");
        assertNotNull(directive);
        assertEquals(1, directive.index());
        assertNotNull(directive.information().getBlendMode());

        BufferBlendDirective padded = BufferBlendDirective.parse(
                "blend.composite.colortex1", "  ONE ZERO ONE ZERO  ");
        assertNotNull(padded);
        assertNotNull(padded.information().getBlendMode());
    }

    @Test
    void nearMissesAndNonAsciiPaddingRefuse() {
        for (String value : new String[] {
                "", "   ", "of", "offf", "o ff", "off extra", "extra off",
                "offoff", "0ff", "ofF1",
                "\u2003off", "off\u3000", "\u001coff", "off\u2028", "\u0001off"}) {
            assertNull(BufferBlendDirective.parse("blend.composite.colortex0", value), value);
        }
    }
}

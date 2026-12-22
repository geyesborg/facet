package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * Properties whitespace is ASCII: the per-buffer blend value was
 * stripped with {@code String.strip}, which also removes Unicode
 * whitespace and FS-GS-RS-US, so a padded {@code off} or factor list
 * landed as the canonical per-buffer blend. Only ASCII whitespace
 * (space/tab/CR/LF/VT/FF) is stripped now; canonical, any-case
 * {@code OFF}, trailing-space and VT forms are unchanged and garbage
 * still warn-and-drops.
 */
class BufferBlendUnicodeWhitespaceContractTest {

    @Test
    void unicodeAndControlPaddedOffRefuses() {
        for (String value : new String[] {
                "\u2003off", "\u001coff", "off\u3000", "off\u2028", "\u0001off"}) {
            assertNull(BufferBlendDirective.parse("blend.composite.colortex0", value), value);
        }
    }

    @Test
    void unicodeAndControlPaddedFactorsRefuse() {
        for (String value : new String[] {
                "\u3000ONE ZERO ONE ZERO",
                "\u001cONE ZERO ONE ZERO",
                "ONE ZERO ONE ZERO\u2003",
                "ONE ZERO ONE ZERO\u001d",
                "ONE\u2003ZERO ONE ZERO"}) {
            assertNull(BufferBlendDirective.parse("blend.composite.colortex0", value), value);
        }
    }

    @Test
    void canonicalFormsAreUnchanged() {
        for (String value : new String[] {"off", " OFF ", "off\u000b"}) {
            BufferBlendDirective directive =
                    BufferBlendDirective.parse("blend.composite.colortex0", value);
            assertNotNull(directive, value);
            assertNull(directive.information().getBlendMode(), value);
        }
        for (String value : new String[] {
                "ONE ZERO ONE ZERO", "ONE ZERO ONE ZERO ", "ONE ZERO ONE ZERO\u000b"}) {
            BufferBlendDirective directive =
                    BufferBlendDirective.parse("blend.composite.colortex0", value);
            assertNotNull(directive, value);
            assertNotNull(directive.information().getBlendMode(), value);
        }
        assertNull(BufferBlendDirective.parse("blend.composite.colortex0", "ONE ZERO ONE NOPE"));
        assertNull(BufferBlendDirective.parse("blend.composite.colortex0", ""));
    }
}

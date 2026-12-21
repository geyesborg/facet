package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * The per-buffer blend {@code off} spelling is stripped and recognised
 * in any case, like the neighbouring single-token directives:
 * {@code blend.composite.colortex0 = OFF} is the same disabled blend,
 * not a one-factor list to warn about and drop. The four-factor form
 * and garbage handling are unchanged.
 */
class BufferBlendOffSpellingContractTest {

    @Test
    void uppercaseAndPaddedOffMeanDisabledBlend() {
        for (String value : new String[] {"OFF", "Off", "off ", " off", "off"}) {
            BufferBlendDirective directive =
                    BufferBlendDirective.parse("blend.composite.colortex0", value);

            assertNotNull(directive, value);
            assertEquals(0, directive.index(), value);
            assertNull(directive.information().getBlendMode(),
                    value + " disables blending");
        }
    }

    @Test
    void factorFormAndGarbageAreUnchanged() {
        BufferBlendDirective directive = BufferBlendDirective.parse(
                "blend.composite.colortex1", "SRC_ALPHA ONE SRC_ALPHA ONE");
        assertNotNull(directive);
        assertEquals(1, directive.index());
        assertNotNull(directive.information().getBlendMode());

        assertNull(BufferBlendDirective.parse("blend.composite.colortex0", "off extra"));
        assertNull(BufferBlendDirective.parse("blend.composite.colortex0", "offf"));
    }
}

package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

/**
 * A control-padded layout token keeps its pad, like an em-space pad already
 * did, instead of {@code String.trim} stripping the control so a padded
 * {@code std140} or set/binding pair is recognised as canonical.
 */
class LayoutTokenControlPaddedContractTest {

    @Test
    void controlPaddedTokensKeepTheirPad() {
        assertEquals("\u001cstd140", ModGlslTranslator.layoutToken("\u001cstd140"));
        assertEquals("std430\u001d", ModGlslTranslator.layoutToken("std430\u001d"));
        assertEquals("\u0001shared\u0001", ModGlslTranslator.layoutToken(" \u0001shared\u0001 "));
        assertNotEquals("std140", ModGlslTranslator.layoutToken("\u001cstd140"));
    }

    @Test
    void canonicalAndAsciiPaddedTokensAreUnchanged() {
        assertEquals("std140", ModGlslTranslator.layoutToken("std140"));
        assertEquals("packed", ModGlslTranslator.layoutToken(" packed "));
        assertEquals("binding = 1", ModGlslTranslator.layoutToken("\t\n\u000bbinding = 1\f\r"));
        assertEquals("", ModGlslTranslator.layoutToken(" \t "));
    }

    @Test
    void unicodePaddedTokensStillKeepTheirPad() {
        assertEquals("\u2003std140", ModGlslTranslator.layoutToken("\u2003std140"));
        assertEquals("std140\u2003", ModGlslTranslator.layoutToken("std140\u2003"));
        assertEquals("", ModGlslTranslator.layoutToken(""));
    }
}

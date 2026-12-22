package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * RENDERTARGETS tokens were trimmed with {@code String.trim}, which
 * strips controls at or below space, so a control-padded token landed
 * as the plain target; a Unicode-space-only directive read as blank
 * and landed as the empty list. DRAWBUFFERS already refuses both
 * shapes as unusable characters.
 */
class RenderTargetsControlPaddingContractTest {

    @Test
    void controlPaddedTokensRefuse() {
        assertNull(ProgramDirectives.parseDigitList("\u00010,1"));
        assertNull(ProgramDirectives.parseDigitList("0,1\u0002"));
        assertNull(ProgramDirectives.parseDigitList("0, \u001c1"));
    }

    @Test
    void unicodeBlankRefusesInsteadOfLandingEmpty() {
        assertNull(ProgramDirectives.parseDigitList("\u2003"));
        assertNull(ProgramDirectives.parseDigitList("0,\u20031"));
    }

    @Test
    void canonicalListsAreUnchanged() {
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigitList("0,1"));
        assertArrayEquals(new int[]{0, 1, 4}, ProgramDirectives.parseDigitList("0, 1,\t4"));
        assertArrayEquals(new int[]{}, ProgramDirectives.parseDigitList(""));
        assertArrayEquals(new int[]{}, ProgramDirectives.parseDigitList("  "));
    }
}

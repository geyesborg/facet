package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@code Integer.parseInt} accepts a sign and Unicode decimal digits, and
 * {@code Character.digit} reads Unicode digits too, so signed or non-ASCII
 * draw-buffer tokens landed as the plain target ({@code RENDERTARGETS:+1},
 * {@code -0} slipping past the negative check, Arabic-Indic/fullwidth
 * digits in either directive) instead of refusing the whole list like a
 * garbled token. The grammar writes plain ASCII digits.
 */
class DrawBufferSignedUnicodeContractTest {

    private static ProgramDirectives directives(String directive) {
        return new ProgramSource("composite", null, null, null, null,
                "#version 120\n" + directive + "\nvoid main() {}\n", null, null, null).getDirectives();
    }

    private static void assertFallback(String directive) {
        ProgramDirectives d = directives(directive);
        assertArrayEquals(new int[]{0}, d.getDrawBuffers(), directive);
        assertTrue(d.hasUnknownDrawBuffers(), directive);
    }

    @Test
    void signedRenderTargetsRefuseTheList() {
        assertFallback("/* RENDERTARGETS:+1,2 */");
        assertFallback("/* RENDERTARGETS:-0,1 */");
        assertFallback("/* RENDERTARGETS:0,+12 */");
    }

    @Test
    void unicodeDigitsRefuseTheList() {
        assertFallback("/* RENDERTARGETS:\u0661,2 */");
        assertFallback("/* DRAWBUFFERS:\u0660\u0661 */");
        assertFallback("/* DRAWBUFFERS:\uFF10\uFF11 */");
    }

    @Test
    void plainAsciiDirectivesAreUnchanged() {
        assertArrayEquals(new int[]{0, 12}, directives("/* RENDERTARGETS:0,12 */").getDrawBuffers());
        assertArrayEquals(new int[]{0, 1, 4}, directives("/* DRAWBUFFERS:014 */").getDrawBuffers());
        assertFalse(directives("/* RENDERTARGETS:15 */").hasUnknownDrawBuffers());
    }
}

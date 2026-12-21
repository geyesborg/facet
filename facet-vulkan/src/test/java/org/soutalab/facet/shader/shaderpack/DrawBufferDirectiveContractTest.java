package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * An empty or garbled draw-buffer directive used to parse to an empty list with the buffers
 * "known" (so no colortex0 fallback), repeated targets were kept, and a dropped token moved every
 * later output onto the wrong attachment. Now: no usable list means the colortex0 fallback with
 * the unknown flag, a repeated target is listed once, and a bad token refuses the whole list.
 */
class DrawBufferDirectiveContractTest {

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
    void anEmptyOrGarbageDirectiveFallsBackToColortex0AndIsFlagged() {
        assertFallback("/* DRAWBUFFERS: */");
        assertFallback("/* RENDERTARGETS: */");
        assertFallback("/* RENDERTARGETS:abc */");
        assertFallback("/* DRAWBUFFERS:xyz */");
    }

    @Test
    void aDroppedTokenRefusesTheListInsteadOfShiftingAttachments() {
        assertFallback("/* RENDERTARGETS:0,,1 */");
        assertFallback("/* RENDERTARGETS:,0,1 */");
        assertFallback("/* RENDERTARGETS:0,x,1 */");
        assertFallback("/* DRAWBUFFERS:0x1 */");
    }

    @Test
    void aRepeatedTargetIsListedOnce() {
        ProgramDirectives d = directives("/* DRAWBUFFERS:001 */");
        assertArrayEquals(new int[]{0, 1}, d.getDrawBuffers());
        assertFalse(d.hasUnknownDrawBuffers());
        assertArrayEquals(new int[]{4, 2, 0}, directives("/* RENDERTARGETS:4,2,4,0,2 */").getDrawBuffers());
    }

    @Test
    void aRenderTargetAbove15RefusesTheListInsteadOfNamingABufferThatDoesNotExist() {
        // IrisLimits.MAX_COLOR_BUFFERS is 16, so colortex0..colortex15 are the
        // only buffers; 16 and up name nothing (blend.<program>.colortex99 is
        // already refused for the same reason). Dropping just that token would
        // shift every later output, so the whole list is refused like a
        // negative or garbled token.
        assertFallback("/* RENDERTARGETS:16 */");
        assertFallback("/* RENDERTARGETS:0,16,1 */");
        assertFallback("/* RENDERTARGETS:99 */");
        assertFallback("/* RENDERTARGETS:2147483647 */");
        // The top of the real range still lands.
        assertArrayEquals(new int[]{0, 15}, directives("/* RENDERTARGETS:0,15 */").getDrawBuffers());
        assertFalse(directives("/* RENDERTARGETS:15 */").hasUnknownDrawBuffers());
    }

    @Test
    void wellFormedDirectivesAreUnchanged() {
        assertArrayEquals(new int[]{0, 1, 4}, directives("/* DRAWBUFFERS:014 */").getDrawBuffers());
        assertArrayEquals(new int[]{0, 1, 4}, directives("/* RENDERTARGETS: 0, 1, 4 */").getDrawBuffers());
        assertArrayEquals(new int[]{0, 12}, directives("/* RENDERTARGETS:0,12 */").getDrawBuffers());
        assertFalse(directives("/* DRAWBUFFERS:0 */").hasUnknownDrawBuffers());
        // no directive at all keeps its old answer
        ProgramDirectives none = new ProgramSource("composite", null, null, null, null,
                "#version 120\nvoid main() {}\n", null, null, null).getDirectives();
        assertArrayEquals(new int[]{0}, none.getDrawBuffers());
        assertTrue(none.hasUnknownDrawBuffers());
    }
}

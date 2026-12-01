package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class ProgramDirectivesParsingTest {

    private static ProgramDirectives directivesForFragment(String fragmentSource) {
        ProgramSource source = new ProgramSource("composite", null, null, null, null,
                fragmentSource, null, null, null);
        return source.getDirectives();
    }

    @Test
    void rendertargetsListToleratesSpacesAfterCommas() {
        // INT-13: packs write /* RENDERTARGETS: 0, 1 */ with spaces; the old
        // parse fed " 1" to Integer.parseInt and threw NumberFormatException
        // out of the ProgramDirectives constructor.
        ProgramDirectives directives = directivesForFragment(
                "#version 120\n/* RENDERTARGETS: 0, 1, 4 */\nvoid main() {}\n");
        assertArrayEquals(new int[]{0, 1, 4}, directives.getDrawBuffers());
    }

    @Test
    void rendertargetsListDropsInvalidEntriesInsteadOfEmittingNegativeIndices() {
        ProgramDirectives directives = directivesForFragment(
                "#version 120\n/* RENDERTARGETS: 0, -1, x, 2 */\nvoid main() {}\n");
        assertArrayEquals(new int[]{0, 2}, directives.getDrawBuffers());
    }

    @Test
    void drawbuffersSkipsNonDigitCharacters() {
        // INT-13: Character.digit returns -1 for a non-digit, and the old
        // parse kept it in the array, so consumers named a "colortex-1"
        // target downstream.
        ProgramDirectives directives = directivesForFragment(
                "#version 120\n/* DRAWBUFFERS:0N3 */\nvoid main() {}\n");
        assertArrayEquals(new int[]{0, 3}, directives.getDrawBuffers());
    }

    @Test
    void digitParsersNeverEmitNegativeIndices() {
        assertArrayEquals(new int[]{0, 3}, ProgramDirectives.parseDigits("0N3".toCharArray()));
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigitList("0, 1"));
        assertArrayEquals(new int[]{}, ProgramDirectives.parseDigitList(""));
    }
}

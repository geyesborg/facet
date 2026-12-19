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
    void rendertargetsListWithInvalidEntriesIsRefusedInsteadOfShiftingAttachments() {
        // Dropping the bad entries (the old result, {0, 2}) moved the output at location 3 onto
        // location 1; the whole list is refused and the program draws to colortex0, flagged unknown.
        ProgramDirectives directives = directivesForFragment(
                "#version 120\n/* RENDERTARGETS: 0, -1, x, 2 */\nvoid main() {}\n");
        assertArrayEquals(new int[]{0}, directives.getDrawBuffers());
        org.junit.jupiter.api.Assertions.assertTrue(directives.hasUnknownDrawBuffers());
    }

    @Test
    void drawbuffersWithANonDigitCharacterIsRefusedNotShifted() {
        // INT-13: Character.digit returns -1 for a non-digit, and the old
        // parse kept it in the array, so consumers named a "colortex-1"
        // target downstream.
        ProgramDirectives directives = directivesForFragment(
                "#version 120\n/* DRAWBUFFERS:0N3 */\nvoid main() {}\n");
        assertArrayEquals(new int[]{0}, directives.getDrawBuffers());
        org.junit.jupiter.api.Assertions.assertTrue(directives.hasUnknownDrawBuffers());
    }

    @Test
    void digitParsersNeverEmitNegativeIndices() {
        org.junit.jupiter.api.Assertions.assertNull(ProgramDirectives.parseDigits("0N3".toCharArray()));
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigitList("0, 1"));
        assertArrayEquals(new int[]{}, ProgramDirectives.parseDigitList(""));
    }
}

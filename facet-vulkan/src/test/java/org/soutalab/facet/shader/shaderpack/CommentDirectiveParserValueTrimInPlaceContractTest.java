package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * The directive value is trimmed by bounds in the source instead of
 * being cut out and then trimmed as a second copy. The trimmed text
 * is unchanged: ASCII padding comes off, controls and Unicode spaces
 * stay, and empty or all-padding values stay empty.
 */
class CommentDirectiveParserValueTrimInPlaceContractTest {

    private static Optional<String> drawbuffers(String source) {
        return CommentDirectiveParser
                .findDirective(source, CommentDirective.Type.DRAWBUFFERS)
                .map(CommentDirective::getDirective);
    }

    @Test
    void paddedAndUnpaddedValues() {
        assertEquals(Optional.of("157"), drawbuffers("/* DRAWBUFFERS:157 */\n"));
        assertEquals(Optional.of("157"), drawbuffers("/* DRAWBUFFERS:157*/\n"));
        assertEquals(Optional.of("157"), drawbuffers("/* DRAWBUFFERS:  157  */\n"));
        assertEquals(Optional.of("12"), drawbuffers("/**\tDRAWBUFFERS:\t12\t*/\n"));
        assertEquals(Optional.of("3"), drawbuffers("/*\nDRAWBUFFERS: 3 \r\n*/\n"));
        assertEquals(Optional.of("2048"), CommentDirectiveParser.findCommentValue(
                "/* SHADOWRES: 2048 */\n", "SHADOWRES"));
    }

    @Test
    void emptyAndAllPaddingValues() {
        assertEquals(Optional.of(""), drawbuffers("/* DRAWBUFFERS:*/\n"));
        assertEquals(Optional.of(""), drawbuffers("/* DRAWBUFFERS:   */\n"));
        assertEquals(Optional.of(""), drawbuffers("/* DRAWBUFFERS:\t\r\n*/\n"));
    }

    @Test
    void nonAsciiPaddingStays() {
        assertEquals(Optional.of("\u001c0"), drawbuffers("/* DRAWBUFFERS:\u001c0 */\n"),
                "a leading file separator is not ASCII whitespace");
        assertEquals(Optional.of("0\u001f"), drawbuffers("/* DRAWBUFFERS:0\u001f */\n"),
                "a trailing unit separator is not ASCII whitespace");
        assertEquals(Optional.of("\u20030\u2003"), drawbuffers("/* DRAWBUFFERS:\u20030\u2003*/\n"),
                "em spaces around the value stay");
    }

    @Test
    void scanRulingsUnchanged() {
        assertTrue(drawbuffers("// /* DRAWBUFFERS:12 */\n").isEmpty(),
                "a line-commented-out directive is still not a directive");
        assertEquals(Optional.of("12"), drawbuffers(
                "/* DRAWBUFFERS:0 */\n/* DRAWBUFFERS: 12 */\n"),
                "the last live occurrence still wins");
        assertEquals(Optional.of("0"), drawbuffers("/* DRAWBUFFERS: 0 /* prose */\n"),
                "an inner opener still ends the value");
        assertTrue(drawbuffers("void main() {}\n").isEmpty());
    }
}

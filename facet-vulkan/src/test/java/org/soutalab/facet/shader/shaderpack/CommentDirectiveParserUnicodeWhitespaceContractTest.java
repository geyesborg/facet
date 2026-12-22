package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * GLSL whitespace is ASCII. A comment directive separated from its
 * opener by a Unicode space (em/ideographic/line-separator) or an
 * FS-GS-RS-US control, or with its value padded by a control
 * {@code String.trim} would strip, is not a directive a shader line
 * can write and must not land as one. Canonical ASCII forms,
 * doc-style openers and line-commented-out directives are unchanged.
 */
class CommentDirectiveParserUnicodeWhitespaceContractTest {

    private static Optional<String> drawbuffers(String source) {
        return CommentDirectiveParser
                .findDirective(source, CommentDirective.Type.DRAWBUFFERS)
                .map(CommentDirective::getDirective);
    }

    @Test
    void unicodeWhitespaceBeforeKeyRefused() {
        assertTrue(drawbuffers("/*\u2003DRAWBUFFERS:0 */\n").isEmpty(),
                "em space between opener and key");
        assertTrue(drawbuffers("/*\u3000DRAWBUFFERS:0 */\n").isEmpty(),
                "ideographic space between opener and key");
        assertTrue(drawbuffers("/*\u2028DRAWBUFFERS:0 */\n").isEmpty(),
                "line separator between opener and key");
        assertTrue(drawbuffers("/*\u001cDRAWBUFFERS:0 */\n").isEmpty(),
                "file separator between opener and key");
        assertTrue(CommentDirectiveParser.findCommentValue(
                "/*\u2003SHADOWRES:2048 */\n", "SHADOWRES").isEmpty(),
                "the key-lookup scan shares the same rule");
    }

    @Test
    void controlPaddedValueNotTrimmedClean() {
        assertEquals(Optional.of("\u001c0"), drawbuffers("/* DRAWBUFFERS:\u001c0 */\n"),
                "a leading file separator stays in the value, so it cannot parse clean");
        assertEquals(Optional.of("0\u001f"), drawbuffers("/* DRAWBUFFERS:0\u001f */\n"),
                "a trailing unit separator stays in the value");
    }

    @Test
    void canonicalFormsUnchanged() {
        assertEquals(Optional.of("0"), drawbuffers("/* DRAWBUFFERS:0 */\n"));
        assertEquals(Optional.of("12"), drawbuffers("/**\tDRAWBUFFERS:12\t*/\n"),
                "doc-style opener with tab separators");
        assertEquals(Optional.of("3"), drawbuffers("/*\nDRAWBUFFERS: 3 \r\n*/\n"),
                "newline separators around key and value");
        assertEquals(Optional.of("2048"), CommentDirectiveParser.findCommentValue(
                "/* SHADOWRES:2048 */\n", "SHADOWRES"));
        assertTrue(drawbuffers("// /* DRAWBUFFERS:12 */\n").isEmpty(),
                "a line-commented-out directive is still not a directive");
        assertEquals(Optional.of("0"), drawbuffers(
                "/* DRAWBUFFERS:0 */\n/*\u2003DRAWBUFFERS:12 */\n"),
                "a Unicode-padded later occurrence must not override the live one");
    }
}

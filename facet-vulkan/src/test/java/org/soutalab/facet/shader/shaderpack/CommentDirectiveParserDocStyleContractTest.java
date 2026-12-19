package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * A comment directive written with a doc-style opener
 * ({@code /** DRAWBUFFERS:0 *}{@code /}) must parse: in GLSL that is an
 * ordinary block comment with the key as its first token, and the
 * closing side already tolerates the extra star. Prose before the key
 * and a line-commented-out doc-style directive stay rejected.
 */
class CommentDirectiveParserDocStyleContractTest {

    private static Optional<String> drawbuffers(String source) {
        return CommentDirectiveParser
                .findDirective(source, CommentDirective.Type.DRAWBUFFERS)
                .map(CommentDirective::getDirective);
    }

    @Test
    void docStyleOpenerParses() {
        assertEquals(Optional.of("0"), drawbuffers("/** DRAWBUFFERS:0 */\n"));
        assertEquals(Optional.of("12"), drawbuffers("/**DRAWBUFFERS:12*/\n"),
                "no whitespace around the key, as with the plain opener");
        assertEquals(Optional.of("3"), drawbuffers("/*** DRAWBUFFERS:3 */\n"),
                "a longer star run is the same decoration");
        assertEquals(Optional.of("2048"), CommentDirectiveParser.findCommentValue(
                "/** SHADOWRES:2048 */\n", "SHADOWRES"),
                "the key-lookup scan shares the same rule");
        assertEquals(Optional.of("12"), drawbuffers("""
                /* DRAWBUFFERS:0 */
                /** DRAWBUFFERS:12 */
                """), "last live occurrence still wins across opener forms");
        assertEquals(Optional.of("0"), drawbuffers(
                "/* // not a line comment */ /** DRAWBUFFERS:0 */\n"),
                "a // inside an earlier block comment must not disable it");
    }

    @Test
    void lineCommentedOutDocStyleDirectiveDoesNotWin() {
        assertEquals(Optional.of("0"), drawbuffers("""
                /* DRAWBUFFERS:0 */
                // /** DRAWBUFFERS:12 */
                """), "the commented-out value must not override the live one");
        assertTrue(drawbuffers("// /** DRAWBUFFERS:12 */\n").isEmpty(),
                "a lone commented-out directive is not a directive");
        assertEquals(Optional.of("0"), drawbuffers(
                "/** DRAWBUFFERS:0 */\nvoid main() {} // /** DRAWBUFFERS:12 */\n"),
                "a trailing line comment after code is still a line comment");
    }

    @Test
    void proseBeforeTheKeyStillRejects() {
        assertTrue(drawbuffers("/* prose * DRAWBUFFERS:12 */\n").isEmpty(),
                "the key must be the first token in its comment");
        assertTrue(drawbuffers("/* * DRAWBUFFERS:12 */\n").isEmpty(),
                "a star separated from the opener is prose, not decoration");
        assertTrue(drawbuffers("/**/ DRAWBUFFERS:12 */\n").isEmpty(),
                "a key after a closed empty comment is not a directive");
        assertTrue(drawbuffers("* DRAWBUFFERS:12\n").isEmpty(),
                "a bare star before the key is not an opener");
    }
}

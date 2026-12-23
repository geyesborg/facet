package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * A comment directive whose opener sits inside an earlier block comment
 * ({@code /* note /* DRAWBUFFERS:12 *}{@code /}) must not win over the
 * live directive: GLSL block comments do not nest, so the inner opener
 * is prose in the outer comment, and wrapping a directive in a block
 * comment is how a pack disables it. The line-commented form already
 * stays dead; a candidate whose own opener is at top level is the pack
 * convention and stays live.
 */
class CommentDirectiveParserNestedBlockContractTest {

    private static Optional<String> drawbuffers(String source) {
        return CommentDirectiveParser
                .findDirective(source, CommentDirective.Type.DRAWBUFFERS)
                .map(CommentDirective::getDirective);
    }

    @Test
    void nestedDirectiveDoesNotWin() {
        assertEquals(Optional.of("0"), drawbuffers("""
                /* DRAWBUFFERS:0 */
                /* note /* DRAWBUFFERS:12 */
                """), "the nested value must not override the live one");
        assertTrue(drawbuffers("/* note /* DRAWBUFFERS:12 */").isEmpty(),
                "a lone nested directive is not a directive");
        assertTrue(drawbuffers("/* /* DRAWBUFFERS:12 */ */").isEmpty(),
                "a directive wrapped in a block comment is disabled");
        assertTrue(drawbuffers("\"/* DRAWBUFFERS:12 */\"").isEmpty(),
                "a directive inside a string is not a directive");
        assertEquals(Optional.of("1024"), CommentDirectiveParser.findCommentValue("""
                /* SHADOWRES:1024 */
                /* note /* SHADOWRES:4096 */
                """, "SHADOWRES"), "the key-lookup scan shares the same rule");
    }

    @Test
    void liveDirectivesStillWin() {
        assertEquals(Optional.of("0"), drawbuffers(
                "/* note */ /* DRAWBUFFERS:0 */"),
                "a prose block before the directive does not disable it");
        assertEquals(Optional.of("0"), drawbuffers(
                "/* note /* DRAWBUFFERS:12 */ /* DRAWBUFFERS:0 */"),
                "a live directive after the outer comment closes still lands");
        assertEquals(Optional.of("0"), drawbuffers("""
                /* multi-line
                   note /* DRAWBUFFERS:12 */
                /* DRAWBUFFERS:0 */
                """));
        assertEquals(Optional.of("12"), drawbuffers("""
                /* DRAWBUFFERS:0 */
                /* DRAWBUFFERS:12 */
                """), "last live occurrence still wins");
        assertEquals(Optional.of("0"), drawbuffers("/** DRAWBUFFERS:0 */"),
                "the doc-style opener stays live");
        assertEquals(Optional.of("321"), drawbuffers("/*DRAWBUFFERS:321*/"));
        assertEquals(Optional.of("0"), drawbuffers(
                "/* // not a line comment */ /* DRAWBUFFERS:0 */"),
                "a // inside a block comment must not disable a later directive");
        assertEquals(Optional.of("0"), drawbuffers(
                "/* DRAWBUFFERS:0 */ // /* DRAWBUFFERS:12 */"),
                "the line-commented form stays dead");
    }
}

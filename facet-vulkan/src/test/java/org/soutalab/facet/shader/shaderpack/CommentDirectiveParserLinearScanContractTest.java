package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * The comment-directive scan must stay linear in the source size: the
 * old backward scan rescanned from offset 0 for every candidate, so a
 * source full of line-commented-out directives
 * ({@code // /* DRAWBUFFERS:0 *}{@code /} repeated) cost quadratic
 * time, repeated per directive key. The forward scan keeps the exact
 * semantics of #2273/#2280: line-commented-out directives (plain and
 * doc-style) never win, a {@code //} inside a block comment disables
 * nothing, doc-style openers parse, prose before the key rejects, and
 * the last live complete directive wins.
 */
class CommentDirectiveParserLinearScanContractTest {

    private static Optional<String> drawbuffers(String source) {
        return CommentDirectiveParser
                .findDirective(source, CommentDirective.Type.DRAWBUFFERS)
                .map(CommentDirective::getDirective);
    }

    @Test
    void semanticsUnchanged() {
        assertEquals(Optional.of("0"), drawbuffers("""
                /* DRAWBUFFERS:0 */
                // /* DRAWBUFFERS:12 */
                """), "line-commented-out directive does not win (#2273)");
        assertEquals(Optional.of("0"), drawbuffers("""
                /* DRAWBUFFERS:0 */
                // /** DRAWBUFFERS:12 */
                """), "line-commented-out doc-style directive does not win (#2280)");
        assertTrue(drawbuffers("// /* DRAWBUFFERS:12 */\n").isEmpty());
        assertEquals(Optional.of("12"), drawbuffers("""
                /* DRAWBUFFERS:0 */
                /** DRAWBUFFERS:12 */
                """), "last live occurrence wins across opener forms");
        assertEquals(Optional.of("0"), drawbuffers(
                "/* // not a line comment */ /* DRAWBUFFERS:0 */\n"),
                "a // inside a block comment must not disable a later directive");
        assertEquals(Optional.of("0"), drawbuffers("""
                /* multi-line
                   // still inside the block
                */
                /* DRAWBUFFERS:0 */
                """));
        assertTrue(drawbuffers("/* prose * DRAWBUFFERS:12 */\n").isEmpty(),
                "the key must be the first token in its comment");
        assertEquals(Optional.of("1024"), CommentDirectiveParser.findCommentValue("""
                /* SHADOWRES:1024 */
                // /* SHADOWRES:4096 */
                """, "SHADOWRES"), "the key-lookup scan shares the same rule");
        assertEquals(Optional.of("0"), drawbuffers(
                "/* DRAWBUFFERS:0 */ /* DRAWBUFFERS:1"),
                "an incomplete last candidate falls back to the earlier complete one");
        assertEquals(Optional.of("0"), drawbuffers(
                "/* DRAWBUFFERS:0 /* DRAWBUFFERS:1 */"),
                "a candidate nested in an earlier block comment does not win (#4600)");
        assertEquals(Optional.of("0"), drawbuffers(
                "\"a // b\" /* DRAWBUFFERS:0 */\n"),
                "a // inside a string must not disable a later directive");
    }

    @Test
    void manyLineCommentedOutDirectivesStayLinear() {
        String source = "/* DRAWBUFFERS:0 */\n/* SHADOWRES:1024 */\n"
                + "// /* DRAWBUFFERS:12 */\n".repeat(50_000)
                + "// /* SHADOWRES:4096 */\n".repeat(50_000);
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertEquals(Optional.of("0"), drawbuffers(source),
                    "the live directive still wins over 50k commented-out ones");
            assertEquals(Optional.of("1024"),
                    CommentDirectiveParser.findCommentValue(source, "SHADOWRES"),
                    "the second key lookup over the same source is linear too");
        }, "comment-directive scan must not rescan from offset 0 per candidate");
    }
}

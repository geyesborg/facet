package org.soutalab.facet.shader.block_rendering;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the NBT {@code regex:}/{@code iregex:} predicates in
 * {@link BlockRenderingSettings#matchesNbtValue} (#1822): the compiled
 * pattern is cached by its own text instead of being recompiled per
 * resolution, and the answers must stay exactly the ones
 * {@code String.matches} gave — full-match anchoring, {@code .} never
 * crossing a line terminator, {@code iregex:} folding ASCII letters only
 * (all {@code (?i)} without UNICODE_CASE ever folded), an inline
 * {@code (?-i)} in the pack's pattern still overriding the prefix, and a
 * pack typo failing closed on every call without poisoning later
 * predicates. The same pattern text under {@code regex:} and
 * {@code iregex:} keeps its two separate rulings, whichever is asked
 * first, and repeated calls (the cache-hit path) answer identically.
 */
class BlockRenderingSettingsNbtRegexContractTest {

    @Test
    void regexKeepsFullMatchSemantics() {
        assertTrue(BlockRenderingSettings.matchesNbtValue("regex:Excalibur", "Excalibur"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("regex:.*Excal.*", "Excalibur"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("regex:(Excal|Durand)al", "Durandal"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("regex:[A-Z][a-z]+", "Excalibur"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("regex:a\\.c", "a.c"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("regex:", ""));
        // String.matches anchors both ends: a partial pattern is not a hit.
        assertFalse(BlockRenderingSettings.matchesNbtValue("regex:Excal", "Excalibur"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("regex:excalibur", "Excalibur"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("regex:a.c", "a\nc"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("regex:", "Excalibur"));
    }

    @Test
    void iregexFoldsAsciiLettersOnlyAndInlineFlagsStillRule() {
        assertTrue(BlockRenderingSettings.matchesNbtValue("iregex:excalibur", "Excalibur"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("iregex:EXCAL.*", "Excalibur"));
        // (?i) without UNICODE_CASE never folded these, and neither does the cache.
        assertFalse(BlockRenderingSettings.matchesNbtValue("iregex:café", "CAFÉ"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("iregex:k", "K"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("iregex:café", "CAFé"));
        // The pack's own inline flag group overrides the (?i) prefix, as before.
        assertTrue(BlockRenderingSettings.matchesNbtValue("iregex:(?-i)Excalibur", "Excalibur"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("iregex:(?-i)Excalibur", "excalibur"));
    }

    @Test
    void sameTextKeepsSeparateRulingsAndRepeatsAnswerIdentically() {
        // iregex first, then regex: the plain ruling must not inherit the fold.
        assertTrue(BlockRenderingSettings.matchesNbtValue("iregex:durandal", "Durandal"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("regex:durandal", "Durandal"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("regex:Durandal", "Durandal"));
        // Repeated calls take the cache-hit path and must not drift.
        for (int i = 0; i < 5; i++) {
            assertTrue(BlockRenderingSettings.matchesNbtValue("regex:.*Excal.*", "Excalibur"));
            assertFalse(BlockRenderingSettings.matchesNbtValue("regex:.*Excal.*", "Durandal"));
            assertTrue(BlockRenderingSettings.matchesNbtValue("iregex:excalibur", "EXCALIBUR"));
        }
    }

    @Test
    void invalidPatternFailsClosedEveryCallAndPoisonsNothing() {
        assertFalse(BlockRenderingSettings.matchesNbtValue("regex:[unclosed", "Excalibur"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("regex:[unclosed", "Excalibur"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("iregex:(unclosed", "Excalibur"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("iregex:(unclosed", "Excalibur"));
        // A valid predicate after the typos still compiles and rules normally.
        assertTrue(BlockRenderingSettings.matchesNbtValue("regex:Excalibur", "Excalibur"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("iregex:excalibur", "Excalibur"));
    }
}

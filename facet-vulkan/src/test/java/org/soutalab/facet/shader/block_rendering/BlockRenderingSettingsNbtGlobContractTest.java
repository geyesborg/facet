package org.soutalab.facet.shader.block_rendering;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the NBT {@code pattern:}/{@code ipattern:} and bare-{@code *}
 * globs in {@link BlockRenderingSettings#matchesNbtValue} (#1822): the glob
 * is scanned in place per resolution instead of being translated to a
 * regex and compiled per call, and the answers must stay exactly the ones
 * that translation gave — {@code *} is the only wildcard (a {@code ?} is a
 * literal), regex punctuation in the glob is literal, a star never
 * crosses a line terminator (regex {@code .} never matched one) while a
 * literal line terminator in the glob still matches itself, and
 * {@code ipattern:} folds ASCII letters only, all {@code (?i)} without
 * UNICODE_CASE ever folded.
 */
class BlockRenderingSettingsNbtGlobContractTest {

    @Test
    void starIsTheOnlyWildcardAndPunctuationIsLiteral() {
        assertTrue(BlockRenderingSettings.matchesNbtValue("pattern:*Excal*", "Excalibur"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("pattern:Excalibur", "Excalibur"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("pattern:*", ""));
        assertTrue(BlockRenderingSettings.matchesNbtValue("pattern:**a**", "banana"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("pattern:*Durandal*", "Excalibur"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("pattern:Excalibur", "Excalibu"));
        // ? is a literal here, unlike the CIT glob; so is regex punctuation.
        assertTrue(BlockRenderingSettings.matchesNbtValue("pattern:a?c", "a?c"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("pattern:a?c", "abc"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("pattern:a.c[0]+$", "a.c[0]+$"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("pattern:a.c", "abc"));
        // The bare-* form takes the same glob path.
        assertTrue(BlockRenderingSettings.matchesNbtValue("*Excal*", "Excalibur"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("*Durandal*", "Excalibur"));
    }

    @Test
    void starNeverCrossesALineTerminatorButALiteralOneMatches() {
        assertFalse(BlockRenderingSettings.matchesNbtValue("pattern:*", "line one\nline two"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("pattern:line*two", "line\ntwo"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("pattern:a*b", "a\rb"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("pattern:a*b", "a\u0085b"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("pattern:a*b", "a\u2028b"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("pattern:a*b", "a\u2029b"));
        // A terminator written in the glob is a literal and still matches.
        assertTrue(BlockRenderingSettings.matchesNbtValue("pattern:line\n*", "line\ntwo"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("pattern:*\ntwo", "line\ntwo"));
    }

    @Test
    void ipatternFoldsAsciiLettersOnly() {
        assertTrue(BlockRenderingSettings.matchesNbtValue("ipattern:*excal*", "Excalibur"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("ipattern:EXCALIBUR", "Excalibur"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("pattern:*excal*", "Excalibur"));
        // (?i) without UNICODE_CASE never folded these, and neither does the scan.
        assertFalse(BlockRenderingSettings.matchesNbtValue("ipattern:café", "CAFÉ"));
        assertFalse(BlockRenderingSettings.matchesNbtValue("ipattern:k", "K"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("ipattern:café", "CAFé"));
    }
}

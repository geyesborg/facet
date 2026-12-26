package org.soutalab.facet.shader.block_rendering;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for scanning NBT predicate bodies in place past their form
 * prefix in {@link BlockRenderingSettings#matchesNbtValue} (#1822): the
 * {@code pattern:}/{@code ipattern:} glob starts at the prefix end and
 * the {@code regex:}/{@code iregex:} cache is keyed by the whole wanted
 * text, so no body copy is taken per resolution. The rulings must stay
 * exactly the substring form's — a body that itself starts with a
 * form-like prefix is matched literally as body text, an empty body
 * matches only the empty value, star backtracking still works from the
 * offset start, and repeated calls (the regex cache-hit path) answer
 * identically, with the same body under {@code regex:} and
 * {@code iregex:} keeping separate rulings.
 */
class BlockRenderingSettingsNbtValueFormInPlaceScanContractTest {

    @Test
    void globBodyStartingWithAFormPrefixIsBodyText() {
        assertTrue(BlockRenderingSettings.matchesNbtValue(
                "pattern:pattern:*", "pattern:Excalibur"));
        assertFalse(BlockRenderingSettings.matchesNbtValue(
                "pattern:pattern:*", "Excalibur"));
        assertTrue(BlockRenderingSettings.matchesNbtValue(
                "pattern:*pattern:*", "xpattern:y"));
        assertTrue(BlockRenderingSettings.matchesNbtValue(
                "ipattern:IPATTERN:*", "ipattern:Excalibur"));
        assertTrue(BlockRenderingSettings.matchesNbtValue(
                "pattern:regex:.*", "regex:.*"));
        assertFalse(BlockRenderingSettings.matchesNbtValue(
                "pattern:regex:.*", "regex:Excalibur"));
    }

    @Test
    void emptyBodiesMatchOnlyTheEmptyValue() {
        assertTrue(BlockRenderingSettings.matchesNbtValue("pattern:", ""));
        assertFalse(BlockRenderingSettings.matchesNbtValue("pattern:", "x"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("ipattern:", ""));
        assertFalse(BlockRenderingSettings.matchesNbtValue("ipattern:", "x"));
        assertTrue(BlockRenderingSettings.matchesNbtValue("regex:", ""));
        assertTrue(BlockRenderingSettings.matchesNbtValue("iregex:", ""));
        assertFalse(BlockRenderingSettings.matchesNbtValue("iregex:", "x"));
    }

    @Test
    void starBacktrackingFromTheOffsetStart() {
        assertTrue(BlockRenderingSettings.matchesNbtValue(
                "pattern:*a*a*a*b", "aaab"));
        assertFalse(BlockRenderingSettings.matchesNbtValue(
                "pattern:*a*a*a*b", "aaa"));
        assertTrue(BlockRenderingSettings.matchesNbtValue(
                "ipattern:*A*A*B", "aaab"));
        assertFalse(BlockRenderingSettings.matchesNbtValue(
                "pattern:*", "line one\nline two"));
    }

    @Test
    void regexBodyStartingWithAFormPrefixAndCacheHits() {
        assertTrue(BlockRenderingSettings.matchesNbtValue(
                "regex:regex:.*", "regex:Excalibur"));
        assertFalse(BlockRenderingSettings.matchesNbtValue(
                "regex:regex:.*", "Excalibur"));
        assertTrue(BlockRenderingSettings.matchesNbtValue(
                "regex:pattern:.*", "pattern:Excalibur"));
        // Same body, two forms: separate rulings, repeats identical.
        for (int i = 0; i < 5; i++) {
            assertTrue(BlockRenderingSettings.matchesNbtValue(
                    "iregex:durandal", "Durandal"));
            assertFalse(BlockRenderingSettings.matchesNbtValue(
                    "regex:durandal", "Durandal"));
            assertTrue(BlockRenderingSettings.matchesNbtValue(
                    "regex:regex:.*", "regex:Durandal"));
        }
        // An invalid body still fails closed on every call.
        assertFalse(BlockRenderingSettings.matchesNbtValue(
                "regex:regex:[unclosed", "regex:x"));
        assertFalse(BlockRenderingSettings.matchesNbtValue(
                "regex:regex:[unclosed", "regex:x"));
    }
}

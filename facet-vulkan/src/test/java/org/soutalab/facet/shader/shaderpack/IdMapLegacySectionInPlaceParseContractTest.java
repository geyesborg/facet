package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link IdMap#hasLegacySection(String)} after the multiline regex was
 * replaced by an in-place parse at each {@code MC_VERSION} occurrence: the
 * rulings are the old pattern's exactly, including the parts a line-based
 * reading would miss — {@code ^\s*#} and {@code #\s*} may cross lines,
 * {@code \r} and unicode line breaks anchor {@code ^} inside a
 * {@code \n}-segment, and {@code \b}/{@code \d} are ASCII-only.
 */
class IdMapLegacySectionInPlaceParseContractTest {

    @Test
    void legacyDirectivesDetected() {
        assertTrue(IdMap.hasLegacySection("#if MC_VERSION >= 10800\n"));
        assertTrue(IdMap.hasLegacySection("#elif MC_VERSION >= 11202\n"));
        assertTrue(IdMap.hasLegacySection("  # ifdef MC_VERSION 10900\n"));
        assertTrue(IdMap.hasLegacySection("#ifndef MC_VERSION 11000\n"));
        assertTrue(IdMap.hasLegacySection("#if MC_VERSION >= 10999"));
        assertTrue(IdMap.hasLegacySection(
                "block.1=minecraft:stone\n#if MC_VERSION >= 11300\n#elif MC_VERSION >= 10800\n#endif\n"));
        // Version token after a second, glued mention still counts.
        assertTrue(IdMap.hasLegacySection("#if MC_VERSION MC_VERSION 10800\n"));
    }

    @Test
    void hashAndDirectiveMayCrossLines() {
        // #\s* in the old pattern crosses newlines.
        assertTrue(IdMap.hasLegacySection("#\nif MC_VERSION 10800\n"));
        assertTrue(IdMap.hasLegacySection("# \n\n ifdef MC_VERSION 10900\n"));
        assertTrue(IdMap.hasLegacySection("#\r\nif MC_VERSION 10800\n"));
        // ^ also anchors after \r and unicode line breaks inside a segment.
        assertTrue(IdMap.hasLegacySection("block.1=x\r#if MC_VERSION 10800\n"));
        assertTrue(IdMap.hasLegacySection("MC_VERSION\r#if MC_VERSION 10800\n"));
        assertTrue(IdMap.hasLegacySection("block.1=x\u2028#if MC_VERSION 10800\n"));
        assertTrue(IdMap.hasLegacySection("\u2028#\nif MC_VERSION 10800\n"));
    }

    @Test
    void modernOrGluedFormsRefused() {
        assertFalse(IdMap.hasLegacySection(null));
        assertFalse(IdMap.hasLegacySection(""));
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION >= 11300\nblock.1=minecraft:grass\n#endif\n"));
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION >= 10799\n"));
        assertFalse(IdMap.hasLegacySection("MC_VERSION\n"));
        assertFalse(IdMap.hasLegacySection("#if MC_VERSIONX >= 10800\n"));
        assertFalse(IdMap.hasLegacySection("#if XMC_VERSION >= 10800\n"));
        assertFalse(IdMap.hasLegacySection("#if _MC_VERSION >= 10800\n"));
        assertFalse(IdMap.hasLegacySection("block.1=x #if MC_VERSION >= 10800\n"));
        assertFalse(IdMap.hasLegacySection("#else MC_VERSION 10800\n"));
        assertFalse(IdMap.hasLegacySection("#iffoo MC_VERSION 10800\n"));
        assertFalse(IdMap.hasLegacySection("# ifdefx MC_VERSION 10800\n"));
        // Legacy number on a different line than the directive.
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION >=\n10800\n"));
        // Text between # and the directive, or before the #, breaks the prefix.
        assertFalse(IdMap.hasLegacySection("# foo if MC_VERSION 10800\n"));
        assertFalse(IdMap.hasLegacySection("x #\nif MC_VERSION 10800\n"));
        assertFalse(IdMap.hasLegacySection("# foo\r if MC_VERSION 10800\n"));
    }

    @Test
    void versionTokenBoundariesAreAscii() {
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION 108000\n"));
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION x10800\n"));
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION 10800x\n"));
        // \d is ASCII-only: an Arabic-Indic digit does not complete the token.
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION >= 1080\u0660\n"));
        assertTrue(IdMap.hasLegacySection("#if MC_VERSION >= (10800)\n"));
        assertTrue(IdMap.hasLegacySection("#if\tMC_VERSION\t10800\r\n"));
    }
}

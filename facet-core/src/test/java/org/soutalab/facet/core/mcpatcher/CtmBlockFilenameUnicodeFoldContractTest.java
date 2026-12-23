package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@code inferMatchBlocks}/{@code filenameNumericId} recognised the
 * {@code block_}/{@code block} filename prefix with
 * {@code regionMatches(ignoreCase)}, which folds the Kelvin sign
 * (U+212A) to {@code k}, and the numeric id with
 * {@code Character.isDigit} + {@code Integer.parseInt}, which read
 * non-ASCII digits. Kelvin- and Arabic-Indic-spelled filenames
 * therefore inferred/resolved as the plain form instead of staying
 * unrecognised like other Unicode spellings. ASCII-only matching
 * keeps plain and uppercase spellings working as before.
 */
class CtmBlockFilenameUnicodeFoldContractTest {

    private static final String KELVIN = "\u212A";

    @Test
    void unicodeSpelledBlockFilenamesStayUnrecognised() {
        assertEquals(List.of(), McPatcherPackScanner.inferMatchBlocks(
                "assets/minecraft/optifine/ctm/bloc" + KELVIN + "_glass.properties"));
        assertNull(McPatcherPackScanner.filenameNumericId(
                "assets/minecraft/optifine/ctm/bloc" + KELVIN + "20.properties"));
        assertNull(McPatcherPackScanner.filenameNumericId(
                "assets/minecraft/optifine/ctm/block\u0662\u0660.properties"));
        assertNull(McPatcherPackScanner.filenameNumericId(
                "assets/minecraft/optifine/ctm/block2\u0660.properties"));
    }

    @Test
    void plainAndUppercaseNeighboursAreUnchanged() {
        assertEquals(List.of("glass"), McPatcherPackScanner.inferMatchBlocks(
                "assets/minecraft/optifine/ctm/block_glass.properties"));
        assertEquals(List.of("Glass"), McPatcherPackScanner.inferMatchBlocks(
                "assets/minecraft/optifine/ctm/BLOCK_Glass.properties"));
        assertEquals(20, McPatcherPackScanner.filenameNumericId(
                "assets/minecraft/optifine/ctm/block20.properties"));
        assertEquals(20, McPatcherPackScanner.filenameNumericId(
                "assets/minecraft/optifine/ctm/BLOCK020.properties"));
        assertNull(McPatcherPackScanner.filenameNumericId(
                "assets/minecraft/optifine/ctm/block9999999999.properties"));
        assertNull(McPatcherPackScanner.filenameNumericId(
                "assets/minecraft/optifine/ctm/block20a.properties"));
        assertEquals(List.of(), McPatcherPackScanner.inferMatchBlocks(
                "assets/minecraft/optifine/ctm/block_.properties"));
        assertEquals(List.of(), McPatcherPackScanner.inferMatchBlocks(
                "assets/minecraft/optifine/ctm/glass.properties"));
    }
}

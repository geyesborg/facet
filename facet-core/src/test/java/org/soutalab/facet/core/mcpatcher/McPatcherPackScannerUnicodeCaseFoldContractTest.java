package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Contract tests for Unicode case-fold root/kind folder spellings:
 * the {@code mcpatcher}/{@code optifine} root folders and
 * {@code ctm}/{@code cit} kind folders are fixed ASCII words
 * recognised in any ASCII case, but {@code equalsIgnoreCase} also
 * folds Unicode case, so a dotless-i {@code optıfine/} root or
 * {@code cıt/} kind folder loaded as the known folder instead of
 * staying dead like any other mistyped segment. Matching is
 * ASCII-only; {@code mcpatcher}/{@code ctm} have no Unicode fold
 * and move for parity.
 */
class McPatcherPackScannerUnicodeCaseFoldContractTest {

    private static final String CTM = "method=overlay_fixed\ntiles=0\nmatchBlocks=glass\n";
    private static final String CIT = "type=armor\nitems=diamond_helmet\ntexture=diamond\n";

    private static McPatcherPackScanner.Result scan(String path, String body)
            throws IOException {
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(
                Map.of(path, body.getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void unicodeFoldRootAndKindFoldersStayDead() throws IOException {
        var root = scan("assets/minecraft/optıfine/ctm/glass.properties", CTM);
        assertTrue(root.index().ctmRules().isEmpty(),
                "dotless-i optifine root does not load");
        assertTrue(root.index().scannedProperties().isEmpty());

        var kind = scan("assets/minecraft/optifine/cıt/diamond.properties", CIT);
        assertTrue(kind.index().citRules().isEmpty(),
                "dotless-i cit kind does not load");
        assertTrue(kind.index().scannedProperties().isEmpty());

        var both = scan("assets/minecraft/optıfine/cıt/diamond.properties", CIT);
        assertTrue(both.index().citRules().isEmpty());
        assertTrue(both.index().scannedProperties().isEmpty());
    }

    @Test
    void asciiSpellingsInAnyCaseStillLoad() throws IOException {
        var upper = scan("assets/minecraft/OPTIFINE/CTM/glass.properties", CTM);
        assertEquals(1, upper.index().ctmRules().size());

        var mixed = scan("assets/minecraft/McPatcher/CiT/diamond.properties", CIT);
        assertEquals(1, mixed.index().citRules().size());

        var lower = scan("assets/minecraft/optifine/cit/diamond.properties", CIT);
        assertEquals(1, lower.index().citRules().size());
    }
}

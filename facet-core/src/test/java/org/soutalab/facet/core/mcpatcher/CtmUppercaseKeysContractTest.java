package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * {@code CtmRule} and the scanner's CTM reads matched known CTM keys
 * exact-case only, so {@code METHOD=fixed} / {@code TILES=} /
 * {@code MATCHBLOCKS=} read as no method and no tiles and warned as
 * unknown keys, and {@code NAME=} / {@code CTM.*} escaped the
 * unimplemented-key refusal, while the method/connect/faces/layer
 * values already fold case. Known keys are now recognised in any
 * case, the exact canonical spelling winning when both ship;
 * values, garbled and unknown handling are unchanged.
 */
class CtmUppercaseKeysContractTest {

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((name, text) -> pack.put("assets/minecraft/mcpatcher/ctm/" + name,
                text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void uppercaseKeysApplyAndStaySilent() throws IOException {
        var result = scan(Map.of("rule.properties",
                "METHOD=fixed\nTILES=x\nMATCHBLOCKS=stone\nCONNECT=block\n"
                        + "FACES=top\nHEIGHTS=0-64\nWEIGHT=3\nLAYER=cutout\n"));
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        assertTrue(result.refusals().isEmpty(), result.refusals().toString());
        assertTrue(result.unsupported().isEmpty(), result.unsupported().toString());
        CtmRule rule = result.index().ctmRules().get(0).rule();
        assertEquals(CtmRule.Method.FIXED, rule.method());
        // matchBlocks keeps the pack token as written; the matcher
        // normalises namespace and case at match time (as the lowercase
        // contract in CtmSymmetryLinkedContractTest pins).
        assertEquals(List.of("stone"), rule.matchBlocks());
        assertEquals(3, rule.weight());
    }

    @Test
    void canonicalSpellingWinsWhenBothShip() throws IOException {
        var result = scan(Map.of("rule.properties",
                "METHOD=random\nmethod=fixed\nTILES=0 1\ntiles=x\nmatchBlocks=stone\n"));
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        assertEquals(CtmRule.Method.FIXED, result.index().ctmRules().get(0).rule().method());
    }

    @Test
    void uppercaseUnimplementedKeysStillRefuse() throws IOException {
        var result = scan(Map.ofEntries(
                Map.entry("named.properties",
                        "method=fixed\ntiles=x\nmatchBlocks=stone\nNAME=glass\n"),
                Map.entry("dotted.properties",
                        "method=fixed\ntiles=x\nmatchBlocks=stone\nCTM.method=fixed\n")));
        assertEquals(0, result.index().ctmRules().size());
        assertEquals(2, result.refusals().size(), result.refusals().toString());
    }

    @Test
    void garbledUppercaseKeyStillRefuses() throws IOException {
        var result = scan(Map.of("rule.properties",
                "method=repeat\ntiles=a b\nWIDTH=banana\nHEIGHT=1\nmatchBlocks=stone\n"));
        assertEquals(0, result.index().ctmRules().size());
        assertEquals(1, result.refusals().size(), result.refusals().toString());
    }
}

package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * The unknown-CTM-key warning compared keys with
 * {@code equalsIgnoreCase}, which also folds Unicode case: a
 * kelvin-spelled {@code matchBloc\u212as} / {@code lin\u212aed} /
 * {@code tintBloc\u212a}, a long-s {@code tile\u017f} /
 * {@code face\u017f} or a dotless-i {@code m\u0131nHeight} counted as
 * known and stayed silent, while {@code CtmRule.value} reads keys
 * ASCII-only so no consumer ever read it and the rule applied wider
 * than the pack wrote it. The check is ASCII-only now, like the reads
 * it guards; plain and uppercase ASCII known keys stay silent, typo
 * keys still warn, and the rule still applies either way.
 */
class CtmKnownKeyUnicodeCaseFoldContractTest {

    private static McPatcherPackScanner.Result scan(String text) throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put("assets/minecraft/mcpatcher/ctm/rule.properties",
                text.getBytes(StandardCharsets.UTF_8));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    private static void assertWarnsNaming(String text, String key) throws IOException {
        var result = scan(text);
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        assertEquals(1, result.unsupported().size(), result.unsupported().toString());
        assertTrue(result.unsupported().get(0).contains(key),
                result.unsupported().toString());
    }

    @Test
    void kelvinSpelledKnownKeysWarn() throws IOException {
        assertWarnsNaming("method=fixed\ntiles=x\nmatchBloc\u212as=stone\n",
                "matchBloc\u212as");
        assertWarnsNaming("method=fixed\ntiles=x\nmatchBlocks=stone\nlin\u212aed=true\n",
                "lin\u212aed");
        assertWarnsNaming("method=fixed\ntiles=x\nmatchBlocks=stone\ntintBloc\u212a=grass\n",
                "tintBloc\u212a");
    }

    @Test
    void longSAndDotlessISpelledKnownKeysWarn() throws IOException {
        assertWarnsNaming("method=fixed\ntiles=x\nmatchBlocks=stone\ntile\u017f=y\n",
                "tile\u017f");
        assertWarnsNaming("method=fixed\ntiles=x\nmatchBlocks=stone\nface\u017f=top\n",
                "face\u017f");
        assertWarnsNaming("method=fixed\ntiles=x\nmatchBlocks=stone\nm\u0131nHeight=0\n",
                "m\u0131nHeight");
    }

    @Test
    void plainAndUppercaseAsciiKnownKeysStaySilent() throws IOException {
        var result = scan("METHOD=fixed\nTILES=x\nMATCHBLOCKS=stone\n"
                + "MatchTiles=stone\nLINKED=true\nTintBlock=grass\n"
                + "FACES=top\nMINHEIGHT=0\n");
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        assertTrue(result.unsupported().isEmpty(), result.unsupported().toString());
    }

    @Test
    void typoKeyStillWarnsAndRuleStillApplies() throws IOException {
        assertWarnsNaming("method=fixed\ntiles=x\nmatchBlocks=stone\nmatchBlock=dirt\n",
                "matchBlock");
    }
}

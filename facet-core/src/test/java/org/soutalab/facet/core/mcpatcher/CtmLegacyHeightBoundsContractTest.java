package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

import org.junit.jupiter.api.Test;

/**
 * A legacy {@code minHeight}/{@code maxHeight} value that is not a number used
 * to read as "no bound", so a rule meant for one height band applied at every
 * height. Like an unparseable {@code heights=}, it now drops the rule at scan so
 * the face keeps its normal texture. Valid bounds and a rule whose
 * {@code heights=} list replaces the pair are unchanged.
 */
class CtmLegacyHeightBoundsContractTest {

    private static McPatcherPackScanner.Result scan(String extra) throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put("assets/minecraft/mcpatcher/ctm/rule.properties",
                ("method=fixed\ntiles=x\nmatchBlocks=stone\n" + extra + "\n").getBytes(StandardCharsets.UTF_8));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void aNonNumericMinOrMaxDropsTheRule() throws IOException {
        for (String bad : new String[] {"minHeight=abc", "maxHeight=sixty", "minHeight=\nmaxHeight=70",
                "minHeight=64\nmaxHeight=7x", "minHeight=1.5"}) {
            var result = scan(bad);
            assertEquals(0, result.index().ctmRules().size(), bad);
            assertEquals(1, result.skipped().size(), bad);
        }
    }

    @Test
    void validBoundsKeepTheRuleAndTheBand() throws IOException {
        var result = scan("minHeight=10\nmaxHeight=70");
        assertEquals(1, result.index().ctmRules().size());
        CtmRule rule = result.index().ctmRules().get(0).rule();
        assertTrue(rule.heightMatches(10));
        assertTrue(rule.heightMatches(70));
        assertFalse(rule.heightMatches(9));
        assertFalse(rule.heightMatches(71));
    }

    @Test
    void aSingleValidBoundStillLeavesTheOtherSideOpen() throws IOException {
        var result = scan("minHeight=64");
        assertEquals(1, result.index().ctmRules().size());
        assertTrue(result.index().ctmRules().get(0).rule().heightMatches(200));
    }

    @Test
    void aHeightsListReplacesAGarbledPair() throws IOException {
        var result = scan("heights=10-20\nminHeight=abc");
        assertEquals(1, result.index().ctmRules().size());
        assertTrue(result.index().ctmRules().get(0).rule().heightMatches(15));
    }

    @Test
    void aReversedPairStillLoadsAndNeverMatches() throws IOException {
        var result = scan("minHeight=70\nmaxHeight=10");
        assertEquals(1, result.index().ctmRules().size());
        CtmRule rule = result.index().ctmRules().get(0).rule();
        assertFalse(rule.heightMatches(40));
    }
}

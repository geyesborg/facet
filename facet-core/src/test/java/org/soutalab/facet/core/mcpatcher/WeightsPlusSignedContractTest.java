package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Weights are plain digits: a plus-signed or signed-zero token is
 * garbled and refuses the CTM rule / Random Entities entry like any
 * other unparseable weight, instead of landing as the plain form
 * through {@code Integer.parseInt}.
 */
class WeightsPlusSignedContractTest {

    private static final String PATH = "assets/minecraft/mcpatcher/ctm/rule.properties";

    private static McPatcherPackScanner.Result scan(String extra) throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put(PATH, ("method=random\ntiles=0-3\nmatchBlocks=stone\n" + extra + "\n")
                .getBytes(StandardCharsets.UTF_8));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    private static MobRuleList.Entry mobEntry(String weights) throws IOException {
        MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=1 2\nweights.1=" + weights + "\n"));
        return rules.entries().get(0);
    }

    @Test
    void plusSignedAndSignedZeroCtmWeightsRefuseTheRule() throws IOException {
        for (String bad : new String[] {
                "weights=+5", "weights=1 +5 1", "weights=-0", "weights=0 -00 1",
                "weights=+0"}) {
            var result = scan(bad);
            assertEquals(0, result.index().ctmRules().size(), bad);
            assertEquals(1, result.skipped().size(), bad);
            String refusal = result.refusals().get(PATH);
            assertTrue(refusal != null && refusal.contains("weights="), bad);
        }
    }

    @Test
    void plusSignedAndSignedZeroMobWeightsRefuseTheEntry() throws IOException {
        assertTrue(mobEntry("+5 1").neverMatches());
        assertTrue(mobEntry("-0 1").neverMatches());
        assertTrue(mobEntry("+0").neverMatches());
    }

    @Test
    void plainWeightsUnchanged() throws IOException {
        var explicit = scan("weights=0 2 3 4");
        assertEquals(1, explicit.index().ctmRules().size());
        assertArrayEquals(new int[] {0, 2, 3, 4},
                explicit.index().ctmRules().get(0).rule().weights());
        var shortList = scan("weights=2 4");
        assertArrayEquals(new int[] {2, 4, 3, 3},
                shortList.index().ctmRules().get(0).rule().weights());
        assertFalse(mobEntry("0 2").neverMatches());
        assertEquals(List.of(0, 2), mobEntry("0 2").weights());
    }
}

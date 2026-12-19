package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * A {@code matchBlocks} state property that cannot be read used to be dropped
 * without a trace, so the entry read as the plain block name and the rule
 * widened to every state of the block. Such an entry now matches no state, and
 * a property written twice in one entry keeps only the values both allow.
 */
class CtmMatchBlocksMalformedPropertyContractTest {

    private static ScannedCtmRule onlyRule(String matchBlocks) throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put("assets/minecraft/mcpatcher/ctm/rule.properties",
                ("method=fixed\ntiles=x\nmatchBlocks=" + matchBlocks + "\n").getBytes(StandardCharsets.UTF_8));
        var result = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        return result.index().ctmRules().get(0);
    }

    @Test
    void aPropertyWithoutEqualsMatchesNoState() throws IOException {
        ScannedCtmRule rule = onlyRule("minecraft:wool:color");
        assertTrue(rule.matchesBlock("minecraft:wool"));
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "white"));
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> null));
    }

    @Test
    void aPropertyWithNoValuesMatchesNoState() throws IOException {
        ScannedCtmRule rule = onlyRule("minecraft:wool:color=");
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "white"));
        ScannedCtmRule commas = onlyRule("minecraft:wool:color=,,");
        assertFalse(commas.blockPropertiesMatch("minecraft:wool", p -> "white"));
    }

    @Test
    void oneBadPropertyRefusesTheWholeEntry() throws IOException {
        ScannedCtmRule rule = onlyRule("minecraft:stone_slab:half=bottom:variant");
        assertFalse(rule.blockPropertiesMatch("minecraft:stone_slab",
                p -> p.equals("half") ? "bottom" : "stone"));
    }

    @Test
    void aRepeatedPropertyKeepsOnlyTheValuesBothAllow() throws IOException {
        ScannedCtmRule rule = onlyRule("minecraft:wool:color=white,red:color=red,blue");
        assertTrue(rule.blockPropertiesMatch("minecraft:wool", p -> "red"));
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "white"));
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "blue"));

        ScannedCtmRule disjoint = onlyRule("minecraft:wool:color=white:color=red");
        assertFalse(disjoint.blockPropertiesMatch("minecraft:wool", p -> "white"));
        assertFalse(disjoint.blockPropertiesMatch("minecraft:wool", p -> "red"));
    }

    @Test
    void aBadEntryDoesNotRestrictOtherEntriesOrBlocks() throws IOException {
        ScannedCtmRule rule = onlyRule("minecraft:wool:color minecraft:stone minecraft:dirt:variant=podzol");
        assertTrue(rule.blockPropertiesMatch("minecraft:stone", p -> null));
        assertTrue(rule.blockPropertiesMatch("minecraft:dirt", p -> "podzol"));
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "white"));
    }

    @Test
    void aBadEntryBesideAPlainOneForTheSameBlockStillMatchesThroughThePlainOne() throws IOException {
        ScannedCtmRule rule = onlyRule("minecraft:wool:color minecraft:wool");
        assertTrue(rule.blockPropertiesMatch("minecraft:wool", p -> "white"));
    }

    @Test
    void wellFormedEntriesAreUnchanged() throws IOException {
        ScannedCtmRule rule = onlyRule("minecraft:wool:color=white,red");
        assertTrue(rule.blockPropertiesMatch("minecraft:wool", p -> "red"));
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "blue"));
    }

    @Test
    void aTrailingColonMatchesNoStateInsteadOfWideningToThePlainBlock() throws IOException {
        for (String entry : new String[] {"minecraft:wool:", "wool:", "minecraft:wool:color=white:"}) {
            ScannedCtmRule rule = onlyRule(entry);
            assertTrue(rule.matchesBlock("minecraft:wool"), entry + " still names the block");
            assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "white"), entry);
            assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> null), entry);
        }
    }

    @Test
    void plainAndPropertyFormsAreUnchangedByTheTrailingColonRule() throws IOException {
        ScannedCtmRule plain = onlyRule("minecraft:wool");
        assertTrue(plain.blockPropertiesMatch("minecraft:wool", p -> "white"));
        ScannedCtmRule bare = onlyRule("wool");
        assertTrue(bare.blockPropertiesMatch("minecraft:wool", p -> "white"));
        ScannedCtmRule props = onlyRule("minecraft:wool:color=white,red");
        assertTrue(props.blockPropertiesMatch("minecraft:wool", p -> "red"));
        assertFalse(props.blockPropertiesMatch("minecraft:wool", p -> "blue"));
    }
}

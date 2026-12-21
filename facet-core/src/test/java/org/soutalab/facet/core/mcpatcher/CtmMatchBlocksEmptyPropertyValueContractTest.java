package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

import org.junit.jupiter.api.Test;

/**
 * An empty value inside a {@code matchBlocks} property list
 * ({@code color=white,}, {@code color=,white}, {@code color=white,,red})
 * used to be skipped, so the rest of the list landed as a genuine
 * restriction even though {@code color=} alone already matches no state.
 * Such an entry now matches no state, like the other unreadable forms.
 */
class CtmMatchBlocksEmptyPropertyValueContractTest {

    private static ScannedCtmRule onlyRule(String matchBlocks) throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put("assets/minecraft/mcpatcher/ctm/rule.properties",
                ("method=fixed\ntiles=x\nmatchBlocks=" + matchBlocks + "\n").getBytes(StandardCharsets.UTF_8));
        var result = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        return result.index().ctmRules().get(0);
    }

    @Test
    void anEmptyValueInTheListMatchesNoState() throws IOException {
        for (String entry : new String[] {
                "minecraft:wool:color=white,",
                "minecraft:wool:color=white,red,",
                "minecraft:wool:color=,white",
                "minecraft:wool:color=white,,red",
                "minecraft:wool:color=,,white"}) {
            ScannedCtmRule rule = onlyRule(entry);
            assertTrue(rule.matchesBlock("minecraft:wool"), entry + " still names the block");
            assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "white"), entry);
            assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "red"), entry);
            assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> null), entry);
        }
    }

    @Test
    void oneEmptyValueRefusesTheWholeEntry() throws IOException {
        ScannedCtmRule rule = onlyRule("minecraft:stone_slab:half=bottom,:variant=stone");
        assertFalse(rule.blockPropertiesMatch("minecraft:stone_slab",
                p -> p.equals("half") ? "bottom" : "stone"));
    }

    @Test
    void wellFormedValueListsAreUnchanged() throws IOException {
        ScannedCtmRule rule = onlyRule("minecraft:wool:color=white,red");
        assertTrue(rule.blockPropertiesMatch("minecraft:wool", p -> "white"));
        assertTrue(rule.blockPropertiesMatch("minecraft:wool", p -> "red"));
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "blue"));

        ScannedCtmRule repeated = onlyRule("minecraft:wool:color=white,red:color=red,blue");
        assertTrue(repeated.blockPropertiesMatch("minecraft:wool", p -> "red"));
        assertFalse(repeated.blockPropertiesMatch("minecraft:wool", p -> "white"));
    }
}

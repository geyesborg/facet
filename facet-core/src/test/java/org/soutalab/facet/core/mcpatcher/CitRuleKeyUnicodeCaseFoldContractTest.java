package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unicode case-fold spellings of known CIT keys: the fixed ASCII keys
 * ({@code items}, {@code stackSize}, {@code weight}, ...) are
 * recognised in any ASCII case, but {@code equalsIgnoreCase} also
 * folds Unicode case, so {@code ıtems=}, {@code ſtackSize=} and
 * {@code weıght=} installed as the known keys instead of refusing as
 * unknown like any other mistyped key. ASCII spellings in any case
 * keep working exactly as before.
 */
class CitRuleKeyUnicodeCaseFoldContractTest {

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    @Test
    void unicodeFoldItemsKeyRefusesAsUnknown() {
        String refusal = CitRule.refusal(props(
                "type=armor\nıtems=minecraft:iron_helmet\ntexture=custom.png\n"));
        assertNotNull(refusal);
        // The fold key is not read as items=, so the rule refuses
        // instead of installing for that item.
        assertTrue(refusal.contains("items=") || refusal.contains("ıtems="), refusal);
        assertNull(CitRule.refusal(props(
                "type=armor\nITEMS=minecraft:iron_helmet\nTEXTURE=custom.png\n")));
        assertNull(CitRule.refusal(props(
                "type=armor\nitems=minecraft:iron_helmet\ntexture=custom.png\n")));
    }

    @Test
    void unicodeFoldOptionalKeysRefuseAsUnknown() {
        String base = "type=armor\nitems=minecraft:iron_helmet\ntexture=custom.png\n";
        assertEquals("ſtackSize= is not supported (unknown CIT key)",
                CitRule.refusal(props(base + "ſtackSize=1\n")));
        assertEquals("weıght= is not supported (unknown CIT key)",
                CitRule.refusal(props(base + "weıght=5\n")));
        assertNull(CitRule.refusal(props(base + "STACKSIZE=1\nWEIGHT=5\n")));
        assertNull(CitRule.refusal(props(base + "stackSize=1\nweight=5\n")));
    }

    @Test
    void unicodeFoldKeyDoesNotWinOverCanonical() {
        CitRule rule = CitRule.parse(props(
                "type=armor\nitems=minecraft:iron_helmet\n"
                        + "ıtems=minecraft:diamond_helmet\ntexture=custom.png\n"
                        + "WEIGHT=7\n"), "test.properties");
        assertEquals(java.util.List.of("minecraft:iron_helmet"), rule.items());
        assertEquals(7, rule.weight());
    }
}

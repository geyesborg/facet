package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * A garbled {@code items=} token used to pass {@link CitRule#refusal} (only
 * a missing/empty list refused), install through the scanner, and then
 * never match any registry name — the rule was dead with no diagnostic,
 * and one garbled token beside a good one silently dropped out of the
 * match. Every neighbouring CIT condition already refuses whole naming
 * the bad value; {@code items=} tokens now do too, while bare names,
 * {@code namespace:path} names (including the matcher's {@code :props}
 * form) and legacy numeric ids still install.
 */
class CitItemsTokenRefusalContractTest {

    private static String refusal(String items) {
        return CitRule.refusal(McPatcherProperties.parse(
                "type=armor\nitems=" + items + "\ntexture=diamond\n"));
    }

    private static McPatcherPackScanner.Result scan(String items) throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/cit/rule.properties",
                ("type=armor\nitems=" + items + "\ntexture=diamond\n")
                        .getBytes(StandardCharsets.UTF_8));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void garbledItemsTokensAreRefusedNamingTheToken() throws IOException {
        for (String bad : List.of(
                "minecraft:diamond_chestplate!!", "minecraft:", ":diamond_chestplate",
                "foo:bar:baz", "diamond,chestplate", "*", "-", ".", "/",
                "minecraft:diamond_chestplate iron_helmet!",
                // Numeric forms the legacy resolver cannot read exactly.
                "311:5", "-311", "9999999999", "minecraft:311:5")) {
            String reason = refusal(bad);
            assertNotNull(reason, bad);
            assertTrue(reason.contains("items token"), reason);
            McPatcherPackScanner.Result result = scan(bad);
            assertTrue(result.index().citRules().isEmpty(),
                    "a refused rule is not installed: " + bad);
            assertEquals(reason, result.refusals().get(result.skipped().get(0)));
        }
    }

    @Test
    void realItemsTokensStillInstall() throws IOException {
        for (String good : List.of(
                "diamond_chestplate", "minecraft:diamond_chestplate",
                "minecraft:diamond_chestplate minecraft:iron_helmet",
                "somemod:steel_chestplate", "somemod:armor/steel_chestplate",
                "Minecraft:Diamond_Chestplate",
                "minecraft:diamond_chestplate:props")) {
            assertNull(refusal(good), good);
            assertEquals(1, scan(good).index().citRules().size(), good);
        }
        // Legacy numeric ids pass refusal; the scanner resolves them
        // against the live registry or refuses them by name there.
        assertNull(refusal("311"));
        assertNull(refusal("minecraft:311"));
    }
}

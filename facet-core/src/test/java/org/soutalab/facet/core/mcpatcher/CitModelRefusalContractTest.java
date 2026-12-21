package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * #2770 ruling, option 1: {@code model=} refuses by name in
 * {@code refusal()} until the item seat exists. No rule half-installs:
 * a texture+model armor rule must not install the texture with the
 * model silently dropped.
 */
class CitModelRefusalContractTest {

    private static final String ARMOR = "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    private static McPatcherPackScanner.Result scan(String text) throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/cit/rule.properties",
                text.getBytes(StandardCharsets.UTF_8));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void texturePlusModelRefusesWholeByName() throws IOException {
        String text = ARMOR + "model=diamond\n";
        String reason = CitRule.refusal(props(text));
        assertNotNull(reason);
        assertTrue(reason.contains("model="), reason);
        McPatcherPackScanner.Result result = scan(text);
        assertTrue(result.index().citRules().isEmpty(),
                "the texture must not half-install without the model");
        assertEquals(1, result.skipped().size());
        assertEquals(reason, result.refusals().get(result.skipped().get(0)));
    }

    @Test
    void modelAloneAndBlankModelRefuseByName() {
        for (String text : new String[] {
                ARMOR + "model=minecraft:item/diamond_chestplate\n",
                ARMOR + "model=\n"}) {
            String reason = CitRule.refusal(props(text));
            assertNotNull(reason, text);
            assertTrue(reason.contains("model="), reason);
        }
    }

    @Test
    void textureOnlyRuleStillInstalls() throws IOException {
        assertNull(CitRule.refusal(props(ARMOR)));
        assertEquals(1, scan(ARMOR).index().citRules().size());
    }
}

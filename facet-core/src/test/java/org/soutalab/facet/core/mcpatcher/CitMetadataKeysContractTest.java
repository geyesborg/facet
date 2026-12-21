package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * #2755 ruling: {@code author=} and {@code comment=} are pack-author
 * metadata, exempt from the unknown-key refusal, parsed and ignored.
 * Exactly those two keys; every other unknown key still refuses whole.
 * Cases run the production refusal, parser, scanner and matcher.
 */
class CitMetadataKeysContractTest {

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
    void authorAndCommentInstallAndMatchUnchanged() throws IOException {
        String text = ARMOR + "author=Some Pack Author\ncomment=signed rule, no condition\n";
        assertNull(CitRule.refusal(props(text)));
        McPatcherPackScanner.Result result = scan(text);
        assertEquals(1, result.index().citRules().size());
        assertTrue(result.refusals().isEmpty());
        CitRule rule = result.index().citRules().get(0);
        CitItemView chest = new CitItemView("minecraft:diamond_chestplate", 0, 400, 1,
                Map.of(), Map.of());
        assertTrue(CitMatcher.matches(rule, chest), "metadata adds no condition");
        CitItemView other = new CitItemView("minecraft:iron_chestplate", 0, 400, 1,
                Map.of(), Map.of());
        assertFalse(CitMatcher.matches(rule, other), "items= still bounds the match");
    }

    @Test
    void eachMetadataKeyAloneInstalls() {
        assertNull(CitRule.refusal(props(ARMOR + "author=x\n")));
        assertNull(CitRule.refusal(props(ARMOR + "comment=x\n")));
        assertNull(CitRule.refusal(props(ARMOR + "author=\ncomment=\n")),
                "blank metadata is still metadata, not a condition");
    }

    @Test
    void noWiderMetadataSetByAnalogy() throws IOException {
        // The ruling exempts exactly two keys; near-miss names and other
        // plausible metadata still refuse whole and name the key.
        for (String key : new String[] {"authors", "comments", "description",
                "version", "license", "Author", "COMMENT"}) {
            String text = ARMOR + key + "=x\n";
            String reason = CitRule.refusal(props(text));
            assertNotNull(reason, key + "= must still refuse");
            assertTrue(reason.contains(key + "="), reason);
            assertTrue(scan(text).index().citRules().isEmpty(),
                    key + "= rule is not installed");
        }
    }

    @Test
    void metadataDoesNotMaskARealUnknownKey() {
        String reason = CitRule.refusal(props(ARMOR + "author=x\nenchantmentID=16\n"));
        assertNotNull(reason);
        assertTrue(reason.contains("enchantmentID="), reason);
    }
}

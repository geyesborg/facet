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
 * #2756 ruling, option 2: {@code hand=any} is accepted at the armor seat
 * as the no-restriction it is; {@code hand=main}/{@code hand=off} keep
 * refusing whole, naming the value, until the item seat exists.
 */
class CitHandAnyContractTest {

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
    void handAnyInstallsAndMatchesUnchanged() throws IOException {
        String text = ARMOR + "hand=any\n";
        assertNull(CitRule.refusal(props(text)));
        McPatcherPackScanner.Result result = scan(text);
        assertEquals(1, result.index().citRules().size());
        assertTrue(result.refusals().isEmpty());
        CitRule rule = result.index().citRules().get(0);
        assertTrue(CitMatcher.matches(rule,
                new CitItemView("minecraft:diamond_chestplate", 0, 400, 1, Map.of(), Map.of())));
        assertFalse(CitMatcher.matches(rule,
                new CitItemView("minecraft:iron_chestplate", 0, 400, 1, Map.of(), Map.of())),
                "items= still bounds the match");
    }

    @Test
    void handAnySpellingVariantsInstall() {
        assertNull(CitRule.refusal(props(ARMOR + "hand=ANY\n")));
        assertNull(CitRule.refusal(props(ARMOR + "hand= any \n")));
    }

    @Test
    void mainAndOffKeepRefusingWholeNamingTheValue() throws IOException {
        for (String value : new String[] {"main", "off", "MAIN", "garbage", ""}) {
            String text = ARMOR + "hand=" + value + "\n";
            String reason = CitRule.refusal(props(text));
            assertNotNull(reason, "hand=" + value + " must refuse");
            assertTrue(reason.contains("hand=" + value), reason);
            assertTrue(scan(text).index().citRules().isEmpty(),
                    "hand=" + value + " rule is not installed");
        }
    }
}

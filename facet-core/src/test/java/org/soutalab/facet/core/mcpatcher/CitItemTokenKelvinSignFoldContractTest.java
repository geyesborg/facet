package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Contract tests for kelvin-sign {@code items=} tokens: the token is
 * recognised in any ASCII case, but {@code String.toLowerCase} also
 * folds the Kelvin sign (U+212A) to {@code k}, so a kelvin-spelled
 * bare, {@code namespace:path} or {@code :props} name
 * ({@code items=boo\u212a}) passed the name checks and installed,
 * while the matcher ASCII-lowers and could never match it — a dead
 * rule with no diagnostic instead of the garbled-token refusal.
 * Item-token lower-casing is ASCII-only; plain/uppercase ASCII
 * forms and the garbled/numeric refusals are unchanged.
 */
class CitItemTokenKelvinSignFoldContractTest {

    private static String refusal(String items) {
        return CitRule.refusal(McPatcherProperties.parse(
                "type=armor\nitems=" + items + "\ntexture=custom.png\n"));
    }

    private static List<String> items(String items) {
        return CitRule.parse(McPatcherProperties.parse(
                "type=armor\nitems=" + items + "\ntexture=custom.png\n"),
                "test.properties").items();
    }

    @Test
    void kelvinItemTokenRefusesAsGarbled() {
        String reason = refusal("boo\u212a");
        assertNotNull(reason);
        assertTrue(reason.contains("boo\u212a"), reason);

        reason = refusal("dar\u212amod:blade");
        assertNotNull(reason);
        assertTrue(reason.contains("dar\u212amod:blade"), reason);

        assertNotNull(refusal("examplemod:dar\u212a_blade"));
        assertNotNull(refusal("minecraft:boo\u212a:props"));

        // A kelvin twin does not install alongside the plain name.
        assertNotNull(refusal("book boo\u212a"));
    }

    @Test
    void asciiItemTokensInAnyCaseStillInstall() {
        assertNull(refusal("book"));
        assertEquals(List.of("book"), items("book"));

        assertNull(refusal("Minecraft:Book"));
        assertEquals(List.of("Minecraft:Book"), items("Minecraft:Book"));

        assertNull(refusal("examplemod:dark_blade"));
        assertNull(refusal("MINECRAFT:BOOK:PROPS"));
        assertNull(refusal("311"));
    }

    @Test
    void neighbouringTokenRefusalsUnchanged() {
        assertNotNull(refusal("book!"));
        assertNotNull(refusal("311:5"));
        assertNotNull(refusal("-311"));
    }
}

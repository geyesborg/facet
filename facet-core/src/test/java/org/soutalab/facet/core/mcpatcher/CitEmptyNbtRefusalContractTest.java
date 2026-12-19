package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

import org.junit.jupiter.api.Test;

/**
 * An {@code nbt.*} condition with a blank value or a blank path used to be dropped
 * or recorded as an empty string, so the rule installed for every item
 * ({@code nbt.display.Name=}) or its negation matched everything
 * ({@code nbt.=!foo}). Such a rule is now refused whole; a normal condition
 * still installs.
 */
class CitEmptyNbtRefusalContractTest {

    private static final String ARMOR = "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static String refusal(String extra) {
        return CitRule.refusal(McPatcherProperties.parse(ARMOR + extra + "\n"));
    }

    @Test
    void aBlankValueOrPathIsRefused() {
        for (String bad : new String[] {"nbt.display.Name=", "nbt.display.Name=   ", "nbt.=x", "nbt.=!foo",
                "nbt.  =x", "nbt.display.Name"}) {
            String reason = refusal(bad);
            assertNotNull(reason, bad);
            assertTrue(reason.contains("nbt."), reason);
        }
    }

    @Test
    void aNormalConditionIsStillAccepted() {
        assertNull(refusal("nbt.display.Name=Foo"));
        assertNull(refusal("nbt.display.Name=!Foo"));
        assertNull(refusal("nbt.display.Name=regex:F.o"));
        assertNull(refusal(""));
    }

    @Test
    void theScannerSkipsTheFileAndKeepsTheGoodOne() throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put("assets/minecraft/mcpatcher/cit/empty.properties",
                (ARMOR + "nbt.display.Name=\n").getBytes(StandardCharsets.UTF_8));
        pack.put("assets/minecraft/mcpatcher/cit/nopath.properties",
                (ARMOR + "nbt.=x\n").getBytes(StandardCharsets.UTF_8));
        pack.put("assets/minecraft/mcpatcher/cit/ok.properties",
                (ARMOR + "nbt.display.Name=Foo\n").getBytes(StandardCharsets.UTF_8));
        var result = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(2, result.skipped().size());
        assertEquals(2, result.refusals().size());
        assertEquals(1, result.index().citRules().size());
        assertEquals("Foo", result.index().citRules().get(0).nbt().get("display.Name"));
    }
}

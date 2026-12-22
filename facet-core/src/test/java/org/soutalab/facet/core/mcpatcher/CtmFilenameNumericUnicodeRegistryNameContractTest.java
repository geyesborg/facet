package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * The {@code block<id>.properties} filename seat judges a resolved registry
 * name by ASCII blank only, matching {@link LegacyNumericIdResolver}: a name
 * made only of Unicode whitespace or an FS-GS-RS-US control is a literal
 * (differing) name that passes through and misses, not an unresolvable id.
 * Null, empty and ASCII-blank names still refuse by name.
 */
class CtmFilenameNumericUnicodeRegistryNameContractTest {

    private static LegacyNumericIdResolver registryReturning(String blockName) {
        return new LegacyNumericIdResolver() {
            @Override public String blockName(int id) { return blockName; }
            @Override public String itemName(int id) { return null; }
        };
    }

    private static McPatcherPackScanner.Result scan(String blockName) throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put("assets/minecraft/mcpatcher/ctm/glass/block20.properties",
                "method=fixed\ntiles=x\n".getBytes(StandardCharsets.UTF_8));
        return McPatcherPackScanner.scan(
                PackResourceSource.ofMap(pack), registryReturning(blockName));
    }

    @Test
    void unicodeWhitespaceOnlyRegistryNameIsLiteral() throws IOException {
        var result = scan("\u2003");
        assertEquals(1, result.index().ctmRules().size(), result.refusals().toString());
        assertEquals(List.of("\u2003"),
                result.index().ctmRules().get(0).effectiveMatchBlocks());
    }

    @Test
    void controlOnlyRegistryNameIsLiteral() throws IOException {
        var result = scan("\u001c");
        assertEquals(1, result.index().ctmRules().size(), result.refusals().toString());
        assertEquals(List.of("\u001c"),
                result.index().ctmRules().get(0).effectiveMatchBlocks());
    }

    @Test
    void asciiBlankAndEmptyRegistryNamesStillRefuse() throws IOException {
        for (String blank : new String[] {"", " ", " \t\r\n"}) {
            var result = scan(blank);
            assertEquals(0, result.index().ctmRules().size());
            assertTrue(result.refusals().values().stream()
                    .anyMatch(r -> r.contains("block20")), result.refusals().toString());
        }
        var missing = scan(null);
        assertEquals(0, missing.index().ctmRules().size());
        assertTrue(missing.refusals().values().stream()
                .anyMatch(r -> r.contains("block20")), missing.refusals().toString());
    }
}

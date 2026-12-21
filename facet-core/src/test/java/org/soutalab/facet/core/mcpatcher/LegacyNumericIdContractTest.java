package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Legacy numeric ids (#2768): {@code matchBlocks=20}, {@code items=311} and
 * {@code block20.properties} used to normalise to {@code minecraft:20} /
 * {@code minecraft:311} and never match, with no diagnostic. They now
 * resolve at scan time through the one shared resolver (the live registry
 * in game; a fixed map here pinning the same id-to-name answers), metadata
 * stays in its own {@code metadata=} seat, and an id that does not resolve
 * refuses the rule by name.
 */
class LegacyNumericIdContractTest {

    private static final LegacyNumericIdResolver REGISTRY = new LegacyNumericIdResolver() {
        private final Map<Integer, String> blocks = Map.of(
                20, "minecraft:glass", 35, "minecraft:wool");
        private final Map<Integer, String> items = Map.of(
                311, "minecraft:diamond_chestplate");

        @Override public String blockName(int id) { return blocks.get(id); }
        @Override public String itemName(int id) { return items.get(id); }
    };

    private static McPatcherPackScanner.Result scan(String path, String body,
                                                   LegacyNumericIdResolver resolver)
            throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put(path, body.getBytes(StandardCharsets.UTF_8));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack), resolver);
    }

    @Test
    void matchBlocksNumericIdResolvesWithMetadataSeatIntact() throws IOException {
        var result = scan("assets/minecraft/mcpatcher/ctm/rule.properties",
                "method=fixed\ntiles=x\nmatchBlocks=35\nmetadata=14\n", REGISTRY);
        assertEquals(1, result.index().ctmRules().size(), result.refusals().toString());
        ScannedCtmRule rule = result.index().ctmRules().get(0);
        assertEquals(List.of("minecraft:wool"), rule.effectiveMatchBlocks());
        assertEquals(List.of(14), rule.metadata());
        assertTrue(rule.matchesBlock("minecraft:wool"));
        assertFalse(rule.matchesBlock("minecraft:glass"));
    }

    @Test
    void filenameNumericIdResolves() throws IOException {
        var result = scan("assets/minecraft/mcpatcher/ctm/glass/block20.properties",
                "method=fixed\ntiles=x\n", REGISTRY);
        assertEquals(1, result.index().ctmRules().size(), result.refusals().toString());
        assertTrue(result.index().ctmRules().get(0).matchesBlock("minecraft:glass"));
    }

    @Test
    void uppercaseBlockFilenameFormsResolveAndInfer() throws IOException {
        // BLOCK20 resolves the legacy id like block20, instead of
        // scanning as a rule that matches nothing.
        var numeric = scan("assets/minecraft/mcpatcher/ctm/glass/BLOCK20.properties",
                "method=fixed\ntiles=x\n", REGISTRY);
        assertEquals(1, numeric.index().ctmRules().size(), numeric.refusals().toString());
        assertTrue(numeric.index().ctmRules().get(0).matchesBlock("minecraft:glass"));

        // An unresolvable uppercase form refuses by name too.
        var refused = scan("assets/minecraft/mcpatcher/ctm/glass/BLOCK9999.properties",
                "method=fixed\ntiles=x\n", REGISTRY);
        assertEquals(0, refused.index().ctmRules().size());
        assertTrue(refused.refusals().values().stream()
                .anyMatch(r -> r.contains("block9999")), refused.refusals().toString());

        // BLOCK_<name> infers matchBlocks like block_<name>; the
        // extracted name keeps its spelling and matching lowercases it.
        var named = scan("assets/minecraft/mcpatcher/ctm/BLOCK_GLASS.properties",
                "method=fixed\ntiles=x\n", REGISTRY);
        assertEquals(1, named.index().ctmRules().size(), named.refusals().toString());
        assertTrue(named.index().ctmRules().get(0).matchesBlock("minecraft:glass"));
        assertFalse(named.index().ctmRules().get(0).matchesBlock("minecraft:wool"));

        // Near-miss prefixes infer and resolve nothing.
        var nearMiss = scan("assets/minecraft/mcpatcher/ctm/blocks_glass.properties",
                "method=fixed\ntiles=x\n", REGISTRY);
        assertEquals(1, nearMiss.index().ctmRules().size(), nearMiss.refusals().toString());
        assertFalse(nearMiss.index().ctmRules().get(0).matchesBlock("minecraft:glass"));
    }

    @Test
    void citItemsNumericIdResolves() throws IOException {
        var result = scan("assets/minecraft/mcpatcher/cit/armor.properties",
                "type=armor\nitems=311\ntexture=plate.png\n", REGISTRY);
        assertEquals(1, result.index().citRules().size(), result.refusals().toString());
        assertEquals(List.of("minecraft:diamond_chestplate"),
                result.index().citRules().get(0).items());
    }

    @Test
    void unresolvableIdsRefuseByNameOnBothSeats() throws IOException {
        var ctm = scan("assets/minecraft/mcpatcher/ctm/rule.properties",
                "method=fixed\ntiles=x\nmatchBlocks=9999\n", REGISTRY);
        assertEquals(0, ctm.index().ctmRules().size());
        assertTrue(ctm.refusals().values().stream()
                .anyMatch(r -> r.contains("matchBlocks=9999")), ctm.refusals().toString());

        var cit = scan("assets/minecraft/mcpatcher/cit/armor.properties",
                "type=armor\nitems=9999\ntexture=plate.png\n", REGISTRY);
        assertEquals(0, cit.index().citRules().size());
        assertTrue(cit.refusals().values().stream()
                .anyMatch(r -> r.contains("items=9999")), cit.refusals().toString());

        var filename = scan("assets/minecraft/mcpatcher/ctm/glass/block9999.properties",
                "method=fixed\ntiles=x\n", REGISTRY);
        assertEquals(0, filename.index().ctmRules().size());
        assertTrue(filename.refusals().values().stream()
                .anyMatch(r -> r.contains("block9999")), filename.refusals().toString());
    }

    @Test
    void noRegistryBehindScanRefusesNumericByName() throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put("assets/minecraft/mcpatcher/ctm/rule.properties",
                "method=fixed\ntiles=x\nmatchBlocks=20\n".getBytes(StandardCharsets.UTF_8));
        var result = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(0, result.index().ctmRules().size());
        assertTrue(result.refusals().values().stream()
                .anyMatch(r -> r.contains("matchBlocks=20")), result.refusals().toString());
    }

    @Test
    void namedTokensAndNamespacedNumericForm() throws IOException {
        var named = scan("assets/minecraft/mcpatcher/ctm/rule.properties",
                "method=fixed\ntiles=x\nmatchBlocks=minecraft:stone glass\n", REGISTRY);
        assertEquals(List.of("minecraft:stone", "glass"),
                named.index().ctmRules().get(0).effectiveMatchBlocks());

        var namespaced = scan("assets/minecraft/mcpatcher/ctm/rule.properties",
                "method=fixed\ntiles=x\nmatchBlocks=minecraft:20\n", REGISTRY);
        assertEquals(List.of("minecraft:glass"),
                namespaced.index().ctmRules().get(0).effectiveMatchBlocks());
    }

    @Test
    void metadataFoldedIntoTokenRefusesByName() throws IOException {
        var result = scan("assets/minecraft/mcpatcher/ctm/rule.properties",
                "method=fixed\ntiles=x\nmatchBlocks=35:14\n", REGISTRY);
        assertEquals(0, result.index().ctmRules().size());
        assertTrue(result.refusals().values().stream()
                .anyMatch(r -> r.contains("matchBlocks=35:14")), result.refusals().toString());
    }
}

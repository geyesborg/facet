package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/**
 * The allocation-free resolve seat used by TerrainCtm must resolve exactly like the
 * Optional/Resolved API: same rule order, same callback sequence, same tile and slot,
 * same filters and a reused mutable Resolution. The ScannedCtmRule fast path also
 * keeps its parsed property names instead of rebuilding them per match call.
 */
class CtmResolverAllocationFreeContractTest {

    private static final String PREFIX = "assets/minecraft/mcpatcher/ctm/";

    private static McPatcherPackIndex index(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((name, text) -> pack.put(PREFIX + name,
                text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack)).index();
    }

    private static McPatcherPackIndex mixedPack() throws IOException {
        return index(Map.of(
                "a_skip.properties",
                "method=fixed\ntiles=<skip>\nmatchTiles=glass\n",
                "b_glass.properties",
                "method=fixed\ntiles=hero\nmatchTiles=glass\n",
                "c_prop.properties",
                "method=fixed\ntiles=prop\n"
                        + "matchBlocks=minecraft:wool:color=white,red:color=white,blue\n",
                "d_block.properties",
                "method=fixed\ntiles=block\nmatchBlocks=minecraft:wool\n",
                "e_default.properties",
                "method=fixed\ntiles=<default>\nmatchBlocks=minecraft:stone\n",
                "f_top.properties",
                "method=fixed\ntiles=top\nmatchBlocks=minecraft:stone\nfaces=top\n",
                "g_biome.properties",
                "method=horizontal\ntiles=h0 h1 h2 h3\nmatchBlocks=minecraft:dirt\n"
                        + "biomes=!desert\nminHeight=10\nmaxHeight=20\n",
                "h_repeat.properties",
                "method=repeat\nwidth=2\nheight=2\ntiles=r0 r1 r2 r3\n"
                        + "matchBlocks=minecraft:log\nsymmetry=opposite\n",
                "i_linked.properties",
                "method=random\ntiles=l0 l1 l2 l3\nmatchBlocks=minecraft:sand\nlinked=true\n"));
    }

    private static CtmResolver.FaceQuery query(String tile, String block, String face,
                                               String biome, int y, int x, int z,
                                               int patternU, int patternV,
                                               int linkedX, int linkedY, int linkedZ) {
        return new CtmResolver.FaceQuery(tile, block, face, biome, y, 0, x, y, z, 2, 0L,
                patternU, patternV, linkedX, linkedY, linkedZ, patternU + 1, patternV + 1);
    }

    @Test
    void allocationFreeResolveMatchesLegacyOrderCallbacksAndResult() throws IOException {
        McPatcherPackIndex pack = mixedPack();
        CtmResolver resolver = new CtmResolver(pack);
        String[] tiles = {null, "minecraft:blocks/glass", "minecraft:blocks/hero",
                "minecraft:blocks/unknown"};
        String[] blocks = {null, "minecraft:wool", "minecraft:stone", "minecraft:dirt",
                "minecraft:log", "minecraft:sand", "minecraft:unknown"};
        String[] faces = {"north", "up"};
        String[] biomes = {null, "minecraft:plains", "minecraft:desert"};
        int[] ys = {5, 15, 70};
        Predicate<TileRef> available = ref -> ref.kind() != TileRef.Kind.SKIP;
        CtmResolver.Resolution reused = new CtmResolver.Resolution();
        int wins = 0;
        for (String tile : tiles) {
            for (String block : blocks) {
                for (String face : faces) {
                    for (String biome : biomes) {
                        for (int y : ys) {
                            CtmResolver.FaceQuery q = query(tile, block, face, biome, y,
                                    -7, y, 3, 4, 0, y - 1, 0);
                            List<String> expectedEligible = new ArrayList<>();
                            List<String> actualEligible = new ArrayList<>();
                            List<Integer> expectedMasks = new ArrayList<>();
                            List<Integer> actualMasks = new ArrayList<>();
                            List<String> expectedAvailable = new ArrayList<>();
                            List<String> actualAvailable = new ArrayList<>();
                            var legacy = resolver.resolve(q,
                                    rule -> {
                                        expectedMasks.add(rule.rule().method().ordinal());
                                        return rule.rule().method().ordinal() & 15;
                                    },
                                    rule -> {
                                        expectedEligible.add(rule.rule().sourceName());
                                        return available.test(rule.tiles().get(0));
                                    },
                                    ref -> {
                                        expectedAvailable.add(ref.toString());
                                        return available.test(ref);
                                    });
                            CtmResolver.RuleProbe probe = new CtmResolver.RuleProbe() {
                                @Override
                                public int neighbourhood(ScannedCtmRule rule) {
                                    actualMasks.add(rule.rule().method().ordinal());
                                    return rule.rule().method().ordinal() & 15;
                                }

                                @Override
                                public boolean eligible(ScannedCtmRule rule) {
                                    actualEligible.add(rule.rule().sourceName());
                                    return available.test(rule.tiles().get(0));
                                }

                                @Override
                                public boolean available(TileRef ref) {
                                    actualAvailable.add(ref.toString());
                                    return available.test(ref);
                                }
                            };
                            boolean found = resolver.resolve(q, probe, reused);
                            assertEquals(legacy.isPresent(), found, q.toString());
                            assertEquals(expectedMasks, actualMasks, q.toString());
                            assertEquals(expectedEligible, actualEligible, q.toString());
                            assertEquals(expectedAvailable, actualAvailable, q.toString());
                            if (legacy.isPresent()) {
                                wins++;
                                CtmResolver.Resolved expected = legacy.get();
                                assertEquals(expected.scanned(), reused.scanned(), q.toString());
                                assertEquals(expected.slot(), reused.slot(), q.toString());
                                assertEquals(expected.tile(), reused.tile(), q.toString());
                                assertEquals(expected.useDefaultTexture(), reused.useDefaultTexture(),
                                        q.toString());
                                assertEquals(expected, reused.toResolved(), q.toString());
                            } else {
                                assertFalse(reused.found());
                                assertNull(reused.scanned());
                                assertNull(reused.tile());
                                assertEquals(-1, reused.slot());
                            }
                        }
                    }
                }
            }
        }
        assertTrue(wins > 20, "the generated pack must resolve a useful set of queries: " + wins);
    }

    @Test
    void resolutionIsClearedByEveryCallAndReusedResultStaysExact() throws IOException {
        CtmResolver resolver = new CtmResolver(mixedPack());
        CtmResolver.FaceQuery hit = query(null, "minecraft:wool", "north", null,
                64, 0, 64, 0, 0, 0, 64, 0);
        CtmResolver.FaceQuery miss = query(null, "minecraft:unknown", "north", null,
                64, 0, 64, 0, 0, 0, 64, 0);
        CtmResolver.Resolution out = new CtmResolver.Resolution();
        boolean hitFirst = resolver.resolve(hit, zeroProbe(), out);
        assertTrue(hitFirst);
        assertTrue(out.found());
        assertNotNull(out.scanned());
        assertNotNull(out.tile());
        assertFalse(resolver.resolve(miss, zeroProbe(), out));
        assertFalse(out.found());
        assertNull(out.scanned());
        assertNull(out.tile());
        assertEquals(-1, out.slot());
        assertTrue(resolver.resolve(hit, zeroProbe(), out));
        assertEquals(hitFirst, out.found());
        assertEquals(new CtmResolver.Resolved(out.scanned(), out.slot(), out.tile()),
                out.toResolved());
        CtmResolver.RuleProbe unavailable = new CtmResolver.RuleProbe() {
            @Override
            public int neighbourhood(ScannedCtmRule rule) {
                return 0;
            }

            @Override
            public boolean eligible(ScannedCtmRule rule) {
                return true;
            }

            @Override
            public boolean available(TileRef tile) {
                return false;
            }
        };
        assertFalse(resolver.resolve(hit, unavailable, out));
        assertFalse(out.found());
        assertNull(out.tile());
        assertEquals(-1, out.slot());
    }

    private static CtmResolver.RuleProbe zeroProbe() {
        return new CtmResolver.RuleProbe() {
            @Override
            public int neighbourhood(ScannedCtmRule rule) {
                return 0;
            }

            @Override
            public boolean eligible(ScannedCtmRule rule) {
                return true;
            }

            @Override
            public boolean available(TileRef tile) {
                return true;
            }
        };
    }

    private static ScannedCtmRule onlyRule(String properties) throws IOException {
        var files = Map.of("rule.properties", properties);
        return index(files).ctmRules().get(0);
    }

    @Test
    void propertyRestrictionsReusePrecomputedNamesInFirstOccurrenceOrder() throws IOException {
        ScannedCtmRule rule = onlyRule(
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:wool:color=white,red:half=bottom\n");
        List<String> queried = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        java.util.function.Function<String, String> whiteBottom = property -> {
            queried.add(property);
            seen.add(property);
            return "color".equals(property) ? "white" : "bottom";
        };
        assertTrue(rule.blockPropertiesMatch("minecraft:wool", whiteBottom));
        assertEquals(List.of("color", "half"), queried);
        String firstColor = seen.get(0);
        String firstHalf = seen.get(1);
        queried.clear();
        seen.clear();
        assertTrue(rule.blockPropertiesMatch("minecraft:wool", whiteBottom));
        assertEquals(List.of("color", "half"), queried);
        assertSame(firstColor, seen.get(0), "property names are parsed once per rule");
        assertSame(firstHalf, seen.get(1), "property names are parsed once per rule");
        queried.clear();
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", property -> {
            queried.add(property);
            return "blue";
        }));
        assertEquals(List.of("color"), queried, "a failed property short-circuits later lookups");
    }

    @Test
    void duplicateAndMalformedPropertyEntriesKeepTheirRulings() throws IOException {
        ScannedCtmRule repeated = onlyRule("method=fixed\ntiles=0\n"
                + "matchBlocks=minecraft:wool:color=white,red:color=white,blue\n");
        assertTrue(repeated.blockPropertiesMatch("minecraft:wool", p -> "white"));
        assertFalse(repeated.blockPropertiesMatch("minecraft:wool", p -> "red"));
        assertFalse(repeated.blockPropertiesMatch("minecraft:wool", p -> "blue"));
        ScannedCtmRule malformed = onlyRule(
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:wool:color=white,\n");
        assertFalse(malformed.blockPropertiesMatch("minecraft:wool", p -> "white"));
        assertTrue(malformed.blockPropertiesMatch("minecraft:stone", p -> null));
    }

    @Test
    void metadataMatchesUsesPrimitiveTableAndKeepsListSemantics() throws IOException {
        ScannedCtmRule restricted = onlyRule(
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:stone\nmetadata=1 200\n");
        assertTrue(restricted.metadataMatches(1));
        assertTrue(restricted.metadataMatches(200));
        assertFalse(restricted.metadataMatches(2));
        ScannedCtmRule unrestricted = onlyRule(
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:stone\n");
        assertTrue(unrestricted.metadataMatches(1));
        assertTrue(unrestricted.metadataMatches(200));
        assertTrue(unrestricted.metadataMatches(Integer.MIN_VALUE));
    }
}

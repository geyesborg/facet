package org.soutalab.facet.core.mcpatcher;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A face is named by few of a pack's rules, so the resolver looks up which ones by tile and block
 * name instead of testing every rule per face. The winner must stay the one a walk over all rules
 * in precedence order finds: tile-matched rules first, then block-matched ones.
 */
class CtmResolverRuleLookupContractTest {

    private static final String[] NAMES = {"stone", "dirt", "glass", "log", "sand"};

    private static McPatcherPackIndex index(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((name, text) -> pack.put("assets/minecraft/mcpatcher/ctm/" + name,
                text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack)).index();
    }

    private static CtmResolver.FaceQuery query(String tile, String block, String face, int y) {
        return new CtmResolver.FaceQuery(tile, block, face, null, y, 0, 3, y, 5, 2, 0L, 0, 0);
    }

    /** Every rule in precedence order, as the walk without a lookup visits them. */
    private static List<ScannedCtmRule> walk(List<ScannedCtmRule> ordered, CtmResolver.FaceQuery q) {
        var visited = new ArrayList<ScannedCtmRule>();
        ordered.stream().filter(rule -> rule.matchesTile(q.tileName())).forEach(visited::add);
        ordered.stream().filter(rule -> !rule.matchesTile(q.tileName()) && rule.matchesBlock(q.blockName()))
                .forEach(visited::add);
        visited.removeIf(rule -> !CtmResolver.faceMatches(rule.rule(), q.faceName())
                || !rule.rule().heightMatches(q.blockY()));
        return visited;
    }

    @Test
    void theSameRulesAreVisitedInTheSameOrderAsAWalkOverAllOfThem() throws IOException {
        var random = new Random(1226L);
        var files = new HashMap<String, String>();
        for (int i = 0; i < 120; i++) {
            StringBuilder text = new StringBuilder("method=fixed\ntiles=t" + i + "\n");
            String name = NAMES[random.nextInt(NAMES.length)];
            switch (random.nextInt(3)) {
                case 0 -> text.append("matchTiles=").append(name).append('\n');
                case 1 -> text.append("matchBlocks=").append(name).append('\n');
                default -> text.append("matchTiles=").append(name).append("\nmatchBlocks=")
                        .append(NAMES[random.nextInt(NAMES.length)]).append('\n');
            }
            if (random.nextBoolean()) {
                text.append("weight=").append(random.nextInt(4)).append('\n');
            }
            if (random.nextInt(3) == 0) {
                text.append("faces=").append(random.nextBoolean() ? "sides" : "top").append('\n');
            }
            if (random.nextInt(4) == 0) {
                text.append("minHeight=60\n");
            }
            files.put("r" + i + ".properties", text.toString());
        }
        McPatcherPackIndex index = index(files);
        assertEquals(120, index.ctmRules().size());
        var ordered = index.ctmRules().stream()
                .sorted(Comparator.comparingInt((ScannedCtmRule rule) -> rule.rule().weight()).reversed()
                        .thenComparing(rule -> rule.rule().sourceName()))
                .toList();
        CtmResolver resolver = new CtmResolver(index);
        var tiles = new ArrayList<String>(List.of("minecraft:blocks/unknown"));
        var blocks = new ArrayList<String>(List.of("minecraft:unknown"));
        for (String name : NAMES) {
            tiles.add("minecraft:blocks/" + name);
            blocks.add("minecraft:" + name);
        }
        tiles.add(null);
        blocks.add(null);
        int nonEmpty = 0;
        for (int round = 0; round < 2; round++) {
            for (String tile : tiles) {
                for (String block : blocks) {
                    for (String face : new String[] {"north", "up"}) {
                        for (int y : new int[] {10, 70}) {
                            CtmResolver.FaceQuery q = query(tile, block, face, y);
                            var expected = walk(ordered, q);
                            var visited = new ArrayList<ScannedCtmRule>();
                            // Refusing every rule makes the resolver visit all that name the face.
                            assertTrue(resolver.resolve(q, rule -> 0, rule -> {
                                visited.add(rule);
                                return false;
                            }, ref -> true).isEmpty());
                            assertEquals(expected, visited, tile + " " + block + " " + face + " " + y);
                            assertEquals(expected.isEmpty() ? null : expected.get(0),
                                    resolver.resolve(q).map(CtmResolver.Resolved::scanned).orElse(null));
                            nonEmpty += expected.isEmpty() ? 0 : 1;
                        }
                    }
                }
            }
        }
        assertTrue(nonEmpty > 100, "the generated pack must name most faces, named " + nonEmpty);
    }

    @Test
    void aFaceNoRuleNamesDoesNotTestEveryRuleAgain() throws IOException {
        var files = new HashMap<String, String>();
        IntStream.range(0, 400).forEach(i -> files.put("block" + i + ".properties",
                "method=fixed\ntiles=t" + i + "\n" + (i % 2 == 0 ? "matchTiles=a" + i : "matchBlocks=b" + i) + "\n"));
        CtmResolver resolver = new CtmResolver(index(files));
        CtmResolver.FaceQuery q = query("minecraft:blocks/stone", "minecraft:stone", "north", 64);
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long self = Thread.currentThread().threadId();
        assertTrue(resolver.resolve(q).isEmpty());
        long before = threads.getThreadAllocatedBytes(self);
        for (int i = 0; i < 1000; i++) {
            assertTrue(resolver.resolve(q).isEmpty());
        }
        long allocated = threads.getThreadAllocatedBytes(self) - before;
        // One iterator per rule and pass would be about 25 MB here.
        assertTrue(allocated < 2_000_000L, "1000 faces allocated " + allocated + " bytes");
    }
}

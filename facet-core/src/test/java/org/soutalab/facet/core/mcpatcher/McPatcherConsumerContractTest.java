package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the MCPatcher consumer seat (q-facet-v041-0043): the MP-11 pack
 * scanner (enumeration, mcpatcher-over-optifine shadowing, tile
 * expansion) and the MP-2 CTM consumer (47-tile judgement, method
 * selection, rule precedence, atlas UV rewrite). Pure layer — no live
 * atlas, no mesher; those halves consume this seat.
 */
class McPatcherConsumerContractTest {

    private static byte[] text(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, byte[]> samplePack() {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/mcpatcher/ctm/glass.properties", text(
                "method=ctm\ntiles=0-46\nmatchTiles=glass\nfaces=all\n"));
        pack.put("assets/minecraft/optifine/ctm/glass.properties", text(
                "method=fixed\ntiles=99\nmatchTiles=glass\n"));
        pack.put("assets/minecraft/optifine/ctm/block_sand.properties", text(
                "method=horizontal\ntiles=left mid right both\n"));
        pack.put("assets/minecraft/optifine/cit/sword.properties", text(
                "type=item\nitems=minecraft:diamond_sword\ndamage=100-\n"));
        pack.put("assets/minecraft/optifine/ctm/readme.txt", text("not a rule"));
        pack.put("pack.mcmeta", text("{}"));
        return pack;
    }

    @Test
    void optifineMethodAndTemplateSlots() {
        assertEquals(CtmRule.Method.HORIZONTAL_VERTICAL, CtmRule.Method.parse("vertical+horizontal"));
        assertEquals(1, CtmNeighbourhood.tileIndex47(CtmNeighbourhood.E));
        assertEquals(3, CtmNeighbourhood.tileIndex47(CtmNeighbourhood.W));
        assertEquals(46, CtmNeighbourhood.tileIndex47(0x55));
        assertEquals(0, CtmNeighbourhood.compactTile(1, 0));
        assertEquals(3, CtmNeighbourhood.compactTile(1, 1));
        assertEquals(2, CtmNeighbourhood.compactTile(12, 2));
        assertEquals(4, CtmNeighbourhood.compactTile(46, 3));
    }

    @Test
    void scannerEnumeratesRulesAndMcpatcherShadowsOptifine() throws IOException {
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(samplePack()));
        McPatcherPackIndex idx = r.index();
        assertEquals(2, idx.ctmRules().size(), "glass (mcpatcher) + sand (optifine)");
        assertEquals(1, idx.citRules().size());
        assertEquals("assets/minecraft/mcpatcher/ctm/glass.properties",
                idx.ctmRules().get(0).propertiesPath(), "alphabetical order, mcpatcher copy wins");
        assertEquals(CtmRule.Method.CTM, idx.ctmRules().get(0).rule().method(),
                "the optifine fixed/99 twin must not be scanned");
        assertEquals(47, idx.ctmRules().get(0).tiles().size(), "tiles=0-46 expands to 47 slots");
        assertEquals("assets/minecraft/mcpatcher/ctm/0.png",
                idx.ctmRules().get(0).tiles().get(0).path(),
                "tiles resolve beside the properties file itself");
        assertEquals("assets/minecraft/mcpatcher/ctm/46.png",
                idx.ctmRules().get(0).tiles().get(46).path());
        assertTrue(r.skipped().isEmpty());
    }

    @Test
    void scannerInfersMatchBlocksFromBlockFileName() throws IOException {
        McPatcherPackIndex idx = McPatcherPackScanner.scan(PackResourceSource.ofMap(samplePack())).index();
        ScannedCtmRule sand = idx.ctmRules().get(1);
        assertEquals(List.of("sand"), sand.effectiveMatchBlocks(), "block_sand.properties ⇒ matchBlocks=sand");
        assertTrue(sand.matchesBlock("minecraft:sand"));
        assertEquals("assets/minecraft/optifine/ctm/left.png", sand.tiles().get(0).path(),
                "named tiles resolve beside the properties file");
    }

    @Test
    void tileRefExpansionHandlesNamesRangesSkipDefaultAndPaths() {
        List<TileRef> refs = TileRef.expand(
                List.of("0-2", "hero", "hero2.png", "<skip>", "<default>", "sub/dir/tile.png"),
                "assets/minecraft/optifine/ctm/x", "assets/minecraft");
        assertEquals(8, refs.size());
        assertEquals("assets/minecraft/optifine/ctm/x/0.png", refs.get(0).path());
        assertEquals("assets/minecraft/optifine/ctm/x/2.png", refs.get(2).path());
        assertEquals("assets/minecraft/optifine/ctm/x/hero.png", refs.get(3).path());
        assertEquals("assets/minecraft/optifine/ctm/x/hero2.png", refs.get(4).path());
        assertEquals(TileRef.Kind.SKIP, refs.get(5).kind());
        assertEquals(TileRef.Kind.DEFAULT, refs.get(6).kind());
        assertEquals("assets/minecraft/sub/dir/tile.png", refs.get(7).path(),
                "path tokens are relative to the namespace root");
    }

    @Test
    void tileRefExpansionMirrorsTileRangeForNullAndHugeRanges() {
        // TileRange (the grammar seat) treats <null>/null as skip slots and
        // caps a numeric range's span at 65536, collapsing a wider range to
        // one skip. TileRef is the consumer expansion of the same tokens, so
        // it must agree slot for slot: <null> is not a sprite file, and a
        // huge range must not expand without bound during pack scan.
        List<TileRef> refs = TileRef.expand(
                List.of("0", "<null>", "null", "0-200000", "1-3"),
                "assets/minecraft/optifine/ctm/x", "assets/minecraft");
        assertEquals(7, refs.size());
        assertEquals(TileRef.Kind.SKIP, refs.get(1).kind(), "<null> keeps its slot as a skip");
        assertEquals(TileRef.Kind.SKIP, refs.get(2).kind(), "null keeps its slot as a skip");
        assertEquals(TileRef.Kind.SKIP, refs.get(3).kind(), "huge range collapses to one skip slot");
        assertEquals("assets/minecraft/optifine/ctm/x/3.png", refs.get(6).path(),
                "slots after the collapsed range stay aligned");
    }

    @Test
    void directoryAndZipSourcesScanTheSamePack() throws IOException {
        Map<String, byte[]> pack = samplePack();
        Path dir = Files.createTempDirectory("ctm-pack-dir");
        Path zipPath = Files.createTempFile("ctm-pack", ".zip");
        try {
            for (Map.Entry<String, byte[]> e : pack.entrySet()) {
                Path p = dir.resolve(e.getKey());
                Files.createDirectories(p.getParent());
                Files.write(p, e.getValue());
            }
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipPath))) {
                for (Map.Entry<String, byte[]> e : pack.entrySet()) {
                    zos.putNextEntry(new ZipEntry(e.getKey()));
                    zos.write(e.getValue());
                    zos.closeEntry();
                }
            }
            List<String> fromDir = McPatcherPackScanner.scan(PackResourceSource.ofDirectory(dir))
                    .index().scannedProperties();
            List<String> fromZip = McPatcherPackScanner.scan(PackResourceSource.ofZip(zipPath))
                    .index().scannedProperties();
            assertEquals(3, fromDir.size());
            assertEquals(fromDir, fromZip);
        } finally {
            Files.deleteIfExists(zipPath);
        }
    }

    @Test
    void fortySevenTilesCollapseAllMasksToExactly47() {
        boolean[] seen = new boolean[47];
        for (int mask = 0; mask < 256; mask++) {
            int idx = CtmNeighbourhood.tileIndex47(mask);
            assertTrue(idx >= 0 && idx < 47, "mask " + mask + " → " + idx);
            seen[idx] = true;
        }
        for (int i = 0; i < 47; i++) {
            assertTrue(seen[i], "tile " + i + " is reachable");
        }
        assertEquals(47, CtmNeighbourhood.distinctTiles());
        assertEquals(0, CtmNeighbourhood.tileIndex47(0), "isolated face is tile 0");
        assertEquals(26, CtmNeighbourhood.tileIndex47(0xFF), "fully surrounded face is tile 46");
    }

    @Test
    void diagonalCountsOnlyWhenBothAdjacentEdgesConnect() {
        int nPlusE = CtmNeighbourhood.N | CtmNeighbourhood.E;
        assertTrue(CtmNeighbourhood.tileIndex47(nPlusE)
                        != CtmNeighbourhood.tileIndex47(nPlusE | CtmNeighbourhood.NE),
                "with N+E present the NE corner is real information: different tile");
        assertEquals(CtmNeighbourhood.tileIndex47(CtmNeighbourhood.N),
                CtmNeighbourhood.tileIndex47(CtmNeighbourhood.N | CtmNeighbourhood.NE),
                "without E the NE corner is unsupported and reduced away");
        assertEquals(0, CtmNeighbourhood.tileIndex47(CtmNeighbourhood.NE),
                "a lone diagonal connects nothing");
        assertEquals(CtmNeighbourhood.reduce(CtmNeighbourhood.N | CtmNeighbourhood.NE),
                CtmNeighbourhood.N, "unsupported corner is cleared by reduce");
    }

    @Test
    void selectorCoversTheSmallMethods() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/mcpatcher/ctm/h.properties", text(
                "method=horizontal\ntiles=0-3\nmatchBlocks=stone\n"));
        pack.put("assets/minecraft/mcpatcher/ctm/v.properties", text(
                "method=vertical\ntiles=0-3\nmatchBlocks=dirt\n"));
        pack.put("assets/minecraft/mcpatcher/ctm/r.properties", text(
                "method=repeat\nwidth=2\nheight=3\ntiles=0-5\nmatchBlocks=gravel\n"));
        McPatcherPackIndex idx = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack)).index();
        // Alphabetical path order: h.properties, r.properties, v.properties.
        ScannedCtmRule h = idx.ctmRules().get(0);
        ScannedCtmRule rep = idx.ctmRules().get(1);
        ScannedCtmRule v = idx.ctmRules().get(2);
        assertEquals(3, CtmTileSelector.select(h, 0, 0, 0, 0, 0, 0L, 0, 0));
        assertEquals(2, CtmTileSelector.select(h, CtmNeighbourhood.W, 0, 0, 0, 0, 0L, 0, 0));
        assertEquals(0, CtmTileSelector.select(h, CtmNeighbourhood.E, 0, 0, 0, 0, 0L, 0, 0));
        assertEquals(1, CtmTileSelector.select(h, CtmNeighbourhood.W | CtmNeighbourhood.E, 0, 0, 0, 0, 0L, 0, 0));
        assertEquals(0, CtmTileSelector.select(v, CtmNeighbourhood.N, 0, 0, 0, 0, 0L, 0, 0));
        assertEquals(1, CtmTileSelector.select(v, CtmNeighbourhood.N | CtmNeighbourhood.S, 0, 0, 0, 0, 0L, 0, 0));
        assertEquals(5, CtmTileSelector.select(rep, 0, 0, 0, 0, 0, 0L, 3, 2),
                "repeat slot = (u mod 2) + 2 * (v mod 3) = 1 + 4");
        assertEquals(CtmTileSelector.NO_TILE, CtmTileSelector.select(
                new ScannedCtmRule(
                        CtmRule.parse(McPatcherProperties.parse("method=overlay\ntiles=0\n"), "o"),
                        List.of(TileRef.sprite("x.png")), 1, 1, List.of(), "o"),
                0, 0, 0, 0, 0, 0L, 0, 0), "overlay is a separate seat, never faked here");
    }

    @Test
    void resolverPrecedenceSkipFallthroughAndFilters() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/mcpatcher/ctm/a_skip.properties", text(
                "method=fixed\ntiles=<skip>\nmatchTiles=glass\n"));
        pack.put("assets/minecraft/mcpatcher/ctm/b_glass.properties", text(
                "method=fixed\ntiles=hero\nmatchTiles=glass\n"));
        pack.put("assets/minecraft/mcpatcher/ctm/c_block.properties", text(
                "method=fixed\ntiles=blockhero\nmatchBlocks=glass\n"));
        pack.put("assets/minecraft/mcpatcher/ctm/d_toponly.properties", text(
                "method=fixed\ntiles=tophero\nmatchBlocks=glass\nfaces=top\n"));
        CtmResolver resolver = new CtmResolver(
                McPatcherPackScanner.scan(PackResourceSource.ofMap(pack)).index());

        CtmResolver.FaceQuery side = new CtmResolver.FaceQuery(
                "glass", "glass", "north", null, 64, 0, 0, 64, 0, 2, 0L, 0, 0);
        Optional<CtmResolver.Resolved> r = resolver.resolve(side);
        assertTrue(r.isPresent());
        assertEquals("hero.png", baseName(r.get().tile().path()),
                "the <skip> rule falls through; the tile-matched rule beats the block-matched one");

        CtmResolver.FaceQuery top = new CtmResolver.FaceQuery(
                null, "glass", "top", null, 64, 0, 0, 64, 0, 1, 0L, 0, 0);
        r = resolver.resolve(top);
        assertTrue(r.isPresent());
        assertEquals("blockhero.png", baseName(r.get().tile().path()),
                "block-matched rules run in file order: c_block before d_toponly");

        CtmResolver.FaceQuery nothing = new CtmResolver.FaceQuery(
                null, "obsidian", "north", null, 64, 0, 0, 64, 0, 2, 0L, 0, 0);
        assertFalse(resolver.resolve(nothing).isPresent());
    }

    @Test
    void resolverHonoursBiomeInversionAndHeight() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/mcpatcher/ctm/a.properties", text(
                "method=fixed\ntiles=x\nmatchBlocks=stone\nbiomes=!desert\nminHeight=10\nmaxHeight=20\n"));
        CtmResolver resolver = new CtmResolver(
                McPatcherPackScanner.scan(PackResourceSource.ofMap(pack)).index());
        assertTrue(resolver.resolve(new CtmResolver.FaceQuery(
                null, "stone", "north", "plains", 15, 0, 0, 15, 0, 2, 0L, 0, 0)).isPresent());
        assertFalse(resolver.resolve(new CtmResolver.FaceQuery(
                null, "stone", "north", "desert", 15, 0, 0, 15, 0, 2, 0L, 0, 0)).isPresent(),
                "inverted biome list excludes desert");
        assertFalse(resolver.resolve(new CtmResolver.FaceQuery(
                null, "stone", "north", "plains", 21, 0, 0, 21, 0, 2, 0L, 0, 0)).isPresent(),
                "height window excludes y=21");
    }

    @Test
    void uvRewriteCarriesLocalAndRemapsSubRects() {
        int[] local = {GeneralQuad.packUv(0.25f, 0.5f), GeneralQuad.packUv(0.25f, 1.0f),
                GeneralQuad.packUv(0.75f, 1.0f), GeneralQuad.packUv(0.75f, 0.5f)};
        int[] carried = CtmFaceUvRewriter.carryLocal(local);
        assertEquals(local[0], carried[0], "sprite-local words carry verbatim");
        assertEquals(local[3], carried[3]);
        assertFalse(carried == local, "carry returns a copy");

        // Sheet space: source occupies the left half, target the right
        // half's top quarter. A corner at the source's local (0.5, 0.5)
        // (sheet (0.25, 0.5)) must land at the target's local (0.5, 0.5)
        // (sheet (0.75, 0.25)).
        SpriteRect source = new SpriteRect(0.0f, 0.0f, 0.5f, 1.0f);
        SpriteRect target = new SpriteRect(0.5f, 0.0f, 1.0f, 0.5f);
        int[] in = {GeneralQuad.packUv(0.25f, 0.5f), GeneralQuad.packUv(0.0f, 0.0f),
                GeneralQuad.packUv(0.5f, 1.0f), GeneralQuad.packUv(0.5f, 0.0f)};
        int[] out = CtmFaceUvRewriter.remapBetweenSubRects(in, source, target);
        assertEquals(GeneralQuad.packUv(0.75f, 0.25f), out[0]);
        assertEquals(GeneralQuad.packUv(0.5f, 0.0f), out[1], "source origin maps to target origin");
        assertEquals(GeneralQuad.packUv(1.0f, 0.5f), out[2], "source far corner maps to target far corner");
    }

    private static String baseName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }
}

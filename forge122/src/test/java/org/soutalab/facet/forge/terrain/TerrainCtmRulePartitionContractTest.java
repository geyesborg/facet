package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.McPatcherPackScanner;
import org.soutalab.facet.core.mcpatcher.ModCtmTexture;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * The constructor's rule partition: cutout overlays draw as the second
 * quad, plain rules replace, a non-cutout (tinted) overlay goes to
 * neither resolver, and {@code usesBiomes} reads every rule, overlays
 * included. Tile slot {@code n} of the {@code k}-th scanned rule is
 * texture {@code 100 + 10k + n}, so which resolver a rule landed in is
 * visible from the tile that wins.
 */
class TerrainCtmRulePartitionContractTest {
    private static final int WOOL = 1;
    private static final int SPRITE = 7;
    private static final int SOUTH = 3;
    private static final int MIDDLE = WorldSectionSnapshot.index(6, 6, 6);

    private static TerrainCtm pack(Map<String, String> properties) throws IOException {
        return pack(properties, Map.of());
    }

    private static TerrainCtm pack(Map<String, String> properties,
                                   Map<Integer, TerrainCtm.ModTexture> mods) throws IOException {
        var files = new HashMap<String, byte[]>();
        properties.forEach((name, body) -> files.put(
                "assets/minecraft/mcpatcher/ctm/" + name, body.getBytes(StandardCharsets.UTF_8)));
        McPatcherPackIndex index = McPatcherPackScanner.scan(PackResourceSource.ofMap(files)).index();
        var tiles = new HashMap<TileRef, TerrainCtm.Tile>();
        for (int k = 0; k < index.ctmRules().size(); k++) {
            var rule = index.ctmRules().get(k);
            for (int slot = 0; slot < rule.tiles().size(); slot++) {
                tiles.putIfAbsent(rule.tiles().get(slot), new TerrainCtm.Tile(100 + 10 * k + slot, slot));
            }
        }
        return new TerrainCtm(index,
                i -> "minecraft:blocks/wool_colored_white",
                i -> "minecraft:wool",
                i -> 0, i -> null, tiles, mods, Map.of(),
                ref -> null, TerrainCtm.ModSettings.DEFAULT);
    }

    private static WorldSectionSnapshot woolRow() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        snap.states()[WorldSectionSnapshot.index(5, 6, 6)] = WOOL;
        snap.states()[MIDDLE] = WOOL;
        snap.states()[WorldSectionSnapshot.index(7, 6, 6)] = WOOL;
        return snap;
    }

    @Test
    void cutoutOverlayAndPlainRulePartitionAndTintedOverlayGoesToNeither() throws IOException {
        // Alphabetical scan order: a_tinted (100), b_plain (110), c_overlay (120).
        // The tinted overlay sorts first, so if it leaked into either
        // resolver it would win that route and show texture 100.
        TerrainCtm ctm = pack(Map.of(
                "a_tinted.properties", "method=overlay_fixed\ntiles=0\nmatchBlocks=wool\ntintIndex=0\n",
                "b_plain.properties", "method=fixed\ntiles=1\nmatchBlocks=wool\n",
                "c_overlay.properties", "method=overlay_fixed\ntiles=2\nmatchBlocks=wool\n"));
        var snap = woolRow();
        assertEquals(new TerrainCtm.Tile(110, 0), ctm.replacement(snap, new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        assertEquals(new TerrainCtm.Tile(120, 0), ctm.overlay(snap, new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        assertFalse(ctm.usesBiomes);
        assertFalse(ctm.hasPillars);
    }

    @Test
    void biomeRestrictionOnAnOverlayRuleStillCounts() throws IOException {
        TerrainCtm ctm = pack(Map.of(
                "a_overlay.properties", "method=overlay_fixed\ntiles=0\nmatchBlocks=wool\nbiomes=plains\n"));
        assertTrue(ctm.usesBiomes);
        assertNull(ctm.replacement(woolRow(), new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
    }

    @Test
    void tintedOverlayAloneDrawsOnNeitherRoute() throws IOException {
        TerrainCtm ctm = pack(Map.of(
                "a_tinted.properties", "method=overlay_fixed\ntiles=0\nmatchBlocks=wool\ntintIndex=0\n"));
        var snap = woolRow();
        assertNull(ctm.replacement(snap, new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        assertNull(ctm.overlay(snap, new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        assertFalse(ctm.usesBiomes);
    }

    @Test
    void emptyPackHasNoBiomesPillarsOrTiles() throws IOException {
        TerrainCtm ctm = pack(Map.of());
        var snap = woolRow();
        assertNull(ctm.replacement(snap, new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        assertNull(ctm.overlay(snap, new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        assertFalse(ctm.usesBiomes);
        assertFalse(ctm.hasPillars);
    }

    @Test
    void pillarModTextureIsReportedAndOtherTypesAreNot() throws IOException {
        var ref = TileRef.sprite("assets/facet/ctm_mod/mod9/0.png");
        var pillar = new ModCtmTexture(ModCtmTexture.Type.PILLAR,
                "minecraft:blocks/wool_colored_white", 1, 1, List.of(ref));
        var pattern = new ModCtmTexture(ModCtmTexture.Type.PATTERN,
                "minecraft:blocks/wool_colored_white", 1, 1, List.of(ref));
        assertTrue(pack(Map.of(), Map.of(SPRITE,
                new TerrainCtm.ModTexture(pillar, List.of(ref), null, null))).hasPillars);
        assertFalse(pack(Map.of(), Map.of(SPRITE,
                new TerrainCtm.ModTexture(pattern, List.of(ref), null, null))).hasPillars);
    }

    /** Full opaque cubes everywhere but air (state 0). */
    private static final class FakeBlockData implements BlockFaceData {
        @Override public boolean isAir(int state) { return state == 0; }
        @Override public boolean isFullCube(int state) { return state != 0; }
        @Override public boolean occludes(int state, int dir) { return state != 0; }
        @Override public boolean cullsSameState(int state) { return false; }
        @Override public int sameBlockCullGroup(int state) { return 0; }
        @Override public int liquidMaterialGroup(int state) { return 0; }
        @Override public int layer(int state) { return 0; }
        @Override public int faceTexture(int state, int dir) { return 0; }
        @Override public int faceCell(int state, int dir) { return 0; }
        @Override public void spriteRect(int textureIndex, float[] out) {
            out[0] = 0; out[1] = 0; out[2] = 1; out[3] = 1;
        }
        @Override public int faceTintIndex(int state, int dir) { return -1; }
        @Override public boolean faceEscapesToGeneral(int state, int dir) { return false; }
        @Override public boolean isLeaves(int state) { return false; }
        @Override public boolean isLiquid(int state) { return false; }
        @Override public boolean isSideSolid(int state, int dir) { return state != 0; }
        @Override public boolean noGreedyWhenPack(int state) { return false; }
        @Override public short mcEntityId(int state) { return 0; }
        @Override public int lightValue(int state) { return 0; }
        @Override public float aoLightValue(int state) { return 1.0f; }
        @Override public boolean isTranslucent(int state) { return false; }
        @Override public int generalQuadCount(int state) { return 0; }
        @Override public void readGeneralQuad(int state, int quadIndex, ModelQuadView out) { }
    }
}

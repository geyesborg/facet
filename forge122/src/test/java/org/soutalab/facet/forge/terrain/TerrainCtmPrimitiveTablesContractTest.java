package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.ModCtmTexture;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * Contract tests for TerrainCtm's sprite-index tables (perf seat 82 under
 * #1822): the CTM-mod and emissive tables are probed per face with sprite
 * indices past the Integer cache, so they are keyed primitively instead of
 * boxing the index on every probe. The copy keeps Map.copyOf's contract -
 * a snapshot the producer cannot move afterwards, null keys and values
 * refused - and every answer stays what the boxed copy gave.
 */
class TerrainCtmPrimitiveTablesContractTest {
    private static final int PILLAR_SPRITE = 40_001;
    private static final int EMISSIVE_TEXTURE = 40_002;

    private static TerrainCtm.ModTexture pillar(List<TileRef> tiles) {
        var texture = new ModCtmTexture(ModCtmTexture.Type.PILLAR,
                "chisel:blocks/marblepillar/wideplain-top", 1, 1, tiles);
        return new TerrainCtm.ModTexture(texture, tiles, null, null);
    }

    private static TerrainCtm ctm(Map<Integer, TerrainCtm.ModTexture> mods,
                                  Map<Integer, TerrainCtm.Tile> emissive,
                                  List<TileRef> prepared) {
        return new TerrainCtm(new McPatcherPackIndex(List.of(), List.of(), List.of()),
                i -> null, i -> "minecraft:stone", i -> 0, i -> null, Map.of(), mods, Map.of(),
                ref -> {
                    prepared.add(ref);
                    return null;
                },
                TerrainCtm.ModSettings.DEFAULT, TerrainCtm.StateProperties.NONE, emissive);
    }

    @Test
    void spriteIndexTablesArePrimitive() throws Exception {
        assertEquals(Int2ObjectOpenHashMap.class,
                TerrainCtm.class.getDeclaredField("mods").getType());
        assertEquals(Int2ObjectOpenHashMap.class,
                TerrainCtm.class.getDeclaredField("emissive").getType());
    }

    @Test
    void answersMatchTheBoxedCopy() {
        var tiles = List.of(TileRef.sprite("assets/facet/ctm_mod/pillar/0.png"),
                TileRef.sprite("assets/facet/ctm_mod/pillar/1.png"));
        var glow = new TerrainCtm.Tile(EMISSIVE_TEXTURE + 1, -1);
        var prepared = new ArrayList<TileRef>();
        var ctm = ctm(Map.of(PILLAR_SPRITE, pillar(tiles)),
                Map.of(EMISSIVE_TEXTURE, glow, -7, new TerrainCtm.Tile(3, 0)), prepared);

        assertTrue(ctm.isPillarSprite(PILLAR_SPRITE));
        assertFalse(ctm.isPillarSprite(PILLAR_SPRITE + 1));
        assertFalse(ctm.isPillarSprite(-1));
        assertTrue(ctm.hasPillars);
        assertTrue(ctm.hasEmissive());
        assertEquals(glow, ctm.emissiveFor(EMISSIVE_TEXTURE));
        assertEquals(new TerrainCtm.Tile(3, 0), ctm.emissiveFor(-7));
        assertNull(ctm.emissiveFor(PILLAR_SPRITE));
        assertNull(ctm.emissiveFor(Integer.MAX_VALUE));

        ctm.prepareModTiles(PILLAR_SPRITE);
        assertEquals(tiles, prepared);
        ctm.prepareModTiles(PILLAR_SPRITE + 1);
        assertEquals(tiles, prepared);
    }

    @Test
    void producerMutationDoesNotMoveTheSnapshot() {
        var mods = new HashMap<Integer, TerrainCtm.ModTexture>();
        mods.put(PILLAR_SPRITE, pillar(List.of()));
        var emissive = new HashMap<Integer, TerrainCtm.Tile>();
        emissive.put(EMISSIVE_TEXTURE, new TerrainCtm.Tile(9, 0));
        var ctm = ctm(mods, emissive, new ArrayList<>());

        mods.clear();
        emissive.clear();
        mods.put(EMISSIVE_TEXTURE, pillar(List.of()));

        assertTrue(ctm.isPillarSprite(PILLAR_SPRITE));
        assertFalse(ctm.isPillarSprite(EMISSIVE_TEXTURE));
        assertEquals(new TerrainCtm.Tile(9, 0), ctm.emissiveFor(EMISSIVE_TEXTURE));
    }

    @Test
    void emptyTablesAnswerEmptyAndNullsAreRefused() {
        var ctm = ctm(Map.of(), Map.of(), new ArrayList<>());
        assertFalse(ctm.hasPillars);
        assertFalse(ctm.hasEmissive());
        assertFalse(ctm.isPillarSprite(PILLAR_SPRITE));
        assertNull(ctm.emissiveFor(EMISSIVE_TEXTURE));

        var nullKey = new HashMap<Integer, TerrainCtm.Tile>();
        nullKey.put(null, new TerrainCtm.Tile(1, 0));
        assertThrows(NullPointerException.class,
                () -> ctm(Map.of(), nullKey, new ArrayList<>()));
        var nullValue = new HashMap<Integer, TerrainCtm.ModTexture>();
        nullValue.put(PILLAR_SPRITE, null);
        assertThrows(NullPointerException.class,
                () -> ctm(nullValue, Map.of(), new ArrayList<>()));
    }
}

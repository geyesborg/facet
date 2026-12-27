package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.CtmNeighbourhood;
import org.soutalab.facet.core.mcpatcher.CtmResolver;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.ModCtmTexture;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * Perf seat 130 under #1822: {@link TerrainCtm}'s {@code connect_to} answer
 * cache is probed get-first on both levels, so a recorded (list, neighbour
 * state) answer - true or false - is served without either
 * {@code computeIfAbsent} call, and only an unrecorded pair computes (still
 * atomically). The pin counts neighbour-state block-name lookups, which
 * {@code matchesConnectTo} makes exactly once per computation: a repeat ask
 * for a recorded pair must add none, a new neighbour state exactly one.
 * Behaviour-identical before and after; runs the production
 * {@link TerrainCtm#replacement} on the south face of the middle block of a
 * row of three, like {@code TerrainCtmModJoinsContractTest}.
 */
class TerrainCtmConnectToProbeContractTest {
    private static final int FACTORY = 1;
    private static final int STONE = 2;
    /** Another state of the same block as {@link #FACTORY}: variation 1. */
    private static final int FACTORY_OTHER = 3;
    private static final int DOOR = 4;
    private static final int SPRITE = 7;
    private static final int SOUTH = 3;
    /** South face bits of {@link TerrainCtm}'s neighbour mask: the east and west neighbours. */
    private static final int EAST = 1 << 2;
    private static final int WEST = 1 << 6;
    private static final int MIDDLE = WorldSectionSnapshot.index(6, 6, 6);

    /** Block-name lookups for states other than the centre {@link #FACTORY}. */
    private final int[] neighbourNameCalls = {0};

    private TerrainCtm ctm(ModCtmTexture.Joins joins) {
        return ctm(Map.of(SPRITE, joins));
    }

    private TerrainCtm ctm(Map<Integer, ModCtmTexture.Joins> joinsBySprite) {
        var tiles = new HashMap<TileRef, TerrainCtm.Tile>();
        var composed = new ArrayList<TileRef>();
        for (int slot = 0; slot < CtmNeighbourhood.distinctTiles(); slot++) {
            var ref = TileRef.sprite("assets/facet/ctm_generated/mod0/" + slot + ".png");
            composed.add(ref);
            tiles.put(ref, new TerrainCtm.Tile(100 + slot, slot));
        }
        var mods = new HashMap<Integer, TerrainCtm.ModTexture>();
        joinsBySprite.forEach((sprite, joins) -> {
            var joined = new ModCtmTexture(ModCtmTexture.Type.CTM, "twilightforest:blocks/castle_rune",
                    1, 1, List.of(), joins);
            mods.put(sprite, new TerrainCtm.ModTexture(joined, composed,
                    new CtmResolver(new McPatcherPackIndex(List.of(joined.rule(composed)), List.of(), List.of())),
                    new CtmResolver(new McPatcherPackIndex(List.of(joined.rule(composed, true)),
                            List.of(), List.of()))));
        });
        var settings = new TerrainCtm.ModSettings() {
            @Override
            public boolean disabled() {
                return false;
            }

            @Override
            public boolean connectInside() {
                return false;
            }
        };
        return new TerrainCtm(new McPatcherPackIndex(List.of(), List.of(), List.of()),
                i -> joinsBySprite.containsKey(i)
                        ? "twilightforest:blocks/castle_rune" : "minecraft:blocks/stone",
                i -> {
                    if (i != FACTORY) {
                        neighbourNameCalls[0]++;
                    }
                    return switch (i) {
                        case FACTORY, FACTORY_OTHER -> "chisel:factory";
                        case DOOR -> "twilightforest:castle_door";
                        default -> "minecraft:stone";
                    };
                },
                i -> i == FACTORY_OTHER ? 1 : 0, i -> null, Map.of(), mods, Map.of(), tiles::get, settings,
                (state, property) -> "variation".equals(property) && (state == FACTORY || state == FACTORY_OTHER)
                        ? (state == FACTORY ? "0" : "1") : null);
    }

    /** A row of three along x with the given west, middle and east states. */
    private static WorldSectionSnapshot row(int west, int middle, int east) {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        snap.states()[WorldSectionSnapshot.index(5, 6, 6)] = west;
        snap.states()[MIDDLE] = middle;
        snap.states()[WorldSectionSnapshot.index(7, 6, 6)] = east;
        return snap;
    }

    private static TerrainCtm.Tile tile(int mask) {
        int slot = CtmNeighbourhood.tileIndex47(mask);
        return new TerrainCtm.Tile(100 + slot, slot);
    }

    private TerrainCtm.Tile south(TerrainCtm ctm, WorldSectionSnapshot snap) {
        return ctm.replacement(snap, new FakeBlockData(), MIDDLE, SOUTH, SPRITE);
    }

    @Test
    void recordedConnectToAnswersAreNotRecomputed() {
        var joins = new ModCtmTexture.Joins(false, null,
                List.of(new ModCtmTexture.ConnectTo("twilightforest:castle_door", Map.of())));
        TerrainCtm ctm = ctm(joins);
        // First ask records stone=false (west) and door=true (east).
        assertEquals(tile(EAST), south(ctm, row(STONE, FACTORY, DOOR)));
        assertEquals(2, neighbourNameCalls[0]);
        // Repeats, and the swapped row, serve both recorded answers - the
        // recorded false included - with no recomputation.
        for (int repeat = 0; repeat < 3; repeat++) {
            assertEquals(tile(EAST), south(ctm, row(STONE, FACTORY, DOOR)));
        }
        assertEquals(tile(WEST), south(ctm, row(DOOR, FACTORY, STONE)));
        assertEquals(2, neighbourNameCalls[0]);
        // A neighbour state not yet recorded computes exactly once, even
        // asked on both sides of the same face, then is recorded too.
        assertEquals(tile(0), south(ctm, row(FACTORY_OTHER, FACTORY, FACTORY_OTHER)));
        assertEquals(3, neighbourNameCalls[0]);
        assertEquals(tile(0), south(ctm, row(FACTORY_OTHER, FACTORY, FACTORY_OTHER)));
        assertEquals(3, neighbourNameCalls[0]);
    }

    @Test
    void recordedPropertyAnswersAreNotRecomputed() {
        var joins = new ModCtmTexture.Joins(false, null,
                List.of(new ModCtmTexture.ConnectTo("chisel:factory", Map.of("variation", Set.of("1")))));
        TerrainCtm ctm = ctm(joins);
        // Variation 1 joins (west); variation 0 of the same block does not (east).
        assertEquals(tile(WEST), south(ctm, row(FACTORY_OTHER, FACTORY, FACTORY)));
        assertEquals(1, neighbourNameCalls[0]);
        assertEquals(tile(WEST), south(ctm, row(FACTORY_OTHER, FACTORY, FACTORY)));
        assertEquals(tile(EAST), south(ctm, row(FACTORY, FACTORY, FACTORY_OTHER)));
        assertEquals(1, neighbourNameCalls[0]);
    }

    @Test
    void connectToCachesStaySeparatePerListAndKeyNeighbourStatesPrimitively() {
        int otherSprite = SPRITE + 1;
        var doorJoins = new ModCtmTexture.Joins(false, null,
                List.of(new ModCtmTexture.ConnectTo("twilightforest:castle_door", Map.of())));
        var stoneJoins = new ModCtmTexture.Joins(false, null,
                List.of(new ModCtmTexture.ConnectTo("minecraft:stone", Map.of())));
        TerrainCtm ctm = ctm(Map.of(SPRITE, doorJoins, otherSprite, stoneJoins));
        int large = 0x7FFF_ABCD;
        int negative = -0x1234_5678;
        WorldSectionSnapshot snap = row(large, FACTORY, DOOR);

        assertEquals(tile(EAST), ctm.replacement(snap, new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        assertEquals(tile(WEST), ctm.replacement(snap, new FakeBlockData(), MIDDLE, SOUTH, otherSprite));
        int calls = neighbourNameCalls[0];
        assertEquals(tile(EAST), ctm.replacement(snap, new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        assertEquals(tile(WEST), ctm.replacement(snap, new FakeBlockData(), MIDDLE, SOUTH, otherSprite));
        assertEquals(calls, neighbourNameCalls[0], "recorded answers serve both lists without recomputing");

        WorldSectionSnapshot negativeSnap = row(negative, FACTORY, DOOR);
        assertEquals(tile(EAST), ctm.replacement(negativeSnap, new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        assertEquals(tile(WEST), ctm.replacement(negativeSnap, new FakeBlockData(), MIDDLE, SOUTH, otherSprite));
        int afterNegative = neighbourNameCalls[0];
        assertEquals(tile(EAST), ctm.replacement(negativeSnap, new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        assertEquals(tile(WEST), ctm.replacement(negativeSnap, new FakeBlockData(), MIDDLE, SOUTH, otherSprite));
        assertEquals(afterNegative, neighbourNameCalls[0], "the negative state is recorded primitively too");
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

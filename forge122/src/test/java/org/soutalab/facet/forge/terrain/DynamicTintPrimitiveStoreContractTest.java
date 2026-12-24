package org.soutalab.facet.forge.terrain;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The dynamic-tint store seat (boxedmap census candidate #2): stateTintIndices
 * runs per non-liquid cell in every section scan, and for the common untinted
 * state the baked row is null, so the lookup used to fall through to a
 * ConcurrentHashMap&lt;Integer, int[]&gt; get that boxed the state id on every
 * cell. The store is now a per-state AtomicReferenceArray: no boxing on the
 * read path, and each slot's volatile publication carries a capture worker's
 * freshly built union array to scanner workers (published arrays are never
 * mutated; the union always builds a new one).
 *
 * The field-type assertion is structural by necessity - the allocation shape
 * itself is the contract here, the same family as the other primitive-store
 * pins - while the behaviour tests execute the production methods.
 */
class DynamicTintPrimitiveStoreContractTest {

    @Test
    void dynamicTintStoreIsAPerStatePrimitiveArrayNotABoxedMap() throws Exception {
        Field field = ForgeBlockFaceData.class.getDeclaredField("dynamicTintSets");
        assertEquals(AtomicReferenceArray.class, field.getType(),
                "the dynamic tint store must not box state ids per cell lookup");
    }

    @Test
    void untintedStatesAnswerNullWithoutAnyDiscovery() throws Exception {
        ForgeBlockFaceData data = table(
                net.minecraft.init.Blocks.AIR.getDefaultState(),
                new Block(Material.ROCK) { }.getDefaultState());
        assertNull(data.stateTintIndices(0));
        assertNull(data.stateTintIndices(1));
        assertNull(data.stateTintIndices(-1));
        assertNull(data.stateTintIndices(Integer.MAX_VALUE));
    }

    @Test
    void capturesPublishTheirUnionAndBakedRowsWin() throws Exception {
        IBlockState dynamic = new Block(Material.ROCK) { }.getDefaultState();
        ForgeBlockFaceData data = table(
                net.minecraft.init.Blocks.AIR.getDefaultState(), dynamic);
        int id = data.idOfState(dynamic);

        // One quad record: meta words are 4 per quad, tint index at word 2.
        note(data, id, new int[]{0, 0, 3, 0});
        assertArrayEquals(new int[]{3}, data.stateTintIndices(id));

        // A second capture unions into a fresh array; the first array is untouched.
        int[] first = data.stateTintIndices(id);
        note(data, id, new int[]{0, 0, 3, 0, 0, 0, 5, 0});
        assertArrayEquals(new int[]{3, 5}, data.stateTintIndices(id));
        assertArrayEquals(new int[]{3}, first, "published arrays are never mutated");

        // A capture with no tinted quads publishes nothing.
        note(data, id, new int[]{0, 0, -1, 0});
        assertArrayEquals(new int[]{3, 5}, data.stateTintIndices(id));
        assertNull(data.stateTintIndices(0), "other states stay undiscovered");
        assertTrue(data.stateTintIndices(id) != null);
    }

    private static void note(ForgeBlockFaceData data, int stateId, int[] metaWords) throws Exception {
        IntArrayList meta = new IntArrayList(metaWords);
        Method note = ForgeBlockFaceData.class.getDeclaredMethod(
                "noteDynamicTintIndices", int.class, IntArrayList.class, int.class);
        note.setAccessible(true);
        note.invoke(data, stateId, meta, metaWords.length / 4);
    }

    // Table construction without a client, mirroring DynamicModelMeshContractTest.
    private static ForgeBlockFaceData table(IBlockState... states) throws Exception {
        Class<?> tablesClass = Class.forName(
                "org.soutalab.facet.forge.terrain.ForgeBlockFaceData$Tables");
        Constructor<?> tablesCtor = tablesClass.getDeclaredConstructor();
        tablesCtor.setAccessible(true);
        Object tables = tablesCtor.newInstance();
        setField(tables, "size", states.length);
        Method allocate = tablesClass.getDeclaredMethod("allocate");
        allocate.setAccessible(true);
        allocate.invoke(tables);
        setField(tables, "statesList", List.of(states));
        Reference2IntOpenHashMap<IBlockState> ids = new Reference2IntOpenHashMap<>();
        ids.defaultReturnValue(-1);
        for (int i = 0; i < states.length; i++) {
            ids.put(states[i], i);
        }
        setField(tables, "stateIds", ids);
        setField(tables, "columnTintCacheable", new boolean[states.length]);
        setField(tables, "blockColorMapSize", -1);

        Constructor<ForgeBlockFaceData> ctor = ForgeBlockFaceData.class.getDeclaredConstructor(
                AtlasSpriteIndex.class, tablesClass,
                org.soutalab.facet.shader.block_rendering.BlockRenderingSettings.class);
        ctor.setAccessible(true);
        return ctor.newInstance(new AtlasSpriteIndex(), tables, null);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}

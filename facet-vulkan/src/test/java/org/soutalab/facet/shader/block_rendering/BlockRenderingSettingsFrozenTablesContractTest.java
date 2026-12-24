package org.soutalab.facet.shader.block_rendering;

import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contract for the construction-time freeze of every table
 * {@link BlockRenderingSettings} is handed. The by-name indexes are snapshots
 * built in the constructor, so retaining the caller's maps - or an
 * unmodifiable view over them - let a later producer mutation move the
 * {@link NamespacedId} lookups while the two-string lookups kept answering
 * from the snapshot: the two forms of the same question disagreeing. The
 * fastutil id tables and the NBT tables were retained outright, and
 * {@code fromIdMap} hands over {@code IdMap}'s own live NBT maps.
 */
class BlockRenderingSettingsFrozenTablesContractTest {

    private static final NamespacedId WOOL = new NamespacedId("minecraft", "wool");
    private static final NamespacedId STONE = new NamespacedId("minecraft", "stone");
    private static final NamespacedId STICK = new NamespacedId("minecraft", "stick");
    private static final NamespacedId PIG = new NamespacedId("minecraft", "pig");

    private static Object2IntMap<NamespacedId> ids(int defaultValue) {
        Object2IntOpenHashMap<NamespacedId> map = new Object2IntOpenHashMap<>();
        map.defaultReturnValue(defaultValue);
        return map;
    }

    private static Int2IntMap metas(int defaultValue, int... metaToId) {
        Int2IntOpenHashMap map = new Int2IntOpenHashMap();
        map.defaultReturnValue(defaultValue);
        for (int i = 0; i < metaToId.length; i += 2) {
            map.put(metaToId[i], metaToId[i + 1]);
        }
        return map;
    }

    @Test
    void producerMutationAfterConstructionReachesNoLookup() {
        Map<NamespacedId, Int2IntMap> blockMetaIds = new Object2ObjectOpenHashMap<>();
        Int2IntMap woolMetas = metas(BlockRenderingSettings.UNMAPPED_ID, 0, 200);
        blockMetaIds.put(WOOL, woolMetas);
        Object2IntMap<NamespacedId> defaultBlockIds = ids(BlockRenderingSettings.UNMAPPED_ID);
        defaultBlockIds.put(WOOL, 100);
        Map<NamespacedId, TerrainPassKind> passOverrides = new Object2ObjectOpenHashMap<>();
        passOverrides.put(WOOL, TerrainPassKind.MAIN_CUTOUT);
        Object2IntMap<NamespacedId> entityIds = ids(BlockRenderingSettings.UNMAPPED_ID);
        entityIds.put(PIG, 90);
        Object2IntMap<NamespacedId> itemIds = ids(BlockRenderingSettings.UNMAPPED_ID);
        itemIds.put(STICK, 42);
        Int2ObjectMap<List<BlockEntry>> itemNbt = new Int2ObjectOpenHashMap<>();
        List<BlockEntry> stickEntries = new ArrayList<>(List.of(new BlockEntry(STICK, Set.of())));
        itemNbt.put(4242, stickEntries);
        Int2ObjectMap<List<BlockEntry>> entityNbt = new Int2ObjectOpenHashMap<>();
        List<BlockEntry> pigEntries = new ArrayList<>(List.of(new BlockEntry(PIG, Set.of())));
        entityNbt.put(9090, pigEntries);

        BlockRenderingSettings settings = new BlockRenderingSettings(
                blockMetaIds, defaultBlockIds, passOverrides, entityIds, itemIds,
                itemNbt, entityNbt, 1.0f, false, true, true);

        // Every producer-side mutation the old retention allowed through.
        woolMetas.put(0, 999);
        blockMetaIds.put(STONE, metas(BlockRenderingSettings.UNMAPPED_ID, 0, 777));
        defaultBlockIds.put(WOOL, 999);
        defaultBlockIds.put(STONE, 777);
        passOverrides.put(WOOL, TerrainPassKind.MAIN_TRANSLUCENT);
        passOverrides.put(STONE, TerrainPassKind.MAIN_SOLID);
        entityIds.put(PIG, 999);
        itemIds.put(STICK, 999);
        stickEntries.clear();
        itemNbt.put(5555, List.of(new BlockEntry(STONE, Set.of())));
        pigEntries.clear();
        entityNbt.clear();

        // Both lookup forms still answer from the construction snapshot,
        // and agree with each other.
        assertEquals(200, settings.resolveBlockId(WOOL, 0));
        assertEquals(200, settings.resolveBlockId("minecraft", "wool", 0));
        assertEquals(100, settings.resolveBlockId(WOOL, 3));
        assertEquals(100, settings.resolveBlockId("minecraft", "wool", 3));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(STONE, 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId("minecraft", "stone", 0));
        assertEquals(TerrainPassKind.MAIN_CUTOUT, settings.resolvePassOverride(WOOL));
        assertNull(settings.resolvePassOverride(STONE));
        assertEquals(90, settings.resolveEntityId(PIG));
        assertEquals(42, settings.resolveItemId(STICK));
        assertEquals(42, settings.resolveItemId("minecraft", "stick"));
        assertEquals(4242, settings.resolveItemId(STICK, path -> null));
        assertEquals(9090, settings.resolveEntityId(PIG, path -> null));
    }

    @Test
    void fastutilDefaultReturnValuesSurviveTheFreeze() {
        Map<NamespacedId, Int2IntMap> blockMetaIds = new Object2ObjectOpenHashMap<>();
        blockMetaIds.put(WOOL, metas(-7, 0, 200));
        Object2IntMap<NamespacedId> defaultBlockIds = ids(-8);
        Object2IntMap<NamespacedId> itemIds = ids(-9);

        BlockRenderingSettings settings = new BlockRenderingSettings(
                blockMetaIds, defaultBlockIds, Map.of(),
                ids(BlockRenderingSettings.UNMAPPED_ID), itemIds,
                1.0f, false, true, true);

        // The meta table's own default is the fallthrough answer for a meta
        // miss (it is not UNMAPPED_ID, so the default-id table is not read),
        // in both forms; the id tables answer their defaults for unmapped
        // names, in both forms.
        assertEquals(-7, settings.resolveBlockId(WOOL, 3));
        assertEquals(-7, settings.resolveBlockId("minecraft", "wool", 3));
        assertEquals(-8, settings.resolveBlockId(STONE, 0));
        assertEquals(-8, settings.resolveBlockId("minecraft", "stone", 0));
        assertEquals(-9, settings.resolveItemId(STICK));
        assertEquals(-9, settings.resolveItemId("minecraft", "stick"));
    }

    @Test
    void nullTablesFreezeToEmptyInsteadOfDereferencingNull() {
        BlockRenderingSettings settings = new BlockRenderingSettings(
                null, null, null, null, null, null, null,
                1.0f, false, true, true);

        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(WOOL, 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId("minecraft", "wool", 0));
        assertNull(settings.resolvePassOverride(WOOL));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveEntityId(PIG));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveItemId(STICK));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveItemId("minecraft", "stick"));
        assertFalse(settings.hasItemNbtEntries());
        assertFalse(settings.hasEntityNbtEntries());
    }

    @Test
    void nullNbtListOrElementIsRefusedAtConstruction() {
        Int2ObjectMap<List<BlockEntry>> nullList = new Int2ObjectOpenHashMap<>();
        nullList.put(1, null);
        assertThrows(NullPointerException.class, () -> new BlockRenderingSettings(
                Map.of(), ids(BlockRenderingSettings.UNMAPPED_ID), Map.of(),
                ids(BlockRenderingSettings.UNMAPPED_ID),
                ids(BlockRenderingSettings.UNMAPPED_ID),
                nullList, new Int2ObjectOpenHashMap<>(), 1.0f, false, true, true));

        Int2ObjectMap<List<BlockEntry>> nullElement = new Int2ObjectOpenHashMap<>();
        List<BlockEntry> entries = new ArrayList<>();
        entries.add(null);
        nullElement.put(1, entries);
        assertThrows(NullPointerException.class, () -> new BlockRenderingSettings(
                Map.of(), ids(BlockRenderingSettings.UNMAPPED_ID), Map.of(),
                ids(BlockRenderingSettings.UNMAPPED_ID),
                ids(BlockRenderingSettings.UNMAPPED_ID),
                new Int2ObjectOpenHashMap<>(), nullElement, 1.0f, false, true, true));
    }
}

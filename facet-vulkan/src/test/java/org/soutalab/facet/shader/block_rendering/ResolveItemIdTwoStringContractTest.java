package org.soutalab.facet.shader.block_rendering;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the two-string {@code resolveItemId} (#1822): it must return exactly
 * what the {@link NamespacedId} form returns for every pair — mapped ids, unmapped
 * names in a mapped namespace, unmapped namespaces, and a source map whose default
 * return value is not {@link BlockRenderingSettings#UNMAPPED_ID} — because the frame
 * feeder now calls it per frame in place of allocating a key object.
 */
class ResolveItemIdTwoStringContractTest {

    private static Object2IntMap<NamespacedId> idsWithDefault(int defaultValue) {
        Object2IntOpenHashMap<NamespacedId> map = new Object2IntOpenHashMap<>();
        map.defaultReturnValue(defaultValue);
        return map;
    }

    private static BlockRenderingSettings settings(Object2IntMap<NamespacedId> itemIds) {
        return new BlockRenderingSettings(
                Map.of(), idsWithDefault(BlockRenderingSettings.UNMAPPED_ID), Map.of(),
                idsWithDefault(BlockRenderingSettings.UNMAPPED_ID), itemIds,
                1.0f, false, true, true);
    }

    @Test
    void twoStringFormMatchesNamespacedIdForm() {
        Object2IntMap<NamespacedId> itemIds = idsWithDefault(BlockRenderingSettings.UNMAPPED_ID);
        itemIds.put(new NamespacedId("minecraft", "diamond_sword"), 4242);
        itemIds.put(new NamespacedId("minecraft", "stick"), 7);
        itemIds.put(new NamespacedId("othermod", "widget"), 99);
        BlockRenderingSettings settings = settings(itemIds);

        assertEquals(4242, settings.resolveItemId("minecraft", "diamond_sword"));
        assertEquals(7, settings.resolveItemId("minecraft", "stick"));
        assertEquals(99, settings.resolveItemId("othermod", "widget"));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveItemId("minecraft", "unmapped_thing"));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveItemId("nosuchmod", "widget"));
        // Parity with the key-object form on the same pairs.
        assertEquals(settings.resolveItemId(new NamespacedId("othermod", "widget")),
                settings.resolveItemId("othermod", "widget"));
        assertEquals(settings.resolveItemId(new NamespacedId("minecraft", "unmapped_thing")),
                settings.resolveItemId("minecraft", "unmapped_thing"));
    }

    @Test
    void twoStringFormKeepsSourceMapDefaultReturnValue() {
        Object2IntMap<NamespacedId> itemIds = idsWithDefault(12345);
        itemIds.put(new NamespacedId("minecraft", "stick"), 7);
        BlockRenderingSettings settings = settings(itemIds);

        assertEquals(7, settings.resolveItemId("minecraft", "stick"));
        assertEquals(12345, settings.resolveItemId("minecraft", "unmapped_thing"));
        assertEquals(12345, settings.resolveItemId("nosuchmod", "widget"));
    }

    @Test
    void twoStringFormOnEmptyMapReturnsDefault() {
        BlockRenderingSettings settings = settings(
                idsWithDefault(BlockRenderingSettings.UNMAPPED_ID));

        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveItemId("minecraft", "diamond_sword"));
    }
}

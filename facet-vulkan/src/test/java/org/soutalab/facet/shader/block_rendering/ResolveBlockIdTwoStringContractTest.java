package org.soutalab.facet.shader.block_rendering;

import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the two-string {@code resolveBlockId} (#1822): it must return exactly
 * what the {@link NamespacedId} form returns for every triple — a meta-specific id,
 * a meta miss falling through to the default id, a default-only id, unmapped names
 * in a mapped namespace, and unmapped namespaces — because the frame feeder now
 * calls it per frame for the crosshair block in place of allocating a key object.
 */
class ResolveBlockIdTwoStringContractTest {

    private static Object2IntMap<NamespacedId> idsWithDefault(int defaultValue) {
        Object2IntOpenHashMap<NamespacedId> map = new Object2IntOpenHashMap<>();
        map.defaultReturnValue(defaultValue);
        return map;
    }

    private static Int2IntMap metas(int... metaToId) {
        Int2IntOpenHashMap map = new Int2IntOpenHashMap();
        map.defaultReturnValue(BlockRenderingSettings.UNMAPPED_ID);
        for (int i = 0; i < metaToId.length; i += 2) {
            map.put(metaToId[i], metaToId[i + 1]);
        }
        return map;
    }

    private static BlockRenderingSettings settings(
            Map<NamespacedId, Int2IntMap> blockMetaIds,
            Object2IntMap<NamespacedId> defaultBlockIds) {
        return new BlockRenderingSettings(
                blockMetaIds, defaultBlockIds, Map.of(),
                idsWithDefault(BlockRenderingSettings.UNMAPPED_ID),
                idsWithDefault(BlockRenderingSettings.UNMAPPED_ID),
                1.0f, false, true, true);
    }

    @Test
    void twoStringFormMatchesNamespacedIdForm() {
        Object2IntMap<NamespacedId> defaults = idsWithDefault(BlockRenderingSettings.UNMAPPED_ID);
        defaults.put(new NamespacedId("minecraft", "wool"), 100);
        defaults.put(new NamespacedId("minecraft", "stone"), 1);
        defaults.put(new NamespacedId("othermod", "machine"), 55);
        Map<NamespacedId, Int2IntMap> metaIds = Map.of(
                new NamespacedId("minecraft", "wool"), metas(0, 200, 5, 205));
        BlockRenderingSettings settings = settings(metaIds, defaults);

        // Meta-specific ids win over the default id.
        assertEquals(200, settings.resolveBlockId("minecraft", "wool", 0));
        assertEquals(205, settings.resolveBlockId("minecraft", "wool", 5));
        // A meta miss falls through to the default id.
        assertEquals(100, settings.resolveBlockId("minecraft", "wool", 3));
        // Default-only ids resolve at any metadata.
        assertEquals(1, settings.resolveBlockId("minecraft", "stone", 0));
        assertEquals(1, settings.resolveBlockId("minecraft", "stone", 9));
        assertEquals(55, settings.resolveBlockId("othermod", "machine", 0));
        // Unmapped names and namespaces read the default map's default value.
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId("minecraft", "unmapped_thing", 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId("nosuchmod", "machine", 0));
        // Parity with the key-object form on the same triples.
        assertEquals(settings.resolveBlockId(new NamespacedId("minecraft", "wool"), 5),
                settings.resolveBlockId("minecraft", "wool", 5));
        assertEquals(settings.resolveBlockId(new NamespacedId("minecraft", "wool"), 3),
                settings.resolveBlockId("minecraft", "wool", 3));
        assertEquals(settings.resolveBlockId(new NamespacedId("othermod", "machine"), 0),
                settings.resolveBlockId("othermod", "machine", 0));
        assertEquals(settings.resolveBlockId(new NamespacedId("minecraft", "unmapped_thing"), 0),
                settings.resolveBlockId("minecraft", "unmapped_thing", 0));
    }

    @Test
    void twoStringFormKeepsSourceMapDefaultReturnValue() {
        Object2IntMap<NamespacedId> defaults = idsWithDefault(12345);
        defaults.put(new NamespacedId("minecraft", "stone"), 1);
        BlockRenderingSettings settings = settings(Map.of(), defaults);

        assertEquals(1, settings.resolveBlockId("minecraft", "stone", 0));
        assertEquals(12345, settings.resolveBlockId("minecraft", "unmapped_thing", 0));
        assertEquals(12345, settings.resolveBlockId("nosuchmod", "stone", 0));
    }

    @Test
    void twoStringFormOnEmptyMapsReturnsDefault() {
        BlockRenderingSettings settings = settings(Map.of(),
                idsWithDefault(BlockRenderingSettings.UNMAPPED_ID));

        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId("minecraft", "stone", 0));
    }
}

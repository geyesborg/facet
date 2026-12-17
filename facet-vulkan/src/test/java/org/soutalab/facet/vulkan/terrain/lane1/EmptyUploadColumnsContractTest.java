package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.geometry.PackedAxisQuad;

/**
 * #1822 upload path: a section uploaded without an optional column (auxiliary ids,
 * mid-texcoord, mid-block) is retained with the shared empty array instead of a fresh
 * clone of an empty one, so the upload allocates nothing for the columns it does not
 * carry and every resident section shares one instance per column type. A column with
 * data is still retained as the store's own copy: the store permutes it in place and the
 * caller keeps its array.
 */
class EmptyUploadColumnsContractTest {

    private static TerrainSectionStore newStore() {
        return new TerrainSectionStore(new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 16));
    }

    private static SectionGeometry geometry(int axisQuads, short[] ids) {
        List<PackedAxisQuad> solid = new ArrayList<>();
        for (int i = 0; i < axisQuads; i++) {
            solid.add(PackedAxisQuad.of(i, 0, 0, 1, false, 1, 1, 3, 0, 0, 15, 15, 255, 0, 0, 0, 0));
        }
        return new SectionGeometry(solid, List.of(), List.of(),
                List.of(new GeneralQuad(new float[12], 1, 0, 0, 0)), List.of(), List.of(), ids);
    }

    private static Object resident(TerrainSectionStore store, int x, int y, int z) throws Exception {
        Field sections = TerrainSectionStore.class.getDeclaredField("sections");
        sections.setAccessible(true);
        Long2ObjectOpenHashMap<?> map = (Long2ObjectOpenHashMap<?>) sections.get(store);
        return map.get(TerrainSectionStore.sectionKey(x, y, z));
    }

    private static Object column(Object resident, String name) throws Exception {
        Field field = resident.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(resident);
    }

    @Test
    void sectionsWithoutAColumnShareOneEmptyArrayPerColumn() throws Exception {
        TerrainSectionStore store = newStore();
        store.upload(0, 0, 0, geometry(2, new short[0]), 1L);
        store.upload(1, 0, 0, geometry(3, new short[0]), 1L);
        Object first = resident(store, 0, 0, 0);
        Object second = resident(store, 1, 0, 0);

        for (String name : new String[]{"mcEntityIds", "midTexCoords", "midBlock"}) {
            Object a = column(first, name);
            Object b = column(second, name);
            assertEquals(0, java.lang.reflect.Array.getLength(a), name + " is empty");
            assertSame(a, b, name + ": two sections without the column retain the same empty array");
        }
    }

    @Test
    void aColumnWithDataIsStillRetainedAsTheStoresOwnCopy() throws Exception {
        TerrainSectionStore store = newStore();
        SectionGeometry geometry = geometry(2, new short[]{7, 8, 9});
        short[] handed = geometry.mcEntityIds();
        store.upload(0, 0, 0, geometry, 1L);

        short[] retained = (short[]) column(resident(store, 0, 0, 0), "mcEntityIds");
        assertNotSame(handed, retained, "the store keeps its own copy of a column with data");
        assertArrayEquals(new short[]{7, 8, 9}, handed, "the caller's array is untouched");
        assertEquals(3, retained.length, "the copy covers every quad");
    }
}

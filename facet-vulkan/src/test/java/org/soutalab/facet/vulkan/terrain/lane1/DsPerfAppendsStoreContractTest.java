package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.TerrainVertexRequirements;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * DS-perf appends P-1 / P-3: {@code writeLayerRanges} now walks the key-ordered
 * resident array instead of re-sorting the residency map's key set per call, and the
 * cull rebuild reads layer ranges through a packed-key binary search instead of a
 * boxed map lookup. The pin is equivalence: both new paths must agree, slot for
 * slot and array for array, with the coordinate-addressed map path they replace,
 * across uploads, removals and the requirements switch's replace-in-place updates.
 */
class DsPerfAppendsStoreContractTest {

    private static final TerrainVertexRequirements MC_ENTITY =
            new TerrainVertexRequirements(true, false, false, false);

    private TerrainSectionStore newStore() {
        return new TerrainSectionStore(new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 16));
    }

    private static PackedAxisQuad quad(int x) {
        return PackedAxisQuad.of(x, 0, 0, 1, false, 1, 1, 3, 0, 0, 15, 15, 255, 0, 0, 0, 0);
    }

    private static SectionGeometry geometry(int axisQuads, short[] ids) {
        List<PackedAxisQuad> solid = new ArrayList<>();
        for (int i = 0; i < axisQuads; i++) {
            solid.add(quad(i));
        }
        float[] positions = new float[12];
        return new SectionGeometry(solid, List.of(), List.of(),
                List.of(new GeneralQuad(positions, 1, 0, 0, 0)), List.of(), List.of(), ids);
    }

    @Test
    void keyAddressedRangesAreTheCoordinateAddressedArrays() {
        TerrainSectionStore store = newStore();
        store.upload(3, 1, 2, geometry(2, new short[0]), 1L);
        store.upload(0, 0, 0, geometry(4, new short[0]), 1L);
        store.upload(3, 1, 3, geometry(1, new short[0]), 1L);

        for (int[] xyz : new int[][]{{3, 1, 2}, {0, 0, 0}, {3, 1, 3}}) {
            long key = TerrainSectionStore.sectionKey(xyz[0], xyz[1], xyz[2]);
            assertSame(store.layerRangesRef(xyz[0], xyz[1], xyz[2]), store.layerRangesRef(key),
                    "key form returns the resident's live array for " + xyz[0] + "," + xyz[1] + "," + xyz[2]);
        }
        assertNull(store.layerRangesRef(TerrainSectionStore.sectionKey(9, 9, 9)),
                "an unresident key resolves to null, like the coordinate form");

        store.remove(0, 0, 0, 2L);
        assertNull(store.layerRangesRef(TerrainSectionStore.sectionKey(0, 0, 0)),
                "a removed section no longer resolves by key");
        assertSame(store.layerRangesRef(3, 1, 2),
                store.layerRangesRef(TerrainSectionStore.sectionKey(3, 1, 2)),
                "the surviving sections still resolve after a removal shifted the arrays");
    }

    @Test
    void keyAddressedRangesSurviveTheRequirementsReplacePath() {
        TerrainSectionStore store = newStore();
        // Since bundle L-I (general mc_Entity), the ids column covers every quad,
        // general ones included: 3 axis quads + the helper's 1 general quad = 4 entries.
        store.upload(1, 2, 3, geometry(3, new short[]{7, 8, 9, 0}), 1L);
        // The requirements switch rewrites the resident's descriptor in place through
        // the same sorted-array replace the key search reads.
        store.setRequirements(MC_ENTITY, 2L);
        assertSame(store.layerRangesRef(1, 2, 3),
                store.layerRangesRef(TerrainSectionStore.sectionKey(1, 2, 3)));
    }

    @Test
    void layerRangeBufferFollowsDescriptorSlotOrderAfterInterleavedOps() {
        TerrainSectionStore store = newStore();
        store.upload(5, 0, 0, geometry(2, new short[0]), 1L);
        store.upload(0, 0, 0, geometry(3, new short[0]), 1L);
        store.upload(2, 1, 0, geometry(1, new short[0]), 1L);
        store.upload(0, 0, 1, geometry(4, new short[0]), 1L);
        store.remove(2, 1, 0, 2L);
        store.upload(1, 0, 0, geometry(2, new short[0]), 3L);

        List<SectionDesc> descs = store.descriptors();
        assertEquals(4, descs.size());
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ranges = arena.allocate(48L * descs.size(), 4);
            store.writeLayerRanges(ranges);
            for (int slot = 0; slot < descs.size(); slot++) {
                SectionDesc desc = descs.get(slot);
                TerrainSectionStore.LayerRange[] expected =
                        store.layerRangesRef(desc.sectionX(), desc.sectionY(), desc.sectionZ());
                for (int layer = 0; layer < 3; layer++) {
                    TerrainSectionStore.LayerRange range =
                            expected[layer] == null ? TerrainSectionStore.LayerRange.EMPTY : expected[layer];
                    long base = slot * 48L + layer * 16L;
                    String at = "slot " + slot + " layer " + layer;
                    assertEquals(range.axisQuadOffset(), ranges.get(ValueLayout.JAVA_INT, base), at);
                    assertEquals(range.axisQuadCount(), ranges.get(ValueLayout.JAVA_INT, base + 4), at);
                    assertEquals(range.generalQuadOffset(), ranges.get(ValueLayout.JAVA_INT, base + 8), at);
                    assertEquals(range.generalQuadCount(), ranges.get(ValueLayout.JAVA_INT, base + 12), at);
                }
            }
        }
    }
}

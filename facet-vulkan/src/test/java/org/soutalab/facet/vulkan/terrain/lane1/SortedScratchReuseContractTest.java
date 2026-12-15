package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.core.geometry.SectionDesc;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Census #15: {@code ensureSorted} sorts through a reusable scratch array
 * instead of allocating a fresh {@code Resident[n]} on every residency
 * change. The pin is equivalence: the key-ordered descriptor view must match
 * a sorted-set model of the live residency across uploads, removals and
 * re-uploads, including growth past the scratch's initial capacity, shrink
 * below the high-water mark, and regrowth (stale scratch slots must never
 * leak into the published view).
 */
class SortedScratchReuseContractTest {

    private TerrainSectionStore newStore() {
        return new TerrainSectionStore(new HostSlabSpace(1 << 22), new HostSlabSpace(1 << 22),
                new HostSlabSpace(1 << 18));
    }

    private static PackedAxisQuad quad(int x) {
        return PackedAxisQuad.of(x, 0, 0, 1, false, 1, 1, 3, 0, 0, 15, 15, 255, 0, 0, 0, 0);
    }

    private static SectionGeometry geometry() {
        float[] positions = new float[12];
        return new SectionGeometry(List.of(quad(0)), List.of(), List.of(),
                List.of(new GeneralQuad(positions, 1, 0, 0, 0)), List.of(), List.of(), new short[0]);
    }

    private static void assertViewMatchesModel(TerrainSectionStore store, TreeSet<Long> model) {
        List<SectionDesc> view = store.descriptors();
        assertEquals(model.size(), view.size(), "descriptor view size matches the model");
        int i = 0;
        for (long key : model) {
            SectionDesc desc = view.get(i++);
            assertEquals(key, TerrainSectionStore.sectionKey(desc.sectionX(), desc.sectionY(), desc.sectionZ()),
                    "descriptor at sorted position " + (i - 1) + " carries the model's key");
        }
    }

    @Test
    void sortedViewTracksModelAcrossGrowthShrinkAndRegrowth() {
        TerrainSectionStore store = newStore();
        TreeSet<Long> model = new TreeSet<>();

        // 150 sections in scrambled order: past the scratch's initial capacity of 64.
        List<int[]> coords = new ArrayList<>();
        for (int x = 0; x < 15; x++) {
            for (int z = 0; z < 10; z++) {
                coords.add(new int[]{x, 0, z});
            }
        }
        Random random = new Random(0xC15EL);
        for (int i = coords.size() - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            int[] swap = coords.get(i);
            coords.set(i, coords.get(j));
            coords.set(j, swap);
        }
        long timeline = 1L;
        for (int[] c : coords) {
            store.upload(c[0], c[1], c[2], geometry(), timeline);
            model.add(TerrainSectionStore.sectionKey(c[0], c[1], c[2]));
        }
        assertViewMatchesModel(store, model);

        // Remove two thirds: the view shrinks below the scratch high-water mark.
        for (int i = 0; i < coords.size(); i += 3) {
            int[] c = coords.get(i);
            store.remove(c[0], c[1], c[2], ++timeline);
            model.remove(TerrainSectionStore.sectionKey(c[0], c[1], c[2]));
        }
        for (int i = 1; i < coords.size(); i += 3) {
            int[] c = coords.get(i);
            store.remove(c[0], c[1], c[2], ++timeline);
            model.remove(TerrainSectionStore.sectionKey(c[0], c[1], c[2]));
        }
        assertViewMatchesModel(store, model);

        // Regrow with fresh sections interleaved past the old high-water mark.
        for (int x = 20; x < 32; x++) {
            for (int z = 0; z < 10; z++) {
                store.upload(x, 1, z, geometry(), timeline);
                model.add(TerrainSectionStore.sectionKey(x, 1, z));
            }
        }
        assertViewMatchesModel(store, model);

        // Re-upload (replace) a surviving section: no duplicate, order unchanged.
        int[] first = coords.get(2);
        store.upload(first[0], first[1], first[2], geometry(), timeline);
        assertViewMatchesModel(store, model);
    }
}

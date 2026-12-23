package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.TerrainPassKind;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * #3545: the shader-pack path emitted its translucent draws with section-local quad offsets.
 * A section's {@link TerrainSectionStore.LayerRange} counts quads from the start of that
 * section's slab allocation, so the slab base in the descriptor must be added, as
 * {@link TerrainDrawStage} does. Without it every water, glass and ice draw read the quads of
 * whichever sections sit at the start of the slab. These tests run the production driver.
 */
class SnapshotPackTranslucentContractTest {

    private static final long AXIS_BASE = 1000L;
    private static final long GENERAL_BASE = 500L;

    private static FrustumPlanes allPassFrustum() {
        float[] planes = new float[24];
        for (int i = 3; i < 24; i += 4) {
            planes[i] = 100000;
        }
        return FrustumPlanes.of(planes);
    }

    /** One section per entry of {@code sectionX}; slot i owns slab range base * (i + 1). */
    private static PackTerrainSnapshot snapshot(int... sectionX) {
        int n = sectionX.length;
        SectionDesc[] descs = new SectionDesc[n];
        TerrainSectionStore.LayerRange[][] layers = new TerrainSectionStore.LayerRange[n][];
        int[][] faceCounts = new int[n][12];
        int[] slots = new int[n];
        for (int i = 0; i < n; i++) {
            descs[i] = new SectionDesc(sectionX[i], 0, 0, 0,
                    AXIS_BASE * (i + 1) * 16L, GENERAL_BASE * (i + 1) * GeneralQuad.BYTE_SIZE,
                    9, 9, 0, -1, -1, -1);
            layers[i] = new TerrainSectionStore.LayerRange[]{
                    new TerrainSectionStore.LayerRange(0, 3, 0, 2),
                    new TerrainSectionStore.LayerRange(3, 2, 2, 1),
                    new TerrainSectionStore.LayerRange(5, 4, 3, 6)};
            slots[i] = i;
        }
        TerrainSectionStore.SlotTableSnapshot table = new TerrainSectionStore.SlotTableSnapshot(
                1L, 1L, 1L, descs, layers, faceCounts, new float[n][], new boolean[n],
                new int[n * 3], slots, n, slots, n, n);
        PackTerrainSnapshot.ViewSnapshot view = new PackTerrainSnapshot.ViewSnapshot(
                new CameraPose(8.0, 8.0, 8.0, 0.0f, 0.0f), allPassFrustum(), 0.0f, 1L);
        return new PackTerrainSnapshot(1L, 0, table, view, null, null, -1.0f, null, null);
    }

    private static List<int[]> emit(TerrainPassKind kind, int... sectionX) {
        List<int[]> commands = new ArrayList<>();
        SnapshotPackTerrainDriver driver = new SnapshotPackTerrainDriver(snapshot(sectionX),
                (cmd, k, packed, offset, count) -> {
                    for (int i = offset; i < offset + count; i++) {
                        commands.add(new int[]{packed[i * 4], packed[i * 4 + 1],
                                packed[i * 4 + 2], packed[i * 4 + 3]});
                    }
                });
        driver.recordTerrainDrawsInScope(null, kind, null);
        return commands;
    }

    @Test
    @DisplayName("translucent draws start at the section's slab base plus the layer offset")
    void translucentDrawsCarryTheSlabBase() {
        List<int[]> commands = emit(TerrainPassKind.MAIN_TRANSLUCENT, 0);
        assertEquals(2, commands.size());
        assertArrayEquals(new int[]{4 * 6, 1000 + 5, 0, 0}, commands.get(0), "axis stream");
        assertArrayEquals(new int[]{6 * 6, 500 + 3, 0, 1}, commands.get(1), "general stream");
    }

    @Test
    @DisplayName("the CPU fallback of the opaque layers carries the slab base too")
    void opaqueDrawsCarryTheSlabBase() {
        List<int[]> commands = emit(TerrainPassKind.MAIN_CUTOUT, 0);
        assertArrayEquals(new int[]{2 * 6, 1000 + 3, 0, 0}, commands.get(0), "axis stream");
        assertArrayEquals(new int[]{1 * 6, 500 + 2, 0, 1}, commands.get(1), "general stream");
    }

    @Test
    @DisplayName("main translucent sections are emitted back to front")
    void translucentSectionsAreBackToFront() {
        List<int[]> commands = emit(TerrainPassKind.MAIN_TRANSLUCENT, 1, 5, 0, 3);
        int[] slots = commands.stream().filter(c -> c[3] == 0).mapToInt(c -> c[2]).toArray();
        assertArrayEquals(new int[]{1, 3, 0, 2}, slots);
    }
}

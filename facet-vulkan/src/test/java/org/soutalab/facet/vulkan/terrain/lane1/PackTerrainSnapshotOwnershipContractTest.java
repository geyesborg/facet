package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * #1822 (Fly/upload tail): {@code PackTerrainSnapshot.captureFrom} gathers the
 * shadow block entities into a fresh list it owns outright, once per frame.
 * The snapshot constructor then defensively copied that list a second time -
 * one extra list plus backing array per frame on the snapshot capture path.
 * The capture path now transfers ownership instead. These tests execute both
 * constructor forms and judge by observable state: the public form must stay
 * isolated from later caller mutation (the defensive copy is its contract),
 * while the ownership form must alias the handed-over list (no copy is made)
 * and still expose it as unmodifiable.
 */
class PackTerrainSnapshotOwnershipContractTest {

    private static PackTerrainSnapshot.ShadowBlockEntitySnapshot entity(int x) {
        return new PackTerrainSnapshot.ShadowBlockEntitySnapshot(x, 64, -x, 7);
    }

    private static PackTerrainSnapshot snapshot(List<PackTerrainSnapshot.ShadowBlockEntitySnapshot> list,
                                                boolean takeOwnership) {
        return new PackTerrainSnapshot(
                1L, 0, TerrainSectionStore.SlotTableSnapshot.EMPTY,
                null, null, null, 0.0f, null, list, false, false, takeOwnership);
    }

    @Test
    @DisplayName("public form: later mutation of the caller's list does not leak into the snapshot")
    void publicFormDefensivelyCopies() {
        List<PackTerrainSnapshot.ShadowBlockEntitySnapshot> source = new ArrayList<>();
        source.add(entity(1));
        PackTerrainSnapshot snap = new PackTerrainSnapshot(
                1L, 0, TerrainSectionStore.SlotTableSnapshot.EMPTY,
                null, null, null, 0.0f, null, source);
        source.add(entity(2));
        source.remove(0);
        assertEquals(List.of(entity(1)), snap.shadowBlockEntities(),
                "the public constructor keeps its defensive copy");
    }

    @Test
    @DisplayName("ownership form: the handed-over list is aliased, not copied")
    void ownershipFormAliases() {
        List<PackTerrainSnapshot.ShadowBlockEntitySnapshot> gathered = new ArrayList<>();
        gathered.add(entity(3));
        PackTerrainSnapshot snap = snapshot(gathered, true);
        gathered.add(entity(4));
        assertEquals(List.of(entity(3), entity(4)), snap.shadowBlockEntities(),
                "ownership transfer means the snapshot reads the very list captureFrom built");
    }

    @Test
    @DisplayName("ownership form: the exposed list is still unmodifiable")
    void ownershipFormIsUnmodifiable() {
        List<PackTerrainSnapshot.ShadowBlockEntitySnapshot> gathered = new ArrayList<>();
        gathered.add(entity(5));
        PackTerrainSnapshot snap = snapshot(gathered, true);
        assertThrows(UnsupportedOperationException.class,
                () -> snap.shadowBlockEntities().add(entity(6)));
    }

    @Test
    @DisplayName("both forms: an empty gather stays the shared empty list")
    void emptyStaysEmpty() {
        assertEquals(List.of(), snapshot(new ArrayList<>(), true).shadowBlockEntities());
        assertEquals(List.of(), snapshot(null, true).shadowBlockEntities());
        assertEquals(List.of(), snapshot(new ArrayList<>(), false).shadowBlockEntities());
    }
}

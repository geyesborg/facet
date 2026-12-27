package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contracts for the #1822 next19 seats: census #24 (PackFrameCorrespondence's
 * Long boxing) and census #33 (PackFrameEnvironment's Optional wrappers).
 * The correspondence pending store is now a primitive ring and the executor's
 * texture paths use the nullable resolver; both must reproduce the exact
 * semantics of the shapes they replaced. All device-free.
 */
class Pack1822Next19ContractTest {

    private static long counter(String summary, String key) {
        int at = summary.indexOf(key + "=");
        int start = at + key.length() + 1;
        int end = start;
        while (end < summary.length() && Character.isDigit(summary.charAt(end))) {
            end++;
        }
        return Long.parseLong(summary.substring(start, end));
    }

    @Test
    void reNotingAFrameUpdatesItsMaskInPlace() {
        int sizeBefore = PackFrameCorrespondence.pendingSizeForTest();
        String before = PackFrameCorrespondence.summary();
        // First note has no final stage; the re-note replaces the mask, so the
        // present must count as a pack present and the store must not grow.
        PackFrameCorrespondence.notePackFrame(1_900_001L, List.of("begin"), false);
        int sizeAfterFirst = PackFrameCorrespondence.pendingSizeForTest();
        PackFrameCorrespondence.notePackFrame(1_900_001L, List.of("final"), false);
        // The re-note updates in place: the store does not grow a second entry.
        assertEquals(sizeAfterFirst, PackFrameCorrespondence.pendingSizeForTest());
        PackFrameCorrespondence.notePresent(1_900_001L, 1L, 0, true);
        String after = PackFrameCorrespondence.summary();
        assertEquals(1, counter(after, "presentPack") - counter(before, "presentPack"));
        assertTrue(PackFrameCorrespondence.pendingSizeForTest() <= sizeBefore);
    }

    @Test
    void pendingStoreIsBoundedAndEvictsTheEldest() {
        for (long id = 1_910_000L; id < 1_910_300L; id++) {
            PackFrameCorrespondence.notePackFrame(id, List.of("final"), false);
        }
        assertTrue(PackFrameCorrespondence.pendingSizeForTest() <= 256);
        String before = PackFrameCorrespondence.summary();
        // The eldest noted frame was evicted by the cap: its present is normal.
        PackFrameCorrespondence.notePresent(1_910_000L, 1L, 0, true);
        // The newest frame is still on record: its present is a pack present.
        PackFrameCorrespondence.notePresent(1_910_299L, 1L, 0, true);
        String after = PackFrameCorrespondence.summary();
        assertEquals(1, counter(after, "presentPack") - counter(before, "presentPack"));
        assertEquals(1, counter(after, "presentNormal") - counter(before, "presentNormal"));
    }

    @Test
    void nullableResolverMatchesTheOptionalForm() {
        var atlas = new PackFrameEnvironment.ResolvedTexture(11L, 12L);
        var lightmap = new PackFrameEnvironment.ResolvedTexture(21L, 22L);
        var normals = new PackFrameEnvironment.ResolvedTexture(31L, 32L);

        assertSame(atlas, PackFrameEnvironment.resolveOutsidePlanOrNull(
                "tex", atlas, lightmap, normals, null));
        assertSame(atlas, PackFrameEnvironment.resolveOutsidePlanOrNull(
                "gtexture", atlas, lightmap, normals, null));
        assertSame(lightmap, PackFrameEnvironment.resolveOutsidePlanOrNull(
                "lightmap", atlas, lightmap, normals, null));
        assertSame(normals, PackFrameEnvironment.resolveOutsidePlanOrNull(
                "normals", atlas, lightmap, normals, null));
        assertNull(PackFrameEnvironment.resolveOutsidePlanOrNull(
                "specular", atlas, lightmap, normals, null));
        assertNull(PackFrameEnvironment.resolveOutsidePlanOrNull(
                "colortex0", atlas, lightmap, normals, null));
        assertNull(PackFrameEnvironment.resolveOutsidePlanOrNull(
                null, atlas, lightmap, normals, null));
        assertNull(PackFrameEnvironment.resolveOutsidePlanOrNull(
                "tex", null, lightmap, normals, null));
        // The Optional form stays and agrees.
        assertEquals(Optional.of(atlas), PackFrameEnvironment.resolveOutsidePlan(
                "tex", atlas, lightmap, normals, null));
        assertEquals(Optional.empty(), PackFrameEnvironment.resolveOutsidePlan(
                "specular", atlas, lightmap, normals, null));
    }

    @Test
    void snapshotTextureOrNullAnswersWithoutTheOptionalForm() {
        var atlas = new PackFrameEnvironment.ResolvedTexture(11L, 12L);
        var lightmap = new PackFrameEnvironment.ResolvedTexture(21L, 22L);
        var snapshot = new PackFrameEnvironmentSnapshot(
                null, null, null, null, 0f, null, false, null, null,
                atlas, lightmap, null, null);
        assertSame(atlas, snapshot.textureOrNull("tex"));
        assertSame(lightmap, snapshot.textureOrNull("lightmap"));
        assertNull(snapshot.textureOrNull("normals"));
        assertNull(snapshot.textureOrNull("noisetex"));
        assertEquals(snapshot.texture("tex"), Optional.of(atlas));
        // copyOf returns the snapshot itself, so no re-wrap happens per frame.
        assertSame(snapshot, PackFrameEnvironmentSnapshot.copyOf(snapshot));
    }
}

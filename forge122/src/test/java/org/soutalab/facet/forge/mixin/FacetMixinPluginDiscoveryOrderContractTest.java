package org.soutalab.facet.forge.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Discovery collects the companion mixins into a {@code HashSet} fed by a
 * filesystem walk, and {@code PatchGate} preserves whatever order discovery
 * hands it - so the list Mixin registers (and the patch census prints) used
 * to come out in hash-bucket order over a filesystem-dependent walk. The
 * plugin now settles the order itself: sorted by relative name, so the same
 * jar registers the same list in the same order on every launch, with
 * membership unchanged.
 */
class FacetMixinPluginDiscoveryOrderContractTest {

    @Test
    void discoveredMixinsComeOutInNameOrderNotBucketOrder() {
        Set<String> possible = new HashSet<>(List.of(
                "terrain.RenderChunkMixin",
                "core.MinecraftMixin",
                "entity.RenderManagerMixin",
                "core.GLAllocationMixin",
                "hud.GuiIngameMixin",
                "core.SplashProgressMixin"));

        assertEquals(List.of(
                "core.GLAllocationMixin",
                "core.MinecraftMixin",
                "core.SplashProgressMixin",
                "entity.RenderManagerMixin",
                "hud.GuiIngameMixin",
                "terrain.RenderChunkMixin"),
                FacetMixinPlugin.discoveryOrder(possible));
    }

    @Test
    void theSameSetDiscoveredInAnotherWalkOrderRegistersIdentically() {
        List<String> names = List.of(
                "core.MinecraftMixin", "entity.RenderManagerMixin",
                "hud.GuiIngameMixin", "terrain.RenderChunkMixin");
        Set<String> forward = new LinkedHashSet<>(names);
        Set<String> backward = new LinkedHashSet<>();
        for (int i = names.size() - 1; i >= 0; i--) {
            backward.add(names.get(i));
        }

        assertEquals(FacetMixinPlugin.discoveryOrder(forward),
                FacetMixinPlugin.discoveryOrder(backward));
        assertEquals(names, FacetMixinPlugin.discoveryOrder(backward),
                "membership is exactly the discovered set, nothing added or dropped");
    }

    @Test
    void orderingIsPlainNameOrderAndTheInputSetIsLeftAlone() {
        // Natural String order: an uppercase segment sorts before a lowercase
        // one, pinned so a future comparator change is a deliberate act.
        Set<String> possible = new LinkedHashSet<>(List.of(
                "core.aMixin", "core.ZMixin", "Core.BMixin"));
        Set<String> snapshot = new LinkedHashSet<>(possible);

        List<String> discovered = FacetMixinPlugin.discoveryOrder(possible);

        assertEquals(List.of("Core.BMixin", "core.ZMixin", "core.aMixin"), discovered);
        assertEquals(snapshot, possible, "the discovered set is not modified");
        discovered.clear();
        assertEquals(snapshot, possible, "the returned list is the caller's own");
    }

    @Test
    void emptyAndSingleDiscoveryStayExact() {
        assertEquals(List.of(), FacetMixinPlugin.discoveryOrder(Set.of()));
        assertEquals(List.of("core.MinecraftMixin"),
                FacetMixinPlugin.discoveryOrder(Set.of("core.MinecraftMixin")));
        assertTrue(FacetMixinPlugin.discoveryOrder(new HashSet<>()).isEmpty());
    }
}

package org.soutalab.facet.core.frame;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #429 section 2 contract: the static block-entity bake table is the 1.12.2 vanilla TESR set
 * with the request's dispositions (not EBE's list, whose bells and pots do not exist here), the
 * compatibility guard refuses a mod's replacement renderer, the two-layer switch keeps an
 * animating block entity on its TESR, and a missing geometry source is a counted fallback rather
 * than a dropped draw.
 */
class StaticBlockEntityBakeTest {

    @Test
    void theTableIsTheFourteenVanillaRenderersWithNoDuplicates() {
        List<StaticBlockEntityBake.Entry> entries = StaticBlockEntityBake.entries();
        assertEquals(14, entries.size(), "1.12.2 registers fourteen vanilla tile-entity renderers");
        Set<String> names = new HashSet<>();
        for (StaticBlockEntityBake.Entry entry : entries) {
            assertTrue(names.add(entry.vanillaRenderer()), entry.vanillaRenderer() + " listed twice");
            assertNotNull(entry.mode(), entry.vanillaRenderer() + " has no disposition");
            assertTrue(entry.reason() != null && !entry.reason().isBlank(),
                    entry.vanillaRenderer() + " must state the reason, so the table reads as a specification");
        }
    }

    @Test
    void theDispositionsFollowTheRequestedSplit() {
        // FULL: no animation at all.
        for (String renderer : List.of("TileEntityBedRenderer", "TileEntitySignRenderer")) {
            assertEquals(StaticBlockEntityBake.Mode.FULL, mode(renderer), renderer);
        }
        // TWO_LAYER: a settled pose bakes, a running animation does not.
        for (String renderer : List.of("TileEntityChestRenderer", "TileEntityEnderChestRenderer",
                "TileEntityShulkerBoxRenderer")) {
            assertEquals(StaticBlockEntityBake.Mode.TWO_LAYER, mode(renderer), renderer);
        }
        // CONDITIONAL: static shape, texture that is not ready at bake time.
        for (String renderer : List.of("TileEntityBannerRenderer", "TileEntitySkullRenderer")) {
            assertEquals(StaticBlockEntityBake.Mode.CONDITIONAL, mode(renderer), renderer);
        }
        // NOT_BAKED: the dynamic element is continuous.
        for (String renderer : List.of("TileEntityEnchantmentTableRenderer",
                "TileEntityMobSpawnerRenderer", "TileEntityBeaconRenderer",
                "TileEntityEndPortalRenderer", "TileEntityEndGatewayRenderer")) {
            assertEquals(StaticBlockEntityBake.Mode.NOT_BAKED, mode(renderer), renderer);
        }
        // NOT_ELIGIBLE: there is no static face to bake.
        for (String renderer : List.of("TileEntityPistonRenderer", "TileEntityStructureRenderer")) {
            assertEquals(StaticBlockEntityBake.Mode.NOT_ELIGIBLE, mode(renderer), renderer);
        }
    }

    private static StaticBlockEntityBake.Mode mode(String renderer) {
        StaticBlockEntityBake.Entry entry = StaticBlockEntityBake.entryFor(renderer);
        assertNotNull(entry, renderer + " must be in the table");
        return entry.mode();
    }

    @Test
    void aModRendererIsNeverBaked() {
        // The compatibility guard: another mod's chest renderer must keep drawing it.
        assertEquals(StaticBlockEntityBake.Route.TESR_MOD_RENDERER,
                StaticBlockEntityBake.route("TileEntityChestRenderer", false, false, true),
                "a replaced renderer is refused even with geometry available");
    }

    @Test
    void anAnimatingTwoLayerBlockEntityKeepsItsTesr() {
        assertEquals(StaticBlockEntityBake.Route.TESR_ANIMATING,
                StaticBlockEntityBake.route("TileEntityChestRenderer", true, true, true));
        assertEquals(StaticBlockEntityBake.Route.BAKE,
                StaticBlockEntityBake.route("TileEntityChestRenderer", true, false, true),
                "a settled lid is baked geometry");
    }

    @Test
    void noGeometryFallsBackToTheTesrAndIsCounted() {
        assertEquals(StaticBlockEntityBake.Route.TESR_NO_GEOMETRY,
                StaticBlockEntityBake.route("TileEntityBedRenderer", true, false, false),
                "without a producer the TESR still draws: never a blank block");
    }

    @Test
    void continuousAnimationsAndIneligibleKindsNeverBake() {
        assertEquals(StaticBlockEntityBake.Route.TESR,
                StaticBlockEntityBake.route("TileEntityEnchantmentTableRenderer", true, false, true),
                "the floating book is a continuous animation, not a bake");
        assertEquals(StaticBlockEntityBake.Route.TESR,
                StaticBlockEntityBake.route("TileEntityPistonRenderer", true, false, true));
        assertEquals(StaticBlockEntityBake.Route.TESR,
                StaticBlockEntityBake.route("SomeModRenderer", true, false, true),
                "an unknown renderer is not in the table, so it keeps the TESR");
        assertNull(StaticBlockEntityBake.entryFor(null));
    }

    @Test
    void qualifiedNamesResolveToTheSameRow() {
        assertEquals(StaticBlockEntityBake.Mode.FULL,
                StaticBlockEntityBake.entryFor(
                        "net.minecraft.client.renderer.tileentity.TileEntitySignRenderer").mode());
    }

    @Test
    void theCensusCarriesEveryRoute() {
        StaticBlockEntityBake.Census census = new StaticBlockEntityBake.Census();
        census.note(StaticBlockEntityBake.Route.BAKE);
        census.note(StaticBlockEntityBake.Route.TESR_NO_GEOMETRY);
        census.note(StaticBlockEntityBake.Route.TESR_NO_GEOMETRY);
        assertEquals(1L, census.count(StaticBlockEntityBake.Route.BAKE));
        assertEquals(2L, census.count(StaticBlockEntityBake.Route.TESR_NO_GEOMETRY));
        assertEquals(0L, census.count(StaticBlockEntityBake.Route.TESR_ANIMATING));
        String line = census.line("42");
        assertTrue(line.contains("frame=42") && line.contains("bake=1")
                        && line.contains("tesr_no_geometry=2") && line.contains("tesr_animating=0"),
                line);
        census.reset();
        assertEquals(0L, census.count(StaticBlockEntityBake.Route.BAKE));
    }

    @Test
    void invalidationRuleSeparatesRemeshFromAnimationRouteSwitch() {
        // #429 section 2: lid/shulker opening switches route without remeshing; structural
        // changes (chest single<->double, banner pattern, skull skin, bed/sign edit) remesh.
        assertEquals(StaticBlockEntityBake.InvalidationAction.SWITCH_TO_TESR,
                StaticBlockEntityBake.invalidationAction(StaticBlockEntityBake.Mode.TWO_LAYER, true));
        assertEquals(StaticBlockEntityBake.InvalidationAction.REMESH_SECTION,
                StaticBlockEntityBake.invalidationAction(StaticBlockEntityBake.Mode.TWO_LAYER, false));
        assertEquals(StaticBlockEntityBake.InvalidationAction.REMESH_SECTION,
                StaticBlockEntityBake.invalidationAction(StaticBlockEntityBake.Mode.FULL, false));
        assertEquals(StaticBlockEntityBake.InvalidationAction.REMESH_SECTION,
                StaticBlockEntityBake.invalidationAction(StaticBlockEntityBake.Mode.CONDITIONAL, false));
        assertEquals(StaticBlockEntityBake.InvalidationAction.NONE,
                StaticBlockEntityBake.invalidationAction(StaticBlockEntityBake.Mode.NOT_BAKED, true));
        assertEquals(StaticBlockEntityBake.InvalidationAction.NONE,
                StaticBlockEntityBake.invalidationAction(StaticBlockEntityBake.Mode.NOT_ELIGIBLE, false));
        assertEquals(StaticBlockEntityBake.InvalidationAction.NONE,
                StaticBlockEntityBake.invalidationAction(null, false));
    }
}

package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.tileentity.TileEntityBedRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityChestRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityEnchantmentTableRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityEnderChestRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityShulkerBoxRenderer;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBed;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityEnchantmentTable;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.tileentity.TileEntityShulkerBox;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.StaticBlockEntityBake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for {@link StaticBlockEntityRouter} (#429 section 2): verifies the Forge 1.12.2
 * vanilla-renderer compatibility guard, two-layer animation detection for chests/ender chests/
 * shulker boxes, geometry-source routing, and per-frame census accounting.
 */
class StaticBlockEntityRouterTest {

    /** A mod subclass of the vanilla chest renderer must be caught by the compatibility guard. */
    private static final class ModReplacementChestRenderer extends TileEntityChestRenderer {
    }

    /** A custom mod renderer unrelated to vanilla TESRs must keep the TESR route. */
    private static final class UnknownModRenderer extends TileEntitySpecialRenderer<TileEntity> {
    }

    private static final StaticBlockEntityBake.GeometrySource ALWAYS_BAKED =
            (x, y, z, kind) -> true;
    private static final StaticBlockEntityBake.GeometrySource NEVER_BAKED =
            (x, y, z, kind) -> false;

    @Test
    void compatibilityGuardAcceptsVanillaAndRefusesModSubclass() {
        assertTrue(StaticBlockEntityRouter.isVanillaRenderer(TileEntityBedRenderer.class));
        assertTrue(StaticBlockEntityRouter.isVanillaRenderer(TileEntityChestRenderer.class));
        assertFalse(StaticBlockEntityRouter.isVanillaRenderer(ModReplacementChestRenderer.class),
                "a mod subclassing a vanilla TESR must not pass the vanilla guard");
        assertFalse(StaticBlockEntityRouter.isVanillaRenderer(UnknownModRenderer.class));
        assertFalse(StaticBlockEntityRouter.isVanillaRenderer(null));
    }

    @Test
    void modReplacementRendererRoutesToTesrModRendererEvenWhenGeometryExists() {
        TileEntityChest chest = new TileEntityChest();
        chest.setPos(new BlockPos(1, 2, 3));
        StaticBlockEntityBake.Census census = new StaticBlockEntityBake.Census();

        StaticBlockEntityBake.Route route = StaticBlockEntityRouter.decide(
                chest, ModReplacementChestRenderer.class, ALWAYS_BAKED, census);
        assertEquals(StaticBlockEntityBake.Route.TESR_MOD_RENDERER, route);
        assertEquals(1L, census.count(StaticBlockEntityBake.Route.TESR_MOD_RENDERER));

        // Unknown mod TESR instance keeps TESR route and shouldInvokeTesr returns true.
        assertTrue(StaticBlockEntityRouter.shouldInvokeTesr(
                chest, new UnknownModRenderer(), ALWAYS_BAKED, null));
    }

    @Test
    void chestAndEnderChestSwitchToTesrWhileLidAnimates() {
        TileEntityChest chest = new TileEntityChest();
        chest.setPos(new BlockPos(4, 5, 6));

        // Settled lid with baked geometry -> BAKE.
        assertFalse(StaticBlockEntityRouter.isAnimating(chest));
        assertEquals(StaticBlockEntityBake.Route.BAKE,
                StaticBlockEntityRouter.decide(chest, TileEntityChestRenderer.class, ALWAYS_BAKED, null));

        // Settled lid without geometry -> TESR_NO_GEOMETRY.
        assertEquals(StaticBlockEntityBake.Route.TESR_NO_GEOMETRY,
                StaticBlockEntityRouter.decide(chest, TileEntityChestRenderer.class, NEVER_BAKED, null));
        assertEquals(StaticBlockEntityBake.Route.TESR_NO_GEOMETRY,
                StaticBlockEntityRouter.decide(chest, TileEntityChestRenderer.class, null, null));

        // Opening lid -> TESR_ANIMATING (switches route without remeshing).
        chest.lidAngle = 0.25f;
        assertTrue(StaticBlockEntityRouter.isAnimating(chest));
        assertEquals(StaticBlockEntityBake.Route.TESR_ANIMATING,
                StaticBlockEntityRouter.decide(chest, TileEntityChestRenderer.class, ALWAYS_BAKED, null));

        // Ender chest behaves identically.
        TileEntityEnderChest ender = new TileEntityEnderChest();
        ender.setPos(new BlockPos(7, 8, 9));
        assertFalse(StaticBlockEntityRouter.isAnimating(ender));
        assertEquals(StaticBlockEntityBake.Route.BAKE,
                StaticBlockEntityRouter.decide(ender, TileEntityEnderChestRenderer.class, ALWAYS_BAKED, null));
        ender.prevLidAngle = 0.1f;
        assertTrue(StaticBlockEntityRouter.isAnimating(ender));
        assertEquals(StaticBlockEntityBake.Route.TESR_ANIMATING,
                StaticBlockEntityRouter.decide(ender, TileEntityEnderChestRenderer.class, ALWAYS_BAKED, null));
    }

    @Test
    void shulkerBoxBakesOnlyWhenClosedAndGeometryExists() {
        TileEntityShulkerBox shulker = new TileEntityShulkerBox();
        shulker.setPos(new BlockPos(10, 11, 12));
        // Fresh TileEntityShulkerBox starts in AnimationStatus.CLOSED.
        assertFalse(StaticBlockEntityRouter.isAnimating(shulker));
        assertEquals(StaticBlockEntityBake.Route.BAKE,
                StaticBlockEntityRouter.decide(shulker, TileEntityShulkerBoxRenderer.class, ALWAYS_BAKED, null));
        assertEquals(StaticBlockEntityBake.Route.TESR_NO_GEOMETRY,
                StaticBlockEntityRouter.decide(shulker, TileEntityShulkerBoxRenderer.class, null, null));
    }

    @Test
    void bedFullBakeAndEnchantmentTableNotBakedRecordCensus() {
        StaticBlockEntityBake.Census census = new StaticBlockEntityBake.Census();
        TileEntityBed bed = new TileEntityBed();
        bed.setPos(new BlockPos(1, 64, 1));
        TileEntityEnchantmentTable table = new TileEntityEnchantmentTable();
        table.setPos(new BlockPos(2, 64, 2));

        assertEquals(StaticBlockEntityBake.Route.BAKE,
                StaticBlockEntityRouter.decide(bed, TileEntityBedRenderer.class, ALWAYS_BAKED, census));
        assertEquals(StaticBlockEntityBake.Route.TESR,
                StaticBlockEntityRouter.decide(
                        table, TileEntityEnchantmentTableRenderer.class, ALWAYS_BAKED, census));
        assertEquals(1L, census.count(StaticBlockEntityBake.Route.BAKE));
        assertEquals(1L, census.count(StaticBlockEntityBake.Route.TESR));
    }
}

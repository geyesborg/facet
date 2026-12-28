package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.soutalab.facet.forge.FacetWorldCaches;
import org.soutalab.facet.forge.terrain.FacetTerrainDriver;
import org.soutalab.facet.forge.terrain.RenderGlobalDriverHolder;
import org.soutalab.facet.impl.FacetLightCache;

/**
 * Runs the world-exit funnel summary and the world-boundary cache reset when a client
 * world is loaded or unloaded.
 * <p>
 * Both {@code loadWorld} overloads are hooked at their head, in the same shape as
 * {@link MinecraftWorldAssignedWatchMixin}. On a {@code null} world the combined-light
 * funnel's final summary is printed (see
 * {@link FacetLightCache#printFunnelSummaryOnWorldExit()} for the once-per-world guard);
 * this exit print is the in-game outlet that replaced the JVM shutdown hook, whose output
 * never reached the validation harness's captured console (item 430's
 * {@code funnelRaised} among them). Every load - a switch to a non-null world and the
 * null exit alike - also resets the process-wide world caches, so no old
 * {@code WorldClient} is retained and no old-world answer survives into the next world
 * even if the RenderGlobal boundary seat did not run. On the null exit the terrain
 * driver's final {@code FACET_BAKE_CENSUS} dump also runs here, ahead of the vanilla
 * teardown wait, idempotent with the driver's own {@code setWorld(null)} seat.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftFunnelSummaryMixin {

    @Inject(method = "func_71403_a", at = @At("HEAD"), require = 0)
    private void facet$printFunnelSummaryOnWorldExit(WorldClient world, CallbackInfo info) {
        if (world == null) {
            FacetLightCache.printFunnelSummaryOnWorldExit();
            facet$printFinalBakeCensusOnWorldExit();
        }
        FacetWorldCaches.resetWorldState();
    }

    @Inject(method = "func_71353_a", at = @At("HEAD"), require = 0)
    private void facet$printFunnelSummaryOnWorldExitWithMessage(WorldClient world, String loadingMessage, CallbackInfo info) {
        if (world == null) {
            FacetLightCache.printFunnelSummaryOnWorldExit();
            facet$printFinalBakeCensusOnWorldExit();
        }
        FacetWorldCaches.resetWorldState();
    }

    /** Prints the terrain driver's end-of-run bake census from the game's own exit sequence. */
    private static void facet$printFinalBakeCensusOnWorldExit() {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft == null) {
            return;
        }
        Object renderGlobal = minecraft.renderGlobal;
        if (renderGlobal instanceof RenderGlobalDriverHolder) {
            FacetTerrainDriver driver =
                    ((RenderGlobalDriverHolder) renderGlobal).facet$terrainDriver();
            if (driver != null) {
                driver.printFinalBakeCensus();
            }
        }
    }
}

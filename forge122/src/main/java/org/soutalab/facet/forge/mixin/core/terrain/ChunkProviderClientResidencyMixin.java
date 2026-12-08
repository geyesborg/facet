package org.soutalab.facet.forge.mixin.core.terrain;

import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.soutalab.facet.forge.terrain.FacetTerrainDriver;

/**
 * The event-driven residency seats (redesign PR-1): chunk load/unload events for the
 * terrain driver, replacing its per-tick loaded-set diff while the
 * {@code facet.terrain.eventResidency} probe is on.
 * <p>
 * Both hooks sit at RETURN, against the provider map's own state transitions: in
 * 1.12.2 {@code loadChunk} has put the new chunk into the map and marked it loaded by
 * then, and {@code unloadChunk} has already removed the chunk from the map (the
 * removal is synchronous in this version - there is no unload queue or tick drain to
 * wait for). The unload hook therefore reads exactly the transition the diff would
 * have read from the map. The load hook does not: it fires before the chunk-data
 * packet fills the chunk, so the chunk it returns is still empty and carries no
 * sections to register - the driver takes the lifecycle bookkeeping (the
 * block-entity index) here and registers an arrival's sections at the packet's own
 * render-update mark instead, the first seat after {@code fillChunk}
 * ({@code FacetTerrainDriver.reconcileArrivedColumn}, driven from the full-column
 * rebuild box). {@code WorldClient.doPreChunk} runs the provider call before its
 * render-update mark, which is what orders the unload event ahead of the mark that
 * reports it.
 * <p>
 * {@code require = 0} and a probe check at the head of each hook, the tick
 * instruments' rule: with the probe off (the default) the hooks are two comparisons
 * and the game runs the diff exactly as before; a differently shaped tree loses the
 * events, not the game.
 */
@Mixin(ChunkProviderClient.class)
public abstract class ChunkProviderClientResidencyMixin {

    @Inject(method = "loadChunk", at = @At("RETURN"), require = 0)
    private void facet$chunkLoaded(int chunkX, int chunkZ,
                                   CallbackInfoReturnable<Chunk> cir) {
        if (!FacetTerrainDriver.EVENT_RESIDENCY) {
            return;
        }
        FacetTerrainDriver driver = FacetTerrainDriver.instanceNullable();
        if (driver != null) {
            driver.onChunkLoaded(cir.getReturnValue());
        }
    }

    @Inject(method = "unloadChunk", at = @At("RETURN"), require = 0)
    private void facet$chunkUnloaded(int chunkX, int chunkZ, CallbackInfo ci) {
        if (!FacetTerrainDriver.EVENT_RESIDENCY) {
            return;
        }
        FacetTerrainDriver driver = FacetTerrainDriver.instanceNullable();
        if (driver != null) {
            driver.onChunkUnloaded(chunkX, chunkZ);
        }
    }
}

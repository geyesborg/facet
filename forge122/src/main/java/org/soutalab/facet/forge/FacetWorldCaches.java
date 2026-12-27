package org.soutalab.facet.forge;

import org.soutalab.facet.forge.hud.HudCacheController;
import org.soutalab.facet.forge.mcpatcher.FacetCustomSky;
import org.soutalab.facet.forge.terrain.ForgeSectionScanner;
import org.soutalab.facet.impl.FacetLightCache;
import org.soutalab.facet.impl.render.FacetRenderSettings;
import org.soutalab.facet.impl.render.entity.EntityGatherer;
import org.soutalab.facet.impl.render.entity.EntityMembershipEpoch;

/**
 * The process-wide caches that either retain a client {@code World} or hold values
 * derived from it. Every client world boundary - loading a new world (dimension
 * switch or rejoin) and unloading one - runs {@link #resetWorldState()} before any
 * frame or lookup of the next world, so no old world reference stays pinned and no
 * old-world answer can be served in the new world.
 * <p>
 * Call seats: {@code Minecraft.loadWorld} (both overloads) at its head, and
 * {@code FacetTerrainDriver.setWorld} (the existing {@code RenderGlobal}
 * world-boundary hook) when the driver's world actually changes. World joins,
 * dimension switches and exits all pass through those seats; chunk-only events do
 * not, so a same-world chunk mutation never clears these caches.
 */
public final class FacetWorldCaches {

    private FacetWorldCaches() {
    }

    /** Clears and releases every cache that retains a client world or world-derived state. */
    public static void resetWorldState() {
        HudCacheController.INSTANCE.resetWorldState();
        FacetCustomSky.resetWorldState();
        ShaderFrameStateFeeder.resetWorldState();
        FacetLightCache.resetWorldState();
        ForgeSectionScanner.resetWorldState();
        FacetRenderSettings.particleLightCache().clear();
        EntityGatherer.clearAllOnWorldBoundary();
        EntityMembershipEpoch.resetWorldState();
    }
}

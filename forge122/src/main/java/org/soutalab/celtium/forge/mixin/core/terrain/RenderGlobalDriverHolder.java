package org.soutalab.celtium.forge.mixin.core.terrain;

import org.soutalab.celtium.forge.terrain.CeltiumTerrainDriver;

/**
 * The hand-off between the two mixin classes that share {@code RenderGlobal}.
 * {@link RenderGlobalMixin} owns the terrain driver: it creates one per RenderGlobal
 * instance, because a mod may build a RenderGlobal of its own and only the game's instance
 * may drive the renderer (see {@code celtium$isGameRenderGlobal} there). The body anchors
 * that live in {@link RenderGlobalAnchorMixin} read the driver through this interface,
 * cast at the use site - the merged class implements it, so no mixin has to shadow a field
 * another mixin contributed. The driver's static instance is not a substitute: it names
 * the last driver constructed, not this RenderGlobal's.
 */
public interface RenderGlobalDriverHolder {

    /** This RenderGlobal's terrain driver, created when the instance was constructed. */
    CeltiumTerrainDriver celtium$terrainDriver();
}

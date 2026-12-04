package org.soutalab.facet.forge.ui;

/**
 * Side-effect flags collected when applying video settings changes. The first three drive
 * the screen's apply side effects; {@link #REQUIRES_RESTART} has no apply action - it only
 * tells the description field that the value is read when the engine (re)creates the
 * resource it sizes, so the player knows a restart is what applies it.
 */
public enum OptionFlag {
    REQUIRES_RENDERER_RELOAD,
    REQUIRES_RENDERER_UPDATE,
    /** Only the mesh build pool size changes; built meshes stay valid (D-4). */
    REQUIRES_MESH_THREADS_UPDATE,
    REQUIRES_ASSET_RELOAD,
    REQUIRES_RESTART
}

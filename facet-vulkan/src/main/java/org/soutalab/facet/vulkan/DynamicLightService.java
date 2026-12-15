package org.soutalab.facet.vulkan;

/**
 * The shading-time dynamic light sources of the current frame: light that exists only because an entity
 * carries or emits it (a held torch, a dropped glowing item, a burning mob), which the world's baked
 * lightmap cannot know about because nothing was remeshed.
 * <p>
 * The mechanism is the one VulkanMod-Next (LGPL-3.0-or-later) implements for the same game version,
 * reimplemented here in this tree's shape: once per frame the implementation collects the sources
 * around the camera into a flat array of vec4s - xyz the camera-relative position, w the light level
 * on vanilla's 0..15 scale - and the terrain shader raises a vertex's baked block light by
 * {@code level - distance} per source, taking the maximum, through the game's own lightmap. The
 * falloff is therefore vanilla's own (one level per block) and the colour is the lightmap's, not an
 * added white.
 * <p>
 * A backend that draws terrain itself reads this service from the renderer, once per frame. An
 * implementation must be cheap enough to call every frame and must tolerate being called with no
 * world loaded (it then reports no sources).
 */
public interface DynamicLightService {

    /**
     * The most sources one frame may carry. The shader block is sized by this number; it matches
     * the light grid's own cap ({@code LightGridBuilder.MAX_LIGHTS} = 64), so a crowded scene no
     * longer flickers as a nearer 32 keep displacing each other (issue #1752, group 1).
     */
    int MAX_LIGHTS = 64;

    /**
     * The smallest gather reach, in blocks, and the reach used when no render distance is known.
     * The radius has to cover how far <em>lit ground can be seen</em>, not how far light reaches
     * (a level-15 source lights ground 15 blocks away, and that ground is visible from much
     * farther); VulkanMod-Next's recorded lesson, from shipping 24 and finding pools clipped at
     * the edge of view.
     */
    double GATHER_RADIUS = 32.0D;

    /**
     * The widest gather reach, in blocks: the light grid covers 256 blocks sideways around its
     * origin, so no source farther than 128 blocks sideways can ever reach a shaded cluster
     * (issue #1752, group 1). The gather follows the render distance up to this cap.
     */
    double MAX_GATHER_RADIUS = 128.0D;

    /** The tallest gather reach, in blocks: the light grid covers 128 blocks vertically. */
    double MAX_GATHER_VERTICAL = 64.0D;

    /**
     * How many blocks before the gather edge a source's level fades out over, instead of the
     * source switching on at full level the moment it crosses the edge (issue #1752, group 1).
     */
    double EDGE_FADE_BLOCKS = 16.0D;

    /**
     * The gather reach for a render distance, in blocks: the render distance itself, clamped to
     * [{@link #GATHER_RADIUS}, {@link #MAX_GATHER_RADIUS}].
     */
    static double gatherRadiusForRenderDistance(int renderDistanceChunks) {
        double reach = renderDistanceChunks * 16.0D;
        if (reach < GATHER_RADIUS) {
            return GATHER_RADIUS;
        }
        return Math.min(reach, MAX_GATHER_RADIUS);
    }

    /** The vertical half-extent of the gather volume for a reach: the reach, grid-capped. */
    static double gatherVerticalRadius(double radius) {
        return Math.min(radius, MAX_GATHER_VERTICAL);
    }

    /**
     * Whether a camera-relative offset lies inside the gather volume for a reach: an ellipsoid
     * whose horizontal semi-axis is the reach and whose vertical semi-axis is
     * {@link #gatherVerticalRadius}. The boundary itself is inside.
     */
    static boolean withinGatherRange(double dx, double dy, double dz, double radius) {
        double vertical = gatherVerticalRadius(radius);
        double horizontalTerm = (dx * dx + dz * dz) / (radius * radius);
        double verticalTerm = (dy * dy) / (vertical * vertical);
        return horizontalTerm + verticalTerm <= 1.0D;
    }

    /**
     * How far inside the gather edge a camera-relative offset sits, as a fraction of the full
     * level: 1 well inside, falling linearly to 0 at the edge over the last
     * {@link #EDGE_FADE_BLOCKS} blocks (measured along the ellipsoid, in reach-scaled blocks).
     * A gather multiplies a source's level by this so pools fade in instead of popping.
     */
    static double edgeFadeFactor(double dx, double dy, double dz, double radius) {
        double vertical = gatherVerticalRadius(radius);
        double t = Math.sqrt((dx * dx + dz * dz) / (radius * radius)
                + (dy * dy) / (vertical * vertical));
        double blocksInside = (1.0D - t) * radius;
        if (blocksInside <= 0.0D) {
            return 0.0D;
        }
        if (blocksInside >= EDGE_FADE_BLOCKS) {
            return 1.0D;
        }
        return blocksInside / EDGE_FADE_BLOCKS;
    }

    /** A service that never reports a source: the vanilla look, and the default everywhere. */
    DynamicLightService EMPTY = (out, cameraX, cameraY, cameraZ) -> 0;

    /**
     * Collects this frame's sources around the camera.
     *
     * @param out     receives {@code 4 * MAX_LIGHTS} floats: per source x, y, z (camera-relative) and
     *                the level; only the first {@code 4 * count} entries are written
     * @param cameraX the camera's world x for this frame
     * @param cameraY the camera's world y for this frame
     * @param cameraZ the camera's world z for this frame
     * @return how many sources were collected, {@code 0..MAX_LIGHTS}; the nearest sources win when
     *         more than {@link #MAX_LIGHTS} are in range
     */
    int gatherLights(float[] out, double cameraX, double cameraY, double cameraZ);
}

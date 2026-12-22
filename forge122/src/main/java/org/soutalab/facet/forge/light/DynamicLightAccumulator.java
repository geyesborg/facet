package org.soutalab.facet.forge.light;

/**
 * The selection half of a {@link org.soutalab.facet.vulkan.DynamicLightService} gather, kept free of game types so it can be
 * unit-tested: which sources survive the radius filter and the {@link DynamicLightService#MAX_LIGHTS}
 * cap, and the conversion of the survivors to camera-relative coordinates.
 * <p>
 * The cap rule is VulkanMod-Next's: when more sources are in range than the shader block holds, the
 * <em>farthest</em> are dropped - the nearest sources are the ones whose pools are on screen. A
 * candidate that is not nearer than the current farthest survivor is refused once the accumulator is
 * full, so a full accumulator's contents only ever improve.
 * <p>
 * Not thread-safe; one accumulator serves one gather at a time, and {@link #begin} resets it.
 */
public final class DynamicLightAccumulator {

    private final double[] world = new double[org.soutalab.facet.vulkan.DynamicLightService.MAX_LIGHTS * 3];
    private final double[] distanceSq = new double[org.soutalab.facet.vulkan.DynamicLightService.MAX_LIGHTS];
    private final float[] levels = new float[org.soutalab.facet.vulkan.DynamicLightService.MAX_LIGHTS];

    private double cameraX;
    private double cameraY;
    private double cameraZ;
    private double radius = org.soutalab.facet.vulkan.DynamicLightService.GATHER_RADIUS;
    private int count;
    /**
     * Slot of the farthest survivor (the first such slot, on ties), cached so a candidate
     * offered to a full accumulator is refused or accepted in O(1) instead of rescanning
     * every slot. Maintained on each store; rescanned only when the farthest slot itself
     * is replaced by a nearer source.
     */
    private int farthest;

    /** Starts a gather around the given camera position, discarding the previous frame's sources. */
    public void begin(double cameraX, double cameraY, double cameraZ) {
        begin(cameraX, cameraY, cameraZ,
                org.soutalab.facet.vulkan.DynamicLightService.GATHER_RADIUS);
    }

    /**
     * Starts a gather with an explicit reach (the render distance, grid-capped, as
     * {@code DynamicLightService.gatherRadiusForRenderDistance} computes it), discarding the
     * previous frame's sources.
     */
    public void begin(double cameraX, double cameraY, double cameraZ, double radius) {
        this.cameraX = cameraX;
        this.cameraY = cameraY;
        this.cameraZ = cameraZ;
        this.radius = radius;
        this.count = 0;
        this.farthest = 0;
    }

    /**
     * Offers one source at a world position. Sources with a non-positive level, and sources outside
     * {@link DynamicLightService#GATHER_RADIUS} of the camera, are ignored.
     */
    public void offer(double x, double y, double z, float level) {
        // !(level > 0) also refuses NaN, which <= would admit into a slot
        // and write back out of finish/copyWorldSources.
        if (!(level > 0.0F) || !Float.isFinite(level)) {
            return;
        }
        // Levels live on vanilla's 0..15 scale, the clamp every other seat
        // applies (policy overrides, stackLight): an offered 100 finished at
        // 100 and lit terrain far past a level-15 source's reach.
        level = Math.min(level, (float) DynamicLightPolicy.MAX_LEVEL);
        double dx = x - this.cameraX;
        double dy = y - this.cameraY;
        double dz = z - this.cameraZ;
        double candidateSq = dx * dx + dy * dy + dz * dz;
        if (!org.soutalab.facet.vulkan.DynamicLightService.withinGatherRange(dx, dy, dz, this.radius)) {
            return;
        }
        if (this.count < org.soutalab.facet.vulkan.DynamicLightService.MAX_LIGHTS) {
            int slot = this.count++;
            store(slot, x, y, z, level, candidateSq);
            if (slot == 0 || candidateSq > this.distanceSq[this.farthest]) {
                this.farthest = slot;
            }
            return;
        }
        if (candidateSq < this.distanceSq[this.farthest]) {
            store(this.farthest, x, y, z, level, candidateSq);
            // The replaced slot held the maximum; find the new first-max slot.
            this.farthest = 0;
            for (int i = 1; i < this.count; i++) {
                if (this.distanceSq[i] > this.distanceSq[this.farthest]) {
                    this.farthest = i;
                }
            }
        }
    }

    private void store(int slot, double x, double y, double z, float level, double candidateSq) {
        this.world[slot * 3] = x;
        this.world[slot * 3 + 1] = y;
        this.world[slot * 3 + 2] = z;
        this.levels[slot] = level;
        this.distanceSq[slot] = candidateSq;
    }

    /**
     * A survivor's level after the gather-edge fade (issue #1752, group 1): the stored level
     * scaled by how far inside the gather volume the source sits, so a source crossing the edge
     * fades in over the last blocks instead of switching on at full level.
     */
    private float fadedLevel(int slot) {
        double dx = this.world[slot * 3] - this.cameraX;
        double dy = this.world[slot * 3 + 1] - this.cameraY;
        double dz = this.world[slot * 3 + 2] - this.cameraZ;
        double factor = org.soutalab.facet.vulkan.DynamicLightService.edgeFadeFactor(
                dx, dy, dz, this.radius);
        return (float) (this.levels[slot] * factor);
    }

    /**
     * Writes the surviving sources into {@code out} as camera-relative vec4s (x, y, z, level)
     * and returns how many were written. Levels carry the gather-edge fade; a source sitting
     * exactly on the edge has faded to nothing and is not written.
     */
    public int finish(float[] out) {
        int written = 0;
        for (int i = 0; i < this.count; i++) {
            float level = fadedLevel(i);
            if (!(level > 0.0F)) {
                continue;
            }
            out[written * 4] = (float) (this.world[i * 3] - this.cameraX);
            out[written * 4 + 1] = (float) (this.world[i * 3 + 1] - this.cameraY);
            out[written * 4 + 2] = (float) (this.world[i * 3 + 2] - this.cameraZ);
            out[written * 4 + 3] = level;
            written++;
        }
        return written;
    }

    /**
     * Writes the surviving sources into {@code out} as world-space vec4s (x, y, z, level) and
     * returns how many were written - the same selection and edge fade {@link #finish} applies,
     * kept in the frame the CPU mirror (item 430) measures its distances in.
     */
    public int copyWorldSources(float[] out) {
        int written = 0;
        for (int i = 0; i < this.count; i++) {
            float level = fadedLevel(i);
            if (!(level > 0.0F)) {
                continue;
            }
            out[written * 4] = (float) this.world[i * 3];
            out[written * 4 + 1] = (float) this.world[i * 3 + 1];
            out[written * 4 + 2] = (float) this.world[i * 3 + 2];
            out[written * 4 + 3] = level;
            written++;
        }
        return written;
    }

    /** {@return how many sources the current gather holds so far}. */
    public int count() {
        return this.count;
    }
}

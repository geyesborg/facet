/*
 * Built-in shader pack engine for Celtium (LGPL-3.0).
 */
package org.soutalab.celtium.core.shader;

import java.util.Objects;

/**
 * The Lane 1 terrain buffers a pack terrain program's vertex-pulling fetch reads (Method A,
 * diagnosis T0-2): the per-frame section-descriptor snapshot and the resident slabs, handed
 * from the terrain lane to the pack executor as raw Vulkan buffer handles with the ranges the
 * lane's own descriptor writes use. The pack terrain vertex shader declares these as storage
 * buffers at the fixed fetch bindings (see {@code CeltiumTerrainFetch}); the executor writes
 * exactly these handles into the terrain programs' descriptor sets each frame.
 * <p>
 * The descriptor snapshot is per frame slot (the lane keeps one snapshot buffer per
 * frames-in-flight slot); the slabs and the texture-rectangle table are slot-independent
 * resident buffers. All ranges are the full buffer capacities, matching the lane's own
 * binding writes - the section descriptors address inside them.
 */
public record TerrainFetchBuffers(
        BufferRange descs,
        BufferRange axisQuads,
        BufferRange generalQuads,
        BufferRange auxColumn,
        BufferRange textureRects) {

    public TerrainFetchBuffers {
        Objects.requireNonNull(descs, "descs");
        Objects.requireNonNull(axisQuads, "axisQuads");
        Objects.requireNonNull(generalQuads, "generalQuads");
        Objects.requireNonNull(auxColumn, "auxColumn");
        Objects.requireNonNull(textureRects, "textureRects");
    }

    /** One buffer handle and the range of it the descriptor write covers, from offset 0. */
    public record BufferRange(long buffer, long range) {
        public BufferRange {
            if (buffer == 0L) {
                throw new IllegalArgumentException("buffer handle must not be null");
            }
            if (range <= 0L) {
                throw new IllegalArgumentException("range must be positive");
            }
        }
    }
}

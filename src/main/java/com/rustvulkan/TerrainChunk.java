/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

/**
 * What the terrain draw list needs from a render chunk, kept on the render
 * chunk itself: its position and the arena entry of each of its four layers.
 * Every visible chunk layer is queued every frame (thousands), and fetching
 * these through the chunk's vertex-buffer and position objects cost a cache
 * miss or two per layer, the largest single cost on the client thread. The
 * values are valid while the stamp equals {@code TerrainPipeline.stamp()}.
 */
public interface TerrainChunk {
    long rvStamp();

    /** One of the chunk's layers was uploaded or deleted. */
    void rvInvalidate();

    long rvEntry(int layer);

    int rvX();

    int rvY();

    int rvZ();

    /** Quad counts per facing group of an opaque layer (see
     * {@code TerrainPipeline}), or null when the layer is not sorted. */
    int[] rvGroups(int layer);

    void rvSet(long stamp, int x, int y, int z, long solid, long cutoutMipped, long cutout, long translucent,
            int[] solidGroups, int[] cutoutMippedGroups, int[] cutoutGroups);
}

/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.vulkan.terrain.lane1.PackTerrainSnapshot;

import java.util.Objects;

/**
 * Immutable per-frame packet handed from the main thread to {@link PackRenderWorker} for
 * Stage 1 {@code packRecord} pipelining (default OFF behind
 * {@code -Dfacet.debug.probes=facet.vulkan.packWorkerStage1}).
 *
 * <p>Carries zero live {@code TerrainWorld}, {@code TerrainSectionStore}, {@code PackFrameSink},
 * or {@code DirectGlFrameBridge} references: all mutable main-thread inputs are frozen into
 * {@link PackFrameEnvironmentSnapshot}, {@link PackTerrainSnapshot}, and
 * {@link PackDepthSeedSnapshot} before enqueue.
 */
public final class PackWorkerPacket {

    public final long frameId;
    public final int frameSlot;
    public final FrameContext frameContext;
    public final PackFrameEnvironmentSnapshot environment;
    public final PackTerrainSnapshot terrainSnapshot;
    public final PackDepthSeedSnapshot depthSeedSnapshot;
    public final boolean requiresSynchronousDrain;

    public PackWorkerPacket(
            long frameId,
            int frameSlot,
            FrameContext frameContext,
            PackFrameEnvironmentSnapshot environment,
            PackTerrainSnapshot terrainSnapshot,
            PackDepthSeedSnapshot depthSeedSnapshot) {
        this.frameId = frameId;
        this.frameSlot = frameSlot;
        this.frameContext = Objects.requireNonNull(frameContext, "frameContext");
        this.environment = Objects.requireNonNull(environment, "environment");
        this.terrainSnapshot = terrainSnapshot;
        this.depthSeedSnapshot = depthSeedSnapshot != null
                ? depthSeedSnapshot : PackDepthSeedSnapshot.NONE;
        this.requiresSynchronousDrain = this.depthSeedSnapshot.requiresSynchronousDrain();
    }
}

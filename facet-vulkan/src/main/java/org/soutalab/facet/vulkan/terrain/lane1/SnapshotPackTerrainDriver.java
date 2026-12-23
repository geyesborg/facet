/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.terrain.lane1;

import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.frame.BlockEntitySink;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.frame.VulkanCommandStream;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.PackTerrainDriver;
import org.soutalab.facet.core.shader.ShadowCulling;
import org.soutalab.facet.core.shader.TerrainFetchBuffers;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.core.shader.TerrainStageProgram;

import java.util.Arrays;
import java.util.Objects;

/**
 * Worker-safe {@link PackTerrainDriver} backed exclusively by an immutable
 * {@link PackTerrainSnapshot} (P-3).
 *
 * <p>Holds zero references to live {@link TerrainWorld}, {@link TerrainSectionStore}, or
 * {@link TerrainSectionStore.SlotView} instances. All view parameters, section descriptors,
 * layer ranges, fetch buffer handles, and shadow block entities are read strictly from the
 * frozen snapshot captured on the main thread, so Frame N+1 chunk uploads, removals, or camera
 * updates on the main thread can never mutate or race with Frame N pack recording.
 */
public final class SnapshotPackTerrainDriver implements PackTerrainDriver {

    private static final int PACKED_STRIDE = 4; // [indexCount, firstQuad, sectionSlot, streamKind]

    // Non-final: a worker-owned driver is rebound to each frame's snapshot via
    // {@link #rebind} so its scratch arrays survive across frames (#1822).
    private PackTerrainSnapshot snapshot;
    private final TerrainDrawStage.DrawSink drawSink;
    private final TerrainDrawStage.IndirectDrawSink indirectSink;
    // Sized to the full sweep table: TerrainCullStage.shadowPlaneSweep only
    // reuses a scratch of SHADOW_SWEEP_TABLE_LENGTH, and the previous 24
    // doubles never qualified, so every sweep allocated a fresh table (#1822).
    private final double[] shadowPlaneSweepScratch =
            new double[TerrainCullStage.SHADOW_SWEEP_TABLE_LENGTH];
    private int[] packedScratch = new int[256];
    // Back-to-front order of the main translucent pass: section slots and their squared
    // distances, reused across frames like the packed scratch.
    private int[] translucentOrder = new int[64];
    private double[] translucentDistances = new double[64];
    private int[] translucentOrderScratch = new int[64];
    private double[] translucentDistanceScratch = new double[64];
    private int lastEmittedDrawCount;

    public SnapshotPackTerrainDriver(PackTerrainSnapshot snapshot, TerrainDrawStage.DrawSink drawSink) {
        this(snapshot, drawSink, null);
    }

    public SnapshotPackTerrainDriver(PackTerrainSnapshot snapshot,
                                     TerrainDrawStage.DrawSink drawSink,
                                     TerrainDrawStage.IndirectDrawSink indirectSink) {
        this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
        this.drawSink = drawSink;
        this.indirectSink = indirectSink;
    }

    /**
     * Rebinds this driver to the next frame's frozen snapshot, so a single
     * worker-owned instance (and its sweep / packed scratch) is reused across
     * pack frames instead of being reallocated per frame (#1822).
     *
     * <p>Worker-thread only: the caller must guarantee no terrain pass is in
     * flight on this driver. Per-frame observable state
     * ({@link #lastEmittedDrawCount}) is reset here. The scratch arrays are
     * deliberately kept: {@code recordTerrainDrawsInScope} rewrites every
     * packed entry it reads before reading it, and the shadow sweep table is
     * fully rewritten by {@code TerrainCullStage.shadowPlaneSweep} on each
     * use, so no state from the previous snapshot can leak into the next.
     */
    public void rebind(PackTerrainSnapshot nextSnapshot) {
        this.snapshot = Objects.requireNonNull(nextSnapshot, "snapshot");
        this.lastEmittedDrawCount = 0;
    }

    public PackTerrainSnapshot snapshot() {
        return snapshot;
    }

    public int lastEmittedDrawCount() {
        return lastEmittedDrawCount;
    }

    @Override
    public void prepareMainView(CameraPose cam, FrustumPlanes frustum, long frameId) {
        // Frozen in PackTerrainSnapshot on the main thread; never mutates live TerrainWorld.
    }

    @Override
    public void prepareShadowView(CameraPose shadowCam, FrustumPlanes shadowFrustum,
                                  float shadowDistance, long frameId) {
        // Frozen in PackTerrainSnapshot on the main thread; never mutates live TerrainWorld.
    }

    @Override
    public void prepareShadowDistanceGate(float maxDistance) {
        // Frozen in PackTerrainSnapshot.
    }

    @Override
    public void prepareShadowCulling(ShadowCulling culling) {
        // Frozen in PackTerrainSnapshot.
    }

    @Override
    public void supplyFrameDescriptors(int frameSlot) {
        // Already supplied on the main thread prior to snapshot capture.
    }

    @Override
    public long terrainResidencyGeneration() {
        return snapshot.residencyGeneration();
    }

    @Override
    public TerrainFetchBuffers terrainFetchBuffers(int frameSlot) {
        return snapshot.fetchBuffers();
    }

    @Override
    public boolean hasShadowTranslucentSections() {
        TerrainSectionStore.SlotTableSnapshot table = snapshot.slotTable();
        if (table.translucentCount() == 0) {
            return false;
        }
        PackTerrainSnapshot.ViewSnapshot shadow = snapshot.shadowView();
        if (shadow == null) {
            return true;
        }
        PackTerrainSnapshot.ViewSnapshot main = snapshot.mainView();
        double[] mainPlaneSweep = computeShadowPlaneSweep(shadow, main);
        float gate = snapshot.shadowGateDistance();
        ShadowCulling culling = snapshot.shadowCulling();
        int[] tSlots = table.translucentSlots();
        int tCount = table.translucentCount();
        SectionDesc[] descs = table.descs();
        TerrainSectionStore.LayerRange[][] layers = table.layers();
        for (int i = 0; i < tCount; i++) {
            int slot = tSlots[i];
            if (slot < 0 || slot >= descs.length) {
                continue;
            }
            SectionDesc desc = descs[slot];
            TerrainSectionStore.LayerRange[] slotLayers = layers[slot];
            if (desc == null || slotLayers == null) {
                continue;
            }
            TerrainSectionStore.LayerRange range = slotLayers[TerrainSectionStore.LAYER_TRANSLUCENT];
            if (range == null || range.axisQuadCount() + range.generalQuadCount() <= 0) {
                continue;
            }
            if (gate >= 0.0f && !TerrainCullStage.sectionWithinDistance(main != null ? main.pose() : shadow.pose(), desc, gate)) {
                continue;
            }
            if (TerrainCullStage.shadowSectionVisible(
                    culling, shadow.frustum(), shadow.pose(),
                    mainPlaneSweep, main != null ? main.pose() : null, desc)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void recordTerrainPass(VulkanCommandStream cmd, TerrainPassKind kind,
                                  TerrainStageProgram program, ActiveRenderTargets targets) {
        cmd.beginRendering(targets);
        try {
            recordTerrainDrawsInScope(cmd, kind, program);
        } finally {
            cmd.endRendering();
        }
    }

    @Override
    public void recordTerrainDrawsInScope(VulkanCommandStream cmd, TerrainPassKind kind,
                                          TerrainStageProgram program) {
        boolean shadowPass = kind.isShadow();
        int layer = layerOf(kind);
        boolean translucent = (layer == TerrainSectionStore.LAYER_TRANSLUCENT);
        boolean gpuIndirectActive = indirectSink != null
                && indirectSink.canDrawIndirect()
                && !translucent
                && (shadowPass ? snapshot.shadowGpuIndirectArmed() : snapshot.mainGpuIndirectArmed());
        if (gpuIndirectActive) {
            indirectSink.drawPass(cmd, kind, layer, program);
            this.lastEmittedDrawCount = 1;
            return;
        }
        PackTerrainSnapshot.ViewSnapshot view = shadowPass ? snapshot.shadowView() : snapshot.mainView();
        if (view == null || view.frustum() == null || view.pose() == null) {
            throw new IllegalStateException(
                    "SnapshotPackTerrainDriver: terrain pass " + kind + " missing frozen view");
        }
        TerrainSectionStore.SlotTableSnapshot table = snapshot.slotTable();
        int[] candidates = translucent ? table.translucentSlots() : table.activeSlots();
        int candidateCount = translucent ? table.translucentCount() : table.activeCount();
        SectionDesc[] descs = table.descs();
        TerrainSectionStore.LayerRange[][] layers = table.layers();
        PackTerrainSnapshot.ViewSnapshot main = snapshot.mainView();
        double[] mainPlaneSweep = shadowPass ? computeShadowPlaneSweep(view, main) : null;
        float gate = shadowPass ? snapshot.shadowGateDistance() : -1.0f;
        ShadowCulling culling = shadowPass ? snapshot.shadowCulling() : null;

        // Blending needs the main translucent sections back to front; the shadow pass keeps
        // slot order, its result does not depend on it.
        boolean backToFront = translucent && !shadowPass;
        int orderedCount = 0;
        int drawCount = 0;
        for (int i = 0; i < candidateCount; i++) {
            int slot = candidates[i];
            if (slot < 0 || slot >= descs.length) {
                continue;
            }
            SectionDesc desc = descs[slot];
            TerrainSectionStore.LayerRange[] slotLayers = layers[slot];
            if (desc == null || slotLayers == null) {
                continue;
            }
            TerrainSectionStore.LayerRange range = slotLayers[layer];
            if (range == null) {
                continue;
            }
            int axisQuads = range.axisQuadCount();
            int generalQuads = range.generalQuadCount();
            if (axisQuads <= 0 && generalQuads <= 0) {
                continue;
            }
            if (gate >= 0.0f && !TerrainCullStage.sectionWithinDistance(main != null ? main.pose() : view.pose(), desc, gate)) {
                continue;
            }
            boolean visible = shadowPass
                    ? TerrainCullStage.shadowSectionVisible(
                            culling, view.frustum(), view.pose(),
                            mainPlaneSweep, main != null ? main.pose() : null, desc)
                    : TerrainCullStage.sectionVisible(view.frustum(), view.pose(), desc);
            if (!visible) {
                continue;
            }
            if (backToFront) {
                orderedCount = appendOrdered(orderedCount, slot, desc, view.pose());
                continue;
            }
            drawCount = appendSection(drawCount, desc, range, slot);
        }
        if (backToFront) {
            TerrainDrawStage.mergeSortDescendingStable(translucentOrder, translucentDistances,
                    translucentOrderScratch, translucentDistanceScratch, 0, orderedCount);
            for (int i = 0; i < orderedCount; i++) {
                int slot = translucentOrder[i];
                drawCount = appendSection(drawCount, descs[slot], layers[slot][layer], slot);
            }
        }
        this.lastEmittedDrawCount = drawCount;
        if (drawCount == 0 || drawSink == null) {
            return;
        }
        TerrainStageProgram generalVariant = program != null ? program.generalStreamVariant() : null;
        if (generalVariant == null) {
            if (cmd != null && program != null) {
                cmd.bindTerrainProgram(program);
            }
            drawSink.draw(cmd, kind, packedScratch, 0, drawCount);
            return;
        }
        int runStart = 0;
        int currentStream = packedScratch[3];
        for (int idx = 1; idx <= drawCount; idx++) {
            int nextStream = idx < drawCount ? packedScratch[idx * PACKED_STRIDE + 3] : -1;
            if (nextStream != currentStream) {
                if (cmd != null) {
                    cmd.bindTerrainProgram(currentStream == 1 ? generalVariant : program);
                }
                drawSink.draw(cmd, kind, packedScratch, runStart, idx - runStart);
                runStart = idx;
                currentStream = nextStream;
            }
        }
    }

    @Override
    public void gatherShadowBlockEntities(FrustumPlanes shadowFrustum, BlockEntitySink sink) {
        if (sink == null) {
            return;
        }
        java.util.List<PackTerrainSnapshot.ShadowBlockEntitySnapshot> entities =
                snapshot.shadowBlockEntities();
        for (int i = 0; i < entities.size(); i++) {
            PackTerrainSnapshot.ShadowBlockEntitySnapshot e = entities.get(i);
            sink.accept(e.blockX(), e.blockY(), e.blockZ(), e.typeId());
        }
    }

    @Override
    public String diagnosticsSummary() {
        TerrainSectionStore.SlotTableSnapshot t = snapshot.slotTable();
        return "snapshot-terrain[frame=" + snapshot.frameId()
                + ",gen=" + t.generation()
                + ",active=" + t.activeCount()
                + ",translucent=" + t.translucentCount()
                + ",lastDraws=" + lastEmittedDrawCount + "]";
    }

    private int appendOrdered(int count, int slot, SectionDesc desc, CameraPose pose) {
        if (count == translucentOrder.length) {
            int capacity = count * 2;
            translucentOrder = Arrays.copyOf(translucentOrder, capacity);
            translucentDistances = Arrays.copyOf(translucentDistances, capacity);
            translucentOrderScratch = new int[capacity];
            translucentDistanceScratch = new double[capacity];
        }
        double dx = desc.sectionX() * 16.0 + 8.0 - pose.x();
        double dy = desc.sectionY() * 16.0 + 8.0 - pose.y();
        double dz = desc.sectionZ() * 16.0 + 8.0 - pose.z();
        translucentOrder[count] = slot;
        translucentDistances[count] = dx * dx + dy * dy + dz * dz;
        return count + 1;
    }

    /**
     * Appends one section's axis and general commands. A layer range counts quads from the
     * start of the section's slab allocation while the draw addresses the whole slab, so the
     * descriptor's slab base is added here exactly as {@link TerrainDrawStage} adds it.
     */
    private int appendSection(int drawCount, SectionDesc desc,
                              TerrainSectionStore.LayerRange range, int slot) {
        if (range.axisQuadCount() > 0) {
            int firstQuad = (int) (desc.axisSlabOffset() / 16L) + range.axisQuadOffset();
            drawCount = appendPacked(drawCount, range.axisQuadCount() * 6, firstQuad, slot, 0);
        }
        if (range.generalQuadCount() > 0) {
            int firstQuad = (int) (desc.generalSlabOffset() / GeneralQuad.BYTE_SIZE)
                    + range.generalQuadOffset();
            drawCount = appendPacked(drawCount, range.generalQuadCount() * 6, firstQuad, slot, 1);
        }
        return drawCount;
    }

    private int appendPacked(int drawCount, int indexCount, int firstQuad, int slot, int stream) {
        int base = drawCount * PACKED_STRIDE;
        if (base + PACKED_STRIDE > packedScratch.length) {
            packedScratch = Arrays.copyOf(packedScratch, Math.max(base + PACKED_STRIDE, packedScratch.length * 2));
        }
        packedScratch[base] = indexCount;
        packedScratch[base + 1] = firstQuad;
        packedScratch[base + 2] = slot;
        packedScratch[base + 3] = stream;
        return drawCount + 1;
    }

    private double[] computeShadowPlaneSweep(PackTerrainSnapshot.ViewSnapshot shadow,
                                             PackTerrainSnapshot.ViewSnapshot main) {
        if (main == null || main.frustum() == null) {
            return null;
        }
        CameraPose pose = shadow.pose();
        double yaw = Math.toRadians(pose.yawDegrees());
        double pitch = Math.toRadians(pose.pitchDegrees());
        double cosPitch = Math.cos(pitch);
        double dirX = -Math.sin(yaw) * cosPitch;
        double dirY = -Math.sin(pitch);
        double dirZ = Math.cos(yaw) * cosPitch;
        return TerrainCullStage.shadowPlaneSweep(
                main.frustum(), dirX, dirY, dirZ, shadow.shadowDistance(), shadowPlaneSweepScratch);
    }

    private static int layerOf(TerrainPassKind kind) {
        return switch (kind) {
            case MAIN_SOLID, SHADOW_SOLID -> TerrainSectionStore.LAYER_SOLID;
            case MAIN_CUTOUT, SHADOW_CUTOUT -> TerrainSectionStore.LAYER_CUTOUT;
            case MAIN_TRANSLUCENT, SHADOW_TRANSLUCENT -> TerrainSectionStore.LAYER_TRANSLUCENT;
        };
    }
}

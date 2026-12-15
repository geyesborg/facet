package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.ShadowCulling;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * perfnext census #12: the silhouette-plane work array of
 * {@link TerrainCullStage#computeSilhouettePlanes} was allocated fresh
 * ({@code new float[MAX_SILHOUETTE_PLANES * 4]}) at all three call sites - in
 * {@code TerrainCullStage.shadowPlaneSweep} (per frame / per pass), in
 * {@code TerrainCullStage.canCastIntoView} behind the unhoisted
 * {@code shadowSectionVisible} (per section), and in {@code ShadowCullGpuParams.pack}
 * (per frame). It is now a per-thread scratch shared through
 * {@link TerrainCullStage#silhouetteScratch()}. The semantics that must not move are:
 * the scratch is one stable array per thread (no per-call allocation, no cross-thread
 * sharing), and interleaving calls for different frustums and light directions -
 * which overwrite the scratch - leaves every predicate's verdict and every packed
 * GPU evaluation identical to the non-interleaved result.
 */
class SilhouetteScratchContractTest {

    private static final CameraPose ORIGIN = new CameraPose(0, 0, 0, 0, 0);

    private static FrustumPlanes box(float e) {
        return FrustumPlanes.of(new float[]{
                1, 0, 0, e, -1, 0, 0, e,
                0, 1, 0, e, 0, -1, 0, e,
                0, 0, 1, e, 0, 0, -1, e});
    }

    private static SectionDesc section(int x, int y, int z) {
        return new SectionDesc(x, y, z, 0, 0, 0, 0, 0, 0,
                SectionDesc.NO_AUXILIARY, SectionDesc.NO_MID_TEXCOORD);
    }

    private static MemorySegment newUbo() {
        return MemorySegment.ofBuffer(
                ByteBuffer.allocateDirect(ShadowCullGpuParams.UBO_BYTES).order(ByteOrder.LITTLE_ENDIAN));
    }

    @Test
    @DisplayName("silhouette scratch is one stable array per thread")
    void scratchIsStablePerThread() throws Exception {
        float[] first = TerrainCullStage.silhouetteScratch();
        assertEquals(TerrainCullStage.MAX_SILHOUETTE_PLANES * 4, first.length);
        assertSame(first, TerrainCullStage.silhouetteScratch(),
                "repeated calls on one thread must reuse the same scratch array");
        AtomicReference<float[]> other = new AtomicReference<>();
        Thread thread = new Thread(() -> other.set(TerrainCullStage.silhouetteScratch()));
        thread.start();
        thread.join();
        assertNotSame(first, other.get(),
                "another thread must get its own scratch array");
    }

    @Test
    @DisplayName("interleaved sweep, predicate and GPU-pack calls keep identical verdicts")
    void interleavedCallsKeepIdenticalVerdicts() {
        FrustumPlanes mainA = box(16.0f);
        FrustumPlanes mainB = box(48.0f);
        FrustumPlanes shadowFrustum = box(512.0f);
        float shadowDist = 200.0f;
        float[][] suns = {{-90.0f, 45.0f}, {35.0f, 12.0f}, {170.0f, 60.0f}};
        SectionDesc[] sections = {
                section(-9, 0, 0), section(-6, 5, 0), section(0, 0, 0),
                section(3, -2, 4), section(-20, 10, -7), section(12, 0, -12)};

        for (float[] sun : suns) {
            CameraPose shadowPose = new CameraPose(0, 0, 0, sun[0], sun[1]);
            double yaw = Math.toRadians(sun[0]);
            double pitch = Math.toRadians(sun[1]);
            double dirX = -Math.sin(yaw) * Math.cos(pitch);
            double dirY = -Math.sin(pitch);
            double dirZ = Math.cos(yaw) * Math.cos(pitch);
            for (SectionDesc desc : sections) {
                boolean expected = TerrainCullStage.shadowSectionVisible(
                        ShadowCulling.DEFAULTS, shadowFrustum, shadowPose,
                        mainA, ORIGIN, shadowDist, desc);
                // Interleave work for a different frustum, which overwrites the scratch,
                // then pack the GPU params for the original frustum (third scratch site).
                double[] sweepB = TerrainCullStage.shadowPlaneSweep(
                        mainB, dirZ, dirX, dirY, shadowDist, null);
                assertTrue(sweepB != null);
                MemorySegment ubo = newUbo();
                ShadowCullGpuParams.pack(ubo, ShadowCulling.DEFAULTS, shadowFrustum, shadowPose,
                        mainA, ORIGIN, shadowDist, -1.0f);
                // The unhoisted predicate must still agree with its first verdict, with the
                // hoisted sweep-table form, and with the packed GPU evaluation.
                assertEquals(expected, TerrainCullStage.shadowSectionVisible(
                        ShadowCulling.DEFAULTS, shadowFrustum, shadowPose,
                        mainA, ORIGIN, shadowDist, desc),
                        "scratch reuse changed the unhoisted verdict");
                double[] sweepA = TerrainCullStage.shadowPlaneSweep(
                        mainA, dirX, dirY, dirZ, shadowDist, null);
                assertEquals(expected, TerrainCullStage.shadowSectionVisible(
                        ShadowCulling.DEFAULTS, shadowFrustum, shadowPose,
                        sweepA, ORIGIN, desc),
                        "scratch reuse changed the hoisted verdict");
                assertEquals(expected, ShadowCullGpuParams.evaluatePacked(ubo, desc),
                        "scratch reuse changed the packed GPU verdict");
            }
        }
    }
}

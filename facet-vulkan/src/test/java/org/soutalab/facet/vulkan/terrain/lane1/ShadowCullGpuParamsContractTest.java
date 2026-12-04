package org.soutalab.facet.vulkan.terrain.lane1;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.ShadowCulling;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies GPU compute absorption of custom {@code shadow.culling} modes
 * ({@code DEFAULT}, {@code DISTANCE}, {@code SAFE_ZONE}, {@code ADVANCED}),
 * {@code frustum.culling=false}, and {@code shadowDistanceRenderMul} distance gating:
 * <ol>
 *   <li>{@link Lane1Shaders#SHADOW_CULL_COMPUTE} compiles cleanly to SPIR-V via shaderc.</li>
 *   <li>{@link ShadowCullGpuParams#pack} + {@link ShadowCullGpuParams#evaluatePacked}
 *       matches {@link TerrainCullStage#shadowSectionVisible} +
 *       {@link TerrainCullStage#sectionWithinDistance} across all modes, gates, and edge cases.</li>
 *   <li>{@link TerrainDrawStage#recordShadowCullDispatch} dispatches GPU culling for every
 *       mode without falling back to CPU section iteration.</li>
 * </ol>
 */
class ShadowCullGpuParamsContractTest {

    private static MemorySegment newUbo() {
        return MemorySegment.ofBuffer(
                ByteBuffer.allocateDirect(ShadowCullGpuParams.UBO_BYTES).order(ByteOrder.LITTLE_ENDIAN));
    }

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

    private static boolean cpuReference(ShadowCulling culling,
                                        FrustumPlanes shadowFrustum, CameraPose shadowPose,
                                        FrustumPlanes mainFrustum, CameraPose mainPose,
                                        float shadowDistance, float gateDistance, SectionDesc desc) {
        ShadowCulling effective = culling != null ? culling : ShadowCulling.DEFAULTS;
        if (!TerrainCullStage.shadowSectionVisible(effective, shadowFrustum, shadowPose,
                mainFrustum, mainPose, shadowDistance, desc)) {
            return false;
        }
        return gateDistance < 0.0f || TerrainCullStage.sectionWithinDistance(shadowPose, desc, gateDistance);
    }

    @Test
    void shadowCullComputeCompilesCleanlyToSpirv() {
        byte[] spirv = ModShaderCompiler.compileCompute(Lane1Shaders.SHADOW_CULL_COMPUTE);
        assertTrue(spirv.length >= 20 && (spirv.length % 4) == 0,
                "SHADOW_CULL_COMPUTE must compile to a valid SPIR-V word stream");
        int magic = ByteBuffer.wrap(spirv, 0, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
        assertEquals(0x07230203, magic, "SPIR-V magic number");
    }

    @Test
    void faceKeepMaskUsesLightTravelDirectionAndExcludesEdgeOnFaces() {
        assertEquals(0b000100, ShadowCullGpuParams.faceKeepMask(new CameraPose(0, 0, 0, 37, 90)));
        assertEquals(0b100101, ShadowCullGpuParams.faceKeepMask(new CameraPose(0, 0, 0, 45, 30)));
        assertEquals(0b010010, ShadowCullGpuParams.faceKeepMask(new CameraPose(0, 0, 0, -135, 0)));
        assertEquals(0b000001, ShadowCullGpuParams.faceKeepMask(new CameraPose(0, 0, 0, 90, 0)));
        assertEquals(0b010000, ShadowCullGpuParams.faceKeepMask(new CameraPose(0, 0, 0, 180, 0)));
    }

    @Test
    void faceRunsKeepSlabOffsetsAndCoalesceAdjacentGeometry() {
        int[] counts = {2, 3, 5, 7, 11, 13};
        assertEquals(List.of(new ShadowCullGpuParams.AxisRun(100, 41)),
                ShadowCullGpuParams.evaluateFaceRuns(0b111111, counts, 100));
        assertEquals(List.of(new ShadowCullGpuParams.AxisRun(100, 2),
                        new ShadowCullGpuParams.AxisRun(105, 5),
                        new ShadowCullGpuParams.AxisRun(117, 11)),
                ShadowCullGpuParams.evaluateFaceRuns(0b010101, counts, 100));
        assertEquals(List.of(), ShadowCullGpuParams.evaluateFaceRuns(0, counts, 100));
        assertEquals(List.of(new ShadowCullGpuParams.AxisRun(100, 7)),
                ShadowCullGpuParams.evaluateFaceRuns(0b010101, new int[]{2, 0, 5, 0, 0, 0}, 100));
    }

    @Test
    void packedPushConstantsCarryFaceFlagAndSharedMask() {
        CameraPose pose = new CameraPose(0, 0, 0, 45, 30);
        ShadowCullGpuParams.Packed packed =
                ShadowCullGpuParams.pack(newUbo(), null, box(64), pose, null, null, 160, -1);
        assertEquals(16, ShadowCullGpuParams.FLAG_FACE_BUCKETS);
        assertEquals(16, packed.flags() & ShadowCullGpuParams.FLAG_FACE_BUCKETS);
        assertEquals(ShadowCullGpuParams.faceKeepMask(pose), packed.faceKeepMask());

        ByteBuffer push = packed.writePushConstants(ByteBuffer.allocate(ShadowCullGpuParams.PUSH_BYTES),
                29, 32768);
        assertEquals(ShadowCullGpuParams.PUSH_BYTES, push.remaining());
        assertEquals(29, push.getInt());
        assertEquals(32768, push.getInt());
        assertEquals(packed.flags(), push.getInt());
        assertEquals(0b100101, push.getInt());
    }

    @Test
    void computeUsesThePackedMaskOnlyForSolidAxisRuns() {
        String shader = Lane1Shaders.SHADOW_CULL_COMPUTE;
        assertTrue(shader.contains("binding = 5) readonly buffer FaceCounts"));
        assertTrue(shader.contains("FLAG_FACE_BUCKETS = 16u"));
        assertTrue(shader.contains("layer == 0u && (pc.flags & FLAG_FACE_BUCKETS) != 0u"));
        assertTrue(shader.contains("if (axisCount > 0u) emitSolidAxisRuns(slot, axisBase)"));
        assertTrue(shader.contains("faceCounts[slot * 12u + face]"));
        assertTrue(shader.contains("(pc.faceKeepMask & (1u << face)) != 0u"));
    }

    @Test
    void allModesAndGatesMatchCpuReferenceAcrossGridAndExtremeWorldCoords() {
        CameraPose[] posePairs = {
                new CameraPose(0.0, 64.0, 0.0, -90.0f, 0.0f),
                new CameraPose(12.375, 70.25, -45.625, 35.0f, -22.5f),
                // Near world border: tests CameraSection integer/fraction split precision.
                new CameraPose(1_000_005.25, 80.5, -2_000_011.75, 132.0f, 5.0f),
                // Nearly horizontal (low sun) & straight-down sun.
                new CameraPose(-128.1, 64.0, 256.9, 180.0f, -1.0f),
                new CameraPose(0.0, 128.0, 0.0, 0.0f, -89.5f)
        };
        ShadowCulling[] modes = {
                null,
                ShadowCulling.DEFAULTS,
                new ShadowCulling(ShadowCulling.Mode.DISTANCE, true, 0.0f),
                new ShadowCulling(ShadowCulling.Mode.DEFAULT, false, 0.0f),
                new ShadowCulling(ShadowCulling.Mode.ADVANCED, false, 0.0f),
                new ShadowCulling(ShadowCulling.Mode.SAFE_ZONE, true, 0.0f),
                new ShadowCulling(ShadowCulling.Mode.SAFE_ZONE, true, 50.0f),
                new ShadowCulling(ShadowCulling.Mode.SAFE_ZONE, true, 120.0f),
                new ShadowCulling(ShadowCulling.Mode.ADVANCED, true, 0.0f)
        };
        float[] gates = {-1.0f, 0.0f, 40.0f, 110.0f};
        float[] shadowDistances = {0.0f, 160.0f};

        MemorySegment ubo = newUbo();
        FrustumPlanes shadowFrustum = box(64.0f);
        FrustumPlanes mainFrustum = box(32.0f);

        for (CameraPose shadowPose : posePairs) {
            CameraPose mainPose = new CameraPose(
                    shadowPose.x() + 7.5, shadowPose.y() - 3.25, shadowPose.z() + 4.125,
                    shadowPose.yawDegrees(), shadowPose.pitchDegrees());
            int baseSx = (int) Math.floor(shadowPose.x() / 16.0);
            int baseSy = (int) Math.floor(shadowPose.y() / 16.0);
            int baseSz = (int) Math.floor(shadowPose.z() / 16.0);

            List<SectionDesc> sections = new ArrayList<>();
            for (int dx = -6; dx <= 6; dx += 2) {
                for (int dy = -2; dy <= 2; dy += 2) {
                    for (int dz = -6; dz <= 6; dz += 2) {
                        sections.add(section(baseSx + dx, baseSy + dy, baseSz + dz));
                    }
                }
            }

            for (ShadowCulling culling : modes) {
                for (float gate : gates) {
                    for (float shadowDist : shadowDistances) {
                        int flags = ShadowCullGpuParams.pack(ubo, culling, shadowFrustum, shadowPose,
                                mainFrustum, mainPose, shadowDist, gate).flags();
                        for (SectionDesc desc : sections) {
                            boolean cpu = cpuReference(culling, shadowFrustum, shadowPose,
                                    mainFrustum, mainPose, shadowDist, gate, desc);
                            boolean gpu = ShadowCullGpuParams.evaluatePacked(ubo, flags, desc);
                            assertEquals(cpu, gpu, () -> "mismatch for culling=" + culling
                                    + " gate=" + gate + " shadowDist=" + shadowDist
                                    + " pose=" + shadowPose + " desc=" + desc);
                        }
                    }
                }
            }
        }
    }

    @Test
    void advancedAndSafeZoneHandleNullMainViewCleanly() {
        MemorySegment ubo = newUbo();
        CameraPose shadowPose = new CameraPose(0, 64, 0, -90.0f, 0.0f);
        FrustumPlanes shadowFrustum = box(20.0f);
        SectionDesc inside = section(0, 4, 0);
        SectionDesc outside = section(10, 4, 0);

        ShadowCulling advanced = new ShadowCulling(ShadowCulling.Mode.ADVANCED, true, 0.0f);
        int advFlags = ShadowCullGpuParams.pack(ubo, advanced, shadowFrustum, shadowPose,
                null, null, 160.0f, -1.0f).flags();
        assertEquals(0, advFlags & ShadowCullGpuParams.FLAG_ADVANCED_SWEEP,
                "ADVANCED without main view skips sweep conservatively");
        assertTrue(ShadowCullGpuParams.evaluatePacked(ubo, advFlags, inside));
        assertFalse(ShadowCullGpuParams.evaluatePacked(ubo, advFlags, outside));

        ShadowCulling safeZone = new ShadowCulling(ShadowCulling.Mode.SAFE_ZONE, true, 200.0f);
        int szFlags = ShadowCullGpuParams.pack(ubo, safeZone, shadowFrustum, shadowPose,
                null, null, 160.0f, -1.0f).flags();
        assertEquals(0, szFlags & ShadowCullGpuParams.FLAG_SAFE_ZONE,
                "SAFE_ZONE without main pose does not invent a safe zone");
        assertTrue(ShadowCullGpuParams.evaluatePacked(ubo, szFlags, inside));
        assertFalse(ShadowCullGpuParams.evaluatePacked(ubo, szFlags, outside));
    }

    @Test
    void randomizedPerspectiveFrustumAdvancedSweepMatchesCpu() {
        Random rng = new Random(42L);
        MemorySegment ubo = newUbo();
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(70.0), 16.0f / 9.0f, 0.05f, 256.0f);
        Matrix4f view = new Matrix4f().rotateX((float) Math.toRadians(15.0)).rotateY((float) Math.toRadians(40.0));
        CameraPose mainPose = new CameraPose(1024.3, 72.6, -512.8, 40.0f, 15.0f);
        FrustumPlanes mainFrustum = FrustumExtractor.extract(
                mainPose, proj.get(new float[16]), view.get(new float[16]),
                FrustumExtractor.DepthConvention.OPENGL_NEG_ONE_TO_ONE).planes();
        FrustumPlanes shadowFrustum = box(256.0f);
        CameraPose shadowPose = new CameraPose(1024.3, 72.6, -512.8, -65.0f, -38.0f);
        ShadowCulling advanced = new ShadowCulling(ShadowCulling.Mode.ADVANCED, true, 0.0f);

        int flags = ShadowCullGpuParams.pack(ubo, advanced, shadowFrustum, shadowPose,
                mainFrustum, mainPose, 192.0f, 140.0f).flags();
        int kept = 0;
        int culled = 0;
        for (int i = 0; i < 400; i++) {
            int sx = 64 + rng.nextInt(33) - 16;
            int sy = 4 + rng.nextInt(13) - 6;
            int sz = -32 + rng.nextInt(33) - 16;
            SectionDesc desc = section(sx, sy, sz);
            boolean cpu = cpuReference(advanced, shadowFrustum, shadowPose,
                    mainFrustum, mainPose, 192.0f, 140.0f, desc);
            boolean gpu = ShadowCullGpuParams.evaluatePacked(ubo, flags, desc);
            assertEquals(cpu, gpu, "mismatch at section (" + sx + "," + sy + "," + sz + ")");
            if (gpu) kept++; else culled++;
        }
        assertTrue(kept > 0 && culled > 0, "test must exercise both kept (" + kept + ") and culled (" + culled + ")");
    }

    @Test
    void terrainDrawStageDispatchesGpuShadowCullForAllModesAndGates() {
        TerrainSectionStore store = new TerrainSectionStore(
                new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 20));
        TerrainWorld world = new TerrainWorld(store);
        TerrainDrawStage stage = new TerrainDrawStage(world, new TerrainCullStage(world),
                (stream, kind, packed, offset, count) -> {});
        AtomicInteger dispatches = new AtomicInteger();
        stage.setShadowCullDispatcher((cmd, slot) -> {
            dispatches.incrementAndGet();
            stage.armShadowIndirect(world.shadowFrameId());
        });

        CameraPose pose = new CameraPose(0, 64, 0, -90, 0);
        FrustumPlanes frustum = box(64.0f);
        ShadowCulling[] modes = {
                ShadowCulling.DEFAULTS,
                new ShadowCulling(ShadowCulling.Mode.DISTANCE, true, 0.0f),
                new ShadowCulling(ShadowCulling.Mode.SAFE_ZONE, true, 96.0f),
                new ShadowCulling(ShadowCulling.Mode.ADVANCED, true, 0.0f),
                new ShadowCulling(ShadowCulling.Mode.DEFAULT, false, 0.0f)
        };
        long frameId = 1L;
        for (ShadowCulling mode : modes) {
            for (float gate : new float[]{-1.0f, 80.0f}) {
                stage.prepareMainView(pose, frustum, frameId);
                stage.prepareShadowView(pose, frustum, 160.0f, frameId);
                stage.prepareShadowDistanceGate(gate);
                stage.prepareShadowCulling(mode);
                int before = dispatches.get();
                stage.recordShadowCullDispatch(1234L, 0);
                assertEquals(before + 1, dispatches.get(),
                        "GPU shadow cull must dispatch for mode=" + mode + " gate=" + gate);
                assertTrue(stage.shadowIndirectArmed(frameId),
                        "shadow indirect must stay armed for mode=" + mode + " gate=" + gate);
                assertEquals(gate, stage.shadowGateDistance());
                frameId++;
            }
        }
    }
}

package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.ShadowCulling;
import org.soutalab.facet.vulkan.terrain.lane1.TerrainCullStage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests pinning the low-risk FPS perf residuals batch:
 * - PackLane2Windows per-frame main projection & modelView inverse caching
 * - PackFrameExecutor terrain/fullscreen pipeline format keys, template copy & Set 1 same-texture skip
 * - TerrainCullStage p-vertex equivalence to brute-force 8-corner AABB test
 * - Lane2ImmediateRecorder zero-alloc nvkCmdPushConstants & viewportRectScratch reuse
 */
class FpsPerfResidualsContractTest {

    private static final String PACK_EXECUTOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java";
    private static final String LANE2_RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String TERRAIN_DRAW =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainDrawStage.java";

    private static String readSource(String repoRelative) throws IOException {
        Path cwd = Paths.get("").toAbsolutePath();
        for (Path base = cwd; base != null; base = base.getParent()) {
            Path candidate = base.resolve(repoRelative);
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate);
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + cwd);
    }

    @Test
    void mainProjectionAndModelViewInverseAreCachedAcrossIdenticalDraws() {
        PackLane2Windows windows = new PackLane2Windows(new Lane2CaptureSession(0L));
        float[] projA = {
                1.0f, 0, 0, 0,
                0, 1.5f, 0, 0,
                0, 0, -1.02f, -1.0f,
                0, 0, -0.2f, 0
        };
        float[] projB = {
                2.0f, 0, 0, 0,
                0, 2.0f, 0, 0,
                0, 0, -1.02f, -1.0f,
                0, 0, -0.2f, 0
        };
        assertTrue(windows.resolveMainProjectionInverse(projA));
        assertTrue(windows.resolveMainProjectionInverse(projA.clone()));
        assertTrue(windows.resolveMainProjectionInverse(projA.clone()));
        assertEquals(1, windows.mainProjectionInversions(),
                "consecutive draws with identical projection must invert only once");
        assertTrue(windows.resolveMainProjectionInverse(projB));
        assertEquals(2, windows.mainProjectionInversions());

        float[] mv = {
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                3, 4, 5, 1
        };
        assertTrue(windows.resolveModelViewInverse(mv));
        assertTrue(windows.resolveModelViewInverse(mv.clone()));
        assertEquals(1, windows.modelViewInversions(),
                "consecutive draws with identical modelView must invert only once");
    }

    @Test
    void alternatingMatricesStayResidentInTheInverseCache() {
        PackLane2Windows windows = new PackLane2Windows(new Lane2CaptureSession(0L));
        float[] projA = {
                1.0f, 0, 0, 0,
                0, 1.5f, 0, 0,
                0, 0, -1.02f, -1.0f,
                0, 0, -0.2f, 0
        };
        float[] projB = {
                2.0f, 0, 0, 0,
                0, 2.0f, 0, 0,
                0, 0, -1.02f, -1.0f,
                0, 0, -0.2f, 0
        };
        float[] mvA = {
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                3, 4, 5, 1
        };
        float[] mvB = {
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                -7, 1, 2, 1
        };
        for (int i = 0; i < 4; i++) {
            assertTrue(windows.resolveMainProjectionInverse(projA.clone()));
            assertTrue(windows.resolveMainProjectionInverse(projB.clone()));
            assertTrue(windows.resolveModelViewInverse(mvA.clone()));
            assertTrue(windows.resolveModelViewInverse(mvB.clone()));
        }
        assertEquals(2, windows.mainProjectionInversions(),
                "alternating A/B projections must invert each matrix only once per frame");
        assertEquals(2, windows.modelViewInversions(),
                "alternating A/B modelViews must invert each matrix only once per frame");
    }

    @Test
    void pVertexFrustumCullMatchesEightCornerReference() {
        Random rng = new Random(0xFAC37L);
        CameraPose pose = new CameraPose(12.3, 64.7, -45.2, 35.0f, -20.0f);
        float[] planes = new float[FrustumPlanes.FLOAT_COUNT];
        for (int p = 0; p < FrustumPlanes.PLANE_COUNT; p++) {
            float nx = rng.nextFloat() * 2.0f - 1.0f;
            float ny = rng.nextFloat() * 2.0f - 1.0f;
            float nz = rng.nextFloat() * 2.0f - 1.0f;
            float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            planes[p * 4] = nx / len;
            planes[p * 4 + 1] = ny / len;
            planes[p * 4 + 2] = nz / len;
            planes[p * 4 + 3] = rng.nextFloat() * 120.0f - 20.0f;
        }
        FrustumPlanes frustum = FrustumPlanes.of(planes);
        for (int i = 0; i < 500; i++) {
            int sx = rng.nextInt(32) - 16;
            int sy = rng.nextInt(16) - 4;
            int sz = rng.nextInt(32) - 16;
            SectionDesc desc = new SectionDesc(sx, sy, sz, 0, 0L, 0L, 1, 0, 0, 0, 0, 0);
            boolean expected = bruteForceEightCorners(frustum, pose, desc);
            assertEquals(expected, TerrainCullStage.sectionVisible(frustum, pose, desc));
        }
    }

    private static boolean bruteForceEightCorners(FrustumPlanes frustum, CameraPose pose, SectionDesc desc) {
        double minX = desc.sectionX() * 16.0 - pose.x();
        double minY = desc.sectionY() * 16.0 - pose.y();
        double minZ = desc.sectionZ() * 16.0 - pose.z();
        double maxX = minX + 16.0;
        double maxY = minY + 16.0;
        double maxZ = minZ + 16.0;
        for (int plane = 0; plane < FrustumPlanes.PLANE_COUNT; plane++) {
            boolean allOutside = true;
            for (int corner = 0; corner < 8; corner++) {
                double x = (corner & 1) == 0 ? minX : maxX;
                double y = (corner & 2) == 0 ? minY : maxY;
                double z = (corner & 4) == 0 ? minZ : maxZ;
                if (frustum.signedDistance(plane, x, y, z) >= 0.0f) {
                    allOutside = false;
                    break;
                }
            }
            if (allOutside) {
                return false;
            }
        }
        return true;
    }

    @Test
    void pipelineFormatKeysDistinguishFormatsAndFlags() {
        long k1 = PackFrameExecutor.pipelineFormatKeyOf(java.util.List.of(37, 97), 126, true, true, 0);
        long k2 = PackFrameExecutor.pipelineFormatKeyOf(java.util.List.of(37, 97), 126, true, true, 0);
        long k3 = PackFrameExecutor.pipelineFormatKeyOf(java.util.List.of(37, 97), 126, false, true, 0);
        long k4 = PackFrameExecutor.pipelineFormatKeyOf(java.util.List.of(37), 126, true, true, 0);
        assertEquals(k1, k2);
        assertNotEquals(k1, k3);
        assertNotEquals(k1, k4);
    }

    @Test
    void hotPathOptimizationsAreWiredInSource() throws IOException {
        String executor = readSource(PACK_EXECUTOR);
        assertTrue(executor.contains("windowDrawTemplate(slot, stageSlice)"),
                "nextWindowDraw must copy from a per-frame slice template instead of per-draw map lookups");
        assertTrue(executor.contains("boolean sameTexture = set0Same && diffWindowTexValid"),
                "bindWindowDrawSets must skip resolveMaterialWrites on consecutive identical textures");
        assertTrue(executor.contains("terrainPipelines.get(key)") && executor.contains("fullscreenPipelines.get(key)"),
                "terrain and fullscreen passes must cache pipelines by primitive format key");

        String recorder = readSource(LANE2_RECORDER);
        assertTrue(recorder.contains("VK10.nvkCmdPushConstants("),
                "BatchDrawSink and direct twin draws must push constants without DirectByteBuffer allocation");
        assertTrue(recorder.contains("facet$viewportScissorRectInto(viewport, clip, clipEnabled, areaWidth, areaHeight,"),
                "facet$setGroupViewport must reuse viewportRectScratch");

        String drawStage = readSource(TERRAIN_DRAW);
        int gateIdx = drawStage.indexOf("TerrainCullStage.sectionWithinDistance(pose, desc, gate)");
        int shadowIdx = drawStage.indexOf("TerrainCullStage.shadowSectionVisible(");
        assertTrue(gateIdx > 0 && shadowIdx > 0 && gateIdx < shadowIdx,
                "cheap distance gate must run before shadowSectionVisible");
    }
}

package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;

/**
 * TP-3 parity for the two-tier region cull (final-form Step 6): over randomized frusta,
 * poses and section fields, the two-tier walk (region verdict first, per-section test for
 * the survivors) yields exactly the flat per-section walk's visible set - and the coarse
 * tier's conservative direction holds section by section: a region the coarse tier culls
 * never contains a section the flat test keeps. This is the property the CPU two-tier
 * walk in the draw stage and the GPU two-stage cull both rest on; the region box is the
 * union of its sections' boxes plus the shared 1.0 margin, and the p-vertex test is
 * monotone in the box.
 */
class RegionCullParityTest {

    @Test
    void twoTierVisibleSetEqualsTheFlatSet() {
        Random random = new Random(0x712EL);
        for (int trial = 0; trial < 300; trial++) {
            FrustumPlanes frustum = randomFrustum(random);
            CameraPose pose = new CameraPose(
                    (random.nextDouble() - 0.5) * 8192.0,
                    random.nextDouble() * 320.0 - 64.0,
                    (random.nextDouble() - 0.5) * 8192.0,
                    0.0f, 0.0f);
            int camSX = (int) Math.floor(pose.x() / 16.0);
            int camSY = (int) Math.floor(pose.y() / 16.0);
            int camSZ = (int) Math.floor(pose.z() / 16.0);
            Set<Long> flatVisible = new HashSet<>();
            Set<Long> twoTierVisible = new HashSet<>();
            for (int i = 0; i < 400; i++) {
                int sx = camSX + random.nextInt(49) - 24;
                int sy = camSY + random.nextInt(17) - 8;
                int sz = camSZ + random.nextInt(49) - 24;
                long key = ((long) sx << 42) ^ ((long) sy << 21) ^ (sz & 0x1FFFFFL);
                boolean flat = frustum.intersectsSectionAabb(
                        sx * 16.0 - pose.x(), sy * 16.0 - pose.y(), sz * 16.0 - pose.z());
                if (flat) {
                    flatVisible.add(key);
                }
                boolean region = TerrainCullStage.regionVisible(frustum, pose,
                        RegionSlotAllocator.regionOriginX(sx),
                        RegionSlotAllocator.regionOriginY(sy),
                        RegionSlotAllocator.regionOriginZ(sz));
                if (!region) {
                    assertFalse(flat, "a culled region must not hold a visible section"
                            + " (section " + sx + "," + sy + "," + sz + ")");
                    continue;
                }
                if (flat) {
                    twoTierVisible.add(key);
                }
            }
            assertEquals(flatVisible, twoTierVisible,
                    "the two-tier walk keeps exactly the flat walk's sections");
        }
    }

    @Test
    void cameraNearAndPulledBackViewsKeepTheirSections() {
        // TP-3's named cases: the camera inside a region, and a third-person pull-back
        // that places near geometry behind the near plane's usual seat. A box frustum
        // around the camera must keep every section of the camera's own region under the
        // coarse tier, whatever the pull-back.
        Random random = new Random(0xCA7EL);
        for (int trial = 0; trial < 200; trial++) {
            double px = (random.nextDouble() - 0.5) * 4096.0;
            double py = random.nextDouble() * 256.0;
            double pz = (random.nextDouble() - 0.5) * 4096.0;
            CameraPose pose = new CameraPose(px, py, pz, 0.0f, 0.0f);
            double reach = 24.0 + random.nextDouble() * 96.0;
            FrustumPlanes frustum = boxFrustum(reach, reach, reach, reach, reach, reach);
            int camSX = (int) Math.floor(px / 16.0);
            int camSY = (int) Math.floor(py / 16.0);
            int camSZ = (int) Math.floor(pz / 16.0);
            assertTrue(TerrainCullStage.regionVisible(frustum, pose,
                            RegionSlotAllocator.regionOriginX(camSX),
                            RegionSlotAllocator.regionOriginY(camSY),
                            RegionSlotAllocator.regionOriginZ(camSZ)),
                    "the camera's own region always survives the coarse tier");
        }
    }

    /** A frustum of six random planes through random near-origin points (camera-relative). */
    private static FrustumPlanes randomFrustum(Random random) {
        float[] coefficients = new float[FrustumPlanes.FLOAT_COUNT];
        for (int plane = 0; plane < FrustumPlanes.PLANE_COUNT; plane++) {
            double nx = random.nextDouble() * 2.0 - 1.0;
            double ny = random.nextDouble() * 2.0 - 1.0;
            double nz = random.nextDouble() * 2.0 - 1.0;
            double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (length < 1.0e-6) {
                nx = 1.0;
                ny = 0.0;
                nz = 0.0;
                length = 1.0;
            }
            double px = (random.nextDouble() - 0.5) * 256.0;
            double py = (random.nextDouble() - 0.5) * 256.0;
            double pz = (random.nextDouble() - 0.5) * 256.0;
            int base = plane * 4;
            coefficients[base] = (float) (nx / length);
            coefficients[base + 1] = (float) (ny / length);
            coefficients[base + 2] = (float) (nz / length);
            coefficients[base + 3] = (float) -((nx * px + ny * py + nz * pz) / length);
        }
        return FrustumPlanes.of(coefficients);
    }

    /** An axis-aligned box frustum in camera-relative space: inside is |x|<=..., per axis. */
    private static FrustumPlanes boxFrustum(double negX, double posX,
                                            double negY, double posY,
                                            double negZ, double posZ) {
        float[] c = new float[FrustumPlanes.FLOAT_COUNT];
        // left: x + negX >= 0; right: -x + posX >= 0; bottom/top/near/far likewise.
        c[0] = 1.0f;
        c[3] = (float) negX;
        c[4] = -1.0f;
        c[7] = (float) posX;
        c[9] = 1.0f;
        c[11] = (float) negY;
        c[12] = -1.0f;
        c[15] = (float) posY;
        c[18] = 1.0f;
        c[19] = (float) negZ;
        c[20] = -1.0f;
        c[23] = (float) posZ;
        return FrustumPlanes.of(c);
    }
}

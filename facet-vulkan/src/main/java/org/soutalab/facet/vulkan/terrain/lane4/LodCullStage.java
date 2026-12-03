package org.soutalab.facet.vulkan.terrain.lane4;

import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.lod.LodTileDesc;

import java.util.Arrays;

/**
 * CPU frustum culling and coarse translucent back-to-front ordering for Lane 4
 * (DESIGN-LANE4 §2.3, §3.3, K-L4-4): follows the K3 iGPU discipline by default
 * (culling 500 tile AABBs on CPU takes &lt;0.04 ms with zero Compute barrier tax).
 */
public final class LodCullStage {

    public static final class VisibleSet {
        public int[] opaqueSlots = new int[256];
        public int opaqueCount;
        public int opaqueQuads;

        public int[] translucentSlots = new int[256];
        public float[] translucentDistSq = new float[256];
        public int translucentCount;
        public int translucentQuads;

        public int testedTiles;
        public int visibleTiles;

        void reset() {
            opaqueCount = 0;
            opaqueQuads = 0;
            translucentCount = 0;
            translucentQuads = 0;
            testedTiles = 0;
            visibleTiles = 0;
        }

        void addOpaque(int slot, int quads) {
            if (opaqueCount >= opaqueSlots.length) {
                opaqueSlots = Arrays.copyOf(opaqueSlots, opaqueSlots.length * 2);
            }
            opaqueSlots[opaqueCount++] = slot;
            opaqueQuads += quads;
        }

        void addTranslucent(int slot, int quads, float distSq) {
            if (translucentCount >= translucentSlots.length) {
                int next = translucentSlots.length * 2;
                translucentSlots = Arrays.copyOf(translucentSlots, next);
                translucentDistSq = Arrays.copyOf(translucentDistSq, next);
            }
            translucentSlots[translucentCount] = slot;
            translucentDistSq[translucentCount] = distSq;
            translucentCount++;
            translucentQuads += quads;
        }
    }

    private LodCullStage() {
    }

    /**
     * Frustum-culls {@code descs[0..tileCount)} against {@code frustum} (in camera-relative space)
     * and sorts translucent tiles coarse back-to-front by center distance squared (L4-3).
     */
    public static void cull(
            LodTileDesc[] descs,
            int tileCount,
            CameraPose camera,
            FrustumPlanes frustum,
            VisibleSet out) {
        out.reset();
        out.testedTiles = tileCount;
        if (tileCount <= 0 || descs == null) {
            return;
        }

        double camX = camera.x();
        double camY = camera.y();
        double camZ = camera.z();

        for (int slot = 0; slot < tileCount; slot++) {
            LodTileDesc d = descs[slot];
            if (d == null || !d.active()) {
                continue;
            }
            // Skip L1 tiles whose all 16 sub-chunks are already covered by Lane 1
            if (d.lodLevel() == 1 && d.nearOverlapMask16() == 0xFFFF) {
                continue;
            }

            float tileW = d.tileWidthBlocks();
            float minX = (float) (d.tileOriginX() - camX);
            float minY = (float) (d.minY() - camY);
            float minZ = (float) (d.tileOriginZ() - camZ);
            float maxX = minX + tileW;
            float maxY = (float) (d.maxY() + 1 - camY);
            float maxZ = minZ + tileW;

            if (frustum != null && !isAabbVisible(frustum, minX, minY, minZ, maxX, maxY, maxZ)) {
                continue;
            }

            out.visibleTiles++;
            if (d.opaqueQuadCount() > 0) {
                out.addOpaque(slot, d.opaqueQuadCount());
            }
            if (d.translucentQuadCount() > 0) {
                float cx = 0.5f * (minX + maxX);
                float cy = 0.5f * (minY + maxY);
                float cz = 0.5f * (minZ + maxZ);
                float distSq = cx * cx + cy * cy + cz * cz;
                out.addTranslucent(slot, d.translucentQuadCount(), distSq);
            }
        }

        // Insertion sort translucent tiles descending by distSq (back-to-front, <= ~140 tiles)
        sortBackToFront(out.translucentSlots, out.translucentDistSq, out.translucentCount);
    }

    private static boolean isAabbVisible(FrustumPlanes f,
                                         float minX, float minY, float minZ,
                                         float maxX, float maxY, float maxZ) {
        for (int p = 0; p < 6; p++) {
            float a = f.coefficient(p, 0);
            float b = f.coefficient(p, 1);
            float c = f.coefficient(p, 2);
            float d = f.coefficient(p, 3);
            float px = a >= 0.0f ? maxX : minX;
            float py = b >= 0.0f ? maxY : minY;
            float pz = c >= 0.0f ? maxZ : minZ;
            if (a * px + b * py + c * pz + d < 0.0f) {
                return false;
            }
        }
        return true;
    }

    private static void sortBackToFront(int[] slots, float[] distSq, int n) {
        for (int i = 1; i < n; i++) {
            int s = slots[i];
            float d = distSq[i];
            int j = i - 1;
            while (j >= 0 && distSq[j] < d) {
                slots[j + 1] = slots[j];
                distSq[j + 1] = distSq[j];
                j--;
            }
            slots[j + 1] = s;
            distSq[j + 1] = d;
        }
    }
}

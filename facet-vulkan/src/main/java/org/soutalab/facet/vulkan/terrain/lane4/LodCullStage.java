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

    /** Per-tile cull outcome, recorded per slot by {@link #cull} (item 3 tile dump, q-facet-v040-1079). */
    public static final byte DISP_INACTIVE = 0;
    public static final byte DISP_OVERLAP_SKIP = 1;
    public static final byte DISP_FRUSTUM_CULL = 2;
    public static final byte DISP_VISIBLE = 3;

    public static String dispositionName(byte disp) {
        return switch (disp) {
            case DISP_OVERLAP_SKIP -> "OVERLAP_SKIP";
            case DISP_FRUSTUM_CULL -> "FRUSTUM_CULL";
            case DISP_VISIBLE -> "VISIBLE";
            default -> "INACTIVE";
        };
    }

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
        /** Tiles whose AABB fails the near frustum's FAR plane (instrument only; never a cull reason). */
        public int culledByFarPlane;
        public int visibleTilesL1;
        public int visibleTilesL2;
        public int visibleTilesL3;

        // Cull-outcome breakdown (item 3 discrimination, q-facet-v040-1079): closes the
        // identity testedTiles = inactiveTiles + skippedFullOverlap + frustumCulled
        // + visibleTiles, which the pre-instrument census could not separate.
        public int inactiveTiles;
        public int skippedFullOverlap;
        public int frustumCulled;
        /** Visible tiles with a partial near-overlap mask (0 &lt; mask &lt; 0xFFFF). */
        public int partialMaskTiles;
        /** Sum of popcount(nearOverlapMask16) over visible tiles. */
        public int maskedSubChunksInVisible;

        /** Per-slot cull outcome (DISP_*), parallel to the desc array given to cull(). */
        public byte[] dispositions = new byte[256];
        /** Slots covered by {@link #dispositions} in the latest cull (0 when none ran). */
        public int dispositionTiles;

        public byte disposition(int slot) {
            return slot >= 0 && slot < dispositionTiles ? dispositions[slot] : DISP_INACTIVE;
        }

        void reset() {
            opaqueCount = 0;
            opaqueQuads = 0;
            translucentCount = 0;
            translucentQuads = 0;
            testedTiles = 0;
            visibleTiles = 0;
            culledByFarPlane = 0;
            visibleTilesL1 = 0;
            visibleTilesL2 = 0;
            visibleTilesL3 = 0;
            inactiveTiles = 0;
            skippedFullOverlap = 0;
            frustumCulled = 0;
            partialMaskTiles = 0;
            maskedSubChunksInVisible = 0;
            dispositionTiles = 0;
        }

        void addOpaque(int slot, int quads) {
            if (opaqueCount >= opaqueSlots.length) {
                opaqueSlots = Arrays.copyOf(opaqueSlots, Math.max(1, opaqueSlots.length * 2));
            }
            opaqueSlots[opaqueCount++] = slot;
            opaqueQuads += quads;
        }

        void addTranslucent(int slot, int quads, float distSq) {
            if (translucentCount >= translucentSlots.length) {
                int next = Math.max(1, translucentSlots.length * 2);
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
     * Skips tiles with {@code nearOverlapMask16 == 0xFFFF} (Option A default): L1 tiles
     * fully covered by Lane 1, and L2/L3 tiles fully covered by the inner LOD ring.
     */
    public static void cull(
            LodTileDesc[] descs,
            int tileCount,
            CameraPose camera,
            FrustumPlanes frustum,
            VisibleSet out) {
        cull(descs, tileCount, camera, frustum, out, true);
    }

    /**
     * Frustum-culls {@code descs[0..tileCount)} against {@code frustum} (in camera-relative space).
     * When {@code skipFullNearOverlap} is {@code false} (Pack ON Tier 1 compose), L1 tiles whose
     * chunks are resident in Lane 1 are kept so per-pixel {@code depthtex1} masking decides
     * visibility without leaving holes where Lane 1 has partial-section or Hi-Z gaps.
     */
    public static void cull(
            LodTileDesc[] descs,
            int tileCount,
            CameraPose camera,
            FrustumPlanes frustum,
            VisibleSet out,
            boolean skipFullNearOverlap) {
        // Refuse a desynced table before touching the VisibleSet. The old
        // order reset the census, stamped testedTiles = tileCount and only
        // then discovered the mismatch: a negative count or a null desc
        // array returned silently with testedTiles breaking the census
        // identity (tested = inactive + overlap-skip + frustum-culled +
        // visible), a count past the array threw unnamed mid-loop after
        // partial counts and slots were already published, and a null
        // camera or a VisibleSet whose parallel translucent arrays had
        // drifted apart threw the same way. Production passes the store
        // snapshot count over its 2048-slot array; an empty table (count
        // 0, null array or camera) stays legal, as does a null frustum.
        if (out == null) {
            throw new IllegalArgumentException("VisibleSet out must not be null");
        }
        if (tileCount < 0) {
            throw new IllegalArgumentException("tileCount must not be negative, got " + tileCount);
        }
        if (tileCount > 0 && descs == null) {
            throw new IllegalArgumentException(
                    "descs must not be null for tileCount " + tileCount);
        }
        if (descs != null && tileCount > descs.length) {
            throw new IllegalArgumentException(
                    "tileCount " + tileCount + " exceeds descs length " + descs.length);
        }
        if (tileCount > 0 && camera == null) {
            throw new IllegalArgumentException(
                    "camera must not be null for tileCount " + tileCount);
        }
        if (out.opaqueSlots == null || out.translucentSlots == null
                || out.translucentDistSq == null || out.dispositions == null) {
            throw new IllegalArgumentException("VisibleSet slot/disposition arrays must not be null");
        }
        if (out.translucentDistSq.length < out.translucentSlots.length) {
            throw new IllegalArgumentException(
                    "VisibleSet translucentDistSq length " + out.translucentDistSq.length
                            + " is shorter than translucentSlots length "
                            + out.translucentSlots.length);
        }
        out.reset();
        out.testedTiles = tileCount;
        if (tileCount == 0) {
            return;
        }
        if (out.dispositions.length < tileCount) {
            out.dispositions = new byte[tileCount];
        }
        out.dispositionTiles = tileCount;

        double camX = camera.x();
        double camY = camera.y();
        double camZ = camera.z();

        for (int slot = 0; slot < tileCount; slot++) {
            LodTileDesc d = descs[slot];
            if (d == null || !d.active()) {
                out.inactiveTiles++;
                out.dispositions[slot] = DISP_INACTIVE;
                continue;
            }
            // Skip tiles whose all 16 sub-chunks are already covered by a finer level
            // (Option A only): for L1 the mask is Lane 1 residency, for L2/L3 it is the
            // inner LOD ring's actual coverage (inner-coverage mask, q-facet-v040-0598).
            // A fully covered tile would discard every fragment anyway; skipping it here
            // only saves the vertex work.
            if (skipFullNearOverlap && d.nearOverlapMask16() == 0xFFFF) {
                out.skippedFullOverlap++;
                out.dispositions[slot] = DISP_OVERLAP_SKIP;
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
                out.frustumCulled++;
                out.dispositions[slot] = DISP_FRUSTUM_CULL;
                continue;
            }
            if (frustum != null && !isAabbInsidePlane(frustum, FrustumPlanes.FAR,
                    minX, minY, minZ, maxX, maxY, maxZ)) {
                out.culledByFarPlane++;
            }

            out.dispositions[slot] = DISP_VISIBLE;
            int mask16 = d.nearOverlapMask16() & LodTileDesc.NEAR_OVERLAP_MASK;
            if (mask16 != 0 && mask16 != LodTileDesc.NEAR_OVERLAP_MASK) {
                out.partialMaskTiles++;
                out.maskedSubChunksInVisible += Integer.bitCount(mask16);
            }

            out.visibleTiles++;
            switch (d.lodLevel()) {
                case 1 -> out.visibleTilesL1++;
                case 2 -> out.visibleTilesL2++;
                case 3 -> out.visibleTilesL3++;
                default -> {
                }
            }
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

    /**
     * Tests an AABB against planes 0..4 (LEFT/RIGHT/BOTTOM/TOP/NEAR) only. The FAR plane
     * (index 5) of the near-scene frustum must never cull LOD tiles: Lane 4 exists precisely
     * beyond the near render distance, and the far plane is rebuilt by
     * {@code Lane4LodFrontend.buildFarMvp} for drawing (DIAG-LANE4 seat #2).
     */
    private static boolean isAabbVisible(FrustumPlanes f,
                                         float minX, float minY, float minZ,
                                         float maxX, float maxY, float maxZ) {
        for (int p = 0; p < FrustumPlanes.FAR; p++) {
            if (!isAabbInsidePlane(f, p, minX, minY, minZ, maxX, maxY, maxZ)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAabbInsidePlane(FrustumPlanes f, int p,
                                             float minX, float minY, float minZ,
                                             float maxX, float maxY, float maxZ) {
        float a = f.coefficient(p, 0);
        float b = f.coefficient(p, 1);
        float c = f.coefficient(p, 2);
        float d = f.coefficient(p, 3);
        float px = a >= 0.0f ? maxX : minX;
        float py = b >= 0.0f ? maxY : minY;
        float pz = c >= 0.0f ? maxZ : minZ;
        return a * px + b * py + c * pz + d >= 0.0f;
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

package org.soutalab.facet.core.frame;

/**
 * The previous-frame Hi-Z occlusion test (issue #429 section 14: occlusion from the previous
 * frame's depth),
 * written once as the reference the cull compute shader mirrors.
 * <p>
 * The test answers one question: is this box completely behind geometry the previous frame already drew? It
 * says yes only when the box's whole projected footprint lands on pyramid cells whose <em>farthest occluder</em>
 * is strictly in front of the box's <em>farthest</em> face - the farthest is what proves coverage, because every
 * other occluder in the cell is nearer than it. That is the conservative form - a wrong answer in
 * the "keep" direction costs a draw, a wrong answer in the "drop" direction removes geometry from the screen -
 * so every approximation here (the level chosen, the cell range, the motion margin) widens the box or coarsens
 * the pyramid, never the other way round.
 * <p>
 * <b>Depth convention is a parameter, not an assumption.</b> The pyramid stores the farthest occluder per cell
 * (the Hi-Z build reduces with MAX for a normal-Z projection and with MIN for a reverse-Z one; see
 * {@code Lane1Shaders.HIZ_COMPUTE}). This class takes that direction as {@code reverseZ}: with {@code reverseZ}
 * true, larger stored depth is nearer, so the box's farthest face is the smallest corner depth and a cell
 * covers the box when its stored depth is larger. The shader carries the
 * same flag in its uniform block; the caller decides it from the projection it built the matrix from, and the
 * fixture gate (K3) is what confirms the choice in a real frame.
 * <p>
 * <b>Why a level, not a point.</b> Sampling the box's centre at one level of a fine pyramid proves nothing:
 * an occluder anywhere else in the footprint is missed, and the box is dropped with a visible hole left
 * behind. This test instead picks the pyramid level at which the footprint is at most one texel wide, then
 * requires <em>every</em> cell the footprint overlaps to be covered - the same rule the shader's loop
 * implements, so both agree by construction.
 */
public final class HiZOcclusion {

    /** A read access to the previous frame's depth pyramid, in the same depth value the projection produced. */
    public interface DepthPyramid {
        /** {@return the pyramid's edge length at {@code level}} (levels are square, like the Hi-Z build). */
        int size(int level);

        /** {@return the MAX-reduced depth stored at {@code (x, y)} on {@code level}}. */
        float depth(int level, int x, int y);
    }

    private HiZOcclusion() {
    }

    /**
     * Tests one camera-relative box.
     *
     * @param viewProj     column-major camera-relative view-projection (16 floats)
     * @param minX/minY/minZ the box's near corner, camera-relative, in blocks
     * @param maxX/maxY/maxZ the box's far corner, camera-relative, in blocks
     * @param marginBlocks the motion margin added to the box on every axis (previous-frame data is one frame
     *                     stale, so the box is widened by how far it could have moved)
     * @param reverseZ     whether a larger depth value is nearer (see the class comment)
     * @param pyramid      the previous frame's pyramid; {@code null} means "no data" and never occludes
     * @return whether the box may be dropped from the current frame
     */
    public static boolean occluded(float[] viewProj, double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ, float marginBlocks, boolean reverseZ,
            DepthPyramid pyramid) {
        if (pyramid == null || viewProj == null || viewProj.length != 16) {
            return false;
        }
        double margin = Math.max(0.0, marginBlocks);
        double loX = minX - margin;
        double loY = minY - margin;
        double loZ = minZ - margin;
        double hiX = maxX + margin;
        double hiY = maxY + margin;
        double hiZ = maxZ + margin;

        double uvMinX = Double.MAX_VALUE;
        double uvMinY = Double.MAX_VALUE;
        double uvMaxX = -Double.MAX_VALUE;
        double uvMaxY = -Double.MAX_VALUE;
        // The box's nearest face, in the projection's own direction: a cell only occludes the box
        // when its farthest occluder is strictly in front of the box's nearest face (matching
        // Lane1Shaders GPU cull). Testing the box's farthest face would falsely cull a box whose
        // front face protrudes in front of an intervening occluder.
        double nearDepth = reverseZ ? -Double.MAX_VALUE : Double.MAX_VALUE;
        for (int corner = 0; corner < 8; corner++) {
            double x = (corner & 1) == 0 ? loX : hiX;
            double y = (corner & 2) == 0 ? loY : hiY;
            double z = (corner & 4) == 0 ? loZ : hiZ;
            double clipX = viewProj[0] * x + viewProj[4] * y + viewProj[8] * z + viewProj[12];
            double clipY = viewProj[1] * x + viewProj[5] * y + viewProj[9] * z + viewProj[13];
            double clipZ = viewProj[2] * x + viewProj[6] * y + viewProj[10] * z + viewProj[14];
            double clipW = viewProj[3] * x + viewProj[7] * y + viewProj[11] * z + viewProj[15];
            if (!(clipW > 1.0e-6)) {
                // A corner at or behind the eye plane: the box straddles the camera and no screen test is
                // meaningful, so the answer is "not occluded".
                return false;
            }
            double ndcX = clipX / clipW;
            double ndcY = clipY / clipW;
            double ndcZ = clipZ / clipW;
            double u = ndcX * 0.5 + 0.5;
            double v = ndcY * 0.5 + 0.5;
            uvMinX = Math.min(uvMinX, u);
            uvMinY = Math.min(uvMinY, v);
            uvMaxX = Math.max(uvMaxX, u);
            uvMaxY = Math.max(uvMaxY, v);
            nearDepth = reverseZ ? Math.max(nearDepth, ndcZ) : Math.min(nearDepth, ndcZ);
        }

        int baseSize = pyramid.size(0);
        if (baseSize <= 0) {
            return false;
        }
        int minPx = (int) Math.floor(Math.max(0.0, Math.min(1.0, uvMinX)) * baseSize);
        int minPy = (int) Math.floor(Math.max(0.0, Math.min(1.0, uvMinY)) * baseSize);
        int maxPx = (int) Math.ceil(Math.max(0.0, Math.min(1.0, uvMaxX)) * baseSize);
        int maxPy = (int) Math.ceil(Math.max(0.0, Math.min(1.0, uvMaxY)) * baseSize);
        int extentX = Math.max(1, maxPx - minPx);
        int extentY = Math.max(1, maxPy - minPy);

        int level = levelForExtent(Math.max(extentX, extentY), baseSize);
        int levelSize = pyramid.size(level);
        if (levelSize <= 0) {
            return false;
        }
        int cellMinX = clamp(minPx >> level, 0, levelSize - 1);
        int cellMinY = clamp(minPy >> level, 0, levelSize - 1);
        int cellMaxX = clamp(maxPx >> level, 0, levelSize - 1);
        int cellMaxY = clamp(maxPy >> level, 0, levelSize - 1);
        for (int y = cellMinY; y <= cellMaxY; y++) {
            for (int x = cellMinX; x <= cellMaxX; x++) {
                float occluder = pyramid.depth(level, x, y);
                boolean covered = reverseZ ? occluder > nearDepth : occluder < nearDepth;
                if (!covered) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * {@return the pyramid level at which a footprint {@code extentPixels} wide is at most one texel wide}.
     * The ceiling is taken, so the chosen level is never finer than the footprint and the cells fully contain
     * it - the conservative direction.
     */
    public static int levelForExtent(int extentPixels, int baseSize) {
        if (baseSize <= 1 || extentPixels <= 1) {
            return 0;
        }
        int level = 0;
        int size = baseSize;
        while (size > 1 && size > extentPixels) {
            size >>= 1;
            level++;
        }
        return level;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}

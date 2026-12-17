package org.soutalab.facet.vulkan.terrain.lane1;

import org.soutalab.facet.core.frame.CameraPose;

/** Camera origin split for Lane 1 push constants, with each remainder measured from its section. */
record CameraSection(int x, int y, int z, float fracX, float fracY, float fracZ) {

    /**
     * Single-entry intern cell for {@link #of}. The record is deeply immutable
     * (primitive components only) and no caller compares instances by identity
     * or retains one expecting a distinct object, so handing back the previous
     * instance when every component matches is semantics-preserving. Callers
     * invoke {@code of} several times per frame for the same pose (main-view
     * prepare, cull dispatch, shadow params), and a stationary camera repeats
     * the same value every frame; both shapes previously allocated a fresh
     * record per call. The cell is volatile and the match check is exact
     * (raw float bits, matching the raw-bit comparisons in
     * {@link StaticCullReuseGate}), so a race can only cost an extra
     * allocation, never a wrong value.
     */
    private static volatile CameraSection lastOf;

    static CameraSection of(CameraPose origin) {
        int x = sectionOf(origin.x());
        int y = sectionOf(origin.y());
        int z = sectionOf(origin.z());
        float fracX = (float) (origin.x() - x * 16.0);
        float fracY = (float) (origin.y() - y * 16.0);
        float fracZ = (float) (origin.z() - z * 16.0);
        CameraSection last = lastOf;
        if (last != null && last.x == x && last.y == y && last.z == z
                && Float.floatToRawIntBits(last.fracX) == Float.floatToRawIntBits(fracX)
                && Float.floatToRawIntBits(last.fracY) == Float.floatToRawIntBits(fracY)
                && Float.floatToRawIntBits(last.fracZ) == Float.floatToRawIntBits(fracZ)) {
            return last;
        }
        CameraSection created = new CameraSection(x, y, z, fracX, fracY, fracZ);
        lastOf = created;
        return created;
    }

    private static int sectionOf(double coordinate) {
        return (int) Math.floor(coordinate / 16.0);
    }
}

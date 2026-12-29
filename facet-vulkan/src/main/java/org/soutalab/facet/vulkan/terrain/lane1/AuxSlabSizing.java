package org.soutalab.facet.vulkan.terrain.lane1;

import org.soutalab.facet.core.shader.TerrainVertexRequirements;

/**
 * Derived sizing for the auxiliary-column slab (#4037, slice 1: machinery only, no wiring yet).
 *
 * <p>The aux slab holds the per-quad auxiliary columns (corner light, mc_Entity, mid-texcoord,
 * mid-block). Its budget used to be computed at a fixed 18 bytes/quad, so a pack reading the
 * mid-block column — 34 bytes/quad in total — was sized for a pack without it and churned
 * evict/rebuild even standing still (39,332 evictions / 10,010 refusedAux at 160 MiB vs 0/0 at
 * 256 MiB, RTX 4080 / RD14 / Euphoria, 2026-12-22). This seat sizes from known quantities
 * instead:
 *
 * <pre>budget = resident sections x measured quads/section x active column bytes</pre>
 *
 * <p>Column bytes are exact ({@link #activeColumnBytes}); resident sections are clamped at the
 * resident ceiling before multiplying, because sizing beyond it buys nothing; quads/section is
 * a measured input supplied by the caller, never a constant here. The derived size is floored
 * (small setups do not under-allocate) and then capped as a hard ceiling — the cap is a share
 * of the GPU memory budget supplied by the caller, so this seat does not guess a per-device
 * value. The result reports whether the floor or the cap decided, so the wiring slice can warn
 * once when the cap bites instead of churning silently.
 *
 * <p>Slice 2 (sequenced behind the open #3484 store work) wires this into the capacity call
 * site, feeds it the live quads/section measurement and the GPU-budget cap, and carries the
 * before/after measurement leg. Until then nothing calls this seat and behaviour is unchanged.
 */
public final class AuxSlabSizing {

    /** Corner-light column: written for every quad, pack or not (matches the store's seat). */
    static final long LIGHT_BYTES_PER_QUAD = 8L;

    private AuxSlabSizing() {
    }

    /** A derived aux-slab size and which bound, if any, decided it. */
    public record Size(long bytes, boolean floored, boolean capped) {
    }

    /**
     * Exact auxiliary column bytes each quad needs under {@code requirements}: the always-on
     * corner-light column plus each requirement-driven column, read from the requirements
     * themselves so a new column cannot drift from this sum. A pack reading mid-block totals
     * 34 bytes/quad (8 light + 2 mc_Entity + 8 mid-texcoord + 16 mid-block); the same pack
     * without mid-block totals the 18 the old fixed budget assumed.
     */
    public static long activeColumnBytes(TerrainVertexRequirements requirements) {
        if (requirements == null) {
            throw new IllegalArgumentException("requirements must not be null");
        }
        return LIGHT_BYTES_PER_QUAD
                + requirements.auxiliaryBytesPerQuad()
                + requirements.midTexCoordBytesPerQuad()
                + requirements.midBlockBytesPerQuad();
    }

    /**
     * Derives the aux-slab budget from measured inputs.
     *
     * @param residentSections        sections expected resident (scaled by render distance)
     * @param residentCeiling         the store's resident ceiling; sizing clamps here
     * @param measuredQuadsPerSection live-measured average quads per resident section
     * @param activeColumnBytes       exact column bytes per quad ({@link #activeColumnBytes})
     * @param floorBytes              minimum budget for small setups
     * @param capBytes                hard ceiling (a share of the GPU memory budget)
     */
    public static Size derivedBytes(long residentSections, long residentCeiling,
            long measuredQuadsPerSection, long activeColumnBytes,
            long floorBytes, long capBytes) {
        requireNonNegative("residentSections", residentSections);
        requireNonNegative("residentCeiling", residentCeiling);
        requireNonNegative("measuredQuadsPerSection", measuredQuadsPerSection);
        requireNonNegative("activeColumnBytes", activeColumnBytes);
        requireNonNegative("floorBytes", floorBytes);
        requireNonNegative("capBytes", capBytes);

        long sections = Math.min(residentSections, residentCeiling);
        long derived = saturatingMultiply(
                saturatingMultiply(sections, measuredQuadsPerSection), activeColumnBytes);

        boolean floored = derived < floorBytes;
        long bytes = floored ? floorBytes : derived;
        boolean capped = bytes > capBytes;
        if (capped) {
            bytes = capBytes;
        }
        return new Size(bytes, floored, capped);
    }

    /**
     * Hysteresis for grow/shrink: resize only when {@code derivedBytes} differs from
     * {@code currentBytes} by more than {@code bandPermille} permille of current, so crossing
     * chunk borders (small resident-count movement) does not realloc repeatedly. A zero band
     * always resizes on any difference — the pack/render-distance switch path. A current size
     * of zero resizes whenever the derived size is non-zero.
     */
    public static boolean shouldResize(long currentBytes, long derivedBytes, int bandPermille) {
        requireNonNegative("currentBytes", currentBytes);
        requireNonNegative("derivedBytes", derivedBytes);
        if (bandPermille < 0) {
            throw new IllegalArgumentException("bandPermille must not be negative: " + bandPermille);
        }
        if (currentBytes == derivedBytes) {
            return false;
        }
        if (currentBytes == 0L) {
            return true;
        }
        long difference = Math.abs(derivedBytes - currentBytes);
        // Resize when difference exceeds bandPermille permille of current. The threshold is
        // built by division first so huge sizes cannot overflow into a wrong verdict
        // (saturating both sides of a cross-multiplication would compare equal).
        long threshold = saturatingMultiply(currentBytes / 1000L, bandPermille)
                + (currentBytes % 1000L) * bandPermille / 1000L;
        if (threshold < 0L) {
            threshold = Long.MAX_VALUE;
        }
        return difference > threshold;
    }

    private static void requireNonNegative(String name, long value) {
        if (value < 0L) {
            throw new IllegalArgumentException(name + " must not be negative: " + value);
        }
    }

    private static long saturatingMultiply(long a, long b) {
        if (a == 0L || b == 0L) {
            return 0L;
        }
        if (a > Long.MAX_VALUE / b) {
            return Long.MAX_VALUE;
        }
        return a * b;
    }
}

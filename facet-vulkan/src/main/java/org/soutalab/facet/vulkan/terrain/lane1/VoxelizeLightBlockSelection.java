package org.soutalab.facet.vulkan.terrain.lane1;

/**
 * Selection seat for {@code voxelizeLightBlocks} (#3844 slice 1): which
 * terrain blocks a pack asking for voxelized light blocks would have
 * rendered as an invisible quad in the shadow pass.
 *
 * <p>The directive already parses and warns as inert; nothing consumes it
 * yet. This class is the census-first half of the staging the proposal
 * recorded: a pure predicate over the per-state emission table
 * ({@code BlockFaceData.lightValue(state)}, already clamped to 0..15 by
 * the forge table) plus an exact candidate count over a section's
 * emissions, so the quad count a controlled scene would add is a measured
 * number before any geometry is emitted. It deliberately knows nothing
 * about positions, {@code mc_Entity} ids, or the shadow section
 * predicate: the wiring slice carries those, and the inert warning stays
 * until that slice lands, so {@code =true} never reads as applied while
 * doing nothing.
 *
 * <p>Selection is emission above zero, with no higher threshold: a lit
 * redstone lamp (emission 15) is a candidate and the same lamp unlit
 * (emission 0) is not, which is the whole state dependence the seat
 * needs. Modded emission values outside the vanilla range clamp into it
 * rather than refusing, matching the table that feeds this seat.
 */
public final class VoxelizeLightBlockSelection {

    /** Highest emission a state can carry; vanilla light levels run 0..15. */
    public static final int MAX_EMISSION = 15;

    private VoxelizeLightBlockSelection() {
    }

    /** Clamps a raw emission reading into the vanilla 0..15 range. */
    public static int clampEmission(int emission) {
        if (emission < 0) {
            return 0;
        }
        return Math.min(emission, MAX_EMISSION);
    }

    /**
     * Whether a block state with this emission is a voxelize candidate:
     * any clamped emission above zero, and nothing else. An unlit lamp,
     * air, and every non-emitting block answer {@code false}.
     */
    public static boolean isCandidate(int emission) {
        return clampEmission(emission) > 0;
    }

    /**
     * Counts candidates in {@code emissions[offset, offset + length)}.
     * The slice is refused whole (no partial count) when it names cells
     * outside the array, so a wiring bug cannot quietly undercount a
     * section and size the quad budget from a truncated census.
     */
    public static int countCandidates(int[] emissions, int offset, int length) {
        if (emissions == null) {
            throw new IllegalArgumentException("emissions must not be null");
        }
        if (offset < 0 || length < 0 || offset > emissions.length - length) {
            throw new IllegalArgumentException(
                    "slice offset=" + offset + " length=" + length
                            + " outside emissions length " + emissions.length);
        }
        int candidates = 0;
        int end = offset + length;
        for (int i = offset; i < end; i++) {
            if (isCandidate(emissions[i])) {
                candidates++;
            }
        }
        return candidates;
    }
}

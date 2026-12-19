package org.soutalab.facet.core.mcpatcher;

/**
 * Facet-native deterministic selection for MCPatcher {@code method=random}
 * (and random-mob / random-entity texture choice).
 *
 * <p>The grammar only says "choose among the tiles, honouring
 * {@code weights=}"; it does not prescribe a hash. Facet's seat is a
 * splitmix64 mix of the block position, face and a per-rule seed, so the
 * choice is stable across frames, chunks and restarts without any
 * per-position allocation or a shared {@code Random} (which would make the
 * picture depend on meshing order). Same input, same tile, on every
 * backend — that stability is what the contract tests pin.</p>
 */
public final class WeightedRandomPicker {

    private WeightedRandomPicker() {
    }

    static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    /** A stable 64-bit hash of a block position, face and rule seed. */
    public static long positionHash(int x, int y, int z, int face, long seed) {
        long h = seed + 0x9e3779b97f4a7c15L;
        h = mix64(h ^ (x * 0x9E3779B97F4A7C15L));
        h = mix64(h ^ (y * 0xC2B2AE3D27D4EB4FL));
        h = mix64(h ^ (z * 0x165667B19E3779F9L));
        h = mix64(h ^ (face * 0x85EBCA77C2B2AE63L));
        return h;
    }

    /**
     * Picks a slot index in {@code [0, weights.length)} proportionally to
     * the weights, driven by {@code hash}. Zero-weight slots are never
     * picked; an all-zero or empty weight list yields -1.
     */
    public static int pick(int[] weights, long hash) {
        long total = 0;
        for (int w : weights) {
            if (w > 0) {
                total += w;
            }
        }
        if (total <= 0) {
            return -1;
        }
        long r = Math.floorMod(hash, total);
        for (int i = 0; i < weights.length; i++) {
            if (weights[i] <= 0) {
                continue;
            }
            if (r < weights[i]) {
                return i;
            }
            r -= weights[i];
        }
        return -1;
    }

    public static int pickForPosition(int[] weights, int x, int y, int z, int face, long seed) {
        return pickForPosition(weights, x, y, z, face, seed, 0);
    }

    /**
     * As {@link #pickForPosition(int[], int, int, int, int, long)}, with
     * {@code loops} extra {@link #mix64} rounds on the position hash (the rule's
     * {@code randomLoops=}); 0 loops is the plain pick, bit for bit.
     */
    public static int pickForPosition(int[] weights, int x, int y, int z, int face, long seed, int loops) {
        long hash = positionHash(x, y, z, face, seed);
        for (int i = 0; i < loops; i++) {
            hash = mix64(hash);
        }
        return pick(weights, hash);
    }
}

package org.soutalab.facet.core.mcpatcher;

/**
 * Pure MCPatcher Random Entities seed function.
 *
 * <p>Mixes a 64-bit {@code entityId} with bit shifts and two steps of the
 * 48-bit {@code java.util.Random} linear congruential generator
 * ({@code multiplier = 0x5DEECE66DL}, {@code addend = 0xBL}, 48-bit mask),
 * folding the upper and lower halves into a 32-bit seed. Coordinates and
 * entity UUIDs are intentionally excluded (MCPatcher primary profile).</p>
 */
public final class RandomEntitySeed {

    private static final long LCG_MULTIPLIER = 0x5DEECE66DL;
    private static final long LCG_ADDEND = 0xBL;
    private static final long LCG_MASK = (1L << 48) - 1L;

    private RandomEntitySeed() {
    }

    /** Computes the deterministic 32-bit mob variant seed from {@code entityId}. */
    public static int fromEntityId(long entityId) {
        long n = entityId;
        n ^= (n << 16) ^ (n << 32) ^ (n << 48);
        n = (n * LCG_MULTIPLIER + LCG_ADDEND) & LCG_MASK;
        n = (n * LCG_MULTIPLIER + LCG_ADDEND) & LCG_MASK;
        return (int) ((n >>> 32) ^ n);
    }
}

package org.soutalab.facet.core.geometry;

/**
 * The random orientation vanilla gives the faces of blocks such as stone, dirt and netherrack.
 *
 * <p>Their block states list equally weighted variants that differ only in how each face's
 * sprite is turned or mirrored, and vanilla picks one from the block position. A
 * single-block face carries the picked orientation. A greedy-merged face carries only a
 * class (which list of orientations it follows), and the fragment stage repeats vanilla's
 * pick for each block. Faces with different orientations therefore still merge, and the record
 * does not grow.
 *
 * <p>An orientation is three bits applied to a sprite-local UV in this order: {@link #SWAP},
 * {@link #FLIP_U}, {@link #FLIP_V}. Class meanings:
 * <ul>
 *   <li>0: one fixed orientation;</li>
 *   <li>1: mirrored variants with a half turn (stone, bedrock). The half turn is about the Y axis,
 *       so it shows on the horizontal faces only;</li>
 *   <li>2 and 3: quarter turns about the Y axis (dirt, sand, grass top), in the two directions the
 *       up and down faces see. Horizontal faces only;</li>
 *   <li>4: the sixteen quarter turns about X and then Y (netherrack). Every face turns, and each
 *       side follows its own list.</li>
 * </ul>
 */
public final class FaceVariants {

    public static final int FLIP_U = 1;
    public static final int FLIP_V = 2;
    public static final int SWAP = 4;

    public static final int NONE = 0;
    public static final int MIRRORED = 1;
    public static final int TURNED = 2;
    public static final int TURNED_REVERSE = 3;
    public static final int TUMBLED = 4;

    /** The most variants a class describes. */
    public static final int MAX_VARIANTS = 16;

    /** Orientation of variant {@code i} in bits {@code 4 * i .. 4 * i + 2}. */
    private static final int MIRRORED_SIDE = pack(0, FLIP_U, 0, FLIP_U);
    private static final int MIRRORED_HORIZONTAL = pack(0, FLIP_U, FLIP_U | FLIP_V, FLIP_V);
    private static final int TURNED_TABLE = pack(0, SWAP | FLIP_U, FLIP_U | FLIP_V, SWAP | FLIP_V);
    private static final int TURNED_REVERSE_TABLE = pack(0, SWAP | FLIP_V, FLIP_U | FLIP_V, SWAP | FLIP_U);

    /** The orientation of 0 to 3 quarter turns, 4 bits each. */
    private static final int QUARTER_TURNS = TURNED_TABLE;
    /** {@link #TUMBLED}: the quarter turns of variant {@code i} in bits {@code 2 * i}, per side (D, U, N, S, W, E). */
    private static final int[] TUMBLED_TABLE = {
            0xF7A25D08, 0xD52A7F80, 0x6C20E4A8, 0xE4A86C20, 0xA86C20E4, 0x20E4A86C};

    /**
     * The shader side of this class, shared by the built-in and the shader-pack vertex stages.
     */
    public static final String GLSL = """
            // The four orientations of a class, 4 bits each.
            uint facet_variantTable(uint variantClass, bool horizontal) {
                if (variantClass == 1u) return horizontal ? %du : %du;
                return variantClass == 2u ? %du : %du;
            }
            // Class 4: quarter turns of the sixteen variants, 2 bits each.
            uint facet_tumbledTable(uint axis, bool negativeFacing) {
                if (axis == 0u) return negativeFacing ? %du : %du;
                if (axis == 1u) return negativeFacing ? %du : %du;
                return negativeFacing ? %du : %du;
            }
            // MathHelper.getPositionRandom, then WeightedBakedModel's abs((int) random >> 16).
            // Only the low 32 bits of the random reach it.
            uint facet_positionPick(ivec3 block) {
                uint h = (uint(block.x) * 3129871u) ^ (uint(block.z) * 116129781u) ^ uint(block.y);
                h = h * (h * 42317861u + 11u);
                return uint(abs(int(h) >> 16));
            }
            // A single-block face carries its own orientation, every other face carries 0.
            uint facet_unitOrientation(uint word0, uint word1) {
                return (word0 >> 30u) | ((word1 >> 3u) & 4u);
            }
            vec2 facet_orientUv(uint orientation, vec2 uv) {
                if ((orientation & 4u) != 0u) uv = uv.yx;
                if ((orientation & 1u) != 0u) uv.x = 1.0 - uv.x;
                if ((orientation & 2u) != 0u) uv.y = 1.0 - uv.y;
                return uv;
            }
            """.formatted(MIRRORED_HORIZONTAL, MIRRORED_SIDE, TURNED_TABLE, TURNED_REVERSE_TABLE,
            unsigned(4), unsigned(5), unsigned(0), unsigned(1), unsigned(2), unsigned(3));

    /**
     * The fragment side of a greedy-merged face: the pick for the block under each fragment, from
     * the face's own record words and section. The vertex stage only forwards them, because
     * terrain is bound by its vertex work on integrated GPUs.
     */
    public static final String MERGED_GLSL = """
            // The extent bits of word1: any set one means the face spans several blocks.
            const uint FACET_MERGED_MASK = 0x3CFu;
            // The variant class of a merged face, in word1.
            const uint FACET_CLASS_MASK = 0xC10u;
            uint facet_mergedOrientation(uint word0, uint word1, ivec3 section, vec2 localUv) {
                uint axis = (word0 >> 18u) & 3u;
                bool negativeFacing = ((word0 >> 20u) & 1u) != 0u;
                ivec3 block = section * 16
                        + ivec3(int(word0 & 63u), int((word0 >> 6u) & 63u), int((word0 >> 12u) & 63u));
                // A positive-facing plane sits on the far side of its block.
                int plane = negativeFacing ? 0 : -1;
                // UV runs backwards on these, so tile 0 is the face's last block.
                bool flipU = (axis == 0u && !negativeFacing) || (axis == 2u && negativeFacing);
                bool flipV = (axis != 1u) || negativeFacing;
                ivec2 tile = ivec2(floor(localUv));
                if (flipU) tile.x = int(word1 & 15u) - tile.x;
                if (flipV) tile.y = int((word1 >> 6u) & 15u) - tile.y;
                if (axis == 0u) block += ivec3(plane, tile.y, tile.x);
                else if (axis == 1u) block += ivec3(tile.x, plane, tile.y);
                else block += ivec3(tile.x, tile.y, plane);
                uint pick = facet_positionPick(block);
                if ((word1 & 16u) != 0u) {
                    uint turns = (facet_tumbledTable(axis, negativeFacing) >> ((pick & 15u) * 2u)) & 3u;
                    return (%du >> (turns * 4u)) & 7u;
                }
                return (facet_variantTable((word1 >> 10u) & 3u, axis == 1u) >> ((pick & 3u) * 4u)) & 7u;
            }
            """.formatted(QUARTER_TURNS);

    private FaceVariants() {
    }

    private static int pack(int v0, int v1, int v2, int v3) {
        return v0 | (v1 << 4) | (v2 << 8) | (v3 << 12);
    }

    private static long unsigned(int side) {
        return Integer.toUnsignedLong(TUMBLED_TABLE[side]);
    }

    private static int table(int variantClass, boolean horizontal) {
        return switch (variantClass) {
            case MIRRORED -> horizontal ? MIRRORED_HORIZONTAL : MIRRORED_SIDE;
            case TURNED -> TURNED_TABLE;
            case TURNED_REVERSE -> TURNED_REVERSE_TABLE;
            default -> 0;
        };
    }

    /** The number of variants a class picks from. */
    public static int variants(int variantClass) {
        return variantClass == TUMBLED ? MAX_VARIANTS : 4;
    }

    /**
     * The orientation of variant {@code variant} of a class.
     *
     * @param side the facing in {@code EnumFacing} order (down, up, north, south, west, east)
     */
    public static int orientation(int variantClass, int side, int variant) {
        if (variantClass == TUMBLED) {
            int turns = (TUMBLED_TABLE[side] >>> (variant * 2)) & 3;
            return (QUARTER_TURNS >>> (turns * 4)) & 7;
        }
        return (table(variantClass, side < 2) >>> (variant * 4)) & 7;
    }

    /**
     * The class whose orientations on this side are exactly {@code orientations}, or {@link #NONE}
     * when no class matches (the face then keeps its first variant).
     */
    public static int classify(int side, int[] orientations) {
        for (int variantClass = MIRRORED; variantClass <= TUMBLED; variantClass++) {
            boolean horizontalOnly = variantClass == TURNED || variantClass == TURNED_REVERSE;
            if (orientations.length != variants(variantClass) || (horizontalOnly && side >= 2)) {
                continue;
            }
            boolean same = true;
            for (int variant = 0; same && variant < orientations.length; variant++) {
                same = orientations[variant] == orientation(variantClass, side, variant);
            }
            if (same) {
                return variantClass;
            }
        }
        return NONE;
    }

    /** Vanilla's position pick, to be taken modulo the total weight, as the shader computes it. */
    public static int positionPick(int x, int y, int z) {
        int h = (x * 3129871) ^ (z * 116129781) ^ y;
        h = h * h * 42317861 + h * 11;
        return Math.abs(h >> 16);
    }

    /**
     * The orientation that applies {@code second} first and then {@code first}:
     * {@code orient(compose(first, second), u, v)} is
     * {@code orient(first, orient(second, u, v))}. A face that carries two turns - a
     * variant's and a connected texture's - carries their composition.
     */
    public static int compose(int first, int second) {
        boolean swapFirst = (first & SWAP) != 0;
        boolean swap = swapFirst != ((second & SWAP) != 0);
        int flipU = swapFirst ? (first & FLIP_U) ^ ((second & FLIP_V) >> 1)
                : (first & FLIP_U) ^ (second & FLIP_U);
        int flipV = swapFirst ? (first & FLIP_V) ^ ((second & FLIP_U) << 1)
                : (first & FLIP_V) ^ (second & FLIP_V);
        return (swap ? SWAP : 0) | flipU | flipV;
    }

    /** Applies an orientation to a sprite-local UV, writing the result into {@code out}. */
    public static void orient(int orientation, float u, float v, float[] out) {
        float a = (orientation & SWAP) != 0 ? v : u;
        float b = (orientation & SWAP) != 0 ? u : v;
        out[0] = (orientation & FLIP_U) != 0 ? 1.0f - a : a;
        out[1] = (orientation & FLIP_V) != 0 ? 1.0f - b : b;
    }
}

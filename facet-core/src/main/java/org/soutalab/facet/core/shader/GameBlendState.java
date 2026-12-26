package org.soutalab.facet.core.shader;

/**
 * The blend state the game had set when it submitted a draw, packed into one {@code int}.
 *
 * <p>OpenGL shader pack engines let this state flow through: a pack program that declares no
 * {@code blend.*} rule draws with whatever function the game chose for that draw. A Vulkan
 * pipeline bakes the function, so the draw has to carry it. The packed form keeps the capture
 * free of allocation and gives the pipeline lookup a primitive key.
 *
 * <p>States that draw the same picture pack to the same value: disabled blending drops its
 * factors, and {@code ONE, ZERO} under {@code ADD} is packed as disabled.
 */
public final class GameBlendState {

    /** No state captured, or one a pack pipeline cannot express: the program's own default stands. */
    public static final int UNKNOWN = 0;

    private static final int CAPTURED = 1 << 31;
    private static final int ENABLED = 1;
    private static final int FACTOR_BITS = 5;
    private static final int FACTOR_MASK = (1 << FACTOR_BITS) - 1;
    private static final int SRC_RGB_SHIFT = 1;
    private static final int DST_RGB_SHIFT = SRC_RGB_SHIFT + FACTOR_BITS;
    private static final int SRC_ALPHA_SHIFT = DST_RGB_SHIFT + FACTOR_BITS;
    private static final int DST_ALPHA_SHIFT = SRC_ALPHA_SHIFT + FACTOR_BITS;
    private static final int OP_RGB_SHIFT = DST_ALPHA_SHIFT + FACTOR_BITS;
    private static final int OP_ALPHA_SHIFT = OP_RGB_SHIFT + 3;
    private static final int OP_MASK = 0x7;
    private static final int WRITE_MASK_SHIFT = OP_ALPHA_SHIFT + 3;

    private static final BlendFactor[] FACTORS = BlendFactor.values();
    private static final BlendOp[] OPS = BlendOp.values();

    private GameBlendState() {
    }

    /**
     * Packs GL blend state. The factors and equations are GL constants; {@code colorWriteMask} is
     * the RGBA bit set of {@link AttachmentBlendSpec}.
     */
    public static int pack(boolean enabled, int srcRgb, int dstRgb, int srcAlpha, int dstAlpha,
                           int equationRgb, int equationAlpha, int colorWriteMask) {
        int key = CAPTURED | (colorWriteMask & AttachmentBlendSpec.WRITE_RGBA) << WRITE_MASK_SHIFT;
        if (!enabled) {
            return key;
        }
        int src = factorOf(srcRgb);
        int dst = factorOf(dstRgb);
        int srcA = factorOf(srcAlpha);
        int dstA = factorOf(dstAlpha);
        int op = opOf(equationRgb);
        int opA = opOf(equationAlpha);
        if ((src | dst | srcA | dstA | op | opA) < 0) {
            return UNKNOWN;
        }
        int one = BlendFactor.ONE.ordinal();
        int zero = BlendFactor.ZERO.ordinal();
        int add = BlendOp.ADD.ordinal();
        if (src == one && dst == zero && srcA == one && dstA == zero && op == add && opA == add) {
            return key;
        }
        return key | ENABLED | src << SRC_RGB_SHIFT | dst << DST_RGB_SHIFT
                | srcA << SRC_ALPHA_SHIFT | dstA << DST_ALPHA_SHIFT
                | op << OP_RGB_SHIFT | opA << OP_ALPHA_SHIFT;
    }

    /** Whether the game had blending on; false when no state was captured. */
    public static boolean blends(int key) {
        return (key & ENABLED) != 0;
    }

    /** The colour channels the draw may write. */
    public static int colorWriteMask(int key) {
        return key >>> WRITE_MASK_SHIFT & AttachmentBlendSpec.WRITE_RGBA;
    }

    /** The attachment state a captured key describes. */
    public static AttachmentBlendSpec toAttachmentBlendSpec(int key) {
        if (key == UNKNOWN) {
            throw new IllegalArgumentException("an unknown blend state has no attachment form");
        }
        if ((key & CAPTURED) == 0) {
            throw new IllegalArgumentException("blend state key 0x" + Integer.toHexString(key)
                    + " carries no captured state; only pack() keys and UNKNOWN are valid");
        }
        if ((key & ENABLED) == 0) {
            int stray = key & (1 << WRITE_MASK_SHIFT) - 2;
            if (stray != 0) {
                throw new IllegalArgumentException("disabled blend state key 0x"
                        + Integer.toHexString(key) + " carries factor/equation bits 0x"
                        + Integer.toHexString(stray) + " that pack() drops");
            }
            return new AttachmentBlendSpec(false,
                    BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD,
                    BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD,
                    colorWriteMask(key));
        }
        BlendFactor srcColor = factorAt(key, SRC_RGB_SHIFT, "srcColorFactor");
        BlendFactor dstColor = factorAt(key, DST_RGB_SHIFT, "dstColorFactor");
        BlendOp colorOp = opAt(key, OP_RGB_SHIFT, "colorOp");
        BlendFactor srcAlpha = factorAt(key, SRC_ALPHA_SHIFT, "srcAlphaFactor");
        BlendFactor dstAlpha = factorAt(key, DST_ALPHA_SHIFT, "dstAlphaFactor");
        BlendOp alphaOp = opAt(key, OP_ALPHA_SHIFT, "alphaOp");
        if (srcColor == BlendFactor.ONE && dstColor == BlendFactor.ZERO
                && srcAlpha == BlendFactor.ONE && dstAlpha == BlendFactor.ZERO
                && colorOp == BlendOp.ADD && alphaOp == BlendOp.ADD) {
            throw new IllegalArgumentException("blend state key 0x" + Integer.toHexString(key)
                    + " is the enabled ONE/ZERO/ADD form pack() canonicalises to disabled");
        }
        return new AttachmentBlendSpec(true, srcColor, dstColor, colorOp,
                srcAlpha, dstAlpha, alphaOp, colorWriteMask(key));
    }

    private static BlendFactor factorAt(int key, int shift, String field) {
        int ordinal = key >>> shift & FACTOR_MASK;
        if (ordinal >= FACTORS.length) {
            throw new IllegalArgumentException("blend state key 0x" + Integer.toHexString(key)
                    + " names " + field + " ordinal " + ordinal
                    + " but only " + FACTORS.length + " blend factors exist");
        }
        return FACTORS[ordinal];
    }

    private static BlendOp opAt(int key, int shift, String field) {
        int ordinal = key >>> shift & OP_MASK;
        if (ordinal >= OPS.length) {
            throw new IllegalArgumentException("blend state key 0x" + Integer.toHexString(key)
                    + " names " + field + " ordinal " + ordinal
                    + " but only " + OPS.length + " blend equations exist");
        }
        return OPS[ordinal];
    }

    /** The factor's ordinal, or -1 for the constant-colour and dual-source ones pack pipelines do not set up. */
    private static int factorOf(int gl) {
        return switch (gl) {
            case 0 -> BlendFactor.ZERO.ordinal();
            case 1 -> BlendFactor.ONE.ordinal();
            case 0x300 -> BlendFactor.SRC_COLOR.ordinal();
            case 0x301 -> BlendFactor.ONE_MINUS_SRC_COLOR.ordinal();
            case 0x302 -> BlendFactor.SRC_ALPHA.ordinal();
            case 0x303 -> BlendFactor.ONE_MINUS_SRC_ALPHA.ordinal();
            case 0x304 -> BlendFactor.DST_ALPHA.ordinal();
            case 0x305 -> BlendFactor.ONE_MINUS_DST_ALPHA.ordinal();
            case 0x306 -> BlendFactor.DST_COLOR.ordinal();
            case 0x307 -> BlendFactor.ONE_MINUS_DST_COLOR.ordinal();
            case 0x308 -> BlendFactor.SRC_ALPHA_SATURATE.ordinal();
            default -> -1;
        };
    }

    private static int opOf(int gl) {
        return switch (gl) {
            case 0x8006 -> BlendOp.ADD.ordinal();
            case 0x8007 -> BlendOp.MIN.ordinal();
            case 0x8008 -> BlendOp.MAX.ordinal();
            case 0x800A -> BlendOp.SUBTRACT.ordinal();
            case 0x800B -> BlendOp.REVERSE_SUBTRACT.ordinal();
            default -> -1;
        };
    }
}

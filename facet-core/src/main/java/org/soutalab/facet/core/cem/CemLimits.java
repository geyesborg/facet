package org.soutalab.facet.core.cem;

/**
 * Load-time boundedness limits for CEM {@code .jem}/{@code .jpm} definitions and G5 expressions.
 * Exceeding any limit rejects the entire {@code .jem} at load time.
 */
public final class CemLimits {

    public static final int MAX_JSON_LENGTH = 4 * 1024 * 1024;
    public static final int MAX_JSON_DEPTH = 64;
    public static final int MAX_EXPR_NODES = 512;
    /**
     * Token cap for one expression, enforced while tokenizing so a multi-million-token
     * expression is refused before the node cap could reject it during parsing. A generous
     * multiple of the node cap: parenthesis wrapping and unary chains are depth-charged, so
     * no expression inside the node/depth caps comes near this many tokens.
     */
    public static final int MAX_EXPR_TOKENS = 128 * MAX_EXPR_NODES;
    public static final int MAX_EXPR_DEPTH = 64;
    public static final int MAX_ANIMATIONS_PER_PART = 512;
    public static final int MAX_TOTAL_ANIMATIONS = 4096;
    public static final int MAX_MODELS = 256;
    public static final int MAX_PART_NODES = 1024;
    public static final int MAX_BOXES_PER_PART = 512;
    public static final int MAX_TOTAL_BOXES = 4096;
    /** Sprites are boxes' flat cousins and take the same caps, per part and per model file. */
    public static final int MAX_SPRITES_PER_PART = MAX_BOXES_PER_PART;
    public static final int MAX_TOTAL_SPRITES = MAX_TOTAL_BOXES;
    public static final int MAX_SMOOTH_ENTRIES = 256;
    public static final int MAX_JPM_DEPTH = 16;

    private CemLimits() {}
}

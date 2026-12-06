package org.soutalab.facet.core.cem;

/**
 * Load-time boundedness limits for CEM {@code .jem}/{@code .jpm} definitions and G5 expressions.
 * Exceeding any limit rejects the entire {@code .jem} at load time.
 */
public final class CemLimits {

    public static final int MAX_JSON_LENGTH = 4 * 1024 * 1024;
    public static final int MAX_JSON_DEPTH = 64;
    public static final int MAX_EXPR_NODES = 512;
    public static final int MAX_EXPR_DEPTH = 64;
    public static final int MAX_ANIMATIONS_PER_PART = 512;
    public static final int MAX_TOTAL_ANIMATIONS = 4096;
    public static final int MAX_MODELS = 256;
    public static final int MAX_PART_NODES = 1024;
    public static final int MAX_BOXES_PER_PART = 512;
    public static final int MAX_TOTAL_BOXES = 4096;
    public static final int MAX_SMOOTH_ENTRIES = 256;
    public static final int MAX_JPM_DEPTH = 16;

    private CemLimits() {}
}

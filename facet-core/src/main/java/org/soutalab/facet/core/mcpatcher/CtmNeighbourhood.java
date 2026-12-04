package org.soutalab.facet.core.mcpatcher;

/**
 * The 8-neighbour connection judgement for {@code method=ctm} (47 tiles),
 * plus the smaller face-plane masks the other connecting methods use.
 *
 * <p>The mask is taken in the plane of the face being drawn, clockwise
 * from the top: {@code N, NE, E, SE, S, SW, W, NW} in bits 0..7, where
 * "top" is the face's local up direction. A diagonal neighbour only
 * changes the picture when both of its adjacent edge neighbours also
 * connect, so the mask is first <em>reduced</em> by clearing such
 * unsupported corners — the 256 raw masks collapse to exactly 47
 * reduced masks. The tile index is the rank of the reduced mask among
 * all reduced masks in ascending order: tile 0 is the isolated face,
 * tile 46 the fully surrounded one. This numbering is the seat's
 * contract (the "blob" convention); the mesher consumes tiles strictly
 * by index into the rule's expanded {@code tiles=} list, so a pack
 * whose sheet order differs is expressed through its own list order,
 * not through this table.</p>
 */
public final class CtmNeighbourhood {

    public static final int N = 1 << 0;
    public static final int NE = 1 << 1;
    public static final int E = 1 << 2;
    public static final int SE = 1 << 3;
    public static final int S = 1 << 4;
    public static final int SW = 1 << 5;
    public static final int W = 1 << 6;
    public static final int NW = 1 << 7;

    /** Reduced-mask → tile index (0..46), built once from the reduction rule. */
    private static final int[] TILE_INDEX = buildTileIndex();

    private CtmNeighbourhood() {
    }

    /** Clears a corner bit unless both edge neighbours adjacent to it are set. */
    public static int reduce(int mask) {
        int m = mask & 0xFF;
        if ((m & NE) != 0 && (m & (N | E)) != (N | E)) {
            m &= ~NE;
        }
        if ((m & SE) != 0 && (m & (S | E)) != (S | E)) {
            m &= ~SE;
        }
        if ((m & SW) != 0 && (m & (S | W)) != (S | W)) {
            m &= ~SW;
        }
        if ((m & NW) != 0 && (m & (N | W)) != (N | W)) {
            m &= ~NW;
        }
        return m;
    }

    /** Tile index 0..46 for {@code method=ctm} from a raw 8-neighbour mask. */
    public static int tileIndex47(int mask) {
        return TILE_INDEX[reduce(mask)];
    }

    /** Number of distinct reduced masks; the contract says 47. */
    public static int distinctTiles() {
        int n = 0;
        for (int v : TILE_INDEX) {
            if (v >= n) {
                n = v + 1;
            }
        }
        return n;
    }

    private static int[] buildTileIndex() {
        boolean[] seen = new boolean[256];
        for (int mask = 0; mask < 256; mask++) {
            seen[reduce(mask)] = true;
        }
        int[] index = new int[256];
        java.util.Arrays.fill(index, -1);
        int next = 0;
        for (int reduced = 0; reduced < 256; reduced++) {
            if (seen[reduced]) {
                index[reduced] = next++;
            }
        }
        if (next != 47) {
            throw new ExceptionInInitializerError(
                    "CTM reduction yields " + next + " tiles, the grammar says 47");
        }
        // Raw (non-reduced) masks share the index of their reduction.
        int[] byRaw = new int[256];
        for (int mask = 0; mask < 256; mask++) {
            byRaw[mask] = index[reduce(mask)];
        }
        return byRaw;
    }
}

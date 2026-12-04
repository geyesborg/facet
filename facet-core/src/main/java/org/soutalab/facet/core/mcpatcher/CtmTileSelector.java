package org.soutalab.facet.core.mcpatcher;

/**
 * Chooses the tile slot of one face for a scanned CTM rule, per method.
 *
 * <p>Everything here is a pure function of the face-plane neighbourhood
 * and the block position — the mesher supplies both, this class owns
 * the method arithmetic. Slot conventions for the small methods are
 * this seat's contract, in the same index-into-{@code tiles=} spirit
 * as {@link CtmNeighbourhood}:</p>
 *
 * <ul>
 *   <li>{@code horizontal}: slot = (left?1:0) | (right?2:0), from the
 *       face-plane W/E bits</li>
 *   <li>{@code vertical}: slot = (up?1:0) | (down?2:0), from N/S bits</li>
 *   <li>{@code horizontal+vertical} / {@code vertical+horizontal}
 *       (7 tiles): slot 0 = no connection; a non-zero primary-axis mask
 *       gives slots 1..3 by its {@code (a?1:0)|(b?2:0)} value; a zero
 *       primary falls to the secondary axis at slots 4..6
 *       ({@code 3 + value})</li>
 *   <li>{@code top}: slot 0 when the block above connects, else no tile</li>
 *   <li>{@code fixed}: slot 0</li>
 *   <li>{@code random}: the grammar core's deterministic
 *       {@link CtmRule#randomSlot}</li>
 *   <li>{@code repeat}: slot from the face-plane pattern coordinates,
 *       {@code (u mod width) + width * (v mod height)}</li>
 * </ul>
 *
 * <p>{@code ctm_compact} and the {@code overlay*} methods return
 * {@link #NO_TILE} here: compact's 5-tile composition and the overlay
 * dual-draw path are separate seats (inventory MP-2 remainder), and
 * faking them in this selector would draw the wrong picture.</p>
 */
public final class CtmTileSelector {

    public static final int NO_TILE = -1;

    private CtmTileSelector() {
    }

    /**
     * @param scanned  the rule being applied
     * @param mask     face-plane neighbour mask ({@link CtmNeighbourhood})
     * @param x        block position (random / repeat determinism)
     * @param y        block position
     * @param z        block position
     * @param face     face ordinal, feeds the random pick
     * @param seed     per-rule seed for {@code method=random}
     * @param patternU face-plane pattern coordinate for {@code repeat}
     * @param patternV face-plane pattern coordinate for {@code repeat}
     * @return slot into {@code scanned.tiles()}, or {@link #NO_TILE}
     */
    public static int select(ScannedCtmRule scanned, int mask, int x, int y, int z,
                             int face, long seed, int patternU, int patternV) {
        CtmRule rule = scanned.rule();
        return switch (rule.method()) {
            case CTM -> CtmNeighbourhood.tileIndex47(mask);
            case HORIZONTAL -> horizontalSlot(mask);
            case VERTICAL -> verticalSlot(mask);
            case HORIZONTAL_VERTICAL -> hvSlot(mask);
            case TOP -> (mask & CtmNeighbourhood.N) != 0 ? 0 : NO_TILE;
            case ALL, SIDES, FIXED -> 0;
            case RANDOM -> {
                int slot = rule.randomSlot(x, y, z, face, seed);
                yield slot == TileRange.SKIP ? NO_TILE : indexOfTile(rule, slot);
            }
            case REPEAT -> {
                int w = scanned.repeatWidth();
                int h = scanned.repeatHeight();
                yield Math.floorMod(patternU, w) + w * Math.floorMod(patternV, h);
            }
            case CTM_COMPACT, OVERLAY, OVERLAY_CTM, UNKNOWN -> NO_TILE;
        };
    }

    static int horizontalSlot(int mask) {
        return ((mask & CtmNeighbourhood.W) != 0 ? 1 : 0)
                | ((mask & CtmNeighbourhood.E) != 0 ? 2 : 0);
    }

    static int verticalSlot(int mask) {
        return ((mask & CtmNeighbourhood.N) != 0 ? 1 : 0)
                | ((mask & CtmNeighbourhood.S) != 0 ? 2 : 0);
    }

    private static int hvSlot(int mask) {
        // 7 slots: 0 = no connection, 1..3 = horizontal states (mask
        // values 1..3), 4..6 = vertical states (mask values 1..3). The
        // grammar core folds both spellings into HORIZONTAL_VERTICAL,
        // so horizontal is the primary axis here.
        int primary = horizontalSlot(mask);
        if (primary != 0) {
            return primary;
        }
        int secondary = verticalSlot(mask);
        return secondary == 0 ? 0 : 3 + secondary;
    }

    /** randomSlot returns a tile value; the slot is its position in the expanded list. */
    private static int indexOfTile(CtmRule rule, int tileValue) {
        for (int i = 0; i < rule.tiles().size(); i++) {
            if (rule.tiles().get(i) == tileValue) {
                return i;
            }
        }
        return NO_TILE;
    }
}

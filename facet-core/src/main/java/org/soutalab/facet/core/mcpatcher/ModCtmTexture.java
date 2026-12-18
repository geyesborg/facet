package org.soutalab.facet.core.mcpatcher;

import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/**
 * One texture that the CTM mod ({@code team.chisel.ctm}) draws through its
 * {@code "ctm"} section of a {@code .png.mcmeta} file, in the subset Facet
 * draws itself on the static terrain route instead of capturing the block's
 * quads cell by cell on the main thread.
 *
 * <p>The supported subset is the part of the CTM mod whose output is a pure
 * function of the block position and the block states around it, with no
 * per-texture options beyond the grid size:</p>
 * <ul>
 *   <li>{@code ctm} - joined textures from the base sprite plus one sheet
 *       twice its size; drawn as a {@link CtmRule.Method#CTM_COMPACT} rule
 *       that joins equal block states and does not join through a covered
 *       face (the mod's default obscured-face check);</li>
 *   <li>{@code pattern} (or {@code v}) - a fixed grid tiled across the world;</li>
 *   <li>{@code random} (or {@code r}) - a grid cell chosen per block face;</li>
 *   <li>{@code ar} - Chisel's alternating random: one quarter of a 2x2
 *       texture chosen per block;</li>
 *   <li>{@code normal} (or no type) - the plain sprite.</li>
 * </ul>
 * A render {@code layer} is a property of the block, not the tile, and is
 * judged where the block is (a block takes the static route only when it
 * renders in that one layer). Anything else (glow, {@code connect_to},
 * offsets, other types, animated grids) is unsupported and keeps the block on
 * the dynamic route, which asks the CTM mod for its quads.
 *
 * <p>The tile pickers reproduce CTM 1.0.2.31's {@code TextureContextGrid}
 * classes exactly, so Facet draws the same tile the mod would.</p>
 *
 * @param type   the supported texture type
 * @param sprite the original sprite name ({@code namespace:path}), as the block model names it
 * @param width  grid columns ({@code pattern}/{@code random}), else 1
 * @param height grid rows ({@code pattern}/{@code random}), else 1
 * @param tiles  grid tiles in row-major order ({@code pattern}/{@code random}); for {@code ctm},
 *               the five compact sources: base, joined, vertical, horizontal, inner corner
 */
public record ModCtmTexture(Type type, String sprite, int width, int height, List<TileRef> tiles) {

    public enum Type { PLAIN, CTM, PATTERN, RANDOM, ALTERNATE }

    public ModCtmTexture {
        tiles = List.copyOf(tiles);
    }

    /**
     * The supported type of one {@code "ctm"} metadata section, or {@code null}
     * when the section uses anything Facet does not draw itself.
     *
     * @param type      the section's {@code type}, or {@code null} when absent
     * @param textures  how many extra textures the section lists
     * @param extraKeys the keys of the section's {@code extra} object
     * @param animated  whether the sprite is animated
     */
    public static Type supportedType(String type, int textures, Set<String> extraKeys, boolean animated) {
        String name = type == null ? "normal" : type.toLowerCase(Locale.ROOT);
        return switch (name) {
            case "normal" -> extraKeys.isEmpty() && textures == 0 ? Type.PLAIN : null;
            case "ctm" -> extraKeys.isEmpty() && textures == 1 && !animated ? Type.CTM : null;
            case "pattern", "v", "random", "r" -> textures == 0 && !animated
                    && Set.of("size", "width", "height").containsAll(extraKeys)
                    ? (name.equals("pattern") || name.equals("v") ? Type.PATTERN : Type.RANDOM) : null;
            case "ar" -> textures == 0 && !animated && extraKeys.isEmpty() ? Type.ALTERNATE : null;
            default -> null;
        };
    }

    /** The tile index for one face of the block at {@code (x, y, z)}; {@code -1} for types without a grid. */
    public int gridTile(int face, int x, int y, int z, long positionRandom) {
        return switch (type) {
            case PATTERN -> patternTile(face, x, y, z, width, height);
            case RANDOM -> randomTile(positionRandom, face, width, height);
            case ALTERNATE -> alternateTile(positionRandom, x, y, z);
            default -> -1;
        };
    }

    /**
     * CTM's {@code TextureContextGrid.Patterned}: the grid cell of one face,
     * {@code row * width + column}. {@code face} is the {@code EnumFacing}
     * ordinal (down, up, north, south, west, east).
     */
    public static int patternTile(int face, int x, int y, int z, int width, int height) {
        int column;
        int row;
        if (face == 0 || face == 1) {
            column = x % width;
            row = ((face == 1 ? 1 : -1) * z + 1) % height;
        } else if (face == 2 || face == 3) {
            column = x % width;
            row = -y % height;
        } else {
            column = (z + 1) % width;
            row = -y % height;
        }
        if (face == 2 || face == 5) {
            column = (width - column - 1) % width;
        }
        if (column < 0) {
            column += width;
        }
        if (row < 0) {
            row += height;
        }
        return row * width + column;
    }

    /**
     * CTM's {@code TextureContextGrid.Random}: the grid cell of one face,
     * {@code row * width + column}, from Minecraft's position random of the
     * block ({@code MathHelper.getPositionRandom}).
     */
    public static int randomTile(long positionRandom, int face, int width, int height) {
        Random random = new Random(positionRandom + face);
        random.nextBoolean();
        int column = random.nextInt(width);
        int row = random.nextInt(height);
        return row * width + column;
    }

    /**
     * Chisel's {@code BlockRenderContextAlterR}: the quarter of a 2x2 texture one
     * block shows on every face, {@code row * 2 + column}. The row is random per
     * block ({@code MathHelper.getPositionRandom}); the column alternates with the
     * parity of x, y and z, so neighbours never repeat a quarter along an axis.
     */
    public static int alternateTile(long positionRandom, int x, int y, int z) {
        Random random = new Random(positionRandom);
        random.nextBoolean();
        int row = random.nextInt(2);
        boolean even = true;
        if (x % 2 == 0) {
            even = !even;
        }
        if (y % 2 == 0) {
            even = !even;
        }
        if (z % 2 == 0) {
            even = !even;
        }
        return row * 2 + (even ? 0 : 1);
    }

    /**
     * The rule that carries this texture's stitched tiles. For {@code ctm} it is
     * the rule Facet's CTM engine draws the texture with: compact joined tiles
     * that join equal block states and stop at a covered face. For a grid it
     * only names the sprite and its tiles; the cell comes from {@link #gridTile}.
     *
     * @param stitched for {@code ctm}, the 47 composed tiles (see
     *                 {@link CtmNeighbourhood#compactTile}); for a grid, {@link #tiles()}
     */
    public ScannedCtmRule rule(List<TileRef> stitched) {
        return rule(stitched, false);
    }

    /**
     * {@link #rule(List)} under the CTM mod's {@code connectInsideCTM} setting: when it is on,
     * a {@code ctm} texture also joins across a covered face (CTMLogic skips its obscured-face
     * check), so the rule has no inner seams. A grid ignores the setting.
     */
    public ScannedCtmRule rule(List<TileRef> stitched, boolean connectInside) {
        if (type == Type.PLAIN) {
            throw new IllegalStateException("A plain texture has no tiles.");
        }
        boolean joined = type == Type.CTM;
        var rule = new CtmRule(joined ? CtmRule.Method.CTM_COMPACT : CtmRule.Method.REPEAT,
                joined ? List.of(0, 1, 2, 3, 4) : List.of(), joined ? CtmRule.Connect.STATE : CtmRule.Connect.NONE,
                List.of(), List.of(sprite), List.of(), List.of(), List.of(),
                Integer.MIN_VALUE, Integer.MAX_VALUE, TileRange.weights(List.of(), stitched.size()),
                "ctm-mod:" + sprite, joined && !connectInside, 1, false);
        return new ScannedCtmRule(rule, stitched, joined ? 0 : width, joined ? 0 : height, List.of(),
                sprite + ".png.mcmeta");
    }
}

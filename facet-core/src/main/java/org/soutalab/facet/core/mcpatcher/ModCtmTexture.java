package org.soutalab.facet.core.mcpatcher;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * One texture that the CTM mod ({@code team.chisel.ctm}) draws through its
 * {@code "ctm"} section of a {@code .png.mcmeta} file, in the subset Facet
 * draws itself on the static terrain route instead of capturing the block's
 * quads cell by cell on the main thread.
 *
 * <p>The supported subset is the part of the CTM mod whose output is a pure
 * function of the block position and the block states around it:</p>
 * <ul>
 *   <li>{@code ctm} - joined textures from the base sprite plus one sheet
 *       twice its size; drawn as a {@link CtmRule.Method#CTM_COMPACT} rule
 *       that joins equal block states and does not join through a covered
 *       face (the mod's default obscured-face check);</li>
 *   <li>{@code pattern} (or {@code v}) - a fixed grid tiled across the world;</li>
 *   <li>{@code random} (or {@code r}) - a grid cell chosen per block face;</li>
 *   <li>{@code ar} - Chisel's alternating random: one quarter of a 2x2
 *       texture chosen per block;</li>
 *   <li>{@code ctmh} (or {@code ctm_horizontal}) and Chisel's {@code sctm} -
 *       one quarter of a 2x2 texture chosen from the face's neighbours, drawn
 *       as a 47-slot {@link CtmRule.Method#CTM_COMPACT} rule whose slots name
 *       the quarters; {@code sctm} always joins through a covered face;</li>
 *   <li>{@code normal} (or no type) - the plain sprite.</li>
 * </ul>
 * A joined texture also takes the mod's join options ({@link Joins}):
 * {@code ignore_states}, {@code connect_inside} and {@code connect_to}. A
 * render {@code layer} and a {@code light} level are properties of the block's
 * quads, not of the tile, and are judged where the block is. Anything else
 * ({@code use_actual_state}, offsets, other types, animated grids) is
 * unsupported and keeps the block on the dynamic route, which asks the CTM mod
 * for its quads.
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
 * @param joins  how a {@code ctm} texture joins its neighbours; {@link Joins#DEFAULT} otherwise
 */
public record ModCtmTexture(Type type, String sprite, int width, int height, List<TileRef> tiles, Joins joins) {

    /**
     * {@code HORIZONTAL} is the mod's {@code ctmh} ({@code ctm_horizontal}) and {@code SIMPLE} is
     * Chisel's {@code sctm}: both draw one quarter of a 2x2 sheet, chosen from the face's
     * neighbours.
     */
    public enum Type { PLAIN, CTM, PATTERN, RANDOM, ALTERNATE, HORIZONTAL, SIMPLE }

    /** The {@code extra} keys the CTM mod reads for every texture type, which Facet carries too. */
    private static final Set<String> ANY_TYPE_KEYS = Set.of("light");

    /** The {@code extra} keys of a {@code ctm} texture: its light and its join options. */
    private static final Set<String> JOINED_KEYS = Set.of("light", "ignore_states", "connect_inside", "connect_to",
            "use_actual_state");

    /** The {@code extra} keys of a {@code pattern} or {@code random} texture: its light and grid size. */
    private static final Set<String> GRID_KEYS = Set.of("light", "size", "width", "height");

    public ModCtmTexture {
        tiles = List.copyOf(tiles);
        joins = joins == null ? Joins.DEFAULT : joins;
    }

    public ModCtmTexture(Type type, String sprite, int width, int height, List<TileRef> tiles) {
        this(type, sprite, width, height, tiles, Joins.DEFAULT);
    }

    /**
     * How a {@code ctm} texture joins, as CTM 1.0.2.31's {@code TextureCTM} reads its
     * {@code extra} object and {@code CTMLogic} applies it.
     *
     * @param ignoreStates  {@code ignore_states}: join any state of the same block, not only an
     *                      equal state ({@code StateComparisonCallback.DEFAULT})
     * @param connectInside {@code connect_inside}: whether the texture joins across a covered
     *                      face; {@code null} follows the mod's {@code connectInsideCTM} setting
     * @param connectTo     {@code connect_to}: when not empty, the blocks it joins to instead of
     *                      the state comparison (the mod tests only the neighbour against them)
     */
    public record Joins(boolean ignoreStates, Boolean connectInside, List<ConnectTo> connectTo) {
        public static final Joins DEFAULT = new Joins(false, null, List.of());

        public Joins {
            connectTo = List.copyOf(connectTo);
        }

        /** Whether the texture joins across a covered face under the mod's {@code connectInsideCTM}. */
        public boolean connectsInside(boolean setting) {
            return connectInside == null ? setting : connectInside;
        }
    }

    /**
     * One {@code connect_to} entry: a block, and optionally the values each named property may
     * take ({@code "predicate": {"variation": ["0", "1"]}}); a neighbour matches when it is that
     * block and every listed property has one of the listed values.
     */
    public record ConnectTo(String block, Map<String, Set<String>> properties) {
        public ConnectTo {
            properties = Map.copyOf(properties);
        }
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
            case "normal" -> ANY_TYPE_KEYS.containsAll(extraKeys) && textures == 0 ? Type.PLAIN : null;
            case "ctm" -> JOINED_KEYS.containsAll(extraKeys) && textures == 1 && !animated ? Type.CTM : null;
            case "ctmh", "ctm_horizontal" -> JOINED_KEYS.containsAll(extraKeys) && textures == 0 && !animated
                    ? Type.HORIZONTAL : null;
            case "sctm" -> JOINED_KEYS.containsAll(extraKeys) && textures == 0 && !animated ? Type.SIMPLE : null;
            case "pattern", "v", "random", "r" -> textures == 0 && !animated && GRID_KEYS.containsAll(extraKeys)
                    ? (name.equals("pattern") || name.equals("v") ? Type.PATTERN : Type.RANDOM) : null;
            case "ar" -> textures == 0 && !animated && ANY_TYPE_KEYS.containsAll(extraKeys) ? Type.ALTERNATE : null;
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

    /** Whether the texture joins its neighbours: {@code ctm}, {@code ctmh} and {@code sctm}. */
    public boolean isJoined() {
        return type == Type.CTM || type == Type.HORIZONTAL || type == Type.SIMPLE;
    }

    /**
     * The tile of each of the 47 neighbour slots ({@link CtmNeighbourhood}) for a quartered
     * texture: the quarter of {@link #tiles} (top left, top right, bottom left, bottom right) the
     * mod draws for that slot's neighbours.
     */
    public List<TileRef> slotTiles() {
        if (type != Type.HORIZONTAL && type != Type.SIMPLE) {
            throw new IllegalStateException("Only a ctmh or sctm texture is drawn by quarters.");
        }
        var slots = new java.util.ArrayList<TileRef>(CtmNeighbourhood.distinctTiles());
        for (int slot = 0; slot < CtmNeighbourhood.distinctTiles(); slot++) {
            slots.add(tiles.get(quarter(type, CtmNeighbourhood.slotMask(slot))));
        }
        return List.copyOf(slots);
    }

    /**
     * The quarter (0 top left, 1 top right, 2 bottom left, 3 bottom right) a quartered texture
     * draws for a face's neighbour mask: CTM 1.0.2.31's {@code TextureCTMH.getQuad} reads the left
     * and right neighbours only, and Chisel 1.0.2.45's {@code ChiselTextureSimpleCTM.getQuad} the
     * four sides and, for its last quarter, all eight neighbours.
     */
    static int quarter(Type type, int mask) {
        boolean left = (mask & CtmNeighbourhood.W) != 0;
        boolean right = (mask & CtmNeighbourhood.E) != 0;
        if (type == Type.HORIZONTAL) {
            if (left && right) {
                return 1;
            }
            return left ? 3 : right ? 2 : 0;
        }
        boolean top = (mask & CtmNeighbourhood.N) != 0;
        boolean bottom = (mask & CtmNeighbourhood.S) != 0;
        if (!left && !right && !top && !bottom) {
            return 0;
        }
        if ((mask & 0xFF) == 0xFF) {
            return 3;
        }
        if (left && right && top && bottom) {
            return 0;
        }
        if (left && right) {
            return 1;
        }
        return top && bottom ? 2 : 0;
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
        boolean joined = isJoined();
        var rule = new CtmRule(joined ? CtmRule.Method.CTM_COMPACT : CtmRule.Method.REPEAT,
                joined ? List.of(0, 1, 2, 3, 4) : List.of(), joined ? CtmRule.Connect.STATE : CtmRule.Connect.NONE,
                List.of(), List.of(sprite), List.of(), List.of(), List.of(),
                Integer.MIN_VALUE, Integer.MAX_VALUE, TileRange.weights(List.of(), stitched.size()),
                "ctm-mod:" + sprite, joined && !connectInside, 1, false);
        return new ScannedCtmRule(rule, stitched, joined ? 0 : width, joined ? 0 : height, List.of(),
                sprite + ".png.mcmeta");
    }
}

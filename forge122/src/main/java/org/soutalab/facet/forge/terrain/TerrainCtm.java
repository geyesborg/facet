package org.soutalab.facet.forge.terrain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import it.unimi.dsi.fastutil.ints.Int2ByteOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import net.minecraft.util.math.MathHelper;

import org.soutalab.facet.core.geometry.FaceVariants;
import org.soutalab.facet.core.mcpatcher.CtmResolver;
import org.soutalab.facet.core.mcpatcher.CtmRule;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.ModCtmTexture;
import org.soutalab.facet.core.mcpatcher.ScannedCtmRule;
import org.soutalab.facet.core.mcpatcher.TileRef;

/** Resolves faces against the original section snapshot and one block-atlas numbering. */
final class TerrainCtm {
    /**
     * One replacement tile: its sprite index, its axis cell, and the orientation bits
     * ({@link FaceVariants}) the face's UVs turn by - a pillar's rotation, 0 otherwise.
     */
    record Tile(int texture, int cell, int orientation) {
        Tile(int texture, int cell) {
            this(texture, cell, 0);
        }
    }

    /**
     * A CTM mod texture Facet draws itself, and for {@code ctm} the one-rule resolvers that join
     * it, with and without the covered-face check (a grid picks its cell from the position
     * instead). Its tiles are numbered by {@link #prepareModTiles} when a state that shows it
     * is populated.
     */
    record ModTexture(ModCtmTexture texture, List<TileRef> tiles, CtmResolver joined, CtmResolver joinedInside) {}

    /**
     * The CTM mod's own settings, read on every face because the mod applies a change at once
     * (it reloads the renderers): {@code disableCTM} draws a {@code ctm} texture as its base
     * sprite while pattern, random, ctmh, sctm and pillar textures still apply (only
     * {@code TextureCTM} reads the setting), and {@code connectInsideCTM} joins
     * across covered faces.
     */
    interface ModSettings {
        ModSettings DEFAULT = new ModSettings() {
            @Override
            public boolean disabled() {
                return false;
            }

            @Override
            public boolean connectInside() {
                return false;
            }
        };

        boolean disabled();

        boolean connectInside();
    }

    /** A block state property's value by name ({@code IProperty.getName} of the value), or null when absent. */
    interface StateProperties {
        StateProperties NONE = (state, property) -> null;

        String value(int state, String property);
    }

    private static final String[] FACES = {"down", "up", "north", "south", "west", "east"};
    static String faceName(int dir) {
        return FACES[dir];
    }

    private static final int[] RIGHT = {
            TerrainDirs.EAST, TerrainDirs.EAST, TerrainDirs.WEST,
            TerrainDirs.EAST, TerrainDirs.SOUTH, TerrainDirs.NORTH
    };
    private static final int[] UP = {
            TerrainDirs.SOUTH, TerrainDirs.NORTH, TerrainDirs.UP,
            TerrainDirs.UP, TerrainDirs.UP, TerrainDirs.UP
    };
    private static final int[] HORIZONTAL = {0, 1, 1, 1, 0, -1, -1, -1};
    private static final int[] VERTICAL = {1, 1, 0, -1, -1, -1, 0, 1};

    private final CtmResolver resolver;
    private final CtmResolver overlays;
    private final IntFunction<String> spriteNames;
    private final IntFunction<String> blockNames;
    private final IntUnaryOperator blockMetadata;
    private final IntFunction<?> materials;
    private final Map<TileRef, Tile> tiles;
    /**
     * Emissive sheets by the texture index of the face actually drawn (#2158):
     * the {@code *_e.png} paired with that texture's own file, resolved at atlas
     * bind time. Keyed by the drawn texture - base sprite or CTM tile alike -
     * so a CTM replacement face glows only when the pack ships an emissive
     * sheet for the tile itself, never one borrowed from the replaced base.
     */
    private final Int2ObjectOpenHashMap<Tile> emissive;
    /** CTM mod textures by original sprite index, looked up directly rather than walked as rules. */
    private final Int2ObjectOpenHashMap<ModTexture> mods;
    /**
     * Joined textures a CTM model sets for some of its quads ({@code ctm_overrides}), by
     * {@code base|sheet}. The base sprite may be plain on other blocks, so these are bound per
     * state ({@link #bindStatePair}) rather than per sprite.
     */
    private final Map<String, ModTexture> pairs;
    /** {@link #pairs} bound to (state, original sprite), filled on the client thread at population. */
    private final StateMods stateMods = new StateMods();
    /**
     * Pillar tiles turned by each orientation, cached per base tile so a pillar
     * face returns an immutable value-equal {@link Tile} without allocating one
     * per face. Populated lazily from mesh workers like the other caches here.
     */
    private final ConcurrentHashMap<Tile, AtomicReferenceArray<Tile>> pillarOrientations =
            new ConcurrentHashMap<>();
    /**
     * Tiles of the CTM mod textures, numbered in the sprite index the first time a face draws
     * them: numbering every composed tile up front (about 47 per joined texture) made the index
     * several times larger, and its whole-index searches slower, for tiles no block in view uses.
     */
    private final Function<TileRef, Tile> modTiles;
    private final ModSettings modSettings;
    private final StateProperties properties;
    /** Which neighbour states a {@code connect_to} list matches, per list, filled as faces ask. */
    private final ConcurrentHashMap<ModCtmTexture.Joins, ConcurrentIntByteMap> connectTo =
            new ConcurrentHashMap<>();
    private final boolean packRules;
    final boolean usesBiomes;
    /** Whether any texture Facet draws is a pillar, so the scanner records its masks. */
    final boolean hasPillars;

    TerrainCtm(McPatcherPackIndex rules, IntFunction<String> spriteNames,
               IntFunction<String> blockNames, IntUnaryOperator blockMetadata,
               IntFunction<?> materials, Map<TileRef, Tile> tiles) {
        this(rules, spriteNames, blockNames, blockMetadata, materials, tiles, Map.of(), Map.of(), ref -> null,
                ModSettings.DEFAULT);
    }

    TerrainCtm(McPatcherPackIndex rules, IntFunction<String> spriteNames,
               IntFunction<String> blockNames, IntUnaryOperator blockMetadata,
               IntFunction<?> materials, Map<TileRef, Tile> tiles, Map<Integer, ModTexture> mods,
               Map<String, ModTexture> pairs, Function<TileRef, Tile> modTiles, ModSettings modSettings) {
        this(rules, spriteNames, blockNames, blockMetadata, materials, tiles, mods, pairs, modTiles, modSettings,
                StateProperties.NONE);
    }

    TerrainCtm(McPatcherPackIndex rules, IntFunction<String> spriteNames,
               IntFunction<String> blockNames, IntUnaryOperator blockMetadata,
               IntFunction<?> materials, Map<TileRef, Tile> tiles, Map<Integer, ModTexture> mods,
               Map<String, ModTexture> pairs, Function<TileRef, Tile> modTiles, ModSettings modSettings,
               StateProperties properties) {
        this(rules, spriteNames, blockNames, blockMetadata, materials, tiles, mods, pairs, modTiles,
                modSettings, properties, Map.of());
    }

    TerrainCtm(McPatcherPackIndex rules, IntFunction<String> spriteNames,
               IntFunction<String> blockNames, IntUnaryOperator blockMetadata,
               IntFunction<?> materials, Map<TileRef, Tile> tiles, Map<Integer, ModTexture> mods,
               Map<String, ModTexture> pairs, Function<TileRef, Tile> modTiles, ModSettings modSettings,
               StateProperties properties, Map<Integer, Tile> emissive) {
        // One pass over the pack rules instead of four stream walks
        // (overlay filter, plain filter, packRules, usesBiomes): a big
        // pack carries thousands of rules and this constructor runs on
        // every atlas load. The partition is exact - cutout overlays to
        // the overlay resolver, every non-overlay rule to the plain
        // resolver, a non-cutout overlay to neither, order kept - and
        // McPatcherPackIndex freezes the lists handed to it, so the
        // plain ArrayLists here cannot move the installed resolvers.
        // usesBiomes still reads every rule, overlays included.
        var overlayRules = new ArrayList<ScannedCtmRule>();
        var plainRules = new ArrayList<ScannedCtmRule>();
        boolean anyBiomes = false;
        for (var rule : rules.ctmRules()) {
            if (rule.rule().method().isOverlayVariant()) {
                if (rule.cutoutOverlay()) {
                    overlayRules.add(rule);
                }
            } else {
                plainRules.add(rule);
            }
            if (!anyBiomes && !rule.rule().biomes().isEmpty()) {
                anyBiomes = true;
            }
        }
        overlays = overlayRules.isEmpty() ? null
                : new CtmResolver(new McPatcherPackIndex(overlayRules, List.of(), List.of()));
        this.resolver = new CtmResolver(new McPatcherPackIndex(plainRules,
                List.of(), List.of()));
        this.spriteNames = spriteNames;
        this.blockNames = blockNames;
        this.blockMetadata = blockMetadata;
        this.materials = materials;
        this.tiles = Map.copyOf(tiles);
        this.emissive = primitiveCopy(emissive);
        this.mods = primitiveCopy(mods);
        this.pairs = Map.copyOf(pairs);
        this.modTiles = modTiles;
        this.modSettings = modSettings;
        this.properties = properties;
        this.packRules = !plainRules.isEmpty();
        usesBiomes = anyBiomes;
        boolean anyPillar = false;
        for (var mod : mods.values()) {
            if (mod.texture().type() == ModCtmTexture.Type.PILLAR) {
                anyPillar = true;
                break;
            }
        }
        hasPillars = anyPillar;
    }

    /**
     * The sprite-index tables keyed primitively: {@code replacement} and
     * {@code emissiveFor} probe them per face with sprite indices past the
     * Integer cache, so a boxed copy allocated the key on every probe. The
     * copy keeps {@code Map.copyOf}'s contract - a snapshot the producer
     * cannot move afterwards, null keys and values refused - and is never
     * mutated or handed out after construction.
     */
    private static <V> Int2ObjectOpenHashMap<V> primitiveCopy(Map<Integer, V> source) {
        Int2ObjectOpenHashMap<V> copy = new Int2ObjectOpenHashMap<V>(source.size());
        for (Map.Entry<Integer, V> entry : source.entrySet()) {
            copy.put(Objects.requireNonNull(entry.getKey()).intValue(),
                    Objects.requireNonNull(entry.getValue()));
        }
        return copy;
    }

    /**
     * A pack rule won with a {@code <default>} slot: the face keeps its own
     * texture. Internal to {@link #resolve}; never returned to the mesher.
     * Without it the win read as "no pack rule" and the face fell through
     * to the CTM mod texture the pack rule had just overridden.
     */
    private static final Tile DEFAULT_TILE = new Tile(-1, -1);

    Tile replacement(WorldSectionSnapshot snapshot, BlockFaceData data, int i, int dir, int original) {
        boolean anyMod = !mods.isEmpty() || !pairs.isEmpty();
        Tile tile = packRules || !anyMod ? resolve(resolver, snapshot, data, i, dir, original) : null;
        if (tile == DEFAULT_TILE) {
            return null;
        }
        if (tile != null || !anyMod) {
            return tile;
        }
        // A state captured per cell kept its CTM mod model: the mod already picked its tiles, and
        // a face showing the plain sprite is one of them, not a face for Facet to retile.
        if (data.isDynamicModel(snapshot.stateAt(i))) {
            return null;
        }
        ModTexture mod = stateMods.isEmpty() ? null : stateMods.get(stateKey(snapshot.stateAt(i), original));
        if (mod == null) {
            mod = mods.get(original);
        }
        if (mod == null) {
            return null;
        }
        if (mod.texture().type() == ModCtmTexture.Type.PILLAR) {
            return pillarTile(mod, snapshot, i, dir);
        }
        if ((mod.texture().type() == ModCtmTexture.Type.CTM
                || mod.texture().type() == ModCtmTexture.Type.EDGES
                || mod.texture().type() == ModCtmTexture.Type.EDGES_FULL) && modSettings.disabled()) {
            return null;
        }
        if (mod.texture().type() == ModCtmTexture.Type.EDGES
                || mod.texture().type() == ModCtmTexture.Type.EDGES_FULL) {
            // TextureEdges.transformQuad: a face whose facing neighbour joins
            // it is fully obscured and draws the texture's third sprite whole.
            // TextureEdgesFull picks its centre sheet cell for such a face,
            // which the texture carries as the same obscured tile.
            TileRef obscured = mod.texture().edgesObscuredTile();
            if (obscured != null && edgesObscured(mod, snapshot, data, i, dir)) {
                Tile obscuredTile = tileFor(obscured);
                if (obscuredTile != null) {
                    return obscuredTile;
                }
            }
        }
        if (mod.joined() == null) {
            return gridTile(mod, snapshot, i, dir);
        }
        ModCtmTexture.Joins joins = mod.texture().joins();
        return resolve(joins.connectsInside(modSettings.connectInside()) ? mod.joinedInside() : mod.joined(),
                snapshot, data, i, dir, original, joins);
    }

    /**
     * The centre-vertex UV warp of one face of an {@code eldritch} mod texture
     * (#2114 ruling, part 1): writes the {@code {offsetU, offsetV}} pair the
     * general path's subdivision seat adds to the face centre's sprite-local UV
     * (0.5, 0.5) into {@code out} and returns true, or returns false when the
     * face's sprite carries no eldritch texture (or the state is one the CTM mod
     * draws itself, whose faces {@link #replacement} likewise leaves alone).
     * The seed is the one {@code TextureTypeEldritch.Context} builds - the
     * block's world position wrapped per axis with {@code & 7}, then
     * {@code MathHelper.getPositionRandom} - never the unwrapped
     * {@code getCoordinateRandom} seed {@link #gridTile} uses, which belongs
     * to the grid types. The offset rides this parallel query, not
     * {@link Tile}: a tile carries a sprite and a cell, no floats.
     */
    boolean eldritchWarp(WorldSectionSnapshot snapshot, BlockFaceData data, int i, int dir, int original,
                         float[] out) {
        if (dir < 0 || dir >= TerrainDirs.COUNT) {
            return false;
        }
        if (data.isDynamicModel(snapshot.stateAt(i))) {
            return false;
        }
        ModTexture mod = stateMods.isEmpty() ? null : stateMods.get(stateKey(snapshot.stateAt(i), original));
        if (mod == null) {
            mod = mods.get(original);
        }
        if (mod == null || mod.texture().type() != ModCtmTexture.Type.ELDRITCH) {
            return false;
        }
        int size = WorldSectionSnapshot.SIZE;
        int x = snapshot.sectionX() * 16 + i % size - 1;
        int y = snapshot.sectionY() * 16 + i / (size * size) - 1;
        int z = snapshot.sectionZ() * 16 + i / size % size - 1;
        // MathHelper.getPositionRandom(pos) is getCoordinateRandom(pos.x, pos.y, pos.z):
        // keeping the coordinates avoids allocating a BlockPos on every eldritch face.
        long seed = MathHelper.getCoordinateRandom(x & 7, y & 7, z & 7);
        ModCtmTexture.eldritchCentreOffset(seed, dir, out);
        return true;
    }

    /** The cell a CTM mod {@code pattern} or {@code random} texture draws on one face (ModCtmTexture). */
    private Tile gridTile(ModTexture grid, WorldSectionSnapshot snapshot, int i, int dir) {
        if (dir < 0 || dir >= TerrainDirs.COUNT) {
            return null;
        }
        int size = WorldSectionSnapshot.SIZE;
        int x = snapshot.sectionX() * 16 + i % size - 1;
        int y = snapshot.sectionY() * 16 + i / (size * size) - 1;
        int z = snapshot.sectionZ() * 16 + i / size % size - 1;
        long positionRandom = grid.texture().type() == ModCtmTexture.Type.PATTERN
                ? 0L : MathHelper.getCoordinateRandom(x, y, z);
        int cell = grid.texture().gridTile(dir, x, y, z, positionRandom);
        List<TileRef> cells = grid.texture().tiles();
        return cell < 0 || cell >= cells.size() ? null : tileFor(cells.get(cell));
    }

    /**
     * Whether an {@code edges} face at {@code i} facing {@code dir} is fully
     * obscured in {@code CTMLogicEdges}' sense: the cell the face points into
     * holds a state the texture joins to (its {@code connect_to} list when it
     * has one, else the state comparison, as in {@link #modConnects}).
     */
    private boolean edgesObscured(ModTexture mod, WorldSectionSnapshot snapshot, BlockFaceData data,
                                  int i, int dir) {
        int other = snapshot.stateAt(i + WorldSectionSnapshot.offset(dir));
        return !data.isAir(other) && modConnects(mod.texture().joins(), snapshot.stateAt(i), other);
    }

    /** Whether the sprite {@code original} shows a pillar texture Facet draws itself. */
    boolean isPillarSprite(int original) {
        ModTexture mod = mods.isEmpty() ? null : mods.get(original);
        return mod != null && mod.texture().type() == ModCtmTexture.Type.PILLAR;
    }

    /**
     * The tile a CTM mod {@code ctmv} texture draws on one face, from the connection
     * masks the scanner recorded in the snapshot ({@link ModCtmTexture#pillarFace}).
     * A neighbour's mask counts only where the block's own mask joins it: that is the
     * same-state test {@code ConnectionData} applies, so a neighbour of another state
     * contributes the empty mask the mod would build for it. Null when no mask was
     * recorded for the cell, which leaves the face its base sprite.
     */
    private Tile pillarTile(ModTexture pillar, WorldSectionSnapshot snapshot, int i, int dir) {
        if (dir < 0 || dir >= TerrainDirs.COUNT) {
            return null;
        }
        int mask = snapshot.pillarMaskAt(i);
        if (mask < 0) {
            return null;
        }
        long neighbourMasks = 0;
        for (int facing = 0; facing < TerrainDirs.COUNT; facing++) {
            if ((mask & (1 << facing)) != 0) {
                neighbourMasks |= (long) Math.max(0,
                        snapshot.pillarMaskAt(i + WorldSectionSnapshot.offset(facing))) << (facing * 6);
            }
        }
        ModCtmTexture.PillarFace face = ModCtmTexture.pillarFace(dir, mask, neighbourMasks);
        List<TileRef> tiles = pillar.tiles();
        if (face.tile() < 0 || face.tile() >= tiles.size()) {
            return null;
        }
        Tile tile = tileFor(tiles.get(face.tile()));
        if (tile == null) {
            return null;
        }
        // Quad.rotate turns the UVs by quarter turns: (u, v) to (v, 1 - u), then
        // (1 - u, 1 - v), then (1 - v, u). The orientation bits apply the same turn
        // in the fragment stage (facet_orientUv swaps, then flips).
        int orientation = switch (face.rotation()) {
            case 1 -> FaceVariants.SWAP | FaceVariants.FLIP_V;
            case 2 -> FaceVariants.FLIP_U | FaceVariants.FLIP_V;
            case 3 -> FaceVariants.SWAP | FaceVariants.FLIP_U;
            default -> 0;
        };
        return orientedPillarTile(tile, orientation);
    }

    /** One immutable oriented tile per base tile and rotation, cached instead of allocated per face. */
    private Tile orientedPillarTile(Tile tile, int orientation) {
        if (orientation == 0) {
            return tile;
        }
        int slot = switch (orientation) {
            case FaceVariants.SWAP | FaceVariants.FLIP_V -> 1;
            case FaceVariants.FLIP_U | FaceVariants.FLIP_V -> 2;
            case FaceVariants.SWAP | FaceVariants.FLIP_U -> 3;
            default -> throw new IllegalArgumentException("unknown pillar orientation: " + orientation);
        };
        AtomicReferenceArray<Tile> variants = pillarOrientations.get(tile);
        if (variants == null) {
            variants = pillarOrientations.computeIfAbsent(tile,
                    unused -> new AtomicReferenceArray<>(4));
        }
        Tile oriented = variants.get(slot);
        if (oriented != null) {
            return oriented;
        }
        int texture = tile.texture();
        int cell = tile.cell();
        Tile created = new Tile(texture, cell, orientation);
        return variants.compareAndSet(slot, null, created) ? created : variants.get(slot);
    }

    /**
     * Numbers the tiles of the CTM mod texture drawn over {@code original}, if any. Called on
     * the client thread when a state's face row is populated, before any mesh can draw it, so
     * the sprite index and its GPU tables grow where they always have.
     */
    void prepareModTiles(int original) {
        prepare(mods.isEmpty() ? null : mods.get(original));
    }

    /**
     * Binds the joined texture {@code pair} (see {@link #pairs}) to one state's faces showing
     * {@code original}, and numbers its tiles. Called on the client thread when the state is
     * populated, before any mesh can draw it; false when Facet has no such texture.
     */
    boolean bindStatePair(int state, int original, String pair) {
        ModTexture mod = pairs.get(pair);
        if (mod == null) {
            return false;
        }
        stateMods.put(stateKey(state, original), mod);
        prepare(mod);
        return true;
    }

    /** Binds the pair, if any, that {@code bySprite} gives the sprite {@code original} on one state. */
    void bindStatePairs(int state, int original, Map<String, String> bySprite) {
        String name = original < 0 ? null : spriteNames.apply(original);
        String pair = name == null ? null : bySprite.get(name);
        if (pair != null) {
            bindStatePair(state, original, pair);
        }
    }

    private static long stateKey(int state, int original) {
        return ((long) state << 32) | (original & 0xFFFF_FFFFL);
    }

    private void prepare(ModTexture mod) {
        if (mod != null) {
            for (TileRef ref : mod.tiles()) {
                modTiles.apply(ref);
            }
        }
    }

    private Tile tileFor(TileRef ref) {
        Tile tile = tiles.get(ref);
        return tile != null ? tile : modTiles.apply(ref);
    }

    /**
     * The emissive tile drawn fullbright over a face showing texture
     * {@code texture} (the face's final texture, after any CTM replacement),
     * or null when the pack ships no {@code *_e.png} for that texture.
     * A tile with cell -1 does not fit the axis cell grid; the mesher's
     * general path can still draw it, the axis path cannot.
     */
    Tile emissiveFor(int texture) {
        return emissive.get(texture);
    }

    boolean hasEmissive() {
        return !emissive.isEmpty();
    }

    Tile overlay(WorldSectionSnapshot snapshot, BlockFaceData data, int i, int dir, int original) {
        Tile tile = overlays == null ? null : resolve(overlays, snapshot, data, i, dir, original);
        return tile == DEFAULT_TILE ? null : tile;
    }

    private Tile resolve(CtmResolver rules, WorldSectionSnapshot snapshot, BlockFaceData data,
                         int i, int dir, int original) {
        return resolve(rules, snapshot, data, i, dir, original, null);
    }

    // Shared by every mesh thread; each thread owns one scratch, and the outer
    // terrain instance is attached only for the duration of one resolve call.
    private static final ThreadLocal<FaceScratch> FACE_SCRATCH =
            ThreadLocal.withInitial(FaceScratch::new);

    /** Package-private test seam: this thread's reusable resolve scratch. */
    FaceScratch resolveScratch() {
        return FACE_SCRATCH.get();
    }

    /**
     * The mutable per-thread face query, rule probe and property lookup used by
     * {@link #resolve}. Nothing in it is shared between threads, and reference fields are
     * cleared after each call so an idle mesh thread retains no snapshot or terrain.
     */
    static final class FaceScratch implements CtmResolver.FaceQueryView, CtmResolver.RuleProbe,
            Function<String, String> {
        final int[] pattern = new int[2];
        final int[] patternOpposite = new int[2];
        final int[] linked = new int[3];
        final CtmResolver.Resolution resolution = new CtmResolver.Resolution();
        final BlockFaceData.ModelQuadView quad = new BlockFaceData.ModelQuadView();

        private TerrainCtm owner;
        private WorldSectionSnapshot snapshot;
        private BlockFaceData data;
        private int index;
        private int dir;
        private int state;
        private int original;
        private ModCtmTexture.Joins joins;
        private int metadata;

        private String tileName;
        private String blockName;
        private String faceName;
        private String biome;
        private int blockY;
        private int neighbourMask;
        private int x;
        private int y;
        private int z;
        private int faceOrdinal;
        private long seed;
        private int patternU;
        private int patternV;
        private int linkedX;
        private int linkedY;
        private int linkedZ;
        private int patternUOpposite;
        private int patternVOpposite;

        boolean inUse() {
            return owner != null;
        }

        void clear() {
            owner = null;
            snapshot = null;
            data = null;
            joins = null;
            tileName = null;
            blockName = null;
            faceName = null;
            biome = null;
            resolution.clear();
        }

        @Override
        public int neighbourhood(ScannedCtmRule rule) {
            return owner.neighbours(snapshot, data, rule, index, dir, state, original, joins, quad);
        }

        @Override
        public boolean eligible(ScannedCtmRule rule) {
            return rule.metadataMatches(metadata)
                    && rule.blockPropertiesMatch(blockName, this);
        }

        @Override
        public boolean available(TileRef ref) {
            return ref.kind() == TileRef.Kind.DEFAULT || owner.tileFor(ref) != null;
        }

        @Override
        public String apply(String property) {
            return owner.properties.value(state, property);
        }

        @Override
        public String tileName() {
            return tileName;
        }

        @Override
        public String blockName() {
            return blockName;
        }

        @Override
        public String faceName() {
            return faceName;
        }

        @Override
        public String biome() {
            return biome;
        }

        @Override
        public int blockY() {
            return blockY;
        }

        @Override
        public int neighbourMask() {
            return neighbourMask;
        }

        @Override
        public int x() {
            return x;
        }

        @Override
        public int y() {
            return y;
        }

        @Override
        public int z() {
            return z;
        }

        @Override
        public int faceOrdinal() {
            return faceOrdinal;
        }

        @Override
        public long seed() {
            return seed;
        }

        @Override
        public int patternU() {
            return patternU;
        }

        @Override
        public int patternV() {
            return patternV;
        }

        @Override
        public int linkedX() {
            return linkedX;
        }

        @Override
        public int linkedY() {
            return linkedY;
        }

        @Override
        public int linkedZ() {
            return linkedZ;
        }

        @Override
        public int patternUOpposite() {
            return patternUOpposite;
        }

        @Override
        public int patternVOpposite() {
            return patternVOpposite;
        }
    }

    /** {@code joins} is the CTM mod texture's join test, or null for a resource-pack rule's own. */
    private Tile resolve(CtmResolver rules, WorldSectionSnapshot snapshot, BlockFaceData data,
                         int i, int dir, int original, ModCtmTexture.Joins joins) {
        if (dir < 0 || dir >= TerrainDirs.COUNT) {
            return null;
        }
        FaceScratch scratch = FACE_SCRATCH.get();
        if (scratch.inUse()) {
            scratch = new FaceScratch();
        }
        scratch.owner = this;
        try {
            int state = snapshot.stateAt(i);
            int size = WorldSectionSnapshot.SIZE;
            int x = snapshot.sectionX() * 16 + i % size - 1;
            int y = snapshot.sectionY() * 16 + i / (size * size) - 1;
            int z = snapshot.sectionZ() * 16 + i / size % size - 1;
            String blockName = blockNames.apply(state);
            int metadata = blockMetadata.applyAsInt(state);
            patternCoords(dir, x, y, z, scratch.pattern);
            patternCoords(dir & ~1, x, y, z, scratch.patternOpposite);
            fillLinkedCoords(snapshot, data, i, state, blockName, metadata, x, y, z,
                    scratch.quad, scratch.linked);
            scratch.snapshot = snapshot;
            scratch.data = data;
            scratch.index = i;
            scratch.dir = dir;
            scratch.state = state;
            scratch.original = original;
            scratch.joins = joins;
            scratch.metadata = metadata;
            scratch.tileName = spriteNames.apply(original);
            scratch.blockName = blockName;
            scratch.faceName = faceName(dir);
            scratch.biome = snapshot.ctmBiome(i);
            scratch.blockY = y;
            scratch.neighbourMask = 0;
            scratch.x = x;
            scratch.y = y;
            scratch.z = z;
            scratch.faceOrdinal = dir;
            scratch.seed = 0L;
            scratch.patternU = scratch.pattern[0];
            scratch.patternV = scratch.pattern[1];
            scratch.linkedX = scratch.linked[0];
            scratch.linkedY = scratch.linked[1];
            scratch.linkedZ = scratch.linked[2];
            scratch.patternUOpposite = scratch.patternOpposite[0];
            scratch.patternVOpposite = scratch.patternOpposite[1];
            CtmResolver.Resolution resolution = scratch.resolution;
            if (!rules.resolve(scratch, scratch, resolution)) {
                return null;
            }
            return resolution.useDefaultTexture() ? DEFAULT_TILE : tileFor(resolution.tile());
        } finally {
            scratch.clear();
        }
    }

    /** Face-plane pattern coordinates of one face direction (the repeat method's grid axes). */
    private static void patternCoords(int dir, int x, int y, int z, int[] out) {
        int u = switch (dir) {
            case TerrainDirs.NORTH -> -x - 1;
            case TerrainDirs.WEST -> z;
            case TerrainDirs.EAST -> -z - 1;
            default -> x;
        };
        int v = switch (dir) {
            case TerrainDirs.DOWN -> -z - 1;
            case TerrainDirs.UP -> z;
            default -> -y;
        };
        out[0] = u;
        out[1] = v;
    }

    /**
     * The representative coordinate a {@code linked=true} rule reads instead
     * of the block's own position (the grammar's BlockOrientation rules).
     * The cases decidable at this seat are applied: a double plant's upper
     * half reads its lower half, a door's upper half reads its lower half,
     * a bed's foot reads its head, and a
     * crossed-squares block (render type 1) reads the base of its column.
     * The render shape the crossed-squares case needs comes from the baked
     * model quads this seat already carries through {@link BlockFaceData}
     * (the same source {@code faceHasTexture} reads): a state is crossed
     * squares when one of its unculled general quads spans a vertical
     * diagonal plane. Issue #429 q-facet-v040-1504.
     */
    int[] linkedCoords(WorldSectionSnapshot snapshot, BlockFaceData data, int i,
                       int state, int x, int y, int z) {
        int[] out = new int[3];
        fillLinkedCoords(snapshot, data, i, state, blockNames.apply(state),
                blockMetadata.applyAsInt(state), x, y, z,
                new BlockFaceData.ModelQuadView(), out);
        return out;
    }

    /** Writes the linked representative coordinate into {@code out}; no per-face allocation. */
    private void fillLinkedCoords(WorldSectionSnapshot snapshot, BlockFaceData data, int i,
                                  int state, String name, int meta, int x, int y, int z,
                                  BlockFaceData.ModelQuadView quad, int[] out) {
        if ("minecraft:double_plant".equals(name) && (meta & 8) != 0) {
            out[0] = x;
            out[1] = y - 1;
            out[2] = z;
            return;
        }
        // A door's upper half carries metadata bit 8 (BlockDoor's layout, which
        // mod doors follow); it reads the lower half's position.
        if (name != null && name.endsWith("_door") && (meta & 8) != 0) {
            out[0] = x;
            out[1] = y - 1;
            out[2] = z;
            return;
        }
        if (isCrossedSquares(snapshot, data, i, state, quad)) {
            int plane = WorldSectionSnapshot.SIZE * WorldSectionSnapshot.SIZE;
            int base = i;
            while (base >= plane * 2) {
                int below = snapshot.stateAt(base - plane);
                if (data.isAir(below) || !sameBlock(state, name, meta, below)) {
                    break;
                }
                base -= plane;
            }
            int size = WorldSectionSnapshot.SIZE;
            out[0] = x;
            out[1] = y - (i - base) / (size * size);
            out[2] = z;
            return;
        }
        if ("minecraft:bed".equals(name)) {
            if ((meta & 8) != 0) {
                out[0] = x;
                out[1] = y;
                out[2] = z;
                return;
            }
            // Foot block: the head lies one step along the bed's facing
            // (horizontal index 0=south, 1=west, 2=north, 3=east).
            switch (meta & 3) {
                case 0 -> {
                    out[0] = x;
                    out[1] = y;
                    out[2] = z + 1;
                }
                case 1 -> {
                    out[0] = x - 1;
                    out[1] = y;
                    out[2] = z;
                }
                case 2 -> {
                    out[0] = x;
                    out[1] = y;
                    out[2] = z - 1;
                }
                default -> {
                    out[0] = x + 1;
                    out[1] = y;
                    out[2] = z;
                }
            }
            return;
        }
        out[0] = x;
        out[1] = y;
        out[2] = z;
    }

    // Mesher threads fill this cache concurrently, like the sibling caches above.
    // Only static models are cached: a dynamic model's shape is captured per cell,
    // so the state id alone cannot select its answer. The table is a primitive
    // int->byte map, split into independently locked immutable snapshots so readers
    // are allocation-free and box no Integer key.
    private final ConcurrentIntByteMap crossedSquaresByState = new ConcurrentIntByteMap();

    /**
     * Concurrent primitive long->object snapshot map, striped into immutable
     * {@link Long2ObjectOpenHashMap}s: mesh workers probe lock-free without boxing
     * the packed (state, original) key, while the client thread's population writes
     * copy one stripe under its lock before publishing it. Entries are never
     * removed, so the empty flag is monotonic.
     */
    private static final class StateMods {
        private static final int STRIPES = 16;
        private final AtomicReferenceArray<Long2ObjectOpenHashMap<ModTexture>> tables =
                new AtomicReferenceArray<>(STRIPES);
        private final Object[] locks = new Object[STRIPES];
        private volatile boolean empty = true;

        StateMods() {
            for (int i = 0; i < STRIPES; i++) {
                tables.set(i, new Long2ObjectOpenHashMap<>());
                locks[i] = new Object();
            }
        }

        private static int stripe(long key) {
            long hash = key ^ (key >>> 32);
            hash *= 0x9E37_79B9_7F4A_7C15L;
            return (int) (hash >>> 60);
        }

        boolean isEmpty() {
            return empty;
        }

        ModTexture get(long key) {
            return tables.get(stripe(key)).get(key);
        }

        void put(long key, ModTexture value) {
            Objects.requireNonNull(value, "state mod");
            int stripe = stripe(key);
            synchronized (locks[stripe]) {
                Long2ObjectOpenHashMap<ModTexture> current = tables.get(stripe);
                if (current.get(key) == value) {
                    return;
                }
                Long2ObjectOpenHashMap<ModTexture> copy = new Long2ObjectOpenHashMap<>(current.size() + 1);
                for (var entry : current.long2ObjectEntrySet()) {
                    copy.put(entry.getLongKey(), entry.getValue());
                }
                copy.put(key, value);
                tables.set(stripe, copy);
                empty = false;
            }
        }
    }

    /**
     * Concurrent primitive int-to-{0,1,2} cache, striped into immutable
     * {@link Int2ByteOpenHashMap} snapshots: readers are lock-free and box no
     * Integer key, while a miss stores one answer by copying its stripe under the
     * stripe lock. Value 0 means unknown, 1 false and 2 true.
     */
    private static final class ConcurrentIntByteMap {
        private static final int STRIPES = 16;
        private final AtomicReferenceArray<Int2ByteOpenHashMap> tables =
                new AtomicReferenceArray<>(STRIPES);
        private final Object[] locks = new Object[STRIPES];

        ConcurrentIntByteMap() {
            for (int i = 0; i < STRIPES; i++) {
                tables.set(i, new Int2ByteOpenHashMap());
                locks[i] = new Object();
            }
        }

        private static int stripe(int state) {
            return (state * 0x9E3779B9) >>> 28;
        }

        byte get(int state) {
            return tables.get(stripe(state)).get(state);
        }

        /** Stores {@code value} if absent and answers the cached value (first writer wins). */
        boolean putIfAbsent(int state, boolean value) {
            int stripe = stripe(state);
            byte existing = tables.get(stripe).get(state);
            if (existing != 0) {
                return existing == 2;
            }
            synchronized (locks[stripe]) {
                Int2ByteOpenHashMap current = tables.get(stripe);
                existing = current.get(state);
                if (existing != 0) {
                    return existing == 2;
                }
                Int2ByteOpenHashMap copy = new Int2ByteOpenHashMap(current.size() + 1);
                for (var entry : current.int2ByteEntrySet()) {
                    copy.put(entry.getIntKey(), entry.getByteValue());
                }
                copy.put(state, value ? (byte) 2 : (byte) 1);
                tables.set(stripe, copy);
                return value;
            }
        }

        /** Computes and stores the answer only when absent, atomically per stripe. */
        boolean computeIfAbsent(int state, java.util.function.IntPredicate computation) {
            int stripe = stripe(state);
            byte existing = tables.get(stripe).get(state);
            if (existing != 0) {
                return existing == 2;
            }
            synchronized (locks[stripe]) {
                Int2ByteOpenHashMap current = tables.get(stripe);
                existing = current.get(state);
                if (existing != 0) {
                    return existing == 2;
                }
                boolean value = computation.test(state);
                Int2ByteOpenHashMap copy = new Int2ByteOpenHashMap(current.size() + 1);
                for (var entry : current.int2ByteEntrySet()) {
                    copy.put(entry.getIntKey(), entry.getByteValue());
                }
                copy.put(state, value ? (byte) 2 : (byte) 1);
                tables.set(stripe, copy);
                return value;
            }
        }
    }

    /** Whether the state's baked model (or the cell's captured dynamic model) is crossed squares. */
    private boolean isCrossedSquares(WorldSectionSnapshot snapshot, BlockFaceData data, int i,
                                     int state, BlockFaceData.ModelQuadView quad) {
        if (data.isDynamicModel(state)) {
            int count = snapshot.dynamicQuadCount(i);
            if (count == 0) {
                return false;
            }
            for (int q = 0; q < count; q++) {
                snapshot.readDynamicQuad(i, q, quad);
                if (quad.cullFace < 0 && isCrossedSquaresQuad(quad.positions)) {
                    return true;
                }
            }
            return false;
        }
        byte cached = crossedSquaresByState.get(state);
        if (cached != 0) {
            return cached == 2;
        }
        boolean forgeRow = data instanceof ForgeBlockFaceData;
        ForgeBlockFaceData.StateQuads pinnedQuads = forgeRow
                ? ((ForgeBlockFaceData) data).pinGeneralQuads(state) : null;
        int count = forgeRow
                ? (pinnedQuads == null ? 0 : pinnedQuads.count)
                : data.generalQuadCount(state);
        boolean crossed = false;
        for (int q = 0; q < count && !crossed; q++) {
            if (forgeRow) {
                if (pinnedQuads != null) {
                    pinnedQuads.readInto(q, quad);
                }
            } else {
                data.readGeneralQuad(state, q, quad);
            }
            crossed = quad.cullFace < 0 && isCrossedSquaresQuad(quad.positions);
        }
        return crossedSquaresByState.putIfAbsent(state, crossed);
    }

    /**
     * A crossed-squares quad lies on a vertical diagonal plane: its corners
     * span most of the cell on all three axes. Axis-planar quads (cube faces,
     * slab tops) always leave one axis range near zero.
     */
    static boolean isCrossedSquaresQuad(float[] positions) {
        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        float minZ = Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
        for (int c = 0; c < 4; c++) {
            minX = Math.min(minX, positions[c * 3]);
            maxX = Math.max(maxX, positions[c * 3]);
            minY = Math.min(minY, positions[c * 3 + 1]);
            maxY = Math.max(maxY, positions[c * 3 + 1]);
            minZ = Math.min(minZ, positions[c * 3 + 2]);
            maxZ = Math.max(maxZ, positions[c * 3 + 2]);
        }
        return maxX - minX > 0.5f && maxY - minY > 0.5f && maxZ - minZ > 0.5f;
    }

    /**
     * Walks down from snapshot index {@code i} while the cell below continues
     * the column, and returns the base cell's index. The snapshot's first
     * real cell layer is local y = 1 (index plane {@code SIZE * SIZE}), so
     * the walk never leaves the snapshot.
     */
    static int columnBase(WorldSectionSnapshot snapshot, int i,
                          java.util.function.IntPredicate continuesColumn) {
        int plane = WorldSectionSnapshot.SIZE * WorldSectionSnapshot.SIZE;
        int base = i;
        while (base >= plane * 2 && continuesColumn.test(snapshot.stateAt(base - plane))) {
            base -= plane;
        }
        return base;
    }

    private int neighbours(WorldSectionSnapshot snapshot, BlockFaceData data, ScannedCtmRule scanned,
                           int i, int dir, int state, int original, ModCtmTexture.Joins joins,
                           BlockFaceData.ModelQuadView quad) {
        switch (scanned.rule().method()) {
            case FIXED, REPEAT, RANDOM, OVERLAY_RANDOM, OVERLAY_REPEAT, OVERLAY_FIXED, ALL, SIDES -> { return 0; }
            default -> { }
        }
        int right = WorldSectionSnapshot.offset(RIGHT[dir]);
        int up = WorldSectionSnapshot.offset(UP[dir]);
        int front = WorldSectionSnapshot.offset(dir);
        int mask = 0;
        for (int bit = 0; bit < HORIZONTAL.length; bit++) {
            int nearby = i + HORIZONTAL[bit] * right + VERTICAL[bit] * up;
            if (connects(snapshot, data, scanned, nearby, dir, state, original, joins, quad)
                    && (!scanned.rule().innerSeams()
                        || !connects(snapshot, data, scanned, nearby + front, dir, state, original, joins,
                                quad))) {
                mask |= 1 << bit;
            }
        }
        return mask;
    }

    private boolean connects(WorldSectionSnapshot snapshot, BlockFaceData data, ScannedCtmRule scanned,
                             int i, int dir, int state, int original, ModCtmTexture.Joins joins,
                             BlockFaceData.ModelQuadView quad) {
        int other = snapshot.stateAt(i);
        if (data.isAir(other)) {
            return false;
        }
        if (joins != null) {
            return modConnects(joins, state, other);
        }
        // connectTiles/connectBlocks name the neighbours an overlay
        // connects to, replacing the connect= test: a transition
        // overlay on dirt connecting toward grass must not also
        // connect toward more dirt. Either list naming the neighbour
        // (its block, or the sprite on the face toward this face)
        // connects it. Only overlay/overlay_ctm read the lists; on
        // every other method reaching neighbours() (ctm, horizontal,
        // top, ...) the scanner warns they are ignored, so the
        // connect= test below must decide there.
        if (scanned.rule().hasConnectLists()
                && (scanned.rule().method() == CtmRule.Method.OVERLAY
                    || scanned.rule().method() == CtmRule.Method.OVERLAY_CTM)) {
            if (!scanned.rule().connectBlocks().isEmpty()
                    && scanned.connectBlockMatches(blockNames.apply(other),
                            property -> properties.value(other, property))) {
                return true;
            }
            if (scanned.rule().connectTiles().isEmpty()) {
                return false;
            }
            int neighbourTexture = faceTextureIndex(snapshot, data, i, other, dir, quad);
            return neighbourTexture >= 0
                    && scanned.connectTileMatches(spriteNames.apply(neighbourTexture));
        }
        return switch (scanned.rule().connect()) {
            case NONE, UNKNOWN -> false;
            case STATE -> state == other;
            // connect=block is the block name alone (the OptiFine grammar: "this block's
            // name == neighbor block's name"), so wool and stained-glass variants of one
            // block join each other; connect=state is the form that also compares metadata.
            case BLOCK -> sameBlockName(state, other);
            case MATERIAL -> materials.apply(state) == materials.apply(other);
            case BLOCK_OR_MATERIAL -> sameBlockName(state, other)
                    || materials.apply(state) == materials.apply(other);
            case TILE -> faceHasTexture(snapshot, data, i, other, dir, original, quad);
        };
    }

    /**
     * CTM 1.0.2.31's join test for one of its {@code ctm} textures ({@code TextureCTM.connectTo}):
     * a {@code connect_to} list replaces the state comparison and tests only the neighbour;
     * otherwise {@code StateComparisonCallback.DEFAULT} joins an equal state, or with
     * {@code ignore_states} any state of the same block.
     */
    private boolean modConnects(ModCtmTexture.Joins joins, int state, int other) {
        if (!joins.connectTo().isEmpty()) {
            // Get-first on both levels: neighbours() asks this for every
            // neighbour cell of every joined face a mesher thread builds,
            // and once a (list, neighbour state) pair is recorded the two
            // lookups answer without boxing the neighbour state or building
            // a capturing lambda. Only an unrecorded pair computes, under
            // the stripe lock, keeping the concurrent fill atomic as before.
            ConcurrentIntByteMap byState = connectTo.get(joins);
            if (byState == null) {
                byState = connectTo.computeIfAbsent(joins, unused -> new ConcurrentIntByteMap());
            }
            byte recorded = byState.get(other);
            if (recorded != 0) {
                return recorded == 2;
            }
            return byState.computeIfAbsent(other, key -> matchesConnectTo(joins, key));
        }
        if (state == other) {
            return true;
        }
        return joins.ignoreStates() && blockNames.apply(state).equals(blockNames.apply(other));
    }

    private boolean matchesConnectTo(ModCtmTexture.Joins joins, int other) {
        String block = blockNames.apply(other);
        for (ModCtmTexture.ConnectTo entry : joins.connectTo()) {
            if (!entry.block().equals(block)) {
                continue;
            }
            boolean all = true;
            for (var property : entry.properties().entrySet()) {
                String value = properties.value(other, property.getKey());
                if (value == null || !property.getValue().contains(value)) {
                    all = false;
                    break;
                }
            }
            if (all) {
                return true;
            }
        }
        return false;
    }

    private boolean sameBlockName(int state, int other) {
        return state == other || blockNames.apply(state).equals(blockNames.apply(other));
    }

    /** Same block and metadata: the crossed-squares column trace, not a connect test. */
    private boolean sameBlock(int state, String stateName, int stateMeta, int other) {
        return state == other || (stateName.equals(blockNames.apply(other))
                && blockMetadata.applyAsInt(other) == stateMeta);
    }

    /**
     * The sprite index on the neighbour cell's face toward {@code dir},
     * or -1 when it cannot be read (a dynamic apron cell with no
     * captured quads, or no quad on that face): the connectTiles test
     * then simply does not connect, never guesses a sprite.
     */
    private static int faceTextureIndex(WorldSectionSnapshot snapshot, BlockFaceData data,
                                        int i, int state, int dir,
                                        BlockFaceData.ModelQuadView quad) {
        if (data.isFullCube(state) && !data.faceEscapesToGeneral(state, dir)) {
            int size = WorldSectionSnapshot.SIZE;
            BlockFaceData.FaceLook look = SectionMesher.faceLook(snapshot, data, state, dir,
                    i % size - 1, i / (size * size) - 1, i / size % size - 1);
            return look == null ? data.faceTexture(state, dir) : look.texture();
        }
        boolean dynamic = data.isDynamicModel(state);
        boolean forgeRow = !dynamic && data instanceof ForgeBlockFaceData;
        ForgeBlockFaceData.StateQuads pinnedQuads = forgeRow
                ? ((ForgeBlockFaceData) data).pinGeneralQuads(state) : null;
        int count = dynamic ? snapshot.dynamicQuadCount(i)
                : forgeRow ? (pinnedQuads == null ? 0 : pinnedQuads.count)
                : data.generalQuadCount(state);
        for (int q = 0; q < count; q++) {
            if (dynamic) {
                snapshot.readDynamicQuad(i, q, quad);
            } else if (forgeRow) {
                if (pinnedQuads != null) {
                    pinnedQuads.readInto(q, quad);
                }
            } else {
                data.readGeneralQuad(state, q, quad);
            }
            if (quad.cullFace == dir || (quad.cullFace < 0 && quad.layerFace == dir)) {
                return quad.textureIndex;
            }
        }
        return -1;
    }

    private static boolean faceHasTexture(WorldSectionSnapshot snapshot, BlockFaceData data,
                                          int i, int state, int dir, int original,
                                          BlockFaceData.ModelQuadView quad) {
        if (data.isFullCube(state) && !data.faceEscapesToGeneral(state, dir)) {
            return faceTextureIndex(snapshot, data, i, state, dir, quad) == original;
        }
        // Dynamic apron cells have no captured quads. Do not guess their sprite.
        boolean dynamic = data.isDynamicModel(state);
        boolean forgeRow = !dynamic && data instanceof ForgeBlockFaceData;
        ForgeBlockFaceData.StateQuads pinnedQuads = forgeRow
                ? ((ForgeBlockFaceData) data).pinGeneralQuads(state) : null;
        int count = dynamic ? snapshot.dynamicQuadCount(i)
                : forgeRow ? (pinnedQuads == null ? 0 : pinnedQuads.count)
                : data.generalQuadCount(state);
        if (count == 0) {
            return false;
        }
        for (int q = 0; q < count; q++) {
            if (dynamic) {
                snapshot.readDynamicQuad(i, q, quad);
            } else if (forgeRow) {
                if (pinnedQuads != null) {
                    pinnedQuads.readInto(q, quad);
                }
            } else {
                data.readGeneralQuad(state, q, quad);
            }
            if ((quad.cullFace == dir || (quad.cullFace < 0 && quad.layerFace == dir))
                    && quad.textureIndex == original) {
                return true;
            }
        }
        return false;
    }
}

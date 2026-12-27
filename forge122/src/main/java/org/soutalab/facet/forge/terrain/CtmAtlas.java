package org.soutalab.facet.forge.terrain;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.imageio.ImageIO;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.PngSizeInfo;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.AbstractResourcePack;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationFrame;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.soutalab.facet.core.mcpatcher.CtmNeighbourhood;
import org.soutalab.facet.core.mcpatcher.CtmResolver;
import org.soutalab.facet.core.mcpatcher.CtmRule;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.McPatcherPackScanner;
import org.soutalab.facet.core.mcpatcher.ModCtmTexture;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;
import org.soutalab.facet.core.mcpatcher.ScannedCtmRule;
import org.soutalab.facet.core.mcpatcher.TileRef;

/** Registers the CTM sprites in the block atlas before the stitch takes its input snapshot. */
public final class CtmAtlas {
    private static final Logger LOGGER = LogManager.getLogger("FacetCTM");
    /** Keys a CTM mod texture's {@code "ctm"} section may carry; any other leaves it to the mod. */
    static final Set<String> CTM_SECTION_KEYS =
            Set.of("ctm_version", "type", "textures", "layer", "extra");
    /** Keys a {@code connect_to} entry may carry beside its {@code block}. */
    static final Set<String> CONNECT_TO_KEYS = Set.of("block", "predicate");
    /** Keys a plain (single-texture) {@code ctm_overrides} entry may carry. */
    static final Set<String> OVERRIDE_KEYS = Set.of("ctm_version", "type", "textures");
    /** The one key an animation-only {@code .mcmeta} may carry. */
    static final Set<String> ANIMATION_ONLY_KEYS = Set.of("animation");
    /** Path prefix of the compact CTM tiles Facet composes in memory, not from a pack file. */
    private static final String GENERATED_COMPOSED_PREFIX = "assets/facet/ctm_generated/";
    /** Path prefix of the CTM mod tiles Facet composes in memory, not from a pack file. */
    private static final String MOD_COMPOSED_PREFIX = "assets/facet/ctm_mod/";

    /** Whether {@code path} names a composed tile Facet created in memory, not a pack file. */
    static boolean isComposedTilePath(String path) {
        return path.startsWith(GENERATED_COMPOSED_PREFIX) || path.startsWith(MOD_COMPOSED_PREFIX);
    }

    /**
     * Registers one CTM rule's pack-file tiles as {@link PackSprite}s, skipping synthetic
     * composed tiles already registered as {@link CompactSprite}s by their
     * {@link ComposedScope}. {@code seen} keeps the rule pass's one registration per tile.
     */
    static void registerRulePackSprites(Consumer<TextureAtlasSprite> register,
                                        Collection<TileRef> tiles, Set<TileRef> seen, int mipLevels) {
        for (TileRef tile : tiles) {
            if (tile.kind() != TileRef.Kind.SPRITE || !seen.add(tile)) {
                continue;
            }
            if (!isComposedTilePath(tile.path())) {
                register.accept(new PackSprite(location(tile.path()), mipLevels));
            }
        }
    }

    /**
     * Registers the real pack-file tiles of a composed mod rule as {@link PackSprite}s;
     * synthetic composed tiles stay with the {@link CompactSprite} their {@link ComposedScope}
     * registered, never wrapped or replaced by a pack loader that cannot read them.
     */
    static void registerComposedPackSprites(Consumer<TextureAtlasSprite> register,
                                            Collection<TileRef> tiles, int mipLevels) {
        for (TileRef tile : tiles) {
            if (tile.kind() == TileRef.Kind.SPRITE && !isComposedTilePath(tile.path())) {
                register.accept(new PackSprite(location(tile.path()), mipLevels));
            }
        }
    }

    /** Whether every key of {@code object} is in {@code known}; an empty object qualifies. */
    static boolean onlyKnownKeys(JsonObject object, Set<String> known) {
        for (var entry : object.entrySet()) {
            if (!known.contains(entry.getKey())) {
                return false;
            }
        }
        return true;
    }

    /** Whether any tile is not a sprite; no tiles qualifies as all sprites. */
    static boolean hasNonSpriteTile(List<TileRef> tiles) {
        for (var tile : tiles) {
            if (tile.kind() != TileRef.Kind.SPRITE) {
                return true;
            }
        }
        return false;
    }

    /** How many known mod textures Facet draws and how many it leaves, in that order. */
    static long[] knownTextureCounts(Collection<Boolean> known) {
        long drawn = 0;
        long left = 0;
        for (boolean ok : known) {
            if (ok) {
                drawn++;
            } else {
                left++;
            }
        }
        return new long[] {drawn, left};
    }

    /** Strip positions a composed tile spans: highest frame position plus one, at least one. */
    static int stripLength(List<Integer> stripFrames) {
        int highest = 0;
        boolean any = false;
        for (int frame : stripFrames) {
            if (!any || frame > highest) {
                highest = frame;
                any = true;
            }
        }
        return any ? highest + 1 : 1;
    }

    // Written during block-atlas reload and bound to a new face table on the client thread.
    private static List<ScannedCtmRule> stitchedRules = List.of();
    /** Emissive pairs of the winning pack scan (#2158): base texture path to its {@code *_e.png}. */
    private static Map<String, String> stitchedEmissive = Map.of();
    /** The CTM mod textures Facet draws itself and their stitched-tile rules, by original sprite name. */
    private static Map<String, ModCtmTexture> modDrawn = Map.of();
    private static Map<String, ScannedCtmRule> modRules = Map.of();
    /** Every sprite with a CTM mod {@code "ctm"} section, and whether Facet draws it itself. */
    private static Map<String, Boolean> modTextures = Map.of();
    /**
     * Joined textures set by a CTM model's {@code ctm_overrides} rather than a texture's
     * {@code .mcmeta} (Chisel's {@code cube_ctm}), by {@code base|sheet}.
     */
    private static Map<String, ModCtmTexture> modPairDrawn = Map.of();
    private static Map<String, ScannedCtmRule> modPairRules = Map.of();
    /** The pairs {@link #bind} found every tile of; a state is drawn by Facet only with these. */
    private static volatile Set<String> boundPairs = Set.of();
    /** The mod textures {@link #bind} bound; a state is drawn by Facet only with these (#2099). */
    private static volatile Set<String> boundMods = Set.of();
    /** Per state Facet draws: which sprite shows which pair, for {@link TerrainCtm#bindStatePairs}. */
    private static final java.util.concurrent.ConcurrentHashMap<IBlockState, Map<String, String>> statePairs =
            new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * Composed tiles already registered this atlas registration, by exact content: a tile whose
     * frames (and, animated, timeline) are byte-identical to an earlier one aliases that tile's
     * sprite instead of registering a second copy in the stitch. Registration is
     * single-threaded (atlas stitch), so no synchronisation. Cleared when registration ends;
     * the sprites themselves stay in the atlas.
     */
    private static final Map<DedupKey, List<DedupedTile>> dedupedTiles = new HashMap<>();
    /** Every composed sprite this registration created, for {@link #releaseComposedSources}. */
    private static final List<CompactSprite> composedSprites = new ArrayList<>();
    private static long dedupedTileFrames;

    private record DedupKey(int size, long hash, String timeline) {
    }

    private record DedupedTile(TileRef tile, List<int[]> framePixels) {
    }

    /** Composed tile frames this registration aliased instead of registering again. */
    static long dedupedTileFrames() {
        return dedupedTileFrames;
    }

    private CtmAtlas() {}

    public static void register(TextureMap atlas, IResourceManager resources, int mipLevels) {
        stitchedRules = List.of();
        stitchedEmissive = Map.of();
        modDrawn = Map.of();
        modRules = Map.of();
        modTextures = Map.of();
        modPairDrawn = Map.of();
        modPairRules = Map.of();
        boundPairs = Set.of();
        boundMods = Set.of();
        statePairs.clear();
        resetComposedBudget();
        dedupedTiles.clear();
        composedSprites.clear();
        dedupedTileFrames = 0;
        org.soutalab.facet.forge.mcpatcher.McPatcherRuntime.clear();
        org.soutalab.facet.forge.mcpatcher.FacetCustomSky.clear();
        org.soutalab.facet.forge.mcpatcher.FacetCem.clear();
        runRegistration(() -> registerAtlas(atlas, resources, mipLevels));
    }

    /**
     * Runs one atlas registration pass and ends its composed-tile bookkeeping however it
     * exits: a runtime failure mid-registration still drops source pixels, dedup entries and
     * the aggregate charge instead of leaving them pinned.
     */
    static void runRegistration(Runnable registration) {
        try {
            registration.run();
        } finally {
            releaseComposedSources();
        }
    }

    private static void registerAtlas(TextureMap atlas, IResourceManager resources, int mipLevels) {
        var repository = Minecraft.getMinecraft().getResourcePackRepository();
        var entries = repository.getRepositoryEntries();
        var packs = new ArrayList<net.minecraft.client.resources.IResourcePack>(entries.size());
        for (var entry : entries) {
            packs.add(entry.getResourcePack());
        }
        if (repository.getServerResourcePack() != null) {
            packs.add(repository.getServerResourcePack());
        }
        var paths = new LinkedHashSet<String>();
        for (var pack : packs) {
            if (pack instanceof AbstractResourcePack filePack) {
                Path file = filePack.resourcePackFile.toPath();
                try {
                    var source = Files.isDirectory(file)
                            ? PackResourceSource.ofDirectory(file) : PackResourceSource.ofZip(file);
                    paths.addAll(source.paths());
                } catch (UncheckedIOException e) {
                    LOGGER.warn("Unable to enumerate CTM in {}", file, e);
                }
            }
        }
        // The CTM mod's own textures come after the pack rules: a pack rule for the same sprite wins.
        registerModTextures(atlas, resources, packs, mipLevels);
        if (paths.isEmpty()) {
            return;
        }

        // The game's resource manager supplies the winning file bytes for each discovered path.
        var source = new PackResourceSource() {
            @Override public List<String> paths() { return List.copyOf(paths); }

            @Override public byte[] read(String path) throws IOException {
                try (var resource = resources.getResource(location(path))) {
                    return resource.getInputStream().readAllBytes();
                } catch (java.io.FileNotFoundException e) {
                    return null;
                }
            }
        };
        try {
            var scanned = McPatcherPackScanner.scan(source,
                    org.soutalab.facet.forge.mcpatcher.ForgeLegacyNumericIds.INSTANCE);
            // CIT rules, Custom Colors, and Custom Sky ride the same scan (q-facet-v041-0055, #429 A7).
            org.soutalab.facet.forge.mcpatcher.McPatcherRuntime.install(scanned.index(), source);
            org.soutalab.facet.forge.mcpatcher.FacetCustomSky.install(source);
            org.soutalab.facet.forge.mcpatcher.FacetCem.reload(source);
            var rules = new ArrayList<ScannedCtmRule>();
            var names = new HashSet<TileRef>();
            var compact = new HashMap<List<TileRef>, List<TileRef>>();
            for (var rule : scanned.index().ctmRules()) {
                if (rule.rule().method() == CtmRule.Method.UNKNOWN
                        || (rule.rule().method().isOverlayVariant() && !rule.cutoutOverlay())) {
                    continue;
                }
                if (rule.rule().method() == CtmRule.Method.CTM_COMPACT) {
                    if (rule.tiles().size() != 5) {
                        continue;
                    }
                    var tiles = compact.computeIfAbsent(rule.tiles(),
                            refs -> composeCompact(atlas, resources, refs, compact.size()));
                    rule = rule.withTiles(tiles);
                }
                registerRulePackSprites(atlas::setTextureEntry, rule.tiles(), names, mipLevels);
                rules.add(rule);
            }
            stitchedRules = List.copyOf(rules);
            // Emissive sheets (#2158): every *_e.png paired with a base texture in
            // the pack is stitched as its own sprite, under the same PackSprite
            // naming as a CTM tile, so bind() can number it beside its base.
            stitchedEmissive = scanned.index().emissiveTextures();
            for (String emissivePath : stitchedEmissive.values()) {
                atlas.setTextureEntry(new PackSprite(location(emissivePath), mipLevels));
            }
            scanned.refusals().forEach((path, reason) ->
                    LOGGER.warn("McPatcher rule {} refused: {}", path, reason));
            if (!scanned.skipped().isEmpty()) {
                LOGGER.debug("Skipped CTM/CIT properties: {}", scanned.skipped());
            }
            if (!scanned.unsupported().isEmpty()) {
                LOGGER.warn("Unsupported OptiFine/MCPatcher pack features ignored: {}",
                        scanned.unsupported());
            }
        } catch (IOException e) {
            LOGGER.warn("Unable to read CTM properties during atlas reload", e);
        }
    }

    /**
     * Ends a registration's composed-tile bookkeeping: every composed sprite drops the source
     * pixels it kept for {@link CompactSprite#sourceImage()} (only composition during
     * registration reads them; a reload recomposes), the dedup registry lets go of its
     * references, and the aggregate charge returns to zero. The sprites' frame data - what
     * the stitch, mip generation and animation read - is untouched, so a later frame release
     * can actually free a static tile's pixels instead of the source copy pinning them.
     */
    static void releaseComposedSources() {
        for (CompactSprite sprite : composedSprites) {
            sprite.releaseSourcePixels();
        }
        composedSprites.clear();
        dedupedTiles.clear();
        resetComposedBudget();
        if (dedupedTileFrames > 0) {
            LOGGER.info("CTM composed tiles: {} duplicate tile frames aliased to an identical tile",
                    dedupedTileFrames);
            dedupedTileFrames = 0;
        }
    }

    /** One texture's unique composed tiles would cross the aggregate budget; it stays with the mod. */
    static final class ComposedBudgetExceeded extends RuntimeException {
    }

    /**
     * One texture's composed tiles, staged until the whole texture fits the aggregate budget
     * ({@link #MAX_AGGREGATE_COMPOSED_BYTES}). A tile that is not a dedup alias charges its
     * frame bytes as it composes; {@link #commit} registers the staged sprites with the atlas
     * only when every tile fit, and {@link #abort} discards them - staged sprites never reach
     * the atlas, their dedup entries, charges and alias count are undone, and the texture
     * stays with the CTM mod. Charging per unique tile instead of reserving a texture's gross
     * tile count before composing (#2105, refunded per alias by #2115) admits a
     * duplicate-heavy texture whose unique tiles fit even when its gross count does not.
     * Staging retains only unique tiles, charged against the cap, plus the one tile being
     * composed; the per-texture gross guard ({@link #composedFits}) still bounds one
     * texture's composing work before it starts. Registration is single-threaded (atlas
     * stitch), so no synchronisation.
     */
    static final class ComposedScope {
        private final java.util.function.Consumer<CompactSprite> register;
        private final String label;
        private final List<CompactSprite> staged = new ArrayList<>();
        private final Map<String, CompactSprite> stagedByName = new HashMap<>();
        private final List<Runnable> deferred = new ArrayList<>();
        private final List<Map.Entry<DedupKey, DedupedTile>> added = new ArrayList<>();
        private final long aliasedFramesAtStart = dedupedTileFrames;
        private long chargedBytes;
        private boolean finished;

        ComposedScope(java.util.function.Consumer<CompactSprite> register, String label) {
            this.register = register;
            this.label = label;
        }

        /**
         * Stages one composed tile, or aliases it to an identical tile already staged or
         * registered this registration (same size, byte-identical frames, and animated the
         * same timeline and strip positions, so {@link CompactSprite#sourceImage()} would
         * read back the same source). Returns the tile faces should name: the canonical tile
         * on a hit, {@code tile} otherwise. Exact bytes decide - the hash only buckets,
         * every hit is verified frame by frame, alpha included - so an aliased tile draws
         * pixel-identically and, pinning no new frame bytes, charges nothing. A unique tile
         * charges its frame bytes; past the aggregate cap this throws
         * {@link ComposedBudgetExceeded} and the caller aborts the scope.
         */
        TileRef register(TileRef tile, int size, List<int[]> framePixels,
                         ComposedAnimation composed) {
            var key = new DedupKey(size, contentHash(framePixels), timelineKey(composed));
            var bucket = dedupedTiles.computeIfAbsent(key, unused -> new ArrayList<>());
            for (DedupedTile earlier : bucket) {
                if (sameFrames(earlier.framePixels(), framePixels)) {
                    dedupedTileFrames += framePixels.size();
                    return earlier.tile();
                }
            }
            long bytes = (long) framePixels.size() * 4L * size * size;
            if (bytes > MAX_AGGREGATE_COMPOSED_BYTES - composedBytesReserved) {
                LOGGER.info("CTM composed budget exhausted: {} of {} bytes reserved, "
                                + "refusing {} ({} more for one unique tile)",
                        composedBytesReserved, MAX_AGGREGATE_COMPOSED_BYTES, label, bytes);
                throw new ComposedBudgetExceeded();
            }
            composedBytesReserved += bytes;
            chargedBytes += bytes;
            var sprite = composed == null
                    ? new CompactSprite(spriteName(location(tile.path())), size, framePixels.get(0))
                    : new CompactSprite(spriteName(location(tile.path())), size, framePixels, composed);
            staged.add(sprite);
            stagedByName.put(sprite.getIconName(), sprite);
            var entry = new DedupedTile(tile, framePixels);
            bucket.add(entry);
            added.add(Map.entry(key, entry));
            return tile;
        }

        /** An atlas entry to make only if the texture commits (a joined texture's base sprite). */
        void defer(Runnable entry) {
            deferred.add(entry);
        }

        /** A staged sprite by atlas name, for reading a source back before commit; null if none. */
        CompactSprite stagedSprite(String name) {
            return stagedByName.get(name);
        }

        /** Registers every staged sprite with the atlas; the charges stay reserved. */
        void commit() {
            if (finished) {
                return;
            }
            finished = true;
            for (CompactSprite sprite : staged) {
                register.accept(sprite);
                composedSprites.add(sprite);
            }
            deferred.forEach(Runnable::run);
            staged.clear();
            stagedByName.clear();
            deferred.clear();
            added.clear();
        }

        /**
         * Undoes the texture: staged sprites are dropped unregistered, their dedup entries
         * removed (a later texture composing the same tile registers and charges it itself),
         * and their charges and alias count returned. Nothing of a refused texture is kept.
         */
        void abort() {
            if (finished) {
                return;
            }
            finished = true;
            for (var entry : added) {
                var bucket = dedupedTiles.get(entry.getKey());
                if (bucket != null) {
                    bucket.removeIf(tile -> tile == entry.getValue());
                }
            }
            composedBytesReserved -= chargedBytes;
            dedupedTileFrames = aliasedFramesAtStart;
            staged.clear();
            stagedByName.clear();
            deferred.clear();
            added.clear();
        }
    }

    private static boolean sameFrames(List<int[]> one, List<int[]> other) {
        if (one.size() != other.size()) {
            return false;
        }
        for (int frame = 0; frame < one.size(); frame++) {
            if (!java.util.Arrays.equals(one.get(frame), other.get(frame))) {
                return false;
            }
        }
        return true;
    }

    /** A content hash over every frame's pixels; collisions only cost an exact comparison. */
    static long contentHash(List<int[]> framePixels) {
        long hash = 0xcbf29ce484222325L;
        for (int[] frame : framePixels) {
            hash = (hash ^ frame.length) * 0x100000001b3L;
            for (int pixel : frame) {
                hash = (hash ^ (pixel & 0xffffffffL)) * 0x100000001b3L;
            }
        }
        return hash;
    }

    /** The animation identity a deduped tile must share, beyond its frame pixels. */
    private static String timelineKey(ComposedAnimation composed) {
        if (composed == null) {
            return "";
        }
        return sectionKey(composed.metadata()) + "|" + sectionKey(composed.sourceTimeline())
                + "|" + composed.stripFrames();
    }

    private static String sectionKey(AnimationMetadataSection section) {
        if (section == null) {
            return "-";
        }
        var key = new StringBuilder();
        key.append(section.getFrameTime()).append(section.isInterpolate() ? 'i' : 's');
        for (int step = 0; step < section.getFrameCount(); step++) {
            key.append(',').append(section.getFrameIndex(step))
                    .append(':').append(section.getFrameTimeSingle(step));
        }
        return key.toString();
    }

    private static ResourceLocation location(String path) {
        int slash = path.indexOf('/', "assets/".length());
        return new ResourceLocation(path.substring("assets/".length(), slash), path.substring(slash + 1));
    }

    static String spriteName(ResourceLocation png) {
        return org.soutalab.facet.forge.util.MipmapHelper.CTM_TILE_PREFIX + png.getNamespace() + "/" + png.getPath();
    }

    /**
     * One source picture with its animation, if any: the strip frames of an animated sprite
     * (each square, as vanilla slices them: the frame height is the picture width) and the
     * animation section with its frame sequence made explicit, or one frame and no section
     * for a still picture.
     */
    record SourceImage(List<BufferedImage> frames, AnimationMetadataSection animation) {
        int width() {
            return frames.get(0).getWidth();
        }

        int height() {
            return frames.get(0).getHeight();
        }

        /** The strip frame a timeline step shows; a still picture shows its one frame throughout. */
        BufferedImage frameFor(int stripFrame) {
            return animation == null ? frames.get(0) : frames.get(stripFrame);
        }
    }

    /**
     * A picture and its {@code animation} section as a {@link SourceImage}, or null when they do
     * not fit vanilla's strip shape (the height a whole number of square frames, every named
     * frame in the strip) - the texture then stays with whoever drew it before.
     */
    static SourceImage parseSourceImage(BufferedImage image, AnimationMetadataSection animation) {
        if (image == null) {
            return null;
        }
        if (animation == null) {
            return new SourceImage(List.of(image), null);
        }
        int width = image.getWidth();
        if (width <= 0 || image.getHeight() % width != 0) {
            return null;
        }
        int strip = image.getHeight() / width;
        var sequence = new ArrayList<AnimationFrame>();
        if (animation.getFrameCount() == 0) {
            // No frame list: vanilla plays the whole strip in order at the section's frame time.
            for (int frame = 0; frame < strip; frame++) {
                sequence.add(new AnimationFrame(frame, -1));
            }
        } else {
            for (int step = 0; step < animation.getFrameCount(); step++) {
                int frame = animation.getFrameIndex(step);
                if (frame < 0 || frame >= strip) {
                    return null;
                }
                sequence.add(new AnimationFrame(frame,
                        animation.frameHasTime(step) ? animation.getFrameTimeSingle(step) : -1));
            }
        }
        var frames = new ArrayList<BufferedImage>(strip);
        for (int frame = 0; frame < strip; frame++) {
            frames.add(image.getSubimage(0, frame * width, width, width));
        }
        return new SourceImage(List.copyOf(frames), new AnimationMetadataSection(sequence, width, width,
                animation.getFrameTime(), animation.isInterpolate()));
    }

    /** The picture at {@code png} with its animation, or null when it cannot be read or does not fit. */
    private static SourceImage readSourceImage(IResourceManager resources, ResourceLocation png)
            throws IOException {
        try (var resource = resources.getResource(png)) {
            return parseSourceImage(ImageIO.read(resource.getInputStream()),
                    resource.getMetadata("animation"));
        }
    }

    /**
     * One source's contribution to one composed frame: the strip frame it shows, and - for an
     * interpolating source on a combined timeline, pre-blended at tick granularity - the frame
     * vanilla would be blending towards {@code blendTicks} into a {@code frameTicks}-tick step
     * ({@code nextFrame} -1 when the source simply shows {@code frame}).
     */
    record SourceFrame(int frame, int nextFrame, int blendTicks, int frameTicks) {
        static SourceFrame stepped(int frame) {
            return new SourceFrame(frame, -1, 0, 1);
        }

        boolean blended() {
            return nextFrame >= 0;
        }
    }

    /**
     * The animation a composed tile carries: the section rewritten for the tile's size, and for
     * each composed frame the {@link SourceFrame} every source contributes to it, in source
     * order. {@code stripFrames} is the composed frame's position when the tile is read back as
     * a source ({@link CompactSprite#sourceImage()}): the source strip frame on a shared
     * timeline, the composed frame itself on a combined one, whose {@code sourceTimeline} is
     * then the combined section. {@code periodTicks} is one full cycle and {@code segmentCount}
     * the steps the section plays it in.
     */
    record ComposedAnimation(AnimationMetadataSection metadata, List<List<SourceFrame>> frames,
                             List<Integer> stripFrames, AnimationMetadataSection sourceTimeline,
                             int periodTicks, int segmentCount) {
        int frameCount() {
            return frames.size();
        }
    }

    /** How a set of sources animates together; {@code conflict} when it cannot be composed. */
    record AnimationPlan(ComposedAnimation composed, boolean conflict) {
        /** Composed frames per tile; 1 when the sources are still. */
        int frameCount() {
            return composed == null ? 1 : composed.frameCount();
        }
    }

    /**
     * The longest combined cycle, in ticks, and the most segments it may play in. Past either
     * the texture stays with the CTM mod: a cycle that long is a frame-data and upload cost
     * bought for a picture the dynamic route already draws.
     */
    private static final int MAX_COMBINED_TICKS = 4096;

    /**
     * How tiles composed from {@code sources} animate. A still source shows the same frame
     * throughout, and sources that agree on one timeline exactly (frame sequence, times,
     * interpolation) compose on it unchanged, interpolation included - vanilla blends the
     * composed tile as it blended each source. Sources on different timelines compose on the
     * union of their frame-change times over the least common multiple of their periods: each
     * segment between two changes is one exact picture (an interpolating source is pre-blended
     * per tick, as vanilla blends it, and the combined section does not interpolate), distinct
     * pictures are composed once however often the cycle revisits them, and the section plays
     * the segments in order. A combined cycle past {@link #MAX_COMBINED_TICKS} ticks or
     * segments, or a frame time that is not a positive number of ticks, is a conflict and
     * leaves the texture with the CTM mod.
     */
    static AnimationPlan animationPlan(List<SourceImage> sources, int tileSize) {
        AnimationMetadataSection shared = null;
        boolean differing = false;
        for (var source : sources) {
            if (source.animation() == null) {
                continue;
            }
            if (shared == null) {
                shared = source.animation();
            } else if (!sameTimeline(shared, source.animation())) {
                differing = true;
            }
        }
        if (shared == null) {
            return new AnimationPlan(null, false);
        }
        return differing ? combinedAnimation(sources, tileSize)
                : new AnimationPlan(sharedAnimation(sources, shared, tileSize), false);
    }

    private static boolean sameTimeline(AnimationMetadataSection one, AnimationMetadataSection other) {
        if (one.getFrameTime() != other.getFrameTime() || one.isInterpolate() != other.isInterpolate()
                || one.getFrameCount() != other.getFrameCount()) {
            return false;
        }
        for (int step = 0; step < one.getFrameCount(); step++) {
            if (one.getFrameIndex(step) != other.getFrameIndex(step)
                    || one.getFrameTimeSingle(step) != other.getFrameTimeSingle(step)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The shared timeline as a composed tile carries it: frame indices remapped onto just the
     * strip frames the sequence uses (in first-use order), so no composed frame is composed for
     * nothing and none is a hole. Every animated source contributes the same strip frame; a
     * still source repeats its one frame.
     */
    private static ComposedAnimation sharedAnimation(List<SourceImage> sources,
                                                     AnimationMetadataSection timeline, int tileSize) {
        var remap = new java.util.LinkedHashMap<Integer, Integer>();
        var sequence = new ArrayList<AnimationFrame>(timeline.getFrameCount());
        int period = 0;
        for (int step = 0; step < timeline.getFrameCount(); step++) {
            int stripFrame = timeline.getFrameIndex(step);
            int composed = remap.computeIfAbsent(stripFrame, unused -> remap.size());
            sequence.add(new AnimationFrame(composed,
                    timeline.frameHasTime(step) ? timeline.getFrameTimeSingle(step) : -1));
            period += timeline.getFrameTimeSingle(step);
        }
        var frames = new ArrayList<List<SourceFrame>>(remap.size());
        for (int stripFrame : remap.keySet()) {
            var frame = new ArrayList<SourceFrame>(sources.size());
            for (var source : sources) {
                frame.add(SourceFrame.stepped(source.animation() == null ? 0 : stripFrame));
            }
            frames.add(List.copyOf(frame));
        }
        return new ComposedAnimation(new AnimationMetadataSection(sequence, tileSize, tileSize,
                timeline.getFrameTime(), timeline.isInterpolate()), List.copyOf(frames),
                List.copyOf(remap.keySet()), timeline, period, sequence.size());
    }

    /** One animated source's steps over its period: strip frame, start tick and length. */
    private record Step(int frame, int start, int ticks) {
    }

    private static AnimationPlan combinedAnimation(List<SourceImage> sources, int tileSize) {
        var steps = new ArrayList<List<Step>>(sources.size());
        long period = 1;
        for (var source : sources) {
            if (source.animation() == null) {
                steps.add(null);
                continue;
            }
            var animation = source.animation();
            if (animation.getFrameCount() == 0) {
                return new AnimationPlan(null, true);
            }
            var sourceSteps = new ArrayList<Step>(animation.getFrameCount());
            int start = 0;
            for (int step = 0; step < animation.getFrameCount(); step++) {
                int frame = animation.getFrameIndex(step);
                int ticks = animation.getFrameTimeSingle(step);
                if (frame < 0 || frame >= source.frames().size() || ticks <= 0
                        || start > MAX_COMBINED_TICKS - ticks) {
                    return new AnimationPlan(null, true);
                }
                sourceSteps.add(new Step(frame, start, ticks));
                start += ticks;
            }
            steps.add(List.copyOf(sourceSteps));
            period = period / gcd(period, start) * start;
            if (period > MAX_COMBINED_TICKS) {
                return new AnimationPlan(null, true);
            }
        }
        int cycle = (int) period;
        // Every tick a source changes picture: its step starts, repeated over the cycle, and
        // for an interpolating source each tick of a step that blends to a different frame.
        var boundaries = new TreeSet<Integer>();
        boundaries.add(0);
        for (int index = 0; index < sources.size(); index++) {
            var sourceSteps = steps.get(index);
            if (sourceSteps == null) {
                continue;
            }
            int sourcePeriod = sourceSteps.get(sourceSteps.size() - 1).start()
                    + sourceSteps.get(sourceSteps.size() - 1).ticks();
            boolean interpolate = sources.get(index).animation().isInterpolate();
            for (int base = 0; base < cycle; base += sourcePeriod) {
                for (int step = 0; step < sourceSteps.size(); step++) {
                    var current = sourceSteps.get(step);
                    boundaries.add(base + current.start());
                    int next = sourceSteps.get((step + 1) % sourceSteps.size()).frame();
                    if (interpolate && next != current.frame()) {
                        for (int tick = 1; tick < current.ticks(); tick++) {
                            boundaries.add(base + current.start() + tick);
                        }
                    }
                }
            }
        }
        if (boundaries.size() > MAX_COMBINED_TICKS) {
            return new AnimationPlan(null, true);
        }
        var starts = List.copyOf(boundaries);
        var composedFrames = new java.util.LinkedHashMap<List<SourceFrame>, Integer>();
        var sequence = new ArrayList<AnimationFrame>(starts.size());
        for (int segment = 0; segment < starts.size(); segment++) {
            int start = starts.get(segment);
            int ticks = (segment + 1 < starts.size() ? starts.get(segment + 1) : cycle) - start;
            var picture = new ArrayList<SourceFrame>(sources.size());
            for (int index = 0; index < sources.size(); index++) {
                picture.add(sourceFrameAt(sources.get(index), steps.get(index), start));
            }
            int composed = composedFrames.computeIfAbsent(List.copyOf(picture),
                    unused -> composedFrames.size());
            // A boundary where no picture changes (a repeated frame) extends the last segment
            // instead of uploading the same picture again.
            int last = sequence.size() - 1;
            if (last >= 0 && sequence.get(last).getFrameIndex() == composed) {
                sequence.set(last, new AnimationFrame(composed,
                        sequence.get(last).getFrameTime() + ticks));
            } else {
                sequence.add(new AnimationFrame(composed, ticks));
            }
        }
        var metadata = new AnimationMetadataSection(sequence, tileSize, tileSize, 1, false);
        var stripFrames = new ArrayList<Integer>(composedFrames.size());
        for (int frame = 0; frame < composedFrames.size(); frame++) {
            stripFrames.add(frame);
        }
        return new AnimationPlan(new ComposedAnimation(metadata,
                List.copyOf(composedFrames.keySet()), List.copyOf(stripFrames), metadata,
                cycle, sequence.size()), false);
    }

    private static long gcd(long one, long other) {
        return other == 0 ? one : gcd(other, one % other);
    }

    /** What {@code source} shows at {@code tick} of the combined cycle. */
    private static SourceFrame sourceFrameAt(SourceImage source, List<Step> steps, int tick) {
        if (steps == null) {
            return SourceFrame.stepped(0);
        }
        int period = steps.get(steps.size() - 1).start() + steps.get(steps.size() - 1).ticks();
        int at = tick % period;
        for (int step = 0; step < steps.size(); step++) {
            var current = steps.get(step);
            if (at < current.start() + current.ticks()) {
                int offset = at - current.start();
                int next = steps.get((step + 1) % steps.size()).frame();
                // Vanilla's blend at this tick: tickCounter of frameTimeSingle towards the
                // next frame, the step's first tick still the pure frame.
                return source.animation().isInterpolate() && offset > 0 && next != current.frame()
                        ? new SourceFrame(current.frame(), next, offset, current.ticks())
                        : SourceFrame.stepped(current.frame());
            }
        }
        throw new IllegalStateException("Tick " + tick + " outside its source period.");
    }

    /**
     * {@code pixels} blended towards {@code next} as vanilla's {@code updateAnimation} blends
     * an interpolating sprite: each channel weighted by the tick's fraction of the step,
     * truncated to eight bits.
     */
    static void blendPixels(int[] pixels, int[] next, SourceFrame selection) {
        double towards = (double) selection.blendTicks() / (double) selection.frameTicks();
        double from = 1.0 - towards;
        for (int index = 0; index < pixels.length; index++) {
            int one = pixels[index];
            int other = next[index];
            int alpha = (int) ((one >>> 24) * from + (other >>> 24) * towards);
            int red = (int) ((one >> 16 & 0xFF) * from + (other >> 16 & 0xFF) * towards);
            int green = (int) ((one >> 8 & 0xFF) * from + (other >> 8 & 0xFF) * towards);
            int blue = (int) ((one & 0xFF) * from + (other & 0xFF) * towards);
            pixels[index] = alpha << 24 | red << 16 | green << 8 | blue;
        }
    }

    /**
     * The level-0 frame bytes one texture's composed tiles may hold. Animation multiplies a
     * tile set's frame data by its frame count (47 joined tiles of 16 pixels at 32 frames is
     * about 1.5 MB, four times that at 32 pixels, plus the mip pyramid); past this the texture
     * stays with the CTM mod rather than pinning the memory for the session.
     */
    private static final long MAX_COMPOSED_FRAME_BYTES = 64L * 1024 * 1024;

    /**
     * The aggregate level-0 composed frame bytes one atlas registration may pin across every
     * CTM texture (mod and pack together): Souta's ~25-30 MB cache budget (#2006), taken at
     * 28 MiB. Past it a texture stays with the CTM mod (or a pack rule is dropped) instead of
     * each texture passing the per-texture guard while the total grows without bound. Scope
     * flagged for Souta in the PR: level-0 frame bytes only, mip pyramid and atlas area extra.
     * Charged per unique tile as it composes ({@link ComposedScope}): an aliased tile pins
     * no new bytes and charges nothing, a refused texture's staged tiles are discarded and
     * their charges undone, so what stays reserved is exactly the unique tiles pinned.
     */
    private static final long MAX_AGGREGATE_COMPOSED_BYTES = 28L * 1024 * 1024;

    private static long composedBytesReserved;

    static void resetComposedBudget() {
        composedBytesReserved = 0;
    }

    static long composedBytesReserved() {
        return composedBytesReserved;
    }

    /**
     * Whether a composed tile can carry animation metadata at all ({@link CompactSprite} sets
     * the sprite's private section field, found by type so the mapping name does not matter).
     * Without it an animated texture stays with the CTM mod instead of freezing on frame one.
     */
    static boolean animatedTilesSupported() {
        return CompactSprite.ANIMATION_METADATA != null;
    }

    static boolean composedFits(int tiles, int frames, int size) {
        return tiles > 0 && frames > 0 && composedFits((long) tiles * frames, size);
    }

    /** Whether {@code tileFrames} composed tile frames of {@code size} pixels fit the budget. */
    static boolean composedFits(long tileFrames, int size) {
        return tileFrames > 0 && size > 0
                && tileFrames <= MAX_COMPOSED_FRAME_BYTES / 4L / size / size;
    }

    /**
     * One compact slot's composition decision: a uniform slot keeps naming its one source, a
     * mixed slot either composes from the distinct sources its quadrants use (in first-use
     * order, on {@code plan}) or is skipped when those sources still cannot compose together.
     */
    record CompactSlotPlan(Kind kind, List<Integer> sources, AnimationPlan plan) {
        enum Kind { UNIFORM, COMPOSED, SKIP }

        /** Composed frames this slot pins; uniform and skipped slots compose nothing. */
        int frameCount() {
            return kind == Kind.COMPOSED ? plan.frameCount() : 0;
        }
    }

    /**
     * The per-slot decisions for composing five compact sources into the 47 tiles. Each mixed
     * slot plans animation over just the sources its quadrants use, so a timeline conflict
     * between two sources leaves only the slots that use both uncomposed instead of dropping
     * every mixed slot; a slot whose own sources conflict, or whose composed tile would carry
     * animation the atlas cannot register ({@code animatedSupported} false), is skipped and
     * falls through in the resolver exactly as an uncomposed mixed slot does today.
     */
    static List<CompactSlotPlan> compactSlotPlans(List<SourceImage> images, int size,
                                                  boolean animatedSupported) {
        var plans = new ArrayList<CompactSlotPlan>(CtmNeighbourhood.distinctTiles());
        for (int slot = 0; slot < CtmNeighbourhood.distinctTiles(); slot++) {
            int first = CtmNeighbourhood.compactTile(slot, 0);
            boolean uniform = true;
            var sources = new ArrayList<Integer>(4);
            for (int q = 0; q < 4; q++) {
                int source = CtmNeighbourhood.compactTile(slot, q);
                uniform &= source == first;
                if (!sources.contains(source)) {
                    sources.add(source);
                }
            }
            if (uniform) {
                plans.add(new CompactSlotPlan(CompactSlotPlan.Kind.UNIFORM,
                        List.of(first), null));
                continue;
            }
            var subset = new ArrayList<SourceImage>(sources.size());
            for (int source : sources) {
                subset.add(images.get(source));
            }
            AnimationPlan plan = animationPlan(subset, size);
            boolean skip = plan.conflict()
                    || (plan.composed() != null && !animatedSupported);
            plans.add(new CompactSlotPlan(
                    skip ? CompactSlotPlan.Kind.SKIP : CompactSlotPlan.Kind.COMPOSED,
                    List.copyOf(sources), plan));
        }
        return List.copyOf(plans);
    }

    private static List<TileRef> composeCompact(TextureMap atlas, IResourceManager resources,
                                                List<TileRef> sources, int set) {
        if (hasNonSpriteTile(sources)) {
            return sources;
        }
        var images = new ArrayList<SourceImage>(5);
        int size = 0;
        for (var tile : sources) {
            try {
                SourceImage image = readSourceImage(resources, location(tile.path()));
                if (image == null || image.width() != image.height() || image.width() % 2 != 0
                        || (size != 0 && size != image.width())) {
                    return sources;
                }
                size = image.width();
                images.add(image);
            } catch (IOException | RuntimeException e) {
                LOGGER.debug("Cannot compose compact CTM source {}", tile.path(), e);
                return sources;
            }
        }
        AnimationPlan plan = animationPlan(images, size);
        // A valid plan that is simply too large keeps returning the sources: composing a
        // subset of slots to fit the per-texture guard is a different change. A conflict (or
        // animation the atlas cannot register) instead composes per slot, so the slots whose
        // own quadrant sources agree still render; the frame-byte guard then sums the
        // composed slots' frame counts, and if no mixed slot composes the sources return
        // untouched, exactly as before.
        boolean partial = plan.conflict()
                || (plan.composed() != null && !animatedTilesSupported());
        List<CompactSlotPlan> slotPlans = null;
        if (!partial) {
            if (!composedFits(47L * plan.frameCount(), size)) {
                return sources;
            }
        } else {
            slotPlans = compactSlotPlans(images, size, animatedTilesSupported());
            long tileFrames = 0;
            int composedMixed = 0;
            for (var slotPlan : slotPlans) {
                tileFrames += slotPlan.frameCount();
                if (slotPlan.kind() == CompactSlotPlan.Kind.COMPOSED) {
                    composedMixed++;
                }
            }
            if (composedMixed == 0 || !composedFits(tileFrames, size)) {
                return sources;
            }
        }
        var scope = new ComposedScope(atlas::setTextureEntry, sources.get(0).path());
        try {
            var tiles = partial
                    ? composeSlotPlans(scope, sources, images, size, String.valueOf(set), slotPlans)
                    : composeImages(scope, sources, images, size, String.valueOf(set));
            scope.commit();
            return tiles;
        } catch (RuntimeException e) {
            // Past the aggregate budget (or a compose failure) the rule keeps its sources;
            // no partial tile set is registered.
            scope.abort();
            if (e instanceof ComposedBudgetExceeded) {
                return sources;
            }
            throw e;
        }
    }

    /** The 47 tiles for per-slot {@code slotPlans}: uniform sources, generated tiles, skips. */
    private static List<TileRef> composeSlotPlans(ComposedScope scope, List<TileRef> sources,
                                                  List<SourceImage> images, int size, String set,
                                                  List<CompactSlotPlan> slotPlans) {
        var tiles = new ArrayList<TileRef>(slotPlans.size());
        for (int slot = 0; slot < slotPlans.size(); slot++) {
            var slotPlan = slotPlans.get(slot);
            switch (slotPlan.kind()) {
                case UNIFORM -> tiles.add(sources.get(slotPlan.sources().get(0)));
                case SKIP -> tiles.add(TileRef.SKIP_REF);
                case COMPOSED -> {
                    var subset = new ArrayList<SourceImage>(slotPlan.sources().size());
                    for (int source : slotPlan.sources()) {
                        subset.add(images.get(source));
                    }
                    int[] quadrants = new int[4];
                    for (int q = 0; q < 4; q++) {
                        quadrants[q] = slotPlan.sources()
                                .indexOf(CtmNeighbourhood.compactTile(slot, q));
                    }
                    tiles.add(composeTile(scope, set, slot, subset, quadrants,
                            slotPlan.plan().composed(), size));
                }
            }
        }
        return List.copyOf(tiles);
    }

    /** The 47 {@code method=ctm} tiles composed from five compact sources (see CtmNeighbourhood). */
    private static List<TileRef> composeImages(ComposedScope scope, List<TileRef> sources,
                                               List<SourceImage> images, int size, String set) {
        ComposedAnimation composed = animationPlan(images, size).composed();
        var tiles = new ArrayList<TileRef>(47);
        for (int slot = 0; slot < CtmNeighbourhood.distinctTiles(); slot++) {
            int first = CtmNeighbourhood.compactTile(slot, 0);
            if (first == CtmNeighbourhood.compactTile(slot, 1)
                    && first == CtmNeighbourhood.compactTile(slot, 2)
                    && first == CtmNeighbourhood.compactTile(slot, 3)) {
                tiles.add(sources.get(first));
                continue;
            }
            int[] quadrants = new int[4];
            for (int q = 0; q < 4; q++) {
                quadrants[q] = CtmNeighbourhood.compactTile(slot, q);
            }
            tiles.add(composeTile(scope, set, slot, images, quadrants, composed, size));
        }
        return List.copyOf(tiles);
    }

    /**
     * One generated compact tile: each quadrant copied from {@code images.get(quadrants[q])},
     * per composed frame when {@code composed} carries the sources' animation (a quadrant
     * source's selection is {@code frame.get(quadrants[q])}, blended where it interpolates),
     * or from the still sources' one frame when it is null. The generated name is the set and
     * slot alone, so dedup aliasing sees the same tile whichever path composed it.
     */
    private static TileRef composeTile(ComposedScope scope, String set, int slot,
                                       List<SourceImage> images, int[] quadrants,
                                       ComposedAnimation composed, int size) {
        var tile = TileRef.sprite("assets/facet/ctm_generated/" + set + "/" + slot + ".png");
        int half = size / 2;
        if (composed == null) {
            int[] pixels = new int[size * size];
            for (int q = 0; q < 4; q++) {
                int x = (q & 1) * half;
                int y = (q >> 1) * half;
                images.get(quadrants[q]).frameFor(0)
                        .getRGB(x, y, half, half, pixels, y * size + x, size);
            }
            return scope.register(tile, size, List.of(pixels), null);
        }
        var framePixels = new ArrayList<int[]>(composed.frameCount());
        for (var frame : composed.frames()) {
            int[] pixels = new int[size * size];
            for (int q = 0; q < 4; q++) {
                int x = (q & 1) * half;
                int y = (q >> 1) * half;
                int source = quadrants[q];
                var selection = frame.get(source);
                if (!selection.blended()) {
                    images.get(source).frameFor(selection.frame())
                            .getRGB(x, y, half, half, pixels, y * size + x, size);
                } else {
                    int[] quadrant = new int[half * half];
                    int[] next = new int[half * half];
                    images.get(source).frameFor(selection.frame())
                            .getRGB(x, y, half, half, quadrant, 0, half);
                    images.get(source).frameFor(selection.nextFrame())
                            .getRGB(x, y, half, half, next, 0, half);
                    blendPixels(quadrant, next, selection);
                    for (int row = 0; row < half; row++) {
                        System.arraycopy(quadrant, row * half, pixels,
                                (y + row) * size + x, half);
                    }
                }
            }
            framePixels.add(pixels);
        }
        return scope.register(tile, size, framePixels, composed);
    }

    /**
     * Reads the CTM mod's {@code "ctm"} sections ({@code .png.mcmeta} beside block textures, in
     * mod jars and resource packs) and registers the tiles of the textures Facet draws itself
     * ({@link ModCtmTexture}). A block whose model uses only such textures then takes the static
     * route through its plain model (see {@link #staticCtmParent}) instead of a per-cell capture.
     */
    private static void registerModTextures(TextureMap atlas, IResourceManager resources,
                                            List<net.minecraft.client.resources.IResourcePack> packs,
                                            int mipLevels) {
        if (!Loader.isModLoaded("ctm") || (modSettings = readModSettings()) == null) {
            return;
        }
        var files = new LinkedHashSet<Path>();
        for (ModContainer mod : Loader.instance().getActiveModList()) {
            if (mod.getSource() != null && mod.getSource().isFile()) {
                files.add(mod.getSource().toPath());
            }
        }
        for (var pack : packs) {
            if (pack instanceof AbstractResourcePack filePack) {
                files.add(filePack.resourcePackFile.toPath());
            }
        }
        var metadata = new TreeSet<String>();
        var models = new TreeSet<String>();
        var blockstates = new TreeSet<String>();
        for (Path file : files) {
            try {
                var source = Files.isDirectory(file)
                        ? PackResourceSource.ofDirectory(file) : PackResourceSource.ofZip(file);
                for (String path : source.paths()) {
                    if (path.startsWith("assets/") && path.endsWith(".png.mcmeta")
                            && path.indexOf("/textures/") == path.indexOf('/', "assets/".length())) {
                        metadata.add(path);
                    } else if (path.startsWith("assets/") && path.endsWith(".json")) {
                        int folder = path.indexOf('/', "assets/".length());
                        if (path.startsWith("/models/block", folder)) {
                            models.add(path);
                        } else if (path.startsWith("/blockstates/", folder)) {
                            blockstates.add(path);
                        }
                    }
                }
            } catch (UncheckedIOException e) {
                LOGGER.debug("Unable to enumerate CTM textures in {}", file, e);
            }
        }
        var drawn = new HashMap<String, ModCtmTexture>();
        var rules = new HashMap<String, ScannedCtmRule>();
        var known = new HashMap<String, Boolean>();
        var proxies = new HashMap<String, String>();
        for (String path : metadata) {
            String png = path.substring(0, path.length() - ".mcmeta".length());
            ResourceLocation pngLocation = location(png);
            String sprite = pngLocation.getNamespace() + ":" + pngLocation.getPath()
                    .substring("textures/".length(), pngLocation.getPath().length() - ".png".length());
            // Minecraft takes a texture's .mcmeta only from the pack that supplies the picture or
            // one above it, so a pack that replaces just the picture makes it plain for the CTM mod.
            try (var picture = resources.getResource(pngLocation)) {
                if (!picture.hasMetadata()) {
                    continue;
                }
            } catch (IOException | RuntimeException e) {
                continue;
            }
            JsonObject root;
            try (var resource = resources.getResource(location(path));
                 var reader = new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8)) {
                var parsed = new JsonParser().parse(reader);
                if (!parsed.isJsonObject()) {
                    continue;
                }
                root = parsed.getAsJsonObject();
            } catch (IOException | RuntimeException e) {
                continue;
            }
            if (!root.has("ctm") || !root.get("ctm").isJsonObject()) {
                continue;
            }
            if (root.getAsJsonObject("ctm").has("proxy")) {
                // Resolved after the scan: the target may sort after this sprite.
                String target = proxyTarget(root);
                if (target != null) {
                    proxies.put(sprite, target);
                }
                known.put(sprite, false);
                continue;
            }
            ReadModTexture read = null;
            try {
                read = readModTexture(atlas, resources, root, png, sprite, "mod" + known.size(), mipLevels);
            } catch (IOException | RuntimeException e) {
                // A read or compose failure leaves the texture to the CTM mod; it must not
                // escape atlas registration.
                LOGGER.debug("Leaving CTM texture {} to the CTM mod", sprite, e);
            }
            known.put(sprite, read != null);
            if (read == null) {
                continue;
            }
            ModCtmTexture texture = read.texture();
            if (texture.type() == ModCtmTexture.Type.PATTERN || texture.type() == ModCtmTexture.Type.RANDOM
                    || texture.type() == ModCtmTexture.Type.ALTERNATE
                    || texture.type() == ModCtmTexture.Type.ELDRITCH
                    || texture.type() == ModCtmTexture.Type.PILLAR) {
                drawn.put(sprite, texture);
                rules.put(sprite, texture.rule(texture.tiles()));
            } else if (texture.type() == ModCtmTexture.Type.HORIZONTAL
                    || texture.type() == ModCtmTexture.Type.SIMPLE) {
                drawn.put(sprite, texture);
                rules.put(sprite, texture.rule(texture.slotTiles()));
            } else if (texture.type() == ModCtmTexture.Type.CTM
                    || texture.type() == ModCtmTexture.Type.EDGES
                    || texture.type() == ModCtmTexture.Type.EDGES_FULL) {
                registerComposedPackSprites(atlas::setTextureEntry, read.composed(), mipLevels);
                drawn.put(sprite, texture);
                rules.put(sprite, texture.rule(read.composed()));
            }
        }
        resolveProxies(atlas, resources, proxies, drawn, rules, known, mipLevels);
        var pairDrawn = new HashMap<String, ModCtmTexture>();
        var pairRules = new HashMap<String, ScannedCtmRule>();
        long scanStart = System.nanoTime();
        var scanned = new HashMap<String, String[]>();
        var refusedPairs = new HashSet<String>();
        scanModelFiles(resources, models, blockstates, scanned, refusedPairs);
        scanModelOverrides().forEach(scanned::putIfAbsent);
        scanned.keySet().removeAll(refusedPairs);
        LOGGER.info("Read CTM model overrides from {} models and {} blockstates in {} ms", models.size(),
                blockstates.size(), (System.nanoTime() - scanStart) / 1_000_000);
        for (var entry : scanned.entrySet()) {
            String base = entry.getValue()[0];
            ResourceLocation baseName = new ResourceLocation(base);
            String png = "assets/" + baseName.getNamespace() + "/textures/" + baseName.getPath() + ".png";
            String set = "pair" + pairDrawn.size();
            try {
                // A base with a CTM texture of its own, or metadata beyond animation, stays with
                // the mod; an animated base composes per frame like any other source.
                if (known.containsKey(base)) {
                    continue;
                }
                try (var picture = resources.getResource(location(png))) {
                    if (picture.hasMetadata() && !animationOnlyMetadata(resources, png)) {
                        continue;
                    }
                }
                var scope = new ComposedScope(atlas::setTextureEntry, entry.getKey());
                try {
                    ModCtmTexture texture = joinedTexture(atlas, resources,
                            readSourceImage(resources, location(png)), png,
                            base, entry.getValue()[1], set, mipLevels, ModCtmTexture.Type.CTM, scope);
                    if (texture == null) {
                        scope.abort();
                        continue;
                    }
                    var composed = composeModSources(atlas, resources, texture, set, scope);
                    scope.commit();
                    registerComposedPackSprites(atlas::setTextureEntry, composed, mipLevels);
                    pairDrawn.put(entry.getKey(), texture);
                    pairRules.put(entry.getKey(), texture.rule(composed));
                } catch (IOException | RuntimeException e) {
                    scope.abort();
                    if (!(e instanceof ComposedBudgetExceeded)) {
                        throw e;
                    }
                }
            } catch (IOException | RuntimeException e) {
                LOGGER.debug("Leaving CTM model override {} to the CTM mod", entry.getKey(), e);
            }
        }
        modPairDrawn = Map.copyOf(pairDrawn);
        modPairRules = Map.copyOf(pairRules);
        modDrawn = Map.copyOf(drawn);
        modRules = Map.copyOf(rules);
        modTextures = Map.copyOf(known);
        var counts = knownTextureCounts(known.values());
        LOGGER.info("CTM mod textures: {} drawn by Facet ({} with tiles), {} left to the CTM mod; "
                        + "{} joined textures set by models",
                counts[0], rules.size(), counts[1], pairDrawn.size());
    }

    /**
     * The sprite a proxy section names ({@code "proxy": "mekanism:blocks/..."}),
     * or null when the section is not a proxy section in the form the CTM mod
     * reads: the {@code proxy} key with nothing else beside
     * {@code ctm_version}, naming one texture.
     */
    static String proxyTarget(JsonObject root) {
        JsonObject ctm = root.getAsJsonObject("ctm");
        var keys = new HashSet<String>();
        ctm.entrySet().forEach(entry -> keys.add(entry.getKey()));
        if (!ModCtmTexture.proxySection(keys)
                || !ctm.get("proxy").isJsonPrimitive()
                || !ctm.get("proxy").getAsJsonPrimitive().isString()) {
            return null;
        }
        try {
            return new ResourceLocation(ctm.get("proxy").getAsString()).toString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Draws the proxy sprites whose target Facet draws or can swap in
     * ({@link ModCtmTexture#resolveProxy}): an alias of a drawn texture
     * reuses its tiles and rule under the proxy sprite's name, and a plain
     * target is registered as the one tile the face swaps to. The rest stay
     * known-but-not-drawn, so their blocks keep the dynamic route.
     */
    private static void resolveProxies(TextureMap atlas, IResourceManager resources,
                                       Map<String, String> proxies,
                                       Map<String, ModCtmTexture> drawn,
                                       Map<String, ScannedCtmRule> rules,
                                       Map<String, Boolean> known, int mipLevels) {
        var registered = new HashSet<String>();
        for (String sprite : proxies.keySet()) {
            var resolution = ModCtmTexture.resolveProxy(sprite, proxies, drawn.keySet(), known);
            String target = resolution.target();
            switch (resolution.outcome()) {
                case DRAWN -> {
                    ModCtmTexture drawnTarget = drawn.get(target);
                    var alias = new ModCtmTexture(drawnTarget.type(), sprite, drawnTarget.width(),
                            drawnTarget.height(), drawnTarget.tiles(), drawnTarget.joins());
                    drawn.put(sprite, alias);
                    rules.put(sprite, alias.rule(rules.get(target).tiles()));
                    known.put(sprite, true);
                }
                case PLAIN -> {
                    ResourceLocation targetName = new ResourceLocation(target);
                    String png = "assets/" + targetName.getNamespace() + "/textures/"
                            + targetName.getPath() + ".png";
                    try (var picture = resources.getResource(location(png))) {
                        // Metadata beyond animation is a section Facet does not
                        // carry for the swapped sprite; leave it with the mod.
                        if (picture.hasMetadata() && !animationOnlyMetadata(resources, png)) {
                            continue;
                        }
                    } catch (IOException | RuntimeException e) {
                        continue;
                    }
                    if (registered.add(png)) {
                        atlas.setTextureEntry(new PackSprite(location(png), mipLevels));
                    }
                    var tile = TileRef.sprite(png);
                    var proxy = new ModCtmTexture(ModCtmTexture.Type.PROXY, sprite, 1, 1,
                            List.of(tile));
                    drawn.put(sprite, proxy);
                    rules.put(sprite, proxy.rule(List.of(tile)));
                    known.put(sprite, true);
                }
                case REFUSED -> {
                    // known stays false: the block keeps the CTM mod's quads.
                }
            }
        }
    }

    /** The render layer a {@code "ctm"} section names, or null when it names none or an unknown one. */
    private static net.minecraft.util.BlockRenderLayer layerOf(JsonObject ctm) {
        if (!ctm.has("layer")) {
            return null;
        }
        try {
            return net.minecraft.util.BlockRenderLayer.valueOf(ctm.get("layer").getAsString());
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** A drawn CTM mod texture, plus a joined texture's 47 composed tiles (null otherwise). */
    private record ReadModTexture(ModCtmTexture texture, List<TileRef> composed) {
    }

    /**
     * One CTM mod texture in the subset Facet draws itself, with its tiles registered; null
     * otherwise - including past the aggregate composed budget, where the staged tiles are
     * discarded and the texture stays with the CTM mod.
     */
    private static ReadModTexture readModTexture(TextureMap atlas, IResourceManager resources, JsonObject root,
                                                String png, String sprite, String set, int mipLevels)
            throws IOException {
        JsonObject ctm = root.getAsJsonObject("ctm");
        String type = ctm.has("type") ? ctm.get("type").getAsString() : null;
        JsonArray textures = ctm.has("textures") ? ctm.getAsJsonArray("textures") : new JsonArray();
        JsonObject extra = ctm.has("extra") ? ctm.getAsJsonObject("extra") : new JsonObject();
        Set<String> extraKeys = new HashSet<>();
        extra.entrySet().forEach(entry -> extraKeys.add(entry.getKey()));
        boolean unknownKeys = !onlyKnownKeys(ctm, CTM_SECTION_KEYS);
        if (unknownKeys || (ctm.has("layer") && layerOf(ctm) == null)) {
            return null;
        }
        ModCtmTexture.Type supported = ModCtmTexture.supportedType(type, textures.size(), extraKeys);
        if (supported == null) {
            return null;
        }
        if (supported == ModCtmTexture.Type.PLAIN) {
            return new ReadModTexture(new ModCtmTexture(supported, sprite, 1, 1, List.of()), null);
        }
        if (supported == ModCtmTexture.Type.ELDRITCH) {
            // Eldritch draws its base sprite whole on every face: the mod's
            // centre-vertex UV warp (ModCtmTexture's eldritchCentreOffset)
            // needs a mesher subdivision seat and is not applied yet (#2114),
            // so the face draws unwarped, as it does without the CTM mod.
            var texture = new ModCtmTexture(supported, sprite, 1, 1,
                    List.of(TileRef.sprite(png)));
            return new ReadModTexture(texture, null);
        }
        if (extra.has("light") && !lightValue(extra.get("light"))) {
            return null;
        }
        SourceImage image = readSourceImage(resources, location(png));
        if (supported == ModCtmTexture.Type.EDGES) {
            ModCtmTexture.Joins joins = joinsOf(extra);
            if (joins == null || image == null) {
                return null;
            }
            var scope = new ComposedScope(atlas::setTextureEntry, sprite);
            try {
                var composed = composeEdges(atlas, resources, image, png, sprite,
                        textures.get(0).getAsString(), textures.get(1).getAsString(),
                        set, mipLevels, scope);
                if (composed == null) {
                    scope.abort();
                    return null;
                }
                var texture = new ModCtmTexture(ModCtmTexture.Type.EDGES, sprite, 1, 1,
                        composed, joins);
                scope.commit();
                return new ReadModTexture(texture, composed);
            } catch (IOException | RuntimeException e) {
                scope.abort();
                if (e instanceof ComposedBudgetExceeded) {
                    return null;
                }
                throw e;
            }
        }
        if (supported == ModCtmTexture.Type.EDGES_FULL) {
            ModCtmTexture.Joins joins = joinsOf(extra);
            if (joins == null || image == null) {
                return null;
            }
            var scope = new ComposedScope(atlas::setTextureEntry, sprite);
            try {
                var composed = composeEdgesFull(atlas, resources, image, png, sprite,
                        textures.get(0).getAsString(), set, mipLevels, scope);
                if (composed == null) {
                    scope.abort();
                    return null;
                }
                var texture = new ModCtmTexture(ModCtmTexture.Type.EDGES_FULL, sprite, 1, 1,
                        composed, joins);
                scope.commit();
                return new ReadModTexture(texture, composed);
            } catch (IOException | RuntimeException e) {
                scope.abort();
                if (e instanceof ComposedBudgetExceeded) {
                    return null;
                }
                throw e;
            }
        }
        if (supported == ModCtmTexture.Type.CTM || supported == ModCtmTexture.Type.PILLAR) {
            // A pillar reads no join options: its extra keys were already held to light
            // alone, and anything else left it with the mod in supportedType.
            ModCtmTexture.Joins joins = supported == ModCtmTexture.Type.CTM ? joinsOf(extra)
                    : ModCtmTexture.Joins.DEFAULT;
            if (joins == null) {
                return null;
            }
            // One scope spans the sources and, for a joined texture, its 47 composed tiles:
            // the texture commits whole or not at all.
            var scope = new ComposedScope(atlas::setTextureEntry, sprite);
            try {
                ModCtmTexture joined = joinedTexture(atlas, resources, image, png, sprite,
                        textures.get(0).getAsString(), set, mipLevels, supported, scope);
                if (joined == null) {
                    scope.abort();
                    return null;
                }
                var texture = new ModCtmTexture(joined.type(), joined.sprite(), joined.width(),
                        joined.height(), joined.tiles(), joins);
                if (supported == ModCtmTexture.Type.PILLAR) {
                    scope.commit();
                    return new ReadModTexture(texture, null);
                }
                var composed = composeModSources(atlas, resources, texture, set, scope);
                scope.commit();
                return new ReadModTexture(texture, composed);
            } catch (IOException | RuntimeException e) {
                scope.abort();
                if (e instanceof ComposedBudgetExceeded) {
                    return null;
                }
                throw e;
            }
        }
        // ar, ctmh and sctm draw quarters of a 2x2 texture; an animated one composes
        // each quarter per frame on its timeline, like a grid cell.
        boolean quartered = supported == ModCtmTexture.Type.ALTERNATE || supported == ModCtmTexture.Type.HORIZONTAL
                || supported == ModCtmTexture.Type.SIMPLE;
        ModCtmTexture.Joins joins = ModCtmTexture.Joins.DEFAULT;
        if (supported == ModCtmTexture.Type.HORIZONTAL || supported == ModCtmTexture.Type.SIMPLE) {
            joins = joinsOf(supported, extra);
            if (joins == null) {
                return null;
            }
        }
        int width = quartered ? 2 : extra.has("width") ? extra.get("width").getAsInt()
                : extra.has("size") ? extra.get("size").getAsInt() : 0;
        int height = quartered ? 2 : extra.has("height") ? extra.get("height").getAsInt()
                : extra.has("size") ? extra.get("size").getAsInt() : 0;
        int cell = image == null ? 0 : gridCellSize(image.width(), image.height(), width, height);
        if (cell == 0) {
            return null;
        }
        AnimationPlan plan = animationPlan(List.of(image), cell);
        if ((plan.composed() != null && !animatedTilesSupported())
                || !composedFits((long) width * height * plan.frameCount(), cell)) {
            return null;
        }
        var scope = new ComposedScope(atlas::setTextureEntry, sprite);
        try {
            var tiles = new ArrayList<TileRef>(width * height);
            for (int row = 0; row < height; row++) {
                for (int column = 0; column < width; column++) {
                    tiles.add(cellSprite(scope, image, column * cell, row * cell, cell, cell, set,
                            row + "_" + column));
                }
            }
            scope.commit();
            return new ReadModTexture(new ModCtmTexture(supported, sprite, width, height, tiles, joins),
                    null);
        } catch (RuntimeException e) {
            scope.abort();
            if (e instanceof ComposedBudgetExceeded) {
                return null;
            }
            throw e;
        }
    }

    /**
     * Whether {@code light} has a form CTM 1.0.2.31 reads ({@code AbstractTexture.parseLightValue}):
     * a number, or an object of {@code block} and {@code sky} numbers. The level itself is read from
     * the mod's own texture when a state is taken, so Facet lights a quad exactly as the mod does.
     */
    static boolean lightValue(com.google.gson.JsonElement light) {
        if (light.isJsonPrimitive()) {
            return light.getAsJsonPrimitive().isNumber();
        }
        if (!light.isJsonObject()) {
            return false;
        }
        for (var entry : light.getAsJsonObject().entrySet()) {
            if (!Set.of("block", "sky").contains(entry.getKey()) || !entry.getValue().isJsonPrimitive()
                    || !entry.getValue().getAsJsonPrimitive().isNumber()) {
                return false;
            }
        }
        return true;
    }

    /**
     * The join options of a {@code ctm} texture ({@code TextureCTM}'s {@code extra} keys), or null
     * when they use a form Facet does not draw: {@code use_actual_state} (Facet compares the stored
     * states), or a {@code connect_to} entry beyond a block and a property predicate.
     */
    static ModCtmTexture.Joins joinsOf(JsonObject extra) {
        try {
            if (extra.has("use_actual_state") && extra.get("use_actual_state").getAsBoolean()) {
                return null;
            }
            boolean ignoreStates = extra.has("ignore_states") && extra.get("ignore_states").getAsBoolean();
            Boolean connectInside = extra.has("connect_inside") ? extra.get("connect_inside").getAsBoolean() : null;
            var connectTo = new ArrayList<ModCtmTexture.ConnectTo>();
            if (extra.has("connect_to")) {
                var value = extra.get("connect_to");
                var entries = new ArrayList<com.google.gson.JsonElement>();
                if (value.isJsonArray()) {
                    value.getAsJsonArray().forEach(entries::add);
                } else {
                    entries.add(value);
                }
                for (var element : entries) {
                    ModCtmTexture.ConnectTo entry = connectToOf(element);
                    if (entry == null) {
                        return null;
                    }
                    connectTo.add(entry);
                }
                if (connectTo.isEmpty()) {
                    return null;
                }
            }
            return new ModCtmTexture.Joins(ignoreStates, connectInside, connectTo);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * {@link #joinsOf(JsonObject)} for a texture of the given type: Chisel's {@code sctm}
     * ({@code BlockRenderTypeSimpleCTM}) turns the obscured-face check off whatever the texture or
     * the mod's setting says, so it always joins through a covered face.
     */
    static ModCtmTexture.Joins joinsOf(ModCtmTexture.Type type, JsonObject extra) {
        ModCtmTexture.Joins joins = joinsOf(extra);
        if (joins == null || type != ModCtmTexture.Type.SIMPLE) {
            return joins;
        }
        return new ModCtmTexture.Joins(joins.ignoreStates(), true, joins.connectTo());
    }

    /** One {@code connect_to} entry: {@code {"block": name}} with an optional {@code "predicate"}. */
    private static ModCtmTexture.ConnectTo connectToOf(com.google.gson.JsonElement element) {
        if (!element.isJsonObject()) {
            return null;
        }
        JsonObject object = element.getAsJsonObject();
        if (!object.has("block") || !onlyKnownKeys(object, CONNECT_TO_KEYS)) {
            return null;
        }
        String block = new ResourceLocation(object.get("block").getAsString()).toString();
        var properties = new HashMap<String, Set<String>>();
        if (object.has("predicate")) {
            // CTM's BlockstatePredicateParser reads one {property: values} object, or a list of
            // them that must all hold (Twilight Forest's twisted stone caps). Facet matches each
            // property against its values; a comparison ("compare_func"), a deferred or default
            // value, or an object of several properties stays with the mod.
            var predicate = object.get("predicate");
            var parts = new ArrayList<com.google.gson.JsonElement>();
            if (predicate.isJsonArray()) {
                predicate.getAsJsonArray().forEach(parts::add);
            } else {
                parts.add(predicate);
            }
            if (parts.isEmpty()) {
                return null;
            }
            for (var part : parts) {
                if (!part.isJsonObject() || part.getAsJsonObject().entrySet().size() != 1) {
                    return null;
                }
                var property = part.getAsJsonObject().entrySet().iterator().next();
                if (Set.of("compare_func", "defer", "default").contains(property.getKey())) {
                    return null;
                }
                var values = new HashSet<String>();
                var value = property.getValue();
                if (value.isJsonArray()) {
                    for (var each : value.getAsJsonArray()) {
                        if (!each.isJsonPrimitive()) {
                            return null;
                        }
                        values.add(each.getAsString());
                    }
                } else if (value.isJsonPrimitive()) {
                    values.add(value.getAsString());
                } else {
                    return null;
                }
                // The same property twice must match both lists.
                var earlier = properties.get(property.getKey());
                if (earlier != null) {
                    values.retainAll(earlier);
                }
                properties.put(property.getKey(), Set.copyOf(values));
            }
        }
        return new ModCtmTexture.ConnectTo(block, properties);
    }

    /** Whether the {@code .mcmeta} beside {@code png} carries an {@code animation} section only. */
    private static boolean animationOnlyMetadata(IResourceManager resources, String png) {
        try (var resource = resources.getResource(location(png + ".mcmeta"));
             var reader = new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8)) {
            var parsed = new JsonParser().parse(reader);
            return parsed.isJsonObject()
                    && onlyKnownKeys(parsed.getAsJsonObject(), ANIMATION_ONLY_KEYS);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * A joined or pillar texture: the base sprite (a pillar's cap) plus a sheet whose quarters
     * are the compact sources, in row-major order. The CTM mod samples both by fraction of the
     * sprite, so their sizes need not match: the tiles are built at {@link #joinedTileSize},
     * the smaller picture enlarged pixel for pixel. Null when either picture is missing or the
     * sizes do not fit, which leaves the texture with the CTM mod. The sources are staged in
     * {@code scope} with the rest of the texture, charged per unique tile like any composed
     * sprite they pin.
     */
    private static ModCtmTexture joinedTexture(TextureMap atlas, IResourceManager resources, SourceImage image,
                                               String png, String sprite, String sheet, String set, int mipLevels,
                                               ModCtmTexture.Type type, ComposedScope scope)
            throws IOException {
        ResourceLocation sheetName = new ResourceLocation(sheet);
        ResourceLocation sheetPng = new ResourceLocation(sheetName.getNamespace(),
                "textures/" + sheetName.getPath() + ".png");
        SourceImage joined = readSourceImage(resources, sheetPng);
        if (image == null || joined == null) {
            return null;
        }
        int size = joinedTileSize(image.width(), image.height(), joined.width(), joined.height());
        if (size == 0) {
            return null;
        }
        // A joined texture composes 47 tiles from its two sources, on their shared or combined
        // timeline; a pillar draws its five sources directly, each on its own timeline, so
        // differing cap and sheet timelines need no combining and its gross frame guard is
        // the cap's frames plus four quarters of the sheet's.
        boolean pillar = type == ModCtmTexture.Type.PILLAR;
        AnimationPlan plan = animationPlan(List.of(image, joined), size);
        long tileFrames = pillar
                ? animationPlan(List.of(image), size).frameCount()
                        + 4L * animationPlan(List.of(joined), size).frameCount()
                : 47L * plan.frameCount();
        if ((!pillar && plan.conflict())
                || ((image.animation() != null || joined.animation() != null)
                        && !animatedTilesSupported())
                || !composedFits(tileFrames, size)) {
            return null;
        }
        var tiles = new ArrayList<TileRef>(5);
        if (image.width() == size) {
            // The base sprite itself, animating on its own timeline; a joined texture's
            // composed tiles combine it with the sheet's, a pillar's cap is drawn as it is.
            tiles.add(TileRef.sprite(png));
            scope.defer(() -> atlas.setTextureEntry(new PackSprite(location(png), mipLevels)));
        } else {
            tiles.add(cellSprite(scope, image, 0, 0, image.width(), size, set, "base"));
        }
        // The sheet's quarters in row-major order: for a joined texture the compact sources
        // (joined, vertical, horizontal, inner corner), for a pillar its four quarters. Each
        // quarter is composed per frame on the sheet's timeline, so an animated sheet animates
        // its tiles in place, and a joined texture combines them with the base's timeline when
        // the two differ.
        int quarter = joined.width() / 2;
        for (int q = 0; q < 4; q++) {
            tiles.add(cellSprite(scope, joined, (q & 1) * quarter, (q >> 1) * quarter, quarter, size, set,
                    "source" + q));
        }
        return new ModCtmTexture(type, sprite, 1, 1, tiles);
    }

    /**
     * The joined pairs ({@code base|sheet}) that loaded CTM models set through
     * {@code ctm_overrides}, read from Forge's model cache before the atlas stitches. A pair any
     * model uses with more than a plain {@code ctm} type (a layer, extra options, a replaced
     * sprite) is left out, as is everything when the models cannot be read: states that use
     * such a pair stay on the dynamic route.
     */
    private static Map<String, String[]> scanModelOverrides() {
        var pairs = new HashMap<String, String[]>();
        var refused = new HashSet<String>();
        try {
            ClassLoader loader = CtmAtlas.class.getClassLoader();
            Class<?> ctmClass = Class.forName("team.chisel.ctm.client.model.ModelCTM", false, loader);
            Class<?> metaClass = Class.forName("team.chisel.ctm.client.texture.IMetadataSectionCTM", false, loader);
            var getType = metaClass.getMethod("getType");
            var getLayer = metaClass.getMethod("getLayer");
            var getAdditional = metaClass.getMethod("getAdditionalTextures");
            var getExtra = metaClass.getMethod("getExtraData");
            var metaField = ctmClass.getDeclaredField("metaOverrides");
            var rawField = ctmClass.getDeclaredField("overrides");
            var infoField = ctmClass.getDeclaredField("modelinfo");
            Class<?> weighted = Class.forName("net.minecraftforge.client.model.ModelLoader$WeightedRandomModel",
                    false, loader);
            var modelsField = weighted.getDeclaredField("models");
            var cacheField = net.minecraftforge.client.model.ModelLoaderRegistry.class.getDeclaredField("cache");
            for (var field : List.of(metaField, rawField, infoField, modelsField, cacheField)) {
                field.setAccessible(true);
            }
            var todo = new java.util.ArrayDeque<Object>(((Map<?, ?>) cacheField.get(null)).values());
            var seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            while (!todo.isEmpty()) {
                Object model = todo.pop();
                if (!seen.add(model)) {
                    continue;
                }
                if (weighted.isInstance(model)) {
                    for (Object inner : (List<?>) modelsField.get(model)) {
                        if (inner != null) {
                            todo.push(inner);
                        }
                    }
                    continue;
                }
                if (!ctmClass.isInstance(model)) {
                    continue;
                }
                var metas = (Map<?, ?>) metaField.get(model);
                if (metas == null || metas.isEmpty()) {
                    continue;
                }
                var raw = (Map<?, ?>) rawField.get(model);
                var info = (net.minecraft.client.renderer.block.model.ModelBlock) infoField.get(model);
                Function<String, String> resolve = info::resolveTextureName;
                var faces = new ArrayList<net.minecraft.client.renderer.block.model.BlockPartFace>();
                for (var part : info.getElements()) {
                    faces.addAll(part.mapFaces.values());
                }
                for (var entry : metas.entrySet()) {
                    int tint = ((Number) entry.getKey()).intValue();
                    Object meta = entry.getValue();
                    Object type = getType.invoke(meta);
                    var extra = (JsonObject) getExtra.invoke(meta);
                    var more = (ResourceLocation[]) getAdditional.invoke(meta);
                    Object json = raw == null ? null : raw.get(tint);
                    String sheet = more != null && more.length == 1 ? textureName(resolve, more[0].getPath().startsWith("#")
                            ? more[0].getPath() : more[0].toString()) : null;
                    boolean plain = sheet != null && type != null
                            && type.getClass().getName().equals("team.chisel.ctm.client.texture.type.TextureTypeCTM")
                            && getLayer.invoke(meta) == null && (extra == null || extra.entrySet().isEmpty())
                            && !(json instanceof JsonObject object && object.has("texture"));
                    for (String base : tintTextures(faces, resolve, tint)) {
                        String key = base + "|" + sheet;
                        if (plain) {
                            pairs.putIfAbsent(key, new String[] {base, sheet});
                        } else {
                            refused.add(key);
                        }
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOGGER.warn("Unable to read the CTM mod's model overrides; the blocks that use them stay with the CTM mod", e);
            return Map.of();
        }
        pairs.keySet().removeAll(refused);
        return pairs;
    }

    /** One {@code ctm_overrides} entry of a model file: the tinted face's texture and the sheet, either may be a variable. */
    record OverrideRef(String base, String sheet, boolean plain) {
    }

    /** A model file's joined overrides and its own {@code textures}. */
    record ModelOverrides(List<OverrideRef> refs, JsonObject textures) {
    }

    /** One place a blockstate file uses a model, with the {@code textures} it gives it. */
    record ModelUse(String model, JsonObject textures) {
    }

    /**
     * The joined pairs that model files set through {@code ctm_overrides}, read from the files
     * themselves: models load lazily under some mods (VintageFix), after the atlas stitches, so
     * the loaded models cannot be asked. Each blockstate use of such a model fills the model's
     * texture variables; each state is still checked against its baked model before Facet draws
     * it, so a pair no block turns out to use only costs atlas space.
     */
    private static void scanModelFiles(IResourceManager resources, Set<String> models, Set<String> blockstates,
                                       Map<String, String[]> pairs, Set<String> refused) {
        var overrides = new HashMap<String, ModelOverrides>();
        for (String path : models) {
            JsonObject model = readJson(resources, path, "ctm_overrides");
            if (model == null) {
                continue;
            }
            List<OverrideRef> refs;
            try {
                refs = overrideRefs(model);
            } catch (RuntimeException e) {
                // A malformed model file stays with the CTM mod instead of aborting atlas reload.
                LOGGER.debug("Leaving CTM model overrides in {} to the CTM mod", path, e);
                continue;
            }
            if (!refs.isEmpty()) {
                // assets/<namespace>/models/<path>.json
                int folder = path.indexOf('/', "assets/".length());
                String name = path.substring("assets/".length(), folder) + ":"
                        + path.substring(folder + "/models/".length(), path.length() - ".json".length());
                overrides.put(name, new ModelOverrides(refs,
                        model.get("textures") instanceof JsonObject own ? own : new JsonObject()));
            }
        }
        if (overrides.isEmpty()) {
            return;
        }
        var uses = new ArrayList<ModelUse>();
        for (String path : blockstates) {
            JsonObject state = readJson(resources, path, "model");
            if (state == null) {
                continue;
            }
            var fileUses = new ArrayList<ModelUse>();
            try {
                modelUses(state, fileUses);
            } catch (RuntimeException e) {
                // A malformed blockstate file stays with the CTM mod; keep no partial uses.
                LOGGER.debug("Leaving CTM model uses in {} to the CTM mod", path, e);
                continue;
            }
            uses.addAll(fileUses);
        }
        overridePairs(overrides, uses, pairs, refused);
    }

    /** Pairs each blockstate use of a model with joined overrides, filling the model's variables. */
    static void overridePairs(Map<String, ModelOverrides> overrides, List<ModelUse> uses,
                              Map<String, String[]> pairs, Set<String> refused) {
        for (ModelUse use : uses) {
            String modelName = blockModelName(use.model());
            ModelOverrides model = modelName == null ? null : overrides.get(modelName);
            if (model == null) {
                continue;
            }
            var textures = new JsonObject();
            model.textures().entrySet().forEach(entry -> textures.add(entry.getKey(), entry.getValue()));
            use.textures().entrySet().forEach(entry -> textures.add(entry.getKey(), entry.getValue()));
            for (OverrideRef ref : model.refs()) {
                String base = fillVariable(textures, ref.base());
                String sheet = fillVariable(textures, ref.sheet());
                if (base == null || sheet == null) {
                    continue;
                }
                String key = base + "|" + sheet;
                if (ref.plain()) {
                    pairs.putIfAbsent(key, new String[] {base, sheet});
                } else {
                    refused.add(key);
                }
            }
        }
    }

    /**
     * A blockstate's model name as a model file name: Forge's format names block models without
     * the {@code block/} folder ({@code chisel:cube_ctm}), vanilla's with it; null when the
     * model name cannot form a resource location.
     */
    static String blockModelName(String model) {
        try {
            var location = new ResourceLocation(model);
            String path = location.getPath().startsWith("block/")
                    ? location.getPath() : "block/" + location.getPath();
            return location.getNamespace() + ":" + path;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static JsonObject readJson(IResourceManager resources, String path, String mustContain) {
        try (var resource = resources.getResource(location(path))) {
            String text = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!text.contains(mustContain)) {
                return null;
            }
            var parsed = new JsonParser().parse(text);
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** A string primitive from untrusted JSON, or null for any other shape. */
    private static String jsonString(com.google.gson.JsonElement value) {
        return value instanceof com.google.gson.JsonPrimitive primitive && primitive.isString()
                ? primitive.getAsString() : null;
    }

    /** An integer number primitive from untrusted JSON, or null for any other shape. */
    private static Integer jsonInt(com.google.gson.JsonElement value) {
        if (!(value instanceof com.google.gson.JsonPrimitive primitive) || !primitive.isNumber()) {
            return null;
        }
        try {
            return primitive.getAsInt();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Whether every entry of an untrusted JSON array is a string primitive. */
    private static boolean jsonStringArray(JsonArray array) {
        for (var entry : array) {
            if (jsonString(entry) == null) {
                return false;
            }
        }
        return true;
    }

    /** The joined {@code ctm_overrides} of one model file, by the texture of each face with the override's tint. */
    static List<OverrideRef> overrideRefs(JsonObject model) {
        var out = new ArrayList<OverrideRef>();
        if (!(model.get("ctm_overrides") instanceof JsonObject overrides)
                || !(model.get("elements") instanceof JsonArray elements)) {
            return out;
        }
        for (var entry : overrides.entrySet()) {
            Integer parsedTint = parseTintKey(entry.getKey());
            if (parsedTint == null || !(entry.getValue() instanceof JsonObject override)) {
                continue;
            }
            int tint = parsedTint;
            String type = jsonString(override.get("type"));
            if (!"ctm".equalsIgnoreCase(type)
                    || !(override.get("textures") instanceof JsonArray textures) || textures.size() == 0
                    || !jsonStringArray(textures)) {
                continue;
            }
            boolean plain = textures.size() == 1 && onlyKnownKeys(override, OVERRIDE_KEYS);
            String sheet = jsonString(textures.get(0));
            for (var element : elements) {
                if (!(element instanceof JsonObject part) || !(part.get("faces") instanceof JsonObject faces)) {
                    continue;
                }
                for (var face : faces.entrySet()) {
                    if (!(face.getValue() instanceof JsonObject f) || !f.has("texture")
                            || !f.has("tintindex")) {
                        continue;
                    }
                    Integer faceTint = jsonInt(f.get("tintindex"));
                    String texture = jsonString(f.get("texture"));
                    if (faceTint != null && faceTint == tint && texture != null) {
                        out.add(new OverrideRef(texture, sheet, plain));
                    }
                }
            }
        }
        return out;
    }

    /**
     * A {@code ctm_overrides} key as a tint index, or null when it is not one. Model files key
     * overrides by the plain decimal tint ({@code "0"}, {@code "-1"}); bare
     * {@code Integer.parseInt} also lands {@code "+0"}, {@code "-0"} and Arabic-Indic/fullwidth
     * digit keys on a real tint, so a second entry under such a spelling would join (or refuse)
     * that tint's faces alongside the canonical entry. Those spellings are skipped like a
     * garbled key already was, leaving the block with the CTM mod; leading zeros keep working.
     */
    private static Integer parseTintKey(String key) {
        int start = key.startsWith("-") ? 1 : 0;
        if (start == key.length()) {
            return null;
        }
        boolean zero = true;
        for (int i = start; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c < '0' || c > '9') {
                return null;
            }
            zero &= c == '0';
        }
        if (start == 1 && zero) {
            return null;
        }
        try {
            return Integer.parseInt(key);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Every model a blockstate file uses, with the textures it gives it: Forge's {@code defaults}
     * apply to every variant, and a nested variant adds to what encloses it.
     */
    static void modelUses(JsonObject state, List<ModelUse> uses) {
        JsonObject defaults = state.get("defaults") instanceof JsonObject d ? d : new JsonObject();
        String model = jsonString(defaults.get("model"));
        JsonObject textures = defaults.get("textures") instanceof JsonObject t ? t : new JsonObject();
        for (String key : List.of("variants", "multipart")) {
            if (state.has(key)) {
                walkModelUses(state.get(key), model, textures, uses);
            }
        }
    }

    private static void walkModelUses(com.google.gson.JsonElement element, String model, JsonObject textures,
                                      List<ModelUse> uses) {
        if (element instanceof JsonArray array) {
            for (var item : array) {
                walkModelUses(item, model, textures, uses);
            }
            return;
        }
        if (!(element instanceof JsonObject object)) {
            return;
        }
        String own = model;
        if (object.has("model")) {
            own = jsonString(object.get("model"));
            if (own == null) {
                // A variant with a malformed model field stays with the CTM mod.
                return;
            }
        }
        JsonObject merged = textures;
        if (object.has("textures")) {
            if (!(object.get("textures") instanceof JsonObject more)) {
                // A variant with a malformed textures field stays with the CTM mod.
                return;
            }
            merged = new JsonObject();
            for (var entry : textures.entrySet()) {
                merged.add(entry.getKey(), entry.getValue());
            }
            for (var entry : more.entrySet()) {
                merged.add(entry.getKey(), entry.getValue());
            }
        }
        if (own != null && (object.has("model") || object.has("textures"))) {
            uses.add(new ModelUse(own, merged));
        }
        for (var entry : object.entrySet()) {
            if (!entry.getKey().equals("textures") && !entry.getKey().equals("model")) {
                walkModelUses(entry.getValue(), own, merged, uses);
            }
        }
    }

    /** A resource location string, or null when the untrusted text cannot form one. */
    private static String resourceName(String name) {
        try {
            return new ResourceLocation(name).toString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** A texture reference filled from a blockstate's {@code textures}; null when a variable stays unfilled. */
    static String fillVariable(JsonObject textures, String ref) {
        if (!ref.startsWith("#")) {
            return resourceName(ref);
        }
        var value = textures.get(ref.substring(1));
        String name = jsonString(value);
        if (name == null || name.startsWith("#")) {
            return null;
        }
        return resourceName(name);
    }

    /**
     * The sprite a model's texture reference names, or null when it resolves to nothing.
     * {@code resolve} is the model's {@code ModelBlock.resolveTextureName}.
     */
    static String textureName(Function<String, String> resolve, String name) {
        String resolved = name.startsWith("#") ? resolve.apply(name.substring(1)) : name;
        return resolved == null || resolved.startsWith("#") || resolved.equals("missingno")
                ? null : new ResourceLocation(resolved).toString();
    }

    /** The sprites of a model's faces with a tint index. */
    static Set<String> tintTextures(java.util.Collection<net.minecraft.client.renderer.block.model.BlockPartFace> faces,
                                    Function<String, String> resolve, int tint) {
        var names = new LinkedHashSet<String>();
        for (var face : faces) {
            if (face.tintIndex == tint) {
                String name = textureName(resolve, face.texture);
                if (name != null) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    /**
     * One {@code cell}-pixel square of a source, enlarged to {@code size} pixels and registered
     * as its own sprite - animated on the source's own timeline when there is one, composed per
     * frame, so vanilla's animation pass and the atlas mirror animate it in place and the
     * visible-only gate's ledger (which keys on the sampled texture index) covers it like any
     * animated sprite.
     */
    private static TileRef cellSprite(ComposedScope scope, SourceImage image, int x, int y, int cell, int size,
                                      String set, String name) {
        var tile = TileRef.sprite("assets/facet/ctm_mod/" + set + "/" + name + ".png");
        ComposedAnimation composed = animationPlan(List.of(image), size).composed();
        if (composed == null) {
            return scope.register(tile, size,
                    List.of(enlargedCell(image.frameFor(0), x, y, cell, size)), null);
        } else {
            var framePixels = new ArrayList<int[]>(composed.frameCount());
            for (var frame : composed.frames()) {
                var selection = frame.get(0);
                int[] pixels = enlargedCell(image.frameFor(selection.frame()), x, y, cell, size);
                if (selection.blended()) {
                    blendPixels(pixels,
                            enlargedCell(image.frameFor(selection.nextFrame()), x, y, cell, size),
                            selection);
                }
                framePixels.add(pixels);
            }
            return scope.register(tile, size, framePixels, composed);
        }
    }

    private static List<TileRef> composeModSources(TextureMap atlas, IResourceManager resources,
                                                   ModCtmTexture texture, String set, ComposedScope scope) {
        var images = new ArrayList<SourceImage>(5);
        for (TileRef tile : texture.tiles()) {
            TextureAtlasSprite source = null;
            // A deduped source may alias a composed tile from either generated tree. This
            // texture's own sources are still staged, not yet in the atlas.
            if (isComposedTilePath(tile.path())) {
                source = scope.stagedSprite(spriteName(location(tile.path())));
                if (source == null) {
                    source = atlas.getTextureExtry(spriteName(location(tile.path())));
                }
            }
            if (source instanceof CompactSprite compact) {
                images.add(compact.sourceImage());
            } else {
                try {
                    SourceImage image = readSourceImage(resources, location(tile.path()));
                    if (image == null) {
                        throw new IllegalStateException("Unreadable CTM source " + tile.path() + ".");
                    }
                    images.add(image);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
        // The sources are all the tile size (joinedTexture enlarged the smaller ones).
        int size = images.get(0).width();
        for (SourceImage image : images) {
            if (image.width() != size || image.height() != size) {
                throw new IllegalStateException("CTM sources of different sizes in set " + set + ".");
            }
        }
        if (animationPlan(images, size).conflict()) {
            throw new IllegalStateException(
                    "CTM sources whose animation timelines cannot be combined in set " + set + ".");
        }
        return composeImages(scope, texture.tiles(), images, size, set);
    }

    /**
     * The 47 tiles of a CTM mod {@code edges} texture, plus its obscured tile
     * at index 47: each slot's tile is composed quadrant by quadrant from the
     * base sprite and the sheet's 16 submap cells, per
     * {@link ModCtmTexture#edgesQuadrants} (CTM 1.0.2.31's {@code CTMLogic} /
     * {@code CTMLogicEdges}). A slot whose quadrants are exactly the base
     * sprite's four quadrants keeps naming the base sprite itself. Null -
     * the texture stays with the CTM mod - when a picture is missing, the
     * shapes do not fit (base square and even, sheet square divisible by 4,
     * obscured sprite enlarging whole-factor to the base size), any source
     * is animated (an animated edges texture stays with the mod in this
     * form), or the composed tiles do not fit the per-texture guard.
     */
    private static List<TileRef> composeEdges(TextureMap atlas, IResourceManager resources,
                                              SourceImage image, String png, String sprite,
                                              String sheet, String obscured, String set,
                                              int mipLevels, ComposedScope scope)
            throws IOException {
        ResourceLocation sheetName = new ResourceLocation(sheet);
        SourceImage sheetImage = readSourceImage(resources, new ResourceLocation(
                sheetName.getNamespace(), "textures/" + sheetName.getPath() + ".png"));
        ResourceLocation obscuredName = new ResourceLocation(obscured);
        SourceImage obscuredImage = readSourceImage(resources, new ResourceLocation(
                obscuredName.getNamespace(), "textures/" + obscuredName.getPath() + ".png"));
        if (sheetImage == null || obscuredImage == null
                || image.animation() != null || sheetImage.animation() != null
                || obscuredImage.animation() != null) {
            return null;
        }
        int size = image.width();
        if (size <= 0 || size != image.height() || size % 2 != 0
                || sheetImage.width() != sheetImage.height() || sheetImage.width() % 4 != 0
                || obscuredImage.width() != obscuredImage.height()
                || obscuredImage.width() <= 0 || size % obscuredImage.width() != 0
                || !composedFits(47L, size)) {
            return null;
        }
        int half = size / 2;
        int cell = sheetImage.width() / 4;
        BufferedImage base = image.frameFor(0);
        BufferedImage sheetPixels = sheetImage.frameFor(0);
        var tiles = new ArrayList<TileRef>(48);
        boolean baseDeferred = false;
        for (int slot = 0; slot < CtmNeighbourhood.distinctTiles(); slot++) {
            int[] quadrants = ModCtmTexture.edgesQuadrants(slot);
            if (quadrants[0] == 16 && quadrants[1] == 17 && quadrants[2] == 18 && quadrants[3] == 19) {
                if (!baseDeferred) {
                    scope.defer(() -> atlas.setTextureEntry(new PackSprite(location(png), mipLevels)));
                    baseDeferred = true;
                }
                tiles.add(TileRef.sprite(png));
                continue;
            }
            int[] pixels = new int[size * size];
            for (int q = 0; q < 4; q++) {
                int x = (q & 1) * half;
                int y = (q >> 1) * half;
                int submap = quadrants[q];
                if (submap >= 16) {
                    int bx = submap == 17 || submap == 19 ? half : 0;
                    int by = submap >= 18 ? half : 0;
                    base.getRGB(bx, by, half, half, pixels, y * size + x, size);
                } else {
                    int cx = (submap % 4) * cell;
                    int cy = (submap / 4) * cell;
                    int[] source = new int[cell * cell];
                    sheetPixels.getRGB(cx, cy, cell, cell, source, 0, cell);
                    for (int row = 0; row < half; row++) {
                        for (int column = 0; column < half; column++) {
                            pixels[(y + row) * size + x + column] =
                                    source[(row * cell / half) * cell + column * cell / half];
                        }
                    }
                }
            }
            var tile = TileRef.sprite("assets/facet/ctm_generated/" + set + "/edges" + slot + ".png");
            tiles.add(scope.register(tile, size, List.of(pixels), null));
        }
        tiles.add(cellSprite(scope, obscuredImage, 0, 0, obscuredImage.width(), size, set, "obscured"));
        return List.copyOf(tiles);
    }

    /**
     * The 47 tiles of a CTM mod {@code edges_full} texture, plus its obscured
     * tile at index 47: each slot's tile is the base sprite (the slot has no
     * connections) or the one sheet cell {@link ModCtmTexture#edgesFullSlotCell}
     * picks, stretched over the whole tile, and the obscured tile is the
     * stretched centre cell. At most 17 distinct sprites are registered (the
     * base, the 16 cells and the whole sheet), shared by every slot that
     * picks them. Null - the texture stays with the CTM mod - when a picture
     * is missing, the shapes do not fit (base square and even, sheet square
     * divisible by 4, each sheet cell - and the whole sheet, for the slot
     * that draws it whole - enlarging whole-factor to the base size), any
     * source is animated (as with {@code edges}), or the tiles do not fit
     * the per-texture guard.
     */
    private static List<TileRef> composeEdgesFull(TextureMap atlas, IResourceManager resources,
                                                  SourceImage image, String png, String sprite,
                                                  String sheet, String set,
                                                  int mipLevels, ComposedScope scope)
            throws IOException {
        ResourceLocation sheetName = new ResourceLocation(sheet);
        SourceImage sheetImage = readSourceImage(resources, new ResourceLocation(
                sheetName.getNamespace(), "textures/" + sheetName.getPath() + ".png"));
        if (sheetImage == null || image.animation() != null || sheetImage.animation() != null) {
            return null;
        }
        int size = image.width();
        int cell = sheetImage.width() / 4;
        if (size <= 0 || size != image.height() || size % 2 != 0
                || sheetImage.width() != sheetImage.height() || sheetImage.width() % 4 != 0
                || !cellEnlargesTo(cell, size)
                || !composedFits(17L, size)) {
            return null;
        }
        var cells = new TileRef[17];
        boolean baseDeferred = false;
        var tiles = new ArrayList<TileRef>(48);
        for (int slot = 0; slot < CtmNeighbourhood.distinctTiles(); slot++) {
            int pick = ModCtmTexture.edgesFullSlotCell(slot);
            if (pick < 0) {
                if (!baseDeferred) {
                    scope.defer(() -> atlas.setTextureEntry(new PackSprite(location(png), mipLevels)));
                    baseDeferred = true;
                }
                tiles.add(TileRef.sprite(png));
                continue;
            }
            if (cells[pick] == null) {
                if (pick == ModCtmTexture.EDGES_FULL_WHOLE_SHEET) {
                    // The whole sheet is enlarged as one cell, so it needs the same
                    // whole-factor fit the sheet's cells were checked against above;
                    // the caller aborts the scope when this returns null.
                    if (!cellEnlargesTo(sheetImage.width(), size)) {
                        return null;
                    }
                    cells[pick] = cellSprite(scope, sheetImage, 0, 0, sheetImage.width(), size,
                            set, "fullsheet");
                } else {
                    cells[pick] = cellSprite(scope, sheetImage, (pick % 4) * cell,
                            (pick / 4) * cell, cell, size, set, "full" + pick);
                }
            }
            tiles.add(cells[pick]);
        }
        int obscured = ModCtmTexture.EDGES_FULL_OBSCURED_CELL;
        if (cells[obscured] == null) {
            cells[obscured] = cellSprite(scope, sheetImage, (obscured % 4) * cell,
                    (obscured / 4) * cell, cell, size, set, "full" + obscured);
        }
        tiles.add(cells[obscured]);
        return List.copyOf(tiles);
    }

    /**
     * The pixel size of a joined texture's tiles: the larger of the square base and a quarter of
     * the square sheet, when both enlarge to it by a whole factor and it splits into quarters; 0
     * otherwise. 16 and 32 give 16; Twilight Forest's castle door rune, a 32 base with a 32 sheet,
     * gives 32.
     */
    static int joinedTileSize(int baseWidth, int baseHeight, int sheetWidth, int sheetHeight) {
        if (baseWidth <= 0 || baseWidth != baseHeight || sheetWidth != sheetHeight || sheetWidth % 2 != 0) {
            return 0;
        }
        int quarter = sheetWidth / 2;
        int size = Math.max(baseWidth, quarter);
        return quarter > 0 && size % 2 == 0 && size % baseWidth == 0 && size % quarter == 0 ? size : 0;
    }

    /**
     * The pixel size of one cell of a texture the CTM mod splits into {@code width} by
     * {@code height} square cells (pattern, random, {@code ar}, {@code ctmh}, {@code sctm}): the
     * mod samples cells by fraction, so a 64-pixel {@code ctmh} of an HD pack has 32-pixel cells.
     * 0 when the picture does not split into equal square cells of an even size.
     */
    static int gridCellSize(int imageWidth, int imageHeight, int width, int height) {
        if (width <= 0 || height <= 0 || imageWidth % width != 0 || imageHeight % height != 0) {
            return 0;
        }
        int cell = imageWidth / width;
        return cell > 0 && cell % 2 == 0 && imageHeight / height == cell ? cell : 0;
    }

    /**
     * Whether a {@code cell}-pixel square can be enlarged pixel for pixel to {@code size}
     * pixels: a positive {@code cell} no larger than {@code size} that divides it whole.
     * {@link #enlargedCell} divides {@code size} by {@code cell} and indexes the cell by
     * the quotient, so a cell larger than the size (an HD sheet on a small base) divides
     * by zero, and a cell that does not divide the size indexes past the cell; both are
     * shape mismatches to refuse, not enlargements.
     */
    static boolean cellEnlargesTo(int cell, int size) {
        return cell > 0 && cell <= size && size % cell == 0;
    }

    /**
     * The {@code cell}-pixel square of {@code image} at {@code (x, y)}, enlarged pixel for pixel to
     * {@code size} pixels ({@code size} a whole multiple of {@code cell}), as ARGB rows.
     */
    static int[] enlargedCell(BufferedImage image, int x, int y, int cell, int size) {
        int[] source = new int[cell * cell];
        image.getRGB(x, y, cell, cell, source, 0, cell);
        if (cell == size) {
            return source;
        }
        int scale = size / cell;
        int[] pixels = new int[size * size];
        for (int row = 0; row < size; row++) {
            for (int column = 0; column < size; column++) {
                pixels[row * size + column] = source[(row / scale) * cell + column / scale];
            }
        }
        return pixels;
    }

    /**
     * The plain model under a CTM mod model when Facet draws every texture of it itself
     * ({@link ModCtmTexture}), so the state can bake on the static route and Facet's CTM engine
     * picks the tiles at mesh time. Null keeps the state on the dynamic route: a model that is
     * not the CTM mod's own baked model, a model override Facet has not composed (or one that
     * replaces a sprite), a sprite drawn both with and without an override, or any quad whose
     * sprite has a CTM section Facet does not draw. A state taken with overrides records which
     * sprite shows which pair ({@link #statePairs}).
     */
    static IBakedModel staticCtmParent(IBakedModel model, IBlockState state) {
        Map<String, Boolean> known = modTextures;
        if ((known.isEmpty() && modPairDrawn.isEmpty()) || model == null || !extendsClass(model.getClass(),
                "team.chisel.ctm.client.model.AbstractCTMBakedModel")) {
            return null;
        }
        try {
            Object parent = model.getClass().getMethod("getParent").invoke(model);
            Object ctmModel = model.getClass().getMethod("getModel").invoke(model);
            if (!(parent instanceof IBakedModel plain) || ForgeBlockFaceData.isCtmContextModel(plain)
                    || replacesSprites(ctmModel)) {
                return null;
            }
            Set<String> pairs = boundPairs;
            var bySprite = new HashMap<String, String>();
            var unpaired = new HashSet<String>();
            // The CTM mod draws a quad in its texture's layer; Facet draws every quad of a state in
            // the one layer it gives the state, on the dynamic route as on the static one, so a
            // texture's layer changes nothing here. Its light does: the mod bakes it into the quad.
            var lights = new HashMap<String, Integer>();
            var overrideTexture = ctmModel.getClass().getMethod("getOverrideTexture", int.class, String.class);
            var handled = ctmModel.getClass().getMethod("getTexture", String.class);
            boolean anyCtm = false;
            for (int f = 0; f <= EnumFacing.VALUES.length; f++) {
                EnumFacing facing = f == EnumFacing.VALUES.length ? null : EnumFacing.VALUES[f];
                for (BakedQuad quad : everyVariantQuads(plain, state, facing)) {
                    if (quad.getSprite() == null) {
                        return null;
                    }
                    String name = quad.getSprite().getIconName();
                    // A model override wins over the sprite's own texture for a quad of its tint.
                    Object override = overrideTexture.invoke(ctmModel, quad.getTintIndex(), name);
                    if (override != null) {
                        String pair = pairOf(override);
                        if (pair == null || !pairs.contains(pair) || !pair.startsWith(name + "|")
                                || !pair.equals(bySprite.getOrDefault(name, pair))
                                || !sameLight(lights, name, lightOf(override))) {
                            return null;
                        }
                        bySprite.put(name, pair);
                        anyCtm = true;
                        continue;
                    }
                    unpaired.add(name);
                    // The CTM model keeps a texture for every sprite, a plain one it draws unchanged
                    // for a sprite without a CTM section; every sprite with a section must be one
                    // Facet draws.
                    Object texture = handled.invoke(ctmModel, name);
                    boolean ctm = known.containsKey(name);
                    // Known-drawn is not enough: bind can still drop the texture (a missing
                    // sprite), and then the state must keep the CTM mod's quads (#2099).
                    if (ctm ? !known.get(name) || !boundMods.contains(name)
                            : texture != null && !isPlainTexture(texture)) {
                        return null;
                    }
                    if (texture != null && !sameLight(lights, name, lightOf(texture))) {
                        return null;
                    }
                    anyCtm |= ctm;
                }
            }
            // Facet picks tiles per sprite and state, so a sprite one quad draws joined and
            // another draws plain stays with the mod.
            if (!anyCtm || !java.util.Collections.disjoint(bySprite.keySet(), unpaired)) {
                return null;
            }
            if (bySprite.isEmpty()) {
                statePairs.remove(state);
            } else {
                statePairs.put(state, Map.copyOf(bySprite));
            }
            lights.values().removeIf(light -> light == 0);
            return lights.isEmpty() ? plain : lit(plain, Map.copyOf(lights));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    /**
     * The light the CTM mod bakes into a quad drawn with {@code texture} ({@code AbstractTexture.makeQuad}
     * sets it when the texture has a {@code light}), as a {@link BlockFaceData#packBakedLight} pair; 0 for none.
     */
    /**
     * The quads of every variant a position can pick: each weighted variant, inside every part of a
     * multipart model that applies to the state. A quad of one variant only is still drawn there.
     */
    private static List<BakedQuad> everyVariantQuads(IBakedModel model, IBlockState state, EnumFacing facing) {
        if (model instanceof net.minecraft.client.renderer.block.model.WeightedBakedModel weighted) {
            var quads = new ArrayList<BakedQuad>();
            for (var variant : weighted.models) {
                quads.addAll(everyVariantQuads(variant.model, state, facing));
            }
            return quads;
        }
        if (model instanceof net.minecraft.client.renderer.block.model.MultipartBakedModel multipart) {
            var quads = new ArrayList<BakedQuad>();
            for (var selector : multipart.selectors.entrySet()) {
                if (selector.getKey().apply(state)) {
                    quads.addAll(everyVariantQuads(selector.getValue(), state, facing));
                }
            }
            return quads;
        }
        return model.getQuads(state, facing, 0L);
    }

    /** Whether a CTM mod texture is its {@code normal} type, which draws the sprite as it is. */
    private static boolean isPlainTexture(Object texture) {
        return texture.getClass().getName().equals("team.chisel.ctm.client.texture.render.TextureNormal");
    }

    private static int lightOf(Object texture) throws ReflectiveOperationException {
        Class<?> type = texture.getClass();
        while (type != null && !type.getName().equals("team.chisel.ctm.client.texture.render.AbstractTexture")) {
            type = type.getSuperclass();
        }
        if (type == null) {
            return 0;
        }
        var hasLight = type.getDeclaredField("hasLight");
        var block = type.getDeclaredField("blocklight");
        var sky = type.getDeclaredField("skylight");
        hasLight.setAccessible(true);
        block.setAccessible(true);
        sky.setAccessible(true);
        return hasLight.getBoolean(texture) ? BlockFaceData.packBakedLight(block.getInt(texture), sky.getInt(texture)) : 0;
    }

    /** Records a sprite's light; false when another quad drew the same sprite with a different light. */
    private static boolean sameLight(Map<String, Integer> lights, String sprite, int light) {
        Integer known = lights.putIfAbsent(sprite, light);
        return known == null || known == light;
    }

    private static boolean extendsClass(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            if (c.getName().equals(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a CTM {@code ModelCTM} replaces a quad's sprite through an override's
     * {@code texture}; true for anything unrecognised.
     */
    private static boolean replacesSprites(Object ctmModel) throws ReflectiveOperationException {
        if (ctmModel == null || !extendsClass(ctmModel.getClass(), "team.chisel.ctm.client.model.ModelCTM")) {
            return true;
        }
        Class<?> type = ctmModel.getClass();
        while (!type.getName().equals("team.chisel.ctm.client.model.ModelCTM")) {
            type = type.getSuperclass();
        }
        var field = type.getDeclaredField("spriteOverrides");
        field.setAccessible(true);
        return field.get(ctmModel) instanceof Map<?, ?> map && !map.isEmpty();
    }

    /** {@code base|sheet} of a plain joined CTM mod texture; null for any other kind. */
    private static String pairOf(Object texture) throws ReflectiveOperationException {
        if (!texture.getClass().getName().equals("team.chisel.ctm.client.texture.render.TextureCTM")) {
            return null;
        }
        Class<?> api = Class.forName("team.chisel.ctm.api.texture.ICTMTexture", false, CtmAtlas.class.getClassLoader());
        Object type = api.getMethod("getType").invoke(texture);
        var textures = (java.util.Collection<?>) api.getMethod("getTextures").invoke(texture);
        if (type == null || !type.getClass().getName().equals("team.chisel.ctm.client.texture.type.TextureTypeCTM")
                || api.getMethod("getLayer").invoke(texture) != null || textures.size() != 2) {
            return null;
        }
        var names = textures.iterator();
        return names.next() + "|" + names.next();
    }

    /** Which sprite shows which joined pair on a state Facet draws, or null for none. */
    static Map<String, String> statePairs(IBlockState state) {
        return statePairs.isEmpty() ? null : statePairs.get(state);
    }

    /** Axis shaders sample a single 16-pixel, cell-aligned region. */
    private static boolean fitsAxis(TextureAtlasSprite sprite) {
        return sprite.getIconWidth() == 16 && sprite.getIconHeight() == 16
                && (sprite.getOriginX() & 15) == 0 && (sprite.getOriginY() & 15) == 0;
    }

    static List<ScannedCtmRule> rulesRequiringGeneral(AtlasSpriteIndex sprites) {
        return rulesRequiringGeneral(sprites, () -> Minecraft.getMinecraft().getTextureMapBlocks());
    }

    static List<ScannedCtmRule> rulesRequiringGeneral(AtlasSpriteIndex sprites, Supplier<TextureMap> atlasSource) {
        if (stitchedRules.isEmpty() && modRules.isEmpty()) {
            return List.of();
        }
        TextureMap atlas = atlasSource.get();
        var general = new ArrayList<ScannedCtmRule>();
        collectRulesRequiringGeneral(general, stitchedRules, atlas, sprites);
        collectRulesRequiringGeneral(general, modRules.values(), atlas, sprites);
        return List.copyOf(general);
    }

    /**
     * The joined {@code ctm_overrides} pair rules whose composed tile needs the general path, by
     * {@code base|sheet}. A pair applies only to the states bound to it ({@link #statePairs}), so
     * it stays out of the global {@link #rulesRequiringGeneral} list.
     */
    static Map<String, ScannedCtmRule> pairRulesRequiringGeneral(AtlasSpriteIndex sprites) {
        return pairRulesRequiringGeneral(sprites, () -> Minecraft.getMinecraft().getTextureMapBlocks());
    }

    static Map<String, ScannedCtmRule> pairRulesRequiringGeneral(AtlasSpriteIndex sprites,
                                                                 Supplier<TextureMap> atlasSource) {
        if (modPairRules.isEmpty()) {
            return Map.of();
        }
        TextureMap atlas = atlasSource.get();
        var general = new HashMap<String, ScannedCtmRule>();
        for (var entry : modPairRules.entrySet()) {
            if (ruleRequiresGeneral(entry.getValue(), atlas, sprites)) {
                general.put(entry.getKey(), entry.getValue());
            }
        }
        return general.isEmpty() ? Map.of() : Map.copyOf(general);
    }

    private static void collectRulesRequiringGeneral(List<ScannedCtmRule> general,
                                                     Collection<ScannedCtmRule> rules,
                                                     TextureMap atlas, AtlasSpriteIndex sprites) {
        for (var rule : rules) {
            if (ruleRequiresGeneral(rule, atlas, sprites)) {
                general.add(rule);
            }
        }
    }

    private static boolean ruleRequiresGeneral(ScannedCtmRule rule, TextureMap atlas,
                                               AtlasSpriteIndex sprites) {
        if (rule.rule().method().isOverlayVariant()) {
            return false;
        }
        for (var tile : rule.tiles()) {
            if (tile.kind() != TileRef.Kind.SPRITE) {
                continue;
            }
            TextureAtlasSprite sprite = atlas.getAtlasSprite(spriteName(location(tile.path())));
            if (sprite != atlas.getMissingSprite()
                    && (!fitsAxis(sprite) || sprites.cellOutOfGrid(sprite))) {
                return true;
            }
        }
        return false;
    }

    static boolean requiresGeneral(List<ScannedCtmRule> rules, String block, String sprite, int dir) {
        for (var rule : rules) {
            if (matchesGeneralFace(rule, block, sprite, dir)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a face needs the general path: a global rule matches it, or the state's bound joined
     * pair for {@code sprite} has a general pair rule that matches. Pair overrides are state-scoped,
     * so an unbound state or another pair sharing the base sprite stays on the axis path.
     */
    static boolean requiresGeneralForState(List<ScannedCtmRule> rules,
                                           Map<String, ScannedCtmRule> pairRules,
                                           IBlockState state, String block, String sprite, int dir) {
        if (requiresGeneral(rules, block, sprite, dir)) {
            return true;
        }
        if (pairRules.isEmpty()) {
            return false;
        }
        Map<String, String> pairs = statePairs(state);
        String pair = pairs == null ? null : pairs.get(sprite);
        ScannedCtmRule rule = pair == null ? null : pairRules.get(pair);
        return rule != null && matchesGeneralFace(rule, block, sprite, dir);
    }

    private static boolean matchesGeneralFace(ScannedCtmRule rule, String block, String sprite, int dir) {
        return (rule.matchesTile(sprite) || rule.matchesBlock(block))
                && CtmResolver.faceMatches(rule.rule(), TerrainCtm.faceName(dir));
    }

    static TerrainCtm bind(AtlasSpriteIndex sprites, ForgeBlockFaceData data) {
        boundMods = Set.of();
        boundPairs = Set.of();
        if (stitchedRules.isEmpty() && modRules.isEmpty() && modPairRules.isEmpty()
                && stitchedEmissive.isEmpty()) {
            return null;
        }
        TextureMap atlas = Minecraft.getMinecraft().getTextureMapBlocks();
        Map<TileRef, TerrainCtm.Tile> tiles = new HashMap<>();
        for (var rule : stitchedRules) {
            for (var tile : rule.tiles()) {
                if (tile.kind() != TileRef.Kind.SPRITE || tiles.containsKey(tile)) {
                    continue;
                }
                TextureAtlasSprite sprite = atlas.getAtlasSprite(spriteName(location(tile.path())));
                if (sprite != atlas.getMissingSprite()) {
                    tiles.put(tile, new TerrainCtm.Tile(sprites.indexFor(sprite),
                            !fitsAxis(sprite) || sprites.cellOutOfGrid(sprite) ? -1 : sprites.cellFor(sprite)));
                }
            }
        }
        // CTM mod tiles are numbered when a face first draws them (see TerrainCtm#modTiles); only
        // their sprites are looked up here, so a texture missing one stays with the CTM mod.
        Map<TileRef, TextureAtlasSprite> modSprites = new HashMap<>();
        Map<Integer, TerrainCtm.ModTexture> mods = new HashMap<>();
        var bound = new HashSet<String>();
        for (var entry : modRules.entrySet()) {
            TextureAtlasSprite original = atlas.getAtlasSprite(entry.getKey());
            var mod = original == atlas.getMissingSprite() ? null
                    : modTexture(atlas, entry.getValue(), modDrawn.get(entry.getKey()), modSprites);
            if (mod != null) {
                mods.put(sprites.indexFor(original), mod);
                bound.add(entry.getKey());
            }
        }
        boundMods = Set.copyOf(bound);
        Map<String, TerrainCtm.ModTexture> pairs = new HashMap<>();
        for (var entry : modPairRules.entrySet()) {
            var mod = modTexture(atlas, entry.getValue(), modPairDrawn.get(entry.getKey()), modSprites);
            if (mod != null) {
                pairs.put(entry.getKey(), mod);
            }
        }
        boundPairs = Set.copyOf(pairs.keySet());
        Map<Integer, TerrainCtm.Tile> emissiveTiles = emissiveTiles(atlas, sprites);
        if (tiles.isEmpty() && mods.isEmpty() && pairs.isEmpty() && emissiveTiles.isEmpty()) {
            return null;
        }
        var numbered = new java.util.concurrent.ConcurrentHashMap<TileRef, TerrainCtm.Tile>();
        java.util.function.Function<TileRef, TerrainCtm.Tile> modTiles = ref -> {
            TextureAtlasSprite sprite = modSprites.get(ref);
            return sprite == null ? null : numbered.computeIfAbsent(ref, unused -> new TerrainCtm.Tile(
                    sprites.indexFor(sprite), !fitsAxis(sprite) || sprites.cellOutOfGrid(sprite)
                            ? -1 : sprites.cellFor(sprite)));
        };
        return new TerrainCtm(new McPatcherPackIndex(stitchedRules, List.of(), List.of()),
                i -> {
                    TextureAtlasSprite sprite = sprites.spriteAt(i);
                    return sprite == null ? null : sprite.getIconName();
                }, data::ctmBlockName, data::ctmMetadata, data::ctmMaterial, tiles, mods, pairs, modTiles,
                modSettings == null ? TerrainCtm.ModSettings.DEFAULT : modSettings, data::ctmProperty,
                emissiveTiles);
    }

    /**
     * Numbers the emissive sheets beside their base sprites (#2158). A base
     * texture is found under either of its two atlas names: the model sprite
     * name ({@code <namespace>:<path under textures/>}) for an ordinary block
     * texture, or the CTM tile sprite name for a tile Facet stitches itself -
     * so a CTM tile glows only from a sheet paired with the tile's own file.
     * A pair whose base or sheet sprite is missing from the atlas (an
     * unreadable sheet is refused by {@link PackSprite#load}) binds nothing
     * and the base renders plain, as before.
     */
    private static Map<Integer, TerrainCtm.Tile> emissiveTiles(TextureMap atlas, AtlasSpriteIndex sprites) {
        if (stitchedEmissive.isEmpty()) {
            return Map.of();
        }
        Map<Integer, TerrainCtm.Tile> out = new HashMap<>();
        for (var pair : stitchedEmissive.entrySet()) {
            TextureAtlasSprite sheet = atlas.getAtlasSprite(spriteName(location(pair.getValue())));
            if (sheet == atlas.getMissingSprite()) {
                continue;
            }
            TerrainCtm.Tile tile = new TerrainCtm.Tile(sprites.indexFor(sheet),
                    !fitsAxis(sheet) || sprites.cellOutOfGrid(sheet) ? -1 : sprites.cellFor(sheet));
            for (String baseName : baseSpriteNames(pair.getKey())) {
                TextureAtlasSprite base = atlas.getAtlasSprite(baseName);
                if (base != atlas.getMissingSprite()) {
                    out.put(sprites.indexFor(base), tile);
                }
            }
        }
        return Map.copyOf(out);
    }

    /** The atlas names a pack texture file can be stitched under (see {@link #emissiveTiles}). */
    private static List<String> baseSpriteNames(String basePath) {
        var names = new ArrayList<String>(2);
        names.add(spriteName(location(basePath)));
        String modelName = emissiveModelSpriteName(basePath);
        if (modelName != null) {
            names.add(modelName);
        }
        return names;
    }

    /**
     * The model sprite name ({@code <namespace>:<path under textures/>}) for
     * an {@code assets/<namespace>/textures/...} base path, or null when the
     * path is not in that shape. Scanned in place: the old
     * {@code split("/")} allocated a segment array and one string per
     * segment for every emissive pair at atlas reload, only to check the
     * first and third segments and rejoin the rest. The ruling is the
     * split's exactly: the namespace segment may be empty, interior empty
     * tail segments are kept, trailing separators contribute nothing (the
     * split dropped trailing empty segments, so a tail of only separators
     * is no tail at all), and a trailing {@code .png} is stripped.
     */
    static String emissiveModelSpriteName(String basePath) {
        int first = basePath.indexOf('/');
        int second = first < 0 ? -1 : basePath.indexOf('/', first + 1);
        int third = second < 0 ? -1 : basePath.indexOf('/', second + 1);
        if (first != "assets".length() || !basePath.startsWith("assets")
                || third < 0 || third - second != "textures".length() + 1
                || !basePath.startsWith("textures", second + 1)) {
            return null;
        }
        int end = basePath.length();
        while (end > third + 1 && basePath.charAt(end - 1) == '/') {
            end--;
        }
        if (end == third + 1) {
            return null;
        }
        if (end - third - 1 >= ".png".length() && basePath.startsWith(".png", end - ".png".length())) {
            end -= ".png".length();
        }
        return basePath.substring(first + 1, second) + ':' + basePath.substring(third + 1, end);
    }

    /** A CTM mod texture with every tile's sprite found (added to {@code found}); null otherwise. */
    private static TerrainCtm.ModTexture modTexture(TextureMap atlas, ScannedCtmRule rule, ModCtmTexture texture,
                                                    Map<TileRef, TextureAtlasSprite> modSprites) {
        var found = new HashMap<TileRef, TextureAtlasSprite>();
        for (var tile : rule.tiles()) {
            TextureAtlasSprite sprite = tile.kind() == TileRef.Kind.SPRITE
                    ? atlas.getAtlasSprite(spriteName(location(tile.path()))) : atlas.getMissingSprite();
            if (sprite == atlas.getMissingSprite()) {
                return null;
            }
            found.put(tile, sprite);
        }
        modSprites.putAll(found);
        boolean joined = rule.rule().method() == CtmRule.Method.CTM_COMPACT;
        return new TerrainCtm.ModTexture(texture, rule.tiles(),
                joined ? new CtmResolver(new McPatcherPackIndex(List.of(rule), List.of(), List.of())) : null,
                joined ? new CtmResolver(new McPatcherPackIndex(List.of(texture.rule(rule.tiles(), true)),
                        List.of(), List.of())) : null);
    }

    /** The CTM mod's live settings; null (nothing drawn for it) when they cannot be read. */
    private static TerrainCtm.ModSettings modSettings;

    private static TerrainCtm.ModSettings readModSettings() {
        try {
            Class<?> config = Class.forName("team.chisel.ctm.Configurations", true, CtmAtlas.class.getClassLoader());
            var lookup = java.lang.invoke.MethodHandles.publicLookup();
            var disable = lookup.findStaticVarHandle(config, "disableCTM", boolean.class);
            var inside = lookup.findStaticVarHandle(config, "connectInsideCTM", boolean.class);
            return new TerrainCtm.ModSettings() {
                @Override
                public boolean disabled() {
                    return (boolean) disable.getVolatile();
                }

                @Override
                public boolean connectInside() {
                    return (boolean) inside.getVolatile();
                }
            };
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOGGER.warn("Unable to read the CTM mod's settings; leaving its textures to it", e);
            return null;
        }
    }

    /**
     * A CTM model's plain model with the light the CTM mod bakes into its glowing textures' quads
     * ({@code Quad.setLight}), so the static route lights them as the dynamic route lit the mod's
     * own quads (the brighter of it and the world light, {@link ForgeBlockFaceData#bakedLight}).
     */
    /**
     * A weighted variant's weight: the one instance int field of {@code WeightedRandom.Item}, in any
     * mapping; null if there is none, which leaves weighted glowing models to the CTM mod.
     */
    private static final java.lang.reflect.Field ITEM_WEIGHT = itemWeight();

    private static java.lang.reflect.Field itemWeight() {
        for (var field : net.minecraft.util.WeightedRandom.Item.class.getDeclaredFields()) {
            if (field.getType() == int.class && !java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                return field;
            }
        }
        return null;
    }

    /**
     * The plain model with the CTM mod's light baked into the quads of its glowing sprites. A
     * weighted or multipart model keeps its kind, with the light added inside each part, so the
     * mesher still picks a weighted variant per position (ForgeBlockFaceData#variantCount).
     */
    static IBakedModel lit(IBakedModel plain, Map<String, Integer> lights) throws ReflectiveOperationException {
        if (plain instanceof net.minecraft.client.renderer.block.model.WeightedBakedModel weighted) {
            if (ITEM_WEIGHT == null) {
                throw new NoSuchFieldException("WeightedRandom.Item has no weight field.");
            }
            var builder = new net.minecraft.client.renderer.block.model.WeightedBakedModel.Builder();
            for (var variant : weighted.models) {
                builder.add(lit(variant.model, lights), ITEM_WEIGHT.getInt(variant));
            }
            return builder.build();
        }
        if (plain instanceof net.minecraft.client.renderer.block.model.MultipartBakedModel multipart) {
            var builder = new net.minecraft.client.renderer.block.model.MultipartBakedModel.Builder();
            for (var selector : multipart.selectors.entrySet()) {
                builder.putModel(selector.getKey(), lit(selector.getValue(), lights));
            }
            return builder.makeMultipartModel();
        }
        return new LitModel(plain, lights);
    }

    static final class LitModel extends net.minecraftforge.client.model.BakedModelWrapper<IBakedModel> {
        private final Map<String, Integer> lights;

        LitModel(IBakedModel plain, Map<String, Integer> lights) {
            super(plain);
            this.lights = lights;
        }

        @Override
        public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand) {
            List<BakedQuad> quads = originalModel.getQuads(state, side, rand);
            var lit = new ArrayList<BakedQuad>(quads.size());
            for (BakedQuad quad : quads) {
                Integer light = quad.getSprite() == null ? null : lights.get(quad.getSprite().getIconName());
                lit.add(light == null ? quad : withLight(quad, light));
            }
            return lit;
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<net.minecraft.client.renderer.vertex.VertexFormat,
            net.minecraft.client.renderer.vertex.VertexFormat> LIT_FORMATS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * {@code quad} with a {@link BlockFaceData#packBakedLight} pair in its lightmap element, as CTM's
     * {@code Quad.rebake} writes it: block and sky level times {@code 32 / 65535}, packed as Forge packs
     * a SHORT, the same at all four corners. A format without the element gets it appended
     * ({@code DefaultVertexFormats.TEX_2S}), as the mod appends it. Package-private for the contract test.
     */
    static BakedQuad withLight(BakedQuad quad, int light) {
        var format = quad.getFormat();
        int[] data = quad.getVertexData();
        int strideInts = format.getIntegerSize();
        int lightInt = -1;
        int offsetBytes = 0;
        for (var element : format.getElements()) {
            if (element.getUsage() == net.minecraft.client.renderer.vertex.VertexFormatElement.EnumUsage.UV
                    && element.getIndex() == 1) {
                if (element.getType() != net.minecraft.client.renderer.vertex.VertexFormatElement.EnumType.SHORT
                        || element.getElementCount() != 2 || (offsetBytes & 3) != 0) {
                    return quad;
                }
                lightInt = offsetBytes / 4;
            }
            offsetBytes += element.getSize();
        }
        var litFormat = format;
        int litStride = strideInts;
        if (lightInt < 0) {
            litFormat = LIT_FORMATS.computeIfAbsent(format, unused -> new net.minecraft.client.renderer.vertex.VertexFormat(format)
                    .addElement(net.minecraft.client.renderer.vertex.DefaultVertexFormats.TEX_2S));
            litStride = strideInts + 1;
            lightInt = strideInts;
        }
        int packed = lightShort(BlockFaceData.bakedBlockLight(light)) | (lightShort(BlockFaceData.bakedSkyLight(light)) << 16);
        int[] lit = new int[litStride * 4];
        for (int corner = 0; corner < 4; corner++) {
            System.arraycopy(data, corner * strideInts, lit, corner * litStride, strideInts);
            lit[corner * litStride + lightInt] = packed;
        }
        return new BakedQuad(lit, quad.getTintIndex(), quad.getFace(), quad.getSprite(),
                quad.shouldApplyDiffuseLighting(), litFormat);
    }

    /** One light level as Forge's {@code LightUtil.pack} writes the lightmap float {@code level * 32 / 65535}. */
    private static int lightShort(int level) {
        return (int) (level * 32.0f / 65535.0f * 32767.0f) & 0xFFFF;
    }

    static final class PackSprite extends TextureAtlasSprite {
        private final ResourceLocation png;
        private final int mipLevels;

        PackSprite(ResourceLocation png, int mipLevels) {
            super(spriteName(png));
            this.png = png;
            this.mipLevels = mipLevels;
        }

        @Override
        public boolean hasCustomLoader(IResourceManager manager, ResourceLocation location) {
            return true;
        }

        @Override
        public boolean load(IResourceManager manager, ResourceLocation location,
                            Function<ResourceLocation, TextureAtlasSprite> lookup) {
            try {
                PngSizeInfo size = PngSizeInfo.makeFromResource(manager.getResource(png));
                try (var resource = manager.getResource(png)) {
                    loadSprite(size, resource.getMetadata("animation") != null);
                    loadSpriteFrames(resource, mipLevels + 1);
                }
                return false;
            } catch (IOException | RuntimeException e) {
                LOGGER.debug("Unable to load CTM sprite {}", png, e);
                return true;
            }
        }
    }

    static final class CompactSprite extends TextureAtlasSprite {
        private final int size;
        /**
         * The composed frames, shared with the sprite's frame data - never cloned. Kept only
         * so registration can read the tile back as a composition source
         * ({@link #sourceImage()}); {@link #releaseSourcePixels()} drops this reference when
         * registration ends, leaving the frame data as the one retained copy.
         */
        private List<int[]> framePixels;
        /** The source timeline this tile animates on, and the strip frame each composed frame came from. */
        private final AnimationMetadataSection timeline;
        private final List<Integer> stripFrames;

        CompactSprite(String name, int size, int[] pixels) {
            super(name);
            this.size = size;
            this.framePixels = List.of(pixels);
            this.timeline = null;
            this.stripFrames = List.of(0);
            setIconWidth(size);
            setIconHeight(size);
            setFramesTextureData(new ArrayList<>(List.<int[][]>of(new int[][]{pixels})));
        }

        /** The sprite's private animation section, by type; null leaves animated textures to the mod. */
        static final java.lang.reflect.Field ANIMATION_METADATA = animationMetadataField();

        private static java.lang.reflect.Field animationMetadataField() {
            for (var field : TextureAtlasSprite.class.getDeclaredFields()) {
                if (field.getType() == AnimationMetadataSection.class) {
                    field.setAccessible(true);
                    return field;
                }
            }
            return null;
        }

        /**
         * An animated composed tile: its frames, and the rewritten animation section in the
         * sprite's own metadata field, so the stitch lists it among the animated sprites,
         * vanilla's {@code updateAnimation} advances it with the composed section's frame times
         * and interpolation, and the atlas mirror patches each frame in place. The mesher and
         * the merge key never see animation - the tile's texture index and cell are unchanged.
         * (Not {@code loadSpriteFrames}: that reads a strip picture back through
         * {@code TextureUtil}, whose class initialisation needs a GL context.)
         */
        CompactSprite(String name, int size, List<int[]> framePixels, ComposedAnimation composed) {
            super(name);
            this.size = size;
            this.framePixels = List.copyOf(framePixels);
            this.timeline = composed.sourceTimeline();
            this.stripFrames = composed.stripFrames();
            setIconWidth(size);
            setIconHeight(size);
            var frames = new ArrayList<int[][]>(this.framePixels.size());
            for (int[] pixels : this.framePixels) {
                frames.add(new int[][]{pixels});
            }
            setFramesTextureData(frames);
            try {
                ANIMATION_METADATA.set(this, composed.metadata());
            } catch (ReflectiveOperationException | RuntimeException e) {
                throw new IllegalStateException("Composed animated CTM tile " + name, e);
            }
        }

        @Override
        public boolean hasCustomLoader(IResourceManager manager, ResourceLocation location) {
            return true;
        }

        /** Drops the source-pixel reference; the frame data the stitch reads stays. */
        void releaseSourcePixels() {
            framePixels = List.of();
        }

        /** Whether the source pixels are still held (registration has not ended). */
        boolean holdsSourcePixels() {
            return !framePixels.isEmpty();
        }

        /**
         * This tile as a composition source again, on its source timeline: frames back at their
         * strip positions (positions the sequence never uses hold the first frame and are never
         * read), so a joined texture's cells combine with its base exactly as the sheet would.
         */
        SourceImage sourceImage() {
            if (timeline == null) {
                return new SourceImage(List.of(frameImage(0)), null);
            }
            int strip = stripLength(stripFrames);
            var frames = new ArrayList<BufferedImage>(strip);
            for (int frame = 0; frame < strip; frame++) {
                frames.add(frameImage(0));
            }
            for (int composed = 0; composed < stripFrames.size(); composed++) {
                frames.set(stripFrames.get(composed), frameImage(composed));
            }
            return new SourceImage(List.copyOf(frames), timeline);
        }

        private BufferedImage frameImage(int frame) {
            var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0, 0, size, size, framePixels.get(frame), 0, size);
            return image;
        }

        @Override
        public boolean load(IResourceManager manager, ResourceLocation location,
                            Function<ResourceLocation, TextureAtlasSprite> lookup) {
            return false;
        }
    }
}


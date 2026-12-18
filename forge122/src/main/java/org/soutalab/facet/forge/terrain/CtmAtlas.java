package org.soutalab.facet.forge.terrain;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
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
    // Written during block-atlas reload and bound to a new face table on the client thread.
    private static List<ScannedCtmRule> stitchedRules = List.of();
    /** The CTM mod textures Facet draws itself and their stitched-tile rules, by original sprite name. */
    private static Map<String, ModCtmTexture> modDrawn = Map.of();
    private static Map<String, ScannedCtmRule> modRules = Map.of();
    /** Every sprite with a CTM mod {@code "ctm"} section, and whether Facet draws it itself. */
    private static Map<String, Boolean> modTextures = Map.of();
    /** The render layer of each drawn CTM mod texture that names one. */
    private static Map<String, net.minecraft.util.BlockRenderLayer> modLayers = Map.of();

    private CtmAtlas() {}

    public static void register(TextureMap atlas, IResourceManager resources, int mipLevels) {
        stitchedRules = List.of();
        modDrawn = Map.of();
        modRules = Map.of();
        modTextures = Map.of();
        modLayers = Map.of();
        org.soutalab.facet.forge.mcpatcher.McPatcherRuntime.clear();
        org.soutalab.facet.forge.mcpatcher.FacetCustomSky.clear();
        org.soutalab.facet.forge.mcpatcher.FacetCem.clear();
        var repository = Minecraft.getMinecraft().getResourcePackRepository();
        var packs = new ArrayList<>(repository.getRepositoryEntries().stream()
                .map(net.minecraft.client.resources.ResourcePackRepository.Entry::getResourcePack).toList());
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
            var scanned = McPatcherPackScanner.scan(source);
            // CIT rules, Custom Colors, and Custom Sky ride the same scan (q-facet-v041-0055, #429 §7).
            org.soutalab.facet.forge.mcpatcher.McPatcherRuntime.install(scanned.index(), source);
            org.soutalab.facet.forge.mcpatcher.FacetCustomSky.install(source);
            org.soutalab.facet.forge.mcpatcher.FacetCem.reload(source);
            var rules = new ArrayList<ScannedCtmRule>();
            var names = new HashSet<TileRef>();
            var compact = new HashMap<List<TileRef>, List<TileRef>>();
            for (var rule : scanned.index().ctmRules()) {
                if (rule.rule().method() == CtmRule.Method.OVERLAY
                        || rule.rule().method() == CtmRule.Method.UNKNOWN
                        || (rule.rule().method() == CtmRule.Method.OVERLAY_CTM && !rule.cutoutOverlay())) {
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
                for (TileRef tile : rule.tiles()) {
                    if (tile.kind() == TileRef.Kind.SPRITE && names.add(tile)) {
                        atlas.setTextureEntry(new PackSprite(location(tile.path()), mipLevels));
                    }
                }
                rules.add(rule);
            }
            stitchedRules = List.copyOf(rules);
            if (!scanned.skipped().isEmpty()) {
                LOGGER.debug("Skipped CTM/CIT properties: {}", scanned.skipped());
            }
        } catch (IOException e) {
            LOGGER.warn("Unable to read CTM properties during atlas reload", e);
        }
    }

    private static ResourceLocation location(String path) {
        int slash = path.indexOf('/', "assets/".length());
        return new ResourceLocation(path.substring("assets/".length(), slash), path.substring(slash + 1));
    }

    private static String spriteName(ResourceLocation png) {
        return "facet:ctm/" + png.getNamespace() + "/" + png.getPath();
    }

    private static List<TileRef> composeCompact(TextureMap atlas, IResourceManager resources,
                                                List<TileRef> sources, int set) {
        if (sources.stream().anyMatch(tile -> tile.kind() != TileRef.Kind.SPRITE)) {
            return sources;
        }
        var images = new ArrayList<BufferedImage>(5);
        int size = 0;
        for (var tile : sources) {
            try (var resource = resources.getResource(location(tile.path()))) {
                BufferedImage image = ImageIO.read(resource.getInputStream());
                if (image == null || resource.getMetadata("animation") != null
                        || image.getWidth() != image.getHeight() || image.getWidth() % 2 != 0
                        || (size != 0 && size != image.getWidth())) {
                    return sources;
                }
                size = image.getWidth();
                images.add(image);
            } catch (IOException | RuntimeException e) {
                LOGGER.debug("Cannot compose compact CTM source {}", tile.path(), e);
                return sources;
            }
        }
        return composeImages(atlas, sources, images, size, String.valueOf(set));
    }

    /** The 47 {@code method=ctm} tiles composed from five compact sources (see CtmNeighbourhood). */
    private static List<TileRef> composeImages(TextureMap atlas, List<TileRef> sources,
                                               List<BufferedImage> images, int size, String set) {
        var tiles = new ArrayList<TileRef>(47);
        int half = size / 2;
        for (int slot = 0; slot < CtmNeighbourhood.distinctTiles(); slot++) {
            int first = CtmNeighbourhood.compactTile(slot, 0);
            if (first == CtmNeighbourhood.compactTile(slot, 1)
                    && first == CtmNeighbourhood.compactTile(slot, 2)
                    && first == CtmNeighbourhood.compactTile(slot, 3)) {
                tiles.add(sources.get(first));
                continue;
            }
            int[] pixels = new int[size * size];
            for (int q = 0; q < 4; q++) {
                int x = (q & 1) * half;
                int y = (q >> 1) * half;
                images.get(CtmNeighbourhood.compactTile(slot, q))
                        .getRGB(x, y, half, half, pixels, y * size + x, size);
            }
            var tile = TileRef.sprite("assets/facet/ctm_generated/" + set + "/" + slot + ".png");
            atlas.setTextureEntry(new CompactSprite(spriteName(location(tile.path())), size, pixels));
            tiles.add(tile);
        }
        return List.copyOf(tiles);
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
        for (Path file : files) {
            try {
                var source = Files.isDirectory(file)
                        ? PackResourceSource.ofDirectory(file) : PackResourceSource.ofZip(file);
                for (String path : source.paths()) {
                    if (path.startsWith("assets/") && path.endsWith(".png.mcmeta")
                            && path.indexOf("/textures/") == path.indexOf('/', "assets/".length())) {
                        metadata.add(path);
                    }
                }
            } catch (UncheckedIOException e) {
                LOGGER.debug("Unable to enumerate CTM textures in {}", file, e);
            }
        }
        var drawn = new HashMap<String, ModCtmTexture>();
        var rules = new HashMap<String, ScannedCtmRule>();
        var known = new HashMap<String, Boolean>();
        var textureLayers = new HashMap<String, net.minecraft.util.BlockRenderLayer>();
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
            ModCtmTexture texture = null;
            try {
                texture = readModTexture(atlas, resources, root, png, sprite, "mod" + known.size(), mipLevels);
            } catch (IOException | RuntimeException e) {
                LOGGER.debug("Leaving CTM texture {} to the CTM mod", sprite, e);
            }
            known.put(sprite, texture != null);
            var layer = layerOf(root.getAsJsonObject("ctm"));
            if (texture != null && layer != null) {
                textureLayers.put(sprite, layer);
            }
            if (texture == null) {
                continue;
            }
            if (texture.type() == ModCtmTexture.Type.PATTERN || texture.type() == ModCtmTexture.Type.RANDOM
                    || texture.type() == ModCtmTexture.Type.ALTERNATE) {
                drawn.put(sprite, texture);
                rules.put(sprite, texture.rule(texture.tiles()));
            } else if (texture.type() == ModCtmTexture.Type.CTM) {
                var composed = composeModSources(atlas, resources, texture, "mod" + (known.size() - 1));
                for (TileRef tile : composed) {
                    atlas.setTextureEntry(new PackSprite(location(tile.path()), mipLevels));
                }
                drawn.put(sprite, texture);
                rules.put(sprite, texture.rule(composed));
            }
        }
        modDrawn = Map.copyOf(drawn);
        modRules = Map.copyOf(rules);
        modTextures = Map.copyOf(known);
        modLayers = Map.copyOf(textureLayers);
        LOGGER.info("CTM mod textures: {} drawn by Facet ({} with tiles), {} left to the CTM mod",
                known.values().stream().filter(Boolean::booleanValue).count(), rules.size(),
                known.values().stream().filter(ok -> !ok).count());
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

    /** One CTM mod texture in the subset Facet draws itself, with its tiles registered; null otherwise. */
    private static ModCtmTexture readModTexture(TextureMap atlas, IResourceManager resources, JsonObject root,
                                                String png, String sprite, String set, int mipLevels)
            throws IOException {
        JsonObject ctm = root.getAsJsonObject("ctm");
        String type = ctm.has("type") ? ctm.get("type").getAsString() : null;
        JsonArray textures = ctm.has("textures") ? ctm.getAsJsonArray("textures") : new JsonArray();
        JsonObject extra = ctm.has("extra") ? ctm.getAsJsonObject("extra") : new JsonObject();
        Set<String> extraKeys = new HashSet<>();
        extra.entrySet().forEach(entry -> extraKeys.add(entry.getKey()));
        boolean unknownKeys = ctm.entrySet().stream().anyMatch(entry ->
                !Set.of("ctm_version", "type", "textures", "layer", "extra").contains(entry.getKey()));
        if (unknownKeys || (ctm.has("layer") && layerOf(ctm) == null)) {
            return null;
        }
        ModCtmTexture.Type supported = ModCtmTexture.supportedType(type, textures.size(), extraKeys,
                root.has("animation"));
        if (supported == null) {
            return null;
        }
        if (supported == ModCtmTexture.Type.PLAIN) {
            return new ModCtmTexture(supported, sprite, 1, 1, List.of());
        }
        BufferedImage image = readImage(resources, location(png));
        if (supported == ModCtmTexture.Type.CTM) {
            String sheet = textures.get(0).getAsString();
            ResourceLocation sheetName = new ResourceLocation(sheet);
            ResourceLocation sheetPng = new ResourceLocation(sheetName.getNamespace(),
                    "textures/" + sheetName.getPath() + ".png");
            BufferedImage joined = readImage(resources, sheetPng);
            if (image == null || joined == null || image.getWidth() != 16 || image.getHeight() != 16
                    || joined.getWidth() != 32 || joined.getHeight() != 32) {
                return null;
            }
            var tiles = new ArrayList<TileRef>(5);
            tiles.add(TileRef.sprite(png));
            atlas.setTextureEntry(new PackSprite(location(png), mipLevels));
            // The sheet's quarters, in compact source order: joined, vertical, horizontal, inner corner.
            for (int q = 0; q < 4; q++) {
                tiles.add(cellSprite(atlas, joined, (q & 1) * 16, (q >> 1) * 16, set, "source" + q));
            }
            return new ModCtmTexture(supported, sprite, 1, 1, tiles);
        }
        boolean alternate = supported == ModCtmTexture.Type.ALTERNATE;
        int width = alternate ? 2 : extra.has("width") ? extra.get("width").getAsInt()
                : extra.has("size") ? extra.get("size").getAsInt() : 0;
        int height = alternate ? 2 : extra.has("height") ? extra.get("height").getAsInt()
                : extra.has("size") ? extra.get("size").getAsInt() : 0;
        if (image == null || width <= 0 || height <= 0
                || image.getWidth() != width * 16 || image.getHeight() != height * 16) {
            return null;
        }
        var tiles = new ArrayList<TileRef>(width * height);
        for (int row = 0; row < height; row++) {
            for (int column = 0; column < width; column++) {
                tiles.add(cellSprite(atlas, image, column * 16, row * 16, set, row + "_" + column));
            }
        }
        return new ModCtmTexture(supported, sprite, width, height, tiles);
    }

    private static BufferedImage readImage(IResourceManager resources, ResourceLocation png) throws IOException {
        try (var resource = resources.getResource(png)) {
            if (resource.getMetadata("animation") != null) {
                return null;
            }
            return ImageIO.read(resource.getInputStream());
        }
    }

    /** One 16-pixel cell of an image, registered as its own sprite. */
    private static TileRef cellSprite(TextureMap atlas, BufferedImage image, int x, int y, String set, String cell) {
        int[] pixels = new int[16 * 16];
        image.getRGB(x, y, 16, 16, pixels, 0, 16);
        var tile = TileRef.sprite("assets/facet/ctm_mod/" + set + "/" + cell + ".png");
        atlas.setTextureEntry(new CompactSprite(spriteName(location(tile.path())), 16, pixels));
        return tile;
    }

    private static List<TileRef> composeModSources(TextureMap atlas, IResourceManager resources,
                                                   ModCtmTexture texture, String set) {
        var images = new ArrayList<BufferedImage>(5);
        for (TileRef tile : texture.tiles()) {
            TextureAtlasSprite source = null;
            if (tile.path().startsWith("assets/facet/ctm_mod/")) {
                source = atlas.getTextureExtry(spriteName(location(tile.path())));
            }
            if (source instanceof CompactSprite compact) {
                images.add(compact.image());
            } else {
                try {
                    images.add(readImage(resources, location(tile.path())));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
        return composeImages(atlas, texture.tiles(), images, 16, set);
    }

    /**
     * The plain model under a CTM mod model when Facet draws every texture of it itself
     * ({@link ModCtmTexture}), so the state can bake on the static route and Facet's CTM engine
     * picks the tiles at mesh time. Null keeps the state on the dynamic route: a model that is
     * not the CTM mod's own baked model, model-level CTM overrides, or any quad whose sprite has
     * a CTM section Facet does not draw.
     */
    static IBakedModel staticCtmParent(IBakedModel model, IBlockState state) {
        Map<String, Boolean> known = modTextures;
        if (known.isEmpty() || model == null || !extendsClass(model.getClass(),
                "team.chisel.ctm.client.model.AbstractCTMBakedModel")) {
            return null;
        }
        try {
            Object parent = model.getClass().getMethod("getParent").invoke(model);
            Object ctmModel = model.getClass().getMethod("getModel").invoke(model);
            if (!(parent instanceof IBakedModel plain) || ForgeBlockFaceData.isCtmContextModel(plain)
                    || hasModelOverrides(ctmModel)) {
                return null;
            }
            // The CTM mod draws a quad in its texture's layer, or, for a texture without one, in
            // every layer the block renders in (ModelBakedCTM). The static route draws a state in
            // one layer, so it takes only a state that renders in exactly one layer whose every
            // quad belongs there.
            net.minecraft.util.BlockRenderLayer only = onlyLayer(state);
            if (only == null) {
                return null;
            }
            var handled = ctmModel.getClass().getMethod("getTexture", String.class);
            boolean anyCtm = false;
            for (int f = 0; f <= EnumFacing.VALUES.length; f++) {
                EnumFacing facing = f == EnumFacing.VALUES.length ? null : EnumFacing.VALUES[f];
                for (BakedQuad quad : plain.getQuads(state, facing, 0L)) {
                    if (quad.getSprite() == null) {
                        return null;
                    }
                    String name = quad.getSprite().getIconName();
                    // The CTM model names the textures it handles itself; every one of them, and
                    // every texture with a CTM section, must be one Facet draws.
                    boolean ctm = handled.invoke(ctmModel, name) != null || known.containsKey(name);
                    if (ctm && !Boolean.TRUE.equals(known.get(name))) {
                        return null;
                    }
                    var layer = modLayers.get(name);
                    if (layer != null && layer != only) {
                        return null;
                    }
                    anyCtm |= ctm;
                }
            }
            return anyCtm ? plain : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** The one layer a state renders in, as the CTM mod answers {@code canRenderInLayer}; null otherwise. */
    static net.minecraft.util.BlockRenderLayer onlyLayer(IBlockState state) {
        net.minecraft.util.BlockRenderLayer only = null;
        for (var layer : net.minecraft.util.BlockRenderLayer.values()) {
            if (state.getBlock().canRenderInLayer(state, layer)) {
                if (only != null) {
                    return null;
                }
                only = layer;
            }
        }
        return only;
    }

    private static boolean extendsClass(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            if (c.getName().equals(name)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a CTM {@code ModelCTM} carries model-level overrides; true for anything unrecognised. */
    private static boolean hasModelOverrides(Object ctmModel) throws ReflectiveOperationException {
        if (ctmModel == null || !extendsClass(ctmModel.getClass(), "team.chisel.ctm.client.model.ModelCTM")) {
            return true;
        }
        Class<?> type = ctmModel.getClass();
        while (!type.getName().equals("team.chisel.ctm.client.model.ModelCTM")) {
            type = type.getSuperclass();
        }
        for (String name : List.of("overrides", "metaOverrides", "spriteOverrides", "textureOverrides")) {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            Object value = field.get(ctmModel);
            if (value instanceof Map<?, ?> map ? !map.isEmpty() : value != null) {
                return true;
            }
        }
        return false;
    }

    /** Axis shaders sample a single 16-pixel, cell-aligned region. */
    private static boolean fitsAxis(TextureAtlasSprite sprite) {
        return sprite.getIconWidth() == 16 && sprite.getIconHeight() == 16
                && (sprite.getOriginX() & 15) == 0 && (sprite.getOriginY() & 15) == 0;
    }

    static List<ScannedCtmRule> rulesRequiringGeneral(AtlasSpriteIndex sprites) {
        if (stitchedRules.isEmpty() && modRules.isEmpty()) {
            return List.of();
        }
        TextureMap atlas = Minecraft.getMinecraft().getTextureMapBlocks();
        return java.util.stream.Stream.concat(stitchedRules.stream(), modRules.values().stream()).filter(rule -> rule.rule().method() != CtmRule.Method.OVERLAY_CTM
                && rule.tiles().stream().anyMatch(tile -> {
                    if (tile.kind() != TileRef.Kind.SPRITE) {
                        return false;
                    }
                    TextureAtlasSprite sprite = atlas.getAtlasSprite(spriteName(location(tile.path())));
                    return sprite != atlas.getMissingSprite() && (!fitsAxis(sprite) || sprites.cellOutOfGrid(sprite));
                })).toList();
    }

    static boolean requiresGeneral(List<ScannedCtmRule> rules, String block, String sprite, int dir) {
        for (var rule : rules) {
            if ((rule.matchesTile(sprite) || rule.matchesBlock(block))
                    && CtmResolver.faceMatches(rule.rule(), TerrainCtm.faceName(dir))) {
                return true;
            }
        }
        return false;
    }

    static TerrainCtm bind(AtlasSpriteIndex sprites, ForgeBlockFaceData data) {
        if (stitchedRules.isEmpty() && modRules.isEmpty()) {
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
        for (var entry : modRules.entrySet()) {
            TextureAtlasSprite original = atlas.getAtlasSprite(entry.getKey());
            ScannedCtmRule rule = entry.getValue();
            var found = new HashMap<TileRef, TextureAtlasSprite>();
            for (var tile : rule.tiles()) {
                TextureAtlasSprite sprite = tile.kind() == TileRef.Kind.SPRITE
                        ? atlas.getAtlasSprite(spriteName(location(tile.path()))) : atlas.getMissingSprite();
                if (sprite == atlas.getMissingSprite()) {
                    break;
                }
                found.put(tile, sprite);
            }
            if (original == atlas.getMissingSprite() || found.size() != new HashSet<>(rule.tiles()).size()) {
                continue;
            }
            modSprites.putAll(found);
            ModCtmTexture texture = modDrawn.get(entry.getKey());
            boolean joined = rule.rule().method() == CtmRule.Method.CTM_COMPACT;
            mods.put(sprites.indexFor(original), new TerrainCtm.ModTexture(texture, rule.tiles(),
                    joined ? new CtmResolver(new McPatcherPackIndex(List.of(rule), List.of(), List.of())) : null,
                    joined ? new CtmResolver(new McPatcherPackIndex(List.of(texture.rule(rule.tiles(), true)),
                            List.of(), List.of())) : null));
        }
        if (tiles.isEmpty() && mods.isEmpty()) {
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
                }, data::ctmBlockName, data::ctmMetadata, data::ctmMaterial, tiles, mods, modTiles,
                modSettings == null ? TerrainCtm.ModSettings.DEFAULT : modSettings);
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

    private static final class PackSprite extends TextureAtlasSprite {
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

    private static final class CompactSprite extends TextureAtlasSprite {
        private final int size;
        private final int[] pixels;

        CompactSprite(String name, int size, int[] pixels) {
            super(name);
            this.size = size;
            this.pixels = pixels.clone();
            setIconWidth(size);
            setIconHeight(size);
            setFramesTextureData(new ArrayList<>(List.<int[][]>of(new int[][]{pixels})));
        }

        @Override
        public boolean hasCustomLoader(IResourceManager manager, ResourceLocation location) {
            return true;
        }

        BufferedImage image() {
            var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0, 0, size, size, pixels, 0, size);
            return image;
        }

        @Override
        public boolean load(IResourceManager manager, ResourceLocation location,
                            Function<ResourceLocation, TextureAtlasSprite> lookup) {
            return false;
        }
    }
}

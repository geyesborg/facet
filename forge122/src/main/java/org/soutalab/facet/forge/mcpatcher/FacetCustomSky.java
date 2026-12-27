package org.soutalab.facet.forge.mcpatcher;

import java.io.IOException;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;
import org.soutalab.facet.core.mcpatcher.SkyEvaluator;
import org.soutalab.facet.core.mcpatcher.SkyFrameInputs;
import org.soutalab.facet.core.mcpatcher.SkyLayer;
import org.soutalab.facet.core.mcpatcher.SkyPackScanner;
import org.soutalab.facet.core.mcpatcher.SkySmoothState;

/**
 * Live Custom Sky runtime for forge122 (issue #429 §7 / D5).
 *
 * <p>Installed on every block-atlas resource reload from {@code CtmAtlas.register}
 * using the same merged {@link PackResourceSource} as CTM/CIT/Custom Colors, and
 * invoked from {@code RenderGlobalAnchorMixin} inside {@code RenderGlobal.renderSky}
 * after the vanilla sky dome and sunset fan and before the celestial body rotation
 * (sun/moon).</p>
 */
public final class FacetCustomSky {

    private static final Logger LOGGER = LogManager.getLogger("FacetCustomSky");
    private static final int GL_QUADS = 7;
    private static final double SKYBOX_HALF_EXTENT = 100.0;

    /**
     * The installed result with every texture it names already converted:
     * each layer's source and each dimension's sun/moon override become a
     * {@link ResourceLocation} once, at install. The per-frame seats
     * (renderSky per visible layer, the sun/moon binds) then read the
     * converted instance instead of re-running the pack-path conversion -
     * backslash replace, two substrings and a fresh ResourceLocation -
     * every frame for a path that cannot change until the next reload.
     * One volatile bundle, so a reader never pairs a new result's layers
     * with the previous result's textures. A layer or override whose path
     * does not convert stores null, exactly the answer the per-frame
     * conversion gave (layer skipped, vanilla celestial texture stands).
     */
    private record Installed(
            SkyPackScanner.Result result,
            Map<SkyLayer, ResourceLocation> layerTextures,
            Map<Integer, ResourceLocation> sunTextures,
            Map<Integer, ResourceLocation> moonTextures) {
    }

    private static final Installed EMPTY_INSTALLED = new Installed(
            SkyPackScanner.Result.EMPTY, Map.of(), Map.of(), Map.of());

    private static volatile Installed installed = EMPTY_INSTALLED;

    // Client-thread-only per-layer smooth state, cleared on reload and world switch.
    private static final Map<SkyLayer, SkySmoothState> smoothStates = new IdentityHashMap<>();
    private static World lastWorld;

    private FacetCustomSky() {
    }

    /** Clears all loaded sky layers and per-layer smoothing state. */
    public static void clear() {
        installed = EMPTY_INSTALLED;
        smoothStates.clear();
        lastWorld = null;
    }

    /**
     * Drops the installed layers' world-local smoothing state and releases the last
     * rendered world at a client world boundary (switch or unload). The installed
     * pack result is kept: it is world-independent and only changes on reload.
     */
    public static void resetWorldState() {
        smoothStates.clear();
        lastWorld = null;
    }

    /** Scans the active pack resource tree and installs all valid Custom Sky layers. */
    public static void install(PackResourceSource source) {
        if (source == null) {
            clear();
            return;
        }
        try {
            SkyPackScanner.Result scanned = SkyPackScanner.scan(source);
            installResult(scanned);
            if (!scanned.warnings().isEmpty()) {
                LOGGER.warn("Custom Sky parse warnings: {}", scanned.warnings());
            }
            if (!scanned.rejected().isEmpty()) {
                LOGGER.debug("Rejected Custom Sky entries: {}", scanned.rejected());
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Unable to scan Custom Sky definitions during resource reload", e);
            clear();
        }
    }

    /** Installs a pre-scanned result (also used by unit tests). */
    public static void installResult(SkyPackScanner.Result result) {
        SkyPackScanner.Result held = result == null ? SkyPackScanner.Result.EMPTY : result;
        Map<SkyLayer, ResourceLocation> layerTextures = new IdentityHashMap<>();
        for (List<SkyLayer> layers : held.layersByDimension().values()) {
            for (SkyLayer layer : layers) {
                layerTextures.put(layer, toResourceLocation(layer.source()));
            }
        }
        installed = new Installed(held, layerTextures,
                celestialTextures(held.sunByDimension()),
                celestialTextures(held.moonByDimension()));
        smoothStates.clear();
        lastWorld = null;
    }

    private static Map<Integer, ResourceLocation> celestialTextures(
            Map<Integer, SkyPackScanner.CelestialOverride> overrides) {
        Map<Integer, ResourceLocation> textures = new HashMap<>();
        overrides.forEach((dimension, override) ->
                textures.put(dimension, toResourceLocation(override.sourceTexture())));
        return textures;
    }

    /** The install-time converted texture for an installed layer; null when unconvertible or not installed. */
    static ResourceLocation layerTexture(SkyLayer layer) {
        return installed.layerTextures().get(layer);
    }

    public static SkyPackScanner.Result currentResult() {
        return installed.result();
    }

    /** Returns {@code true} when the given world's dimension has at least one active custom sky layer. */
    public static boolean hasSkyLayers(World world) {
        if (world == null || world.provider == null) {
            return false;
        }
        return installed.result().hasSkyLayers(world.provider.getDimension());
    }

    public static boolean hasSkyLayers(int dimension) {
        return installed.result().hasSkyLayers(dimension);
    }

    /**
     * Resolves the texture the vanilla sun bind (renderSky bindTexture ordinal 0)
     * should use for {@code world}: the pack's {@code sun.properties} override for
     * the world's dimension when one is installed, otherwise {@code vanilla}
     * unchanged. The dimension source matches {@link #renderSky}'s layer lookup.
     */
    public static ResourceLocation sunTexture(World world, ResourceLocation vanilla) {
        if (world == null || world.provider == null) {
            return vanilla;
        }
        return sunTexture(world.provider.getDimension(), vanilla);
    }

    /** Dimension-keyed form of {@link #sunTexture(World, ResourceLocation)}. */
    public static ResourceLocation sunTexture(int dimension, ResourceLocation vanilla) {
        ResourceLocation converted = installed.sunTextures().get(dimension);
        return converted != null ? converted : vanilla;
    }

    /**
     * Resolves the texture the vanilla moon-phases bind (renderSky bindTexture
     * ordinal 1) should use for {@code world}: the pack's
     * {@code moon_phases.properties} override for the world's dimension when one
     * is installed, otherwise {@code vanilla} unchanged.
     */
    public static ResourceLocation moonTexture(World world, ResourceLocation vanilla) {
        if (world == null || world.provider == null) {
            return vanilla;
        }
        return moonTexture(world.provider.getDimension(), vanilla);
    }

    /** Dimension-keyed form of {@link #moonTexture(World, ResourceLocation)}. */
    public static ResourceLocation moonTexture(int dimension, ResourceLocation vanilla) {
        ResourceLocation converted = installed.moonTextures().get(dimension);
        return converted != null ? converted : vanilla;
    }

    /**
     * Pure celestial bind substitution rule: an installed override replaces the
     * vanilla texture; no override (or an unconvertible override path) passes
     * the vanilla texture through untouched.
     */
    static ResourceLocation resolveCelestial(SkyPackScanner.CelestialOverride override,
                                             ResourceLocation vanilla) {
        if (override == null) {
            return vanilla;
        }
        ResourceLocation converted = toResourceLocation(override.sourceTexture());
        return converted != null ? converted : vanilla;
    }

    /**
     * Evaluates and draws all active Custom Sky layers for {@code world} in load order.
     *
     * <p>Called from {@code RenderGlobal.renderSky} right after the vanilla {@code rotate(-90, 0, 1, 0)}
     * and before the celestial angle rotation for sun/moon. Restores vanilla's sky blend and color
     * state on exit when any layer was drawn.</p>
     */
    public static void renderSky(Minecraft mc, World world, float partialTicks) {
        if (mc == null || world == null || world.provider == null) {
            return;
        }
        int dimension = world.provider.getDimension();
        Installed snapshot = installed;
        List<SkyLayer> layers = snapshot.result().layersFor(dimension);
        if (layers.isEmpty()) {
            return;
        }

        if (world != lastWorld) {
            for (SkySmoothState state : smoothStates.values()) {
                state.reset();
            }
            lastWorld = world;
        }

        SkyFrameInputs inputs = snapshotInputs(mc, world, dimension, partialTicks);
        double nowSeconds = System.nanoTime() * 1e-9;

        boolean drewAny = false;
        Tessellator tessellator = Tessellator.getInstance();
        for (SkyLayer layer : layers) {
            SkySmoothState smooth = smoothStates.computeIfAbsent(layer, k -> new SkySmoothState());
            SkyEvaluator.Evaluation eval = SkyEvaluator.evaluate(layer, inputs, smooth, nowSeconds);
            if (!eval.visible()) {
                continue;
            }
            ResourceLocation texture = snapshot.layerTextures().get(layer);
            if (texture == null) {
                continue;
            }

            mc.getTextureManager().bindTexture(texture);
            applyBlend(layer.blend(), eval.brightness());

            GlStateManager.pushMatrix();
            if (layer.rotate()) {
                SkyLayer.Axis axis = layer.axis();
                GlStateManager.rotate(eval.rotationDegrees(), axis.x(), axis.y(), axis.z());
            }
            drawSkybox(tessellator);
            GlStateManager.popMatrix();
            drewAny = true;
        }

        if (drewAny) {
            // Restore vanilla's pre-sun/moon sky blend and rain-attenuated white color.
            GlStateManager.enableBlend();
            GlStateManager.disableAlpha();
            GlStateManager.tryBlendFuncSeparate(
                    GlStateManager.SourceFactor.SRC_ALPHA,
                    GlStateManager.DestFactor.ONE,
                    GlStateManager.SourceFactor.ONE,
                    GlStateManager.DestFactor.ZERO);
            float clearFactor = 1.0F - world.getRainStrength(partialTicks);
            GlStateManager.color(1.0F, 1.0F, 1.0F, clearFactor);
        }
    }

    private static SkyFrameInputs snapshotInputs(Minecraft mc, World world, int dimension, float partialTicks) {
        long worldTimeLong = world.getWorldTime();
        int dayTicks = (int) Math.floorMod(worldTimeLong, SkyLayer.TICKS_PER_DAY);
        double worldTime = (double) worldTimeLong + (double) partialTicks;
        float celestialAngle = world.getCelestialAngle(partialTicks);
        float rainStrength = world.getRainStrength(partialTicks);
        float thunderStrength = world.getThunderStrength(partialTicks);

        String cameraBiome = null;
        Integer cameraY = null;
        Entity viewEntity = mc.getRenderViewEntity();
        if (viewEntity != null) {
            BlockPos pos = viewEntity.getPosition();
            cameraY = pos.getY();
            Biome biome = world.getBiome(pos);
            if (biome != null) {
                cameraBiome = biome.getBiomeName();
            }
        }
        return new SkyFrameInputs(
                dimension,
                dayTicks,
                worldTime,
                celestialAngle,
                rainStrength,
                thunderStrength,
                cameraBiome,
                cameraY);
    }

    /** Maps a parsed {@link SkyLayer.Blend} and evaluated brightness onto {@link GlStateManager}. */
    static void applyBlend(SkyLayer.Blend blend, float brightness) {
        switch (blend.mode()) {
            case ALPHA -> {
                GlStateManager.disableAlpha();
                GlStateManager.enableBlend();
                GlStateManager.blendFunc(
                        GlStateManager.SourceFactor.SRC_ALPHA,
                        GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
                GlStateManager.color(1.0F, 1.0F, 1.0F, brightness);
            }
            case ADD -> {
                GlStateManager.disableAlpha();
                GlStateManager.enableBlend();
                GlStateManager.blendFunc(
                        GlStateManager.SourceFactor.SRC_ALPHA,
                        GlStateManager.DestFactor.ONE);
                GlStateManager.color(1.0F, 1.0F, 1.0F, brightness);
            }
            case SUBTRACT -> {
                GlStateManager.disableAlpha();
                GlStateManager.enableBlend();
                GlStateManager.blendFunc(
                        GlStateManager.SourceFactor.ONE_MINUS_DST_COLOR,
                        GlStateManager.DestFactor.ZERO);
                GlStateManager.color(brightness, brightness, brightness, 1.0F);
            }
            case MULTIPLY -> {
                GlStateManager.disableAlpha();
                GlStateManager.enableBlend();
                GlStateManager.blendFunc(
                        GlStateManager.SourceFactor.DST_COLOR,
                        GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
                GlStateManager.color(brightness, brightness, brightness, brightness);
            }
            case DODGE -> {
                GlStateManager.disableAlpha();
                GlStateManager.enableBlend();
                GlStateManager.blendFunc(
                        GlStateManager.SourceFactor.ONE,
                        GlStateManager.DestFactor.ONE);
                GlStateManager.color(brightness, brightness, brightness, 1.0F);
            }
            case BURN -> {
                GlStateManager.disableAlpha();
                GlStateManager.enableBlend();
                GlStateManager.blendFunc(
                        GlStateManager.SourceFactor.ZERO,
                        GlStateManager.DestFactor.ONE_MINUS_SRC_COLOR);
                GlStateManager.color(brightness, brightness, brightness, 1.0F);
            }
            case SCREEN -> {
                GlStateManager.disableAlpha();
                GlStateManager.enableBlend();
                GlStateManager.blendFunc(
                        GlStateManager.SourceFactor.ONE,
                        GlStateManager.DestFactor.ONE_MINUS_SRC_COLOR);
                GlStateManager.color(brightness, brightness, brightness, 1.0F);
            }
            case OVERLAY, COLOR -> {
                GlStateManager.disableAlpha();
                GlStateManager.enableBlend();
                GlStateManager.blendFunc(
                        GlStateManager.SourceFactor.DST_COLOR,
                        GlStateManager.DestFactor.SRC_COLOR);
                GlStateManager.color(brightness, brightness, brightness, 1.0F);
            }
            case REPLACE, NONE -> {
                GlStateManager.enableAlpha();
                GlStateManager.disableBlend();
                GlStateManager.color(1.0F, 1.0F, 1.0F, brightness);
            }
            case CUSTOM -> {
                GlStateManager.disableAlpha();
                GlStateManager.enableBlend();
                GlStateManager.blendFunc(blend.srcFactor(), blend.dstFactor());
                GlStateManager.color(1.0F, 1.0F, 1.0F, brightness);
            }
        }
    }

    /**
     * Where each tile of the 3x2 Custom Sky picture sits on the box, tiles in reading order:
     * row 0 = bottom (-Y), top (+Y), +X; row 1 = +Z, -X, -Z. Each tile names its corners as the picture
     * shows them: top left, bottom left, bottom right, top right. This is MCPatcher's layout, which packs are
     * drawn for: every side stands upright, and tiles that touch in row 1, like the top tile and the one
     * below it, also touch on the box.
     */
    private static final int[][] SKYBOX_TILES = {
            {-1, -1, 1, 1, -1, 1, 1, -1, -1, -1, -1, -1},
            {1, 1, 1, -1, 1, 1, -1, 1, -1, 1, 1, -1},
            {1, 1, -1, 1, -1, -1, 1, -1, 1, 1, 1, 1},
            {1, 1, 1, 1, -1, 1, -1, -1, 1, -1, 1, 1},
            {-1, 1, 1, -1, -1, 1, -1, -1, -1, -1, 1, -1},
            {-1, 1, -1, -1, -1, -1, 1, -1, -1, 1, 1, -1},
    };

    private static void drawSkybox(Tessellator tessellator) {
        BufferBuilder buffer = tessellator.getBuffer();
        buffer.begin(GL_QUADS, DefaultVertexFormats.POSITION_TEX);
        emitSkybox(buffer);
        tessellator.draw();
    }

    /** Adds the box's six sides to {@code buffer} as {@code POSITION_TEX} quads. */
    static void emitSkybox(BufferBuilder buffer) {
        for (int tile = 0; tile < SKYBOX_TILES.length; tile++) {
            int[] corners = SKYBOX_TILES[tile];
            int col = tile % 3;
            int row = tile / 3;
            for (int corner = 0; corner < 4; corner++) {
                boolean right = corner >= 2;
                boolean bottom = corner == 1 || corner == 2;
                buffer.pos(corners[corner * 3] * SKYBOX_HALF_EXTENT,
                                corners[corner * 3 + 1] * SKYBOX_HALF_EXTENT,
                                corners[corner * 3 + 2] * SKYBOX_HALF_EXTENT)
                        .tex((right ? col + 1 : col) / 3.0, (bottom ? row + 1 : row) * 0.5)
                        .endVertex();
            }
        }
    }

    /**
     * Converts a pack-relative path ({@code assets/<ns>/<path>}) to a
     * {@link ResourceLocation}. The scanners keep the pack's actual folder
     * spelling, so the leading {@code assets} segment is recognised in any
     * ASCII case (a Windows-authored {@code ASSETS/...} root); namespace and
     * path spelling stay the author's, matching CIT armor textures.
     */
    static ResourceLocation toResourceLocation(String packPath) {
        if (packPath == null || isAsciiBlank(packPath)) {
            return null;
        }
        String normalized = packPath.replace('\\', '/');
        int assetsPrefix = "assets/".length();
        if (normalized.length() > "assets".length()
                && normalized.charAt("assets".length()) == '/'
                && regionMatchesAsciiIgnoreCase(normalized, 0, "assets")) {
            int slash = normalized.indexOf('/', assetsPrefix);
            if (slash > assetsPrefix && slash + 1 < normalized.length()) {
                return new ResourceLocation(
                        normalized.substring(assetsPrefix, slash),
                        normalized.substring(slash + 1));
            }
            return null;
        }
        return new ResourceLocation("minecraft", normalized);
    }

    /** ASCII case-insensitive match, so a Unicode fold spelling is not an assets root. */
    private static boolean regionMatchesAsciiIgnoreCase(String s, int offset, String word) {
        if (offset < 0 || offset + word.length() > s.length()) {
            return false;
        }
        for (int i = 0; i < word.length(); i++) {
            char a = s.charAt(offset + i);
            char b = word.charAt(i);
            if (a >= 'A' && a <= 'Z') {
                a = (char) (a + ('a' - 'A'));
            }
            if (b >= 'A' && b <= 'Z') {
                b = (char) (b + ('a' - 'A'));
            }
            if (a != b) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether {@code value} is empty or all ASCII whitespace
     * (space/tab/CR/LF/VT/FF). Pack paths are ASCII, so a
     * Unicode-whitespace or FS-GS-RS-US-only path is a literal
     * (non-matching) path, not a blank one - unlike
     * {@code String.isBlank}, which also reads those forms as blank
     * (an NBSP-only path already was literal).
     */
    private static boolean isAsciiBlank(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != ' ' && c != '\t' && c != '\r' && c != '\n' && c != '\u000b' && c != '\f') {
                return false;
            }
        }
        return true;
    }
}

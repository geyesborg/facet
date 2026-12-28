package org.soutalab.facet.forge.mcpatcher;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.ImageIO;

import net.minecraft.block.Block;
import net.minecraft.block.BlockDoublePlant;
import net.minecraft.block.BlockGrass;
import net.minecraft.block.BlockLeaves;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.BlockLilyPad;
import net.minecraft.block.BlockReed;
import net.minecraft.block.BlockTallGrass;
import net.minecraft.block.BlockVine;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.biome.Biome;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.soutalab.facet.core.mcpatcher.CitArmorTextures;
import org.soutalab.facet.core.mcpatcher.CitMatcher;
import org.soutalab.facet.core.mcpatcher.CitRule;
import org.soutalab.facet.core.mcpatcher.Colormap;
import org.soutalab.facet.core.mcpatcher.ColorPropertiesPaths;
import org.soutalab.facet.core.mcpatcher.CustomColors;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.MobPackScanner;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Live MCPatcher consumer state (q-facet-v041-0055): the CIT rules and
 * Custom Colors of the winning pack scan, installed by
 * {@code CtmAtlas} on every block-atlas reload and consumed by the
 * armor-texture and block-colour seats. Empty until a pack with
 * MCPatcher content is active; every lookup then degrades to vanilla.
 */
public final class McPatcherRuntime {

    private static final Logger LOGGER = LogManager.getLogger("FacetMcPatcher");

    private static volatile List<CitRule> citRules = List.of();
    private static volatile CustomColors customColors;
    // Warn-once latch for the grid-format vanilla fallback (#2742),
    // tied to the installed pack generation: install publishes a
    // fresh latch for its CustomColors before publishing the colours
    // themselves, so a mesh worker still resolving the previous pack
    // can neither consume nor reset the new pack's one warning, and
    // the atomic claim keeps concurrent workers to a single warning.
    private static volatile GridFallbackLatch gridFallbackLatch;

    private static final class GridFallbackLatch {
        private final CustomColors colors;
        private final AtomicBoolean warned = new AtomicBoolean();

        private GridFallbackLatch(CustomColors colors) {
            this.colors = colors;
        }
    }

    private McPatcherRuntime() {}

    public static void clear() {
        citRules = List.of();
        // Empty citRules makes citArmorTexture return before resolve, so the
        // previous pack's sorted rule memo must be dropped explicitly.
        CitMatcher.clearMemo();
        customColors = null;
        gridFallbackLatch = null;
        // Pack removal restores the captured vanilla map/dye/sheep
        // tables exactly (#2730/#2743); clear() runs at every atlas reload start,
        // so a failed scan after it also leaves vanilla in place.
        List<String> restoreFailures = CustomColorTableSwap.restore();
        if (!restoreFailures.isEmpty()) {
            LOGGER.warn("Custom Colors: could not restore vanilla map/dye/sheep colours: {}",
                    restoreFailures);
        }
        RandomEntitiesRuntime.clear();
    }

    /** Installs one pack scan, decoding any declared colormap palettes through {@code source}. */
    public static void install(McPatcherPackIndex index, PackResourceSource source) {
        citRules = index.citRules() == null ? List.of() : List.copyOf(index.citRules());
        // A replaced pack's memo would miss on list identity anyway; dropping
        // it here releases the old rule list and its normalized ids at reload.
        CitMatcher.clearMemo();
        CustomColors colors = index.customColors();
        // Latch first, colours second: any thread that can see the
        // new colours can already claim against their own latch.
        gridFallbackLatch = new GridFallbackLatch(colors);
        customColors = colors;
        // Reload-time map.*/dye.*/sheep.* table swap (#2730/#2743): validated as a
        // whole before any entry is written; a failed application
        // restores vanilla and names every entry it could not write,
        // once per reload like the unsupported-key warning below.
        List<String> swapFailures = CustomColorTableSwap.apply(colors);
        if (!swapFailures.isEmpty()) {
            LOGGER.warn("Custom Colors: map/dye/sheep colours not applied: {}", swapFailures);
        }
        List<String> ignoredColorKeys = ignoredCustomColorKeys(colors);
        if (!ignoredColorKeys.isEmpty()) {
            LOGGER.warn("Custom Colors: unsupported color.properties keys ignored: {}", ignoredColorKeys);
        }
        if (source != null) {
            try {
                MobPackScanner.Result mobScanned = MobPackScanner.scan(source);
                mobScanned.warnings().forEach(warning ->
                        LOGGER.warn("Random Entities rule {}: {}", warning.path(), warning.warning()));
                RandomEntitiesRuntime.install(mobScanned.index());
            } catch (IOException | RuntimeException e) {
                LOGGER.debug("Cannot scan Random Entities mob pack", e);
                RandomEntitiesRuntime.clear();
            }
        } else {
            RandomEntitiesRuntime.clear();
        }
        if (colors == null || source == null) {
            return;
        }
        String colorDir = ColorPropertiesPaths.colorPropertiesDirectory(index.scannedProperties());
        for (CustomColors.Channel channel : CustomColors.Channel.values()) {
            // A declared palette is relative to color.properties and
            // wins; the fixed-name colormap/<channel>.png is a full
            // pack path and needs no color.properties at all.
            String declared = colors.palettePath(channel);
            String normalized = ColorPropertiesPaths.normalizePalettePath(declared);
            String palette = normalized != null && colorDir != null
                    ? colorDir + normalized
                    : colors.fixedNamePalettePath(channel);
            if (palette == null) {
                continue;
            }
            try {
                byte[] bytes = source.read(palette);
                if (bytes == null) {
                    continue;
                }
                BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
                if (image == null) {
                    continue;
                }
                int w = image.getWidth();
                int h = image.getHeight();
                int[] argb = image.getRGB(0, 0, w, h, null, 0, w);
                colors.installPalette(channel, new Colormap(argb, w, h));
            } catch (IOException | RuntimeException e) {
                LOGGER.debug("Cannot decode {} colormap {}", channel, palette, e);
            }
        }
    }


    /**
     * The {@code color.properties} keys the installed pack ships that
     * Facet does not honour, so {@link #install} can warn about them
     * once per reload. Fires even when the file's honoured content is
     * empty — that is exactly the real-OptiFine-grammar case; empty
     * when there is no file or every key is honoured.
     */
    static List<String> ignoredCustomColorKeys(CustomColors colors) {
        return colors == null ? List.of() : colors.unsupportedKeys();
    }

    public static boolean hasCitRules() {
        return !citRules.isEmpty();
    }

    public static boolean hasCustomColors() {
        CustomColors colors = customColors;
        return colors != null && !colors.isEmpty();
    }

    public static boolean hasRandomEntities() {
        return RandomEntitiesRuntime.hasEntries();
    }

    /** Resolves the Random Entities texture variant for {@code entity}, or returns {@code base} untouched. */
    public static ResourceLocation randomEntityTexture(EntityLivingBase entity, ResourceLocation base) {
        return RandomEntitiesRuntime.resolve(entity, base);
    }

    /**
     * The CIT armor sheet replacing the vanilla one for this stack, or
     * null to keep vanilla. {@code type} is vanilla's second-pass marker:
     * {@code "overlay"} selects the leather overlay sheet.
     */
    public static String citArmorTexture(ItemStack stack, Entity entity, EntityEquipmentSlot slot, String type) {
        if (citRules.isEmpty() || stack == null || stack.isEmpty()) {
            return null;
        }
        CitRule rule = CitMatcher.resolve(citRules, CitRule.Type.ARMOR, ForgeCitItemView.of(stack));
        if (rule == null) {
            return null;
        }
        int layer = slot == EntityEquipmentSlot.LEGS
                ? CitArmorTextures.LAYER_LEGGINGS : CitArmorTextures.LAYER_MAIN;
        return CitArmorTextures.textureFor(rule, layer, "overlay".equals(type));
    }

    /**
     * Custom Colors override for the IBlockColor path: returns the
     * pack colour for grass / foliage / water blocks, or
     * {@code vanilla} untouched for anything the pack does not govern.
     */
    public static int customColor(IBlockState state, IBlockAccess world, BlockPos pos, int vanilla) {
        CustomColors colors = customColors;
        if (colors == null || colors.isEmpty()) {
            return vanilla;
        }
        // lilypad= is a fixed colour: it needs no biome, so it answers
        // even where the caller has no world/pos (round 23 F39) — that
        // null-world call is the held/inventory item form delegating
        // through BlockColors (round 23 F47).
        if (state.getBlock() instanceof BlockLilyPad && colors.lilypad() != null) {
            return colors.lilypad();
        }
        if (world == null || pos == null) {
            // Grid colours need a biome id and height, so the
            // held/inventory form falls back to vanilla (#2742
            // ruling: vanilla, warned once per pack, never climate
            // sampling). Only a channel the pack actually carries
            // grid content for counts as a hit: a sky-only grid pack
            // loses nothing on a grass block and must not warn.
            CustomColors.Channel channel = channelFor(state);
            if (colors.isGridFormat() && channel != null
                    && colors.hasGridContent(channel)
                    && claimGridFallbackWarning(colors)) {
                LOGGER.warn("Custom Colors: palette.format=grid colour unavailable "
                        + "(no world/position); falling back to vanilla for those blocks");
            }
            return vanilla;
        }
        CustomColors.Channel channel = channelFor(state);
        if (channel == null) {
            return vanilla;
        }
        // Vanilla's double-plant handler samples the biome at the lower
        // half; mirror it so both halves resolve to the same colour.
        BlockPos biomePos = state.getBlock() instanceof BlockDoublePlant
                && state.getValue(BlockDoublePlant.HALF) == BlockDoublePlant.EnumBlockHalf.UPPER
                ? pos.down() : pos;
        Biome biome = world.getBiome(biomePos);
        String biomeName = biome.getRegistryName() == null ? null : biome.getRegistryName().toString();
        if (colors.isGridFormat()) {
            int biomeId = Biome.getIdForBiome(biome);
            int resolved = colors.resolveGrid(channel, biomeName, biomeId,
                    biomePos.getY(), vanilla);
            // Warn only when the answer really is the vanilla
            // fallback: a per-biome or channel fixed colour winning
            // for an id-less biome is the pack working, not a loss.
            // The latch is claimed before the message is built, so
            // the per-block path allocates nothing once it has fired.
            if (biomeId < 0 && colors.gridFallbackReachesVanilla(channel, biomeName)
                    && claimGridFallbackWarning(colors)) {
                LOGGER.warn("Custom Colors: palette.format=grid colour unavailable "
                        + "(biome {} has no era biome id); falling back to vanilla "
                        + "for those blocks", biomeName);
            }
            return resolved;
        }
        return colors.resolve(channel, biomeName,
                biome.getTemperature(biomePos), biome.getRainfall(), vanilla);
    }

    /**
     * Claims the installed pack's one grid-fallback warning (#2742):
     * true for exactly one caller per install generation, however
     * many mesh workers race it; false once fired, and false for a
     * superseded pack whose latch is no longer the installed one.
     * Package-private so the contract test can pin the claim.
     */
    static boolean claimGridFallbackWarning(CustomColors colors) {
        GridFallbackLatch latch = gridFallbackLatch;
        return latch != null && latch.colors == colors
                && latch.warned.compareAndSet(false, true);
    }

    /** Whether the installed pack's grid-fallback warning has fired. */
    static boolean gridFallbackWarningFired() {
        GridFallbackLatch latch = gridFallbackLatch;
        return latch != null && latch.warned.get();
    }

    /**
     * The channel a state's vanilla tint belongs to, or null when Custom
     * Colors never governs it. Mirrors the vanilla 1.12.2
     * {@code BlockColors} registrations that sample the grass/foliage
     * tables: tall grass samples the grass table in-world for every type,
     * double plants only for the grass/fern variants (the flower variants'
     * handler returns -1, so they stay vanilla), reeds (sugar cane)
     * sample the grass table like tall grass, and vines sample the
     * foliage table like leaves.
     */
    static CustomColors.Channel channelFor(IBlockState state) {
        Block block = state.getBlock();
        if (block instanceof BlockGrass || block instanceof BlockTallGrass
                || block instanceof BlockReed) {
            return CustomColors.Channel.GRASS;
        }
        if (block instanceof BlockDoublePlant) {
            BlockDoublePlant.EnumPlantType variant = state.getValue(BlockDoublePlant.VARIANT);
            return variant == BlockDoublePlant.EnumPlantType.GRASS
                    || variant == BlockDoublePlant.EnumPlantType.FERN
                    ? CustomColors.Channel.GRASS : null;
        }
        if (block instanceof BlockLeaves || block instanceof BlockVine) {
            return CustomColors.Channel.FOLIAGE;
        }
        if (block instanceof BlockLiquid && block.getDefaultState().getMaterial() == Material.WATER) {
            return CustomColors.Channel.WATER;
        }
        return null;
    }
}

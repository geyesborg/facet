package org.soutalab.facet.forge.mcpatcher;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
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

    private McPatcherRuntime() {}

    public static void clear() {
        citRules = List.of();
        customColors = null;
        // Pack removal restores the captured vanilla map/dye tables
        // exactly (#2730); clear() runs at every atlas reload start,
        // so a failed scan after it also leaves vanilla in place.
        List<String> restoreFailures = CustomColorTableSwap.restore();
        if (!restoreFailures.isEmpty()) {
            LOGGER.warn("Custom Colors: could not restore vanilla map/dye colours: {}",
                    restoreFailures);
        }
        RandomEntitiesRuntime.clear();
    }

    /** Installs one pack scan, decoding any declared colormap palettes through {@code source}. */
    public static void install(McPatcherPackIndex index, PackResourceSource source) {
        citRules = index.citRules() == null ? List.of() : List.copyOf(index.citRules());
        CustomColors colors = index.customColors();
        customColors = colors;
        // Reload-time map.*/dye.* table swap (#2730): validated as a
        // whole before any entry is written; a failed application
        // restores vanilla and names every entry it could not write,
        // once per reload like the unsupported-key warning below.
        List<String> swapFailures = CustomColorTableSwap.apply(colors);
        if (!swapFailures.isEmpty()) {
            LOGGER.warn("Custom Colors: map/dye colours not applied: {}", swapFailures);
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
        String colorDir = colorPropertiesDirectory(index.scannedProperties());
        for (CustomColors.Channel channel : CustomColors.Channel.values()) {
            // A declared palette is relative to color.properties and
            // wins; the fixed-name colormap/<channel>.png is a full
            // pack path and needs no color.properties at all.
            String declared = colors.palettePath(channel);
            String normalized = declared == null ? null : normalizePalettePath(declared);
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
     * The pack directory prefix of the scanned root {@code color.properties},
     * or null when the pack shipped none. Mirrors the scanner's root config
     * layout ({@code assets/<namespace>/(mcpatcher|optifine)/color.properties},
     * whole filename compared ASCII case-insensitively), so uppercase stems
     * are found and a deeper CTM rule file named {@code color.properties}
     * cannot be picked as the root config.
     */
    private static String colorPropertiesDirectory(List<String> scannedProperties) {
        for (String path : scannedProperties) {
            if (isRootColorProperties(path)) {
                return path.substring(0, path.lastIndexOf('/') + 1);
            }
        }
        return null;
    }

    private static boolean isRootColorProperties(String path) {
        if (path.endsWith("/")) {
            return false;
        }
        int first = path.indexOf('/');
        if (first < 0) {
            return false;
        }
        int second = path.indexOf('/', first + 1);
        if (second < 0) {
            return false;
        }
        int third = path.indexOf('/', second + 1);
        if (third < 0 || path.indexOf('/', third + 1) >= 0) {
            return false;
        }
        return asciiEqualsIgnoreCase(path, 0, first, "assets")
                && (asciiEqualsIgnoreCase(path, second + 1, third, "mcpatcher")
                        || asciiEqualsIgnoreCase(path, second + 1, third, "optifine"))
                && asciiEqualsIgnoreCase(path, third + 1, path.length(), "color.properties");
    }

    /**
     * Normalises a declared palette path for exact pack-source lookup:
     * backslashes become slashes, leading slashes and {@code ./} segments
     * are stripped repeatedly, duplicate slashes collapse, and any
     * {@code ..} segment is refused (null) so the declaration cannot leave
     * the {@code color.properties} directory. {@link CustomColors#parse}
     * already refuses traversal at parse time; this is the loader boundary.
     */
    private static String normalizePalettePath(String declared) {
        if (declared == null) {
            return null;
        }
        String slashed = declared.replace('\\', '/');
        int start = 0;
        int length = slashed.length();
        while (true) {
            while (start < length && slashed.charAt(start) == '/') {
                start++;
            }
            if (start + 1 < length
                    && slashed.charAt(start) == '.'
                    && slashed.charAt(start + 1) == '/') {
                start += 2;
                continue;
            }
            break;
        }
        if (start >= length) {
            return null;
        }
        StringBuilder out = new StringBuilder(length - start);
        boolean previousSlash = false;
        for (int i = start; i < length; i++) {
            char c = slashed.charAt(i);
            if (c == '/') {
                if (previousSlash) {
                    continue;
                }
                previousSlash = true;
            } else {
                previousSlash = false;
            }
            out.append(c);
        }
        String normalized = out.toString();
        int segmentStart = 0;
        for (int i = 0; i <= normalized.length(); i++) {
            if (i == normalized.length() || normalized.charAt(i) == '/') {
                if (i - segmentStart == 2
                        && normalized.charAt(segmentStart) == '.'
                        && normalized.charAt(segmentStart + 1) == '.') {
                    return null;
                }
                segmentStart = i + 1;
            }
        }
        return normalized;
    }

    private static boolean asciiEqualsIgnoreCase(String text, int from, int to, String known) {
        if (to - from != known.length()) {
            return false;
        }
        for (int i = 0; i < known.length(); i++) {
            char a = text.charAt(from + i);
            char b = known.charAt(i);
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
        return colors.resolve(channel, biomeName,
                biome.getTemperature(biomePos), biome.getRainfall(), vanilla);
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

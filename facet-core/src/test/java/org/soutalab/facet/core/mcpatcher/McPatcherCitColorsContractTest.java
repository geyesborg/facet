package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Contracts for the MP-3 consumer (live CIT matching + armor texture
 * replacement, q-facet-v041-0045) and MP-5 Custom Colors
 * (q-facet-v041-0044).
 */
class McPatcherCitColorsContractTest {

    private static CitRule rule(String text) {
        return CitRule.parse(McPatcherProperties.parse(text), "test.properties");
    }

    private static CitItemView stack(String item, int damage, int maxDamage, int count) {
        return new CitItemView(item, damage, maxDamage, count, Map.of(), Map.of());
    }

    // ---- CIT live matching (0045) ----

    @Test
    void damagePercentUsesTruncatingConversion() {
        // (100 * 33) / 250 = 13 truncated, per the D6 decomp record.
        assertEquals(13, new CitItemView("minecraft:bow", 33, 250, 1, Map.of(), Map.of()).damagePercent());
        assertEquals(0, new CitItemView("minecraft:apple", 0, 0, 1, Map.of(), Map.of()).damagePercent());
        CitRule rule = rule("type=item\nitems=bow\ndamage=10-20\ndamagePercentage=true\ntexture=x\n");
        assertTrue(CitMatcher.matches(rule, stack("minecraft:bow", 33, 250, 1)));
        assertFalse(CitMatcher.matches(rule, stack("minecraft:bow", 200, 250, 1)));
    }

    @Test
    void rawDamageAndStackRangesGateTheMatch() {
        CitRule rule = rule("type=item\nitems=diamond_sword\ndamage=100-\nstackSize=1-2\ntexture=x\n");
        assertTrue(CitMatcher.matches(rule, stack("diamond_sword", 150, 1561, 1)));
        assertFalse(CitMatcher.matches(rule, stack("diamond_sword", 50, 1561, 1)));
        assertFalse(CitMatcher.matches(rule, stack("diamond_sword", 150, 1561, 3)));
        assertFalse(CitMatcher.matches(rule, stack("minecraft:iron_sword", 150, 250, 1)));
    }

    @Test
    void enchantmentIdsAndLevelsMustAllBePresent() {
        CitRule rule = rule("type=item\nitems=bow\nenchantmentIDs=48 51\nenchantmentLevels=5 1\ntexture=x\n");
        CitItemView ok = new CitItemView("minecraft:bow", 0, 384, 1, Map.of(48, 5, 51, 1), Map.of());
        CitItemView weak = new CitItemView("minecraft:bow", 0, 384, 1, Map.of(48, 4, 51, 1), Map.of());
        CitItemView missing = new CitItemView("minecraft:bow", 0, 384, 1, Map.of(48, 5), Map.of());
        assertTrue(CitMatcher.matches(rule, ok));
        assertFalse(CitMatcher.matches(rule, weak));
        assertFalse(CitMatcher.matches(rule, missing));
    }

    @Test
    void nbtConditionsWalkMapsListsAndSupportNegationAndPatterns() {
        CitRule rule = rule("type=item\nitems=skull\n"
                + "nbt.SkullOwner.Name=pattern:Ste*\n"
                + "nbt.display.Lore.0=regex:.*blessed.*\n"
                + "nbt.Unbreakable=!0\ntexture=x\n");
        Map<String, Object> nbt = Map.of(
                "SkullOwner", Map.of("Name", "Steve"),
                "display", Map.of("Lore", List.of("a blessed blade")),
                "Unbreakable", 1);
        assertTrue(CitMatcher.matches(rule,
                new CitItemView("minecraft:skull", 3, 0, 1, Map.of(), nbt)));
        Map<String, Object> wrongName = Map.of(
                "SkullOwner", Map.of("Name", "Alex"),
                "display", Map.of("Lore", List.of("a blessed blade")),
                "Unbreakable", 1);
        assertFalse(CitMatcher.matches(rule,
                new CitItemView("minecraft:skull", 3, 0, 1, Map.of(), wrongName)));
    }

    @Test
    void weightIsPriorityAndResolvePicksTheHighest() {
        CitRule low = rule("type=item\nitems=bow\nweight=1\ntexture=low\n");
        CitRule high = rule("type=item\nitems=bow\nweight=9\ntexture=high\n");
        CitItemView bow = stack("minecraft:bow", 0, 384, 1);
        assertEquals("high", CitMatcher.resolve(List.of(low, high), CitRule.Type.ITEM, bow).texture());
        assertNull(CitMatcher.resolve(List.of(low, high), CitRule.Type.ARMOR, bow));
    }

    @Test
    void armorTextureExpandsLayersAndLeatherOverlay() {
        CitRule rule = rule("type=armor\nitems=diamond_chestplate\ntexture=cit/diamond\n");
        assertEquals("minecraft:cit/diamond_layer_1.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, false));
        assertEquals("minecraft:cit/diamond_layer_2.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_LEGGINGS, false));
        assertEquals("minecraft:cit/diamond_layer_1_overlay.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, true));
        CitRule explicit = rule("type=armor\nitems=iron_helmet\ntexture=cit/iron_layer_2.png\n");
        assertEquals("minecraft:cit/iron_layer_1.png",
                CitArmorTextures.textureFor(explicit, CitArmorTextures.LAYER_MAIN, false));
        assertNull(CitArmorTextures.textureFor(rule("type=armor\nitems=x\n"), 1, false));
    }

    @Test
    void armorTextureResolvesAgainstPropertiesPath() {
        String source = "assets/minecraft/optifine/cit/armor/diamond.properties";
        // Bare and ./ names sit beside the .properties.
        for (String texture : List.of("diamond", "./diamond")) {
            CitRule rule = CitRule.parse(McPatcherProperties.parse(
                    "type=armor\nitems=diamond_chestplate\ntexture=" + texture + "\n"), source);
            assertEquals("minecraft:optifine/cit/armor/diamond_layer_1.png",
                    CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, false), texture);
        }
        // ~/ is under the optifine root, / and full locations verbatim.
        CitRule tilde = CitRule.parse(McPatcherProperties.parse(
                "type=armor\nitems=x\ntexture=~/cit/diamond\n"), source);
        assertEquals("minecraft:optifine/cit/diamond_layer_2.png",
                CitArmorTextures.textureFor(tilde, CitArmorTextures.LAYER_LEGGINGS, false));
        CitRule full = CitRule.parse(McPatcherProperties.parse(
                "type=armor\nitems=x\ntexture=example:textures/armor/diamond\n"), source);
        assertEquals("example:textures/armor/diamond_layer_1.png",
                CitArmorTextures.textureFor(full, CitArmorTextures.LAYER_MAIN, false));
        // Traversal outside the pack keeps the vanilla sheet.
        CitRule escape = CitRule.parse(McPatcherProperties.parse(
                "type=armor\nitems=x\ntexture=../diamond\n"), source);
        assertNull(CitArmorTextures.textureFor(escape, CitArmorTextures.LAYER_MAIN, false));
    }

    // ---- Custom Colors (0044) ----

    @Test
    void colormapSamplesByClimateLikeTheVanillaTables() {
        int[] pixels = new int[256 * 256];
        // x from temperature (inverted), y from rainfall*temperature (inverted).
        pixels[0] = 0xFF112233;
        pixels[255 * 256 + 255] = 0xFF445566;
        Colormap map = new Colormap(pixels, 256, 256);
        assertEquals(0x112233, map.colorAt(1.0, 1.0));
        assertEquals(0x445566, map.colorAt(0.0, 0.0));
        // Out-of-range climates clamp instead of reading outside the image.
        assertEquals(0x112233, map.colorAt(7.5, 3.0));
    }

    @Test
    void colorPropertiesResolutionOrderIsBiomeThenPaletteThenFixedThenVanilla() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "grass=112233\ngrass.plains=445566\ngrass.palette=mcpatcher/colormap/grass.png\n"
                        + "foliage=#778899\nsky=AABBCC\n"));
        assertEquals("mcpatcher/colormap/grass.png", colors.palettePath(CustomColors.Channel.GRASS));
        assertEquals(0xAABBCC, colors.sky());
        // Per-biome fixed colour wins even over an installed palette.
        int[] pixels = new int[4];
        pixels[0] = 0xFF010203;
        colors.installPalette(CustomColors.Channel.GRASS, new Colormap(pixels, 2, 2));
        assertEquals(0x445566, colors.resolve(CustomColors.Channel.GRASS, "minecraft:plains", 0.5, 0.5, 0x999999));
        // Palette beats the channel fixed colour for other biomes.
        assertEquals(0x010203, colors.resolve(CustomColors.Channel.GRASS, "desert", 1.0, 1.0, 0x999999));
        // No palette for foliage: its fixed colour applies; water falls back to vanilla.
        assertEquals(0x778899, colors.resolve(CustomColors.Channel.FOLIAGE, "plains", 0.5, 0.5, 0x999999));
        assertEquals(0x999999, colors.resolve(CustomColors.Channel.WATER, "plains", 0.5, 0.5, 0x999999));
    }

    @Test
    void unsupportedSpecKeysAreRecordedNotSilentlyDropped() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "particle.water=112233\nlilypad=445566\npotion.water=778899\n"
                        + "fog.nether=AABBCC\nsky.end=DDEEFF\npalette.format=grid\n"
                        + "particle.water=000000\n"));
        // lilypad= is honoured since round 23 F39 and
        // palette.format=grid since #2742; the rest stay recorded.
        assertEquals(List.of("particle.water", "potion.water",
                "fog.nether", "sky.end"), colors.unsupportedKeys());
        assertEquals(0x445566, colors.lilypad());
    }

    @Test
    void honouredKeysAreNotReportedButSkyFogAndGarbledAre() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "grass=112233\ngrass.plains=445566\ngrass.palette=colormap/grass.png\n"
                        + "sky=AABBCC\nfog=DDEEFF\nfoliage=zzzzzz\n"));
        assertEquals(List.of("sky", "fog", "foliage"), colors.unsupportedKeys());
        assertEquals(List.of(), CustomColors.parse(
                McPatcherProperties.parse("")).unsupportedKeys());
    }

    @Test
    void scannerPicksUpColorPropertiesWithMcpatcherTwinPriority() throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/minecraft/optifine/color.properties",
                "grass=000001\n".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "assets/minecraft/mcpatcher/color.properties",
                "grass=000002\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        McPatcherPackIndex idx = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack)).index();
        assertNotNull(idx.customColors());
        assertEquals(0x000002, idx.customColors().resolve(
                CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999));
    }
}

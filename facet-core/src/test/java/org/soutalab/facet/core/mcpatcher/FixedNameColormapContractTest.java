package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Fixed-name colormaps (#2613): {@code colormap/{grass,foliage,water}.png}
 * is consumed as that channel's default palette with no
 * {@code color.properties} required, a declared palette wins over the
 * fixed name, and any other {@code colormap/*.png} is reported instead
 * of silently ignored.
 */
class FixedNameColormapContractTest {

    private static byte[] text(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void fixedNameOnlyPackConsumesChannelPalettes() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/colormap/grass.png", text(""));
        pack.put("assets/minecraft/optifine/colormap/water.png", text(""));

        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));

        CustomColors colors = r.index().customColors();
        assertNotNull(colors, "fixed names alone are Custom Colors content");
        assertFalse(colors.isEmpty());
        assertEquals("assets/minecraft/optifine/colormap/grass.png",
                colors.fixedNamePalettePath(CustomColors.Channel.GRASS));
        assertEquals("assets/minecraft/optifine/colormap/water.png",
                colors.fixedNamePalettePath(CustomColors.Channel.WATER));
        assertNull(colors.fixedNamePalettePath(CustomColors.Channel.FOLIAGE));
        assertNull(colors.palettePath(CustomColors.Channel.GRASS),
                "nothing was declared, so no declared path is invented");
        assertTrue(r.unsupported().isEmpty(), () -> "unexpected: " + r.unsupported());

        // The loader installs the decoded fixed-name palette through the
        // same seat as a declared one; undeclared channels stay vanilla.
        int[] pixels = new int[4];
        pixels[0] = 0xFF0A0B0C;
        colors.installPalette(CustomColors.Channel.GRASS, new Colormap(pixels, 2, 2));
        assertEquals(0x0A0B0C,
                colors.resolve(CustomColors.Channel.GRASS, "plains", 1.0, 1.0, 0x999999));
        assertEquals(0x999999,
                colors.resolve(CustomColors.Channel.FOLIAGE, "plains", 1.0, 1.0, 0x999999));
    }

    @Test
    void declaredPaletteWinsAndFixedNameFillsUndeclaredChannel() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/color.properties",
                text("grass.palette=colormap/custom.png\n"));
        pack.put("assets/minecraft/optifine/colormap/custom.png", text(""));
        pack.put("assets/minecraft/optifine/colormap/grass.png", text(""));
        pack.put("assets/minecraft/optifine/colormap/foliage.png", text(""));

        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));

        CustomColors colors = r.index().customColors();
        assertNotNull(colors);
        assertEquals("colormap/custom.png", colors.palettePath(CustomColors.Channel.GRASS),
                "the declaration is kept exactly as written");
        assertEquals("assets/minecraft/optifine/colormap/foliage.png",
                colors.fixedNamePalettePath(CustomColors.Channel.FOLIAGE));
        // The declared custom PNG and both channel fixed names are all
        // consumed or shadowed, so none of them is warned about.
        assertTrue(r.unsupported().isEmpty(), () -> "unexpected: " + r.unsupported());
    }

    @Test
    void mcpatcherRootShadowsOptifineFixedName() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/colormap/grass.png", text(""));
        pack.put("assets/minecraft/mcpatcher/colormap/grass.png", text(""));

        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));

        assertEquals("assets/minecraft/mcpatcher/colormap/grass.png",
                r.index().customColors().fixedNamePalettePath(CustomColors.Channel.GRASS));
        assertTrue(r.unsupported().isEmpty(), () -> "unexpected: " + r.unsupported());
    }

    @Test
    void mcpatcherRootWinsAcrossNamespaces() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/colormap/grass.png", text(""));
        pack.put("assets/example/mcpatcher/colormap/grass.png", text(""));

        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));

        assertEquals("assets/example/mcpatcher/colormap/grass.png",
                r.index().customColors().fixedNamePalettePath(CustomColors.Channel.GRASS),
                "the mcpatcher root wins over optifine, as for rule files");
        assertTrue(r.unsupported().isEmpty(), () -> "unexpected: " + r.unsupported());
    }

    @Test
    void nonChannelColormapsAreReportedAggregated() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/colormap/grass.png", text(""));
        pack.put("assets/minecraft/optifine/colormap/redstone.png", text(""));
        pack.put("assets/minecraft/optifine/colormap/nested/deep.png", text(""));

        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));

        // redstone.png is a known fixed-name colormap without a
        // consumer (#5683) and is named as such; only the nested
        // orphan stays in the unreferenced bucket.
        assertEquals(List.of(
                "fixed-name colormap redstone.png (assets/minecraft/optifine/colormap/) x1",
                "unreferenced colormap PNGs (assets/minecraft/optifine/colormap/) x1"),
                r.unsupported());
        assertEquals("assets/minecraft/optifine/colormap/grass.png",
                r.index().customColors().fixedNamePalettePath(CustomColors.Channel.GRASS),
                "the channel fixed name is still consumed beside the orphans");
    }

    @Test
    void uppercasePngExtensionFixedNameIsConsumed() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/colormap/water.PNG", text(""));
        pack.put("assets/minecraft/optifine/colormap/grass.Png", text(""));
        pack.put("assets/minecraft/optifine/colormap/foliage.png", text(""));
        pack.put("assets/minecraft/optifine/colormap/FOLIAGE.PNG", text(""));
        pack.put("assets/minecraft/optifine/colormap/redstone.PNG", text(""));

        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));

        CustomColors colors = r.index().customColors();
        assertNotNull(colors, "uppercase-extension fixed names are Custom Colors content");
        assertEquals("assets/minecraft/optifine/colormap/water.PNG",
                colors.fixedNamePalettePath(CustomColors.Channel.WATER));
        assertEquals("assets/minecraft/optifine/colormap/grass.Png",
                colors.fixedNamePalettePath(CustomColors.Channel.GRASS));
        assertEquals("assets/minecraft/optifine/colormap/foliage.png",
                colors.fixedNamePalettePath(CustomColors.Channel.FOLIAGE),
                "the canonical lowercase spelling wins when both ship");
        // The consumed/shadowed fixed names are not warned about,
        // including the uppercase-stem FOLIAGE.PNG shadowed by the
        // canonical spelling; redstone.PNG is named as a fixed-name
        // colormap without a consumer (#5683).
        assertEquals(List.of(
                "fixed-name colormap redstone.png (assets/minecraft/optifine/colormap/) x1"),
                r.unsupported());
    }

    @Test
    void uppercaseChannelStemFixedNameIsConsumed() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/colormap/WATER.png", text(""));
        pack.put("assets/minecraft/optifine/colormap/Grass.PNG", text(""));
        pack.put("assets/minecraft/optifine/colormap/FOLIAGE.png", text(""));
        pack.put("assets/minecraft/optifine/colormap/waters.png", text(""));

        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));

        CustomColors colors = r.index().customColors();
        assertNotNull(colors, "uppercase-stem fixed names are Custom Colors content");
        assertEquals("assets/minecraft/optifine/colormap/WATER.png",
                colors.fixedNamePalettePath(CustomColors.Channel.WATER));
        assertEquals("assets/minecraft/optifine/colormap/Grass.PNG",
                colors.fixedNamePalettePath(CustomColors.Channel.GRASS));
        assertEquals("assets/minecraft/optifine/colormap/FOLIAGE.png",
                colors.fixedNamePalettePath(CustomColors.Channel.FOLIAGE));
        // Near-miss stems stay orphans; consumed fixed names do not warn.
        assertEquals(List.of(
                "unreferenced colormap PNGs (assets/minecraft/optifine/colormap/) x1"),
                r.unsupported());
    }

    @Test
    void canonicalChannelStemWinsBothShipAndRootShadowsAcrossStems() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        // Stem rank beats extension rank: water.PNG (exact stem) wins
        // over WATER.png (exact extension) in the same root.
        pack.put("assets/minecraft/optifine/colormap/WATER.png", text(""));
        pack.put("assets/minecraft/optifine/colormap/water.PNG", text(""));
        // The mcpatcher root shadows its optifine twin across stem
        // spellings, even when the optifine spelling is canonical.
        pack.put("assets/minecraft/optifine/colormap/grass.png", text(""));
        pack.put("assets/minecraft/mcpatcher/colormap/GRASS.png", text(""));

        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));

        CustomColors colors = r.index().customColors();
        assertNotNull(colors);
        assertEquals("assets/minecraft/optifine/colormap/water.PNG",
                colors.fixedNamePalettePath(CustomColors.Channel.WATER),
                "exact stem outranks exact extension");
        assertEquals("assets/minecraft/mcpatcher/colormap/GRASS.png",
                colors.fixedNamePalettePath(CustomColors.Channel.GRASS),
                "mcpatcher root shadows optifine across stem spellings");
        assertTrue(r.unsupported().isEmpty(), () -> "unexpected: " + r.unsupported());
    }

    @Test
    void declaredPaletteSpellingsConsumeCanonicalColormapPaths() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/mcpatcher/color.properties",
                text("grass.palette=./colormap/custom.png\n"
                        + "foliage.palette=colormap\\\\custom2.png\n"
                        + "water.palette=colormap//custom3.png\n"));
        pack.put("assets/minecraft/mcpatcher/colormap/custom.png", text(""));
        pack.put("assets/minecraft/mcpatcher/colormap/custom2.png", text(""));
        pack.put("assets/minecraft/mcpatcher/colormap/custom3.png", text(""));

        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));

        CustomColors colors = r.index().customColors();
        assertNotNull(colors);
        assertEquals("./colormap/custom.png",
                colors.palettePath(CustomColors.Channel.GRASS),
                "the declaration is kept exactly as written");
        assertEquals("colormap\\custom2.png",
                colors.palettePath(CustomColors.Channel.FOLIAGE));
        assertEquals("colormap//custom3.png",
                colors.palettePath(CustomColors.Channel.WATER));
        assertTrue(r.unsupported().isEmpty(),
                () -> "normalised declared palettes are consumed: " + r.unsupported());
    }

    @Test
    void deeperColorPropertiesDecoyDoesNotDisplaceRootPalette() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/aaa/mcpatcher/ctm/color.properties",
                text("matchBlocks=stone\n"));
        pack.put("assets/minecraft/mcpatcher/color.properties",
                text("grass.palette=colormap/custom.png\n"));
        pack.put("assets/minecraft/mcpatcher/colormap/custom.png", text(""));

        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));

        assertNotNull(r.index().customColors());
        assertEquals("colormap/custom.png",
                r.index().customColors().palettePath(CustomColors.Channel.GRASS));
        assertTrue(r.unsupported().isEmpty(),
                () -> "the root color.properties's palette is consumed: " + r.unsupported());
    }

    @Test
    void packsWithoutColormapsAreUnchanged() throws IOException {
        Map<String, byte[]> declared = new HashMap<>();
        declared.put("assets/minecraft/optifine/color.properties", text("grass=112233\n"));
        McPatcherPackScanner.Result r =
                McPatcherPackScanner.scan(PackResourceSource.ofMap(declared));
        assertEquals(0x112233, r.index().customColors()
                .resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999));
        assertNull(r.index().customColors().fixedNamePalettePath(CustomColors.Channel.GRASS));
        assertTrue(r.unsupported().isEmpty(), () -> "unexpected: " + r.unsupported());

        McPatcherPackScanner.Result empty =
                McPatcherPackScanner.scan(PackResourceSource.ofMap(Map.of()));
        assertNull(empty.index().customColors(), "no pack content, no Custom Colors");
        assertTrue(empty.unsupported().isEmpty());
    }
}

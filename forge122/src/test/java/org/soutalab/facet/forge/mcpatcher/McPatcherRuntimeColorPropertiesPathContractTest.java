package org.soutalab.facet.forge.mcpatcher;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.CustomColors;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.McPatcherPackScanner;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the runtime loader's {@code color.properties} root
 * discovery and declared palette path lookup: the selected root config
 * matches the scanner's case-insensitive root layout (an uppercase
 * {@code COLOR.properties} stem works and a deeper CTM rule named
 * {@code color.properties} is not mistaken for it), and declared
 * {@code <channel>.palette} paths are normalised to the exact pack-relative
 * form a strict resource source serves without ever escaping the config
 * directory through {@code ..}.
 */
class McPatcherRuntimeColorPropertiesPathContractTest {

    private static final int VANILLA = 0x999999;

    @AfterEach
    void resetRuntime() {
        McPatcherRuntime.clear();
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] png(int rgb) throws IOException {
        BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 2; y++) {
            for (int x = 0; x < 2; x++) {
                image.setRGB(x, y, 0xFF000000 | rgb);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static int installAndResolve(Map<String, byte[]> pack, CustomColors.Channel channel)
            throws IOException {
        PackResourceSource source = PackResourceSource.ofMap(pack);
        McPatcherPackIndex index = McPatcherPackScanner.scan(source).index();
        CustomColors colors = index.customColors();
        assertNotNull(colors, "the pack declares a root color.properties");
        McPatcherRuntime.install(index, source);
        return colors.resolve(channel, "plains", 0.5, 0.5, VANILLA);
    }

    @Test
    void uppercaseRootColorPropertiesStemLoadsDeclaredPalette() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/COLOR.properties",
                utf8("grass.palette=custom.png\n"));
        pack.put("assets/minecraft/optifine/custom.png", png(0x0A0B0C));

        assertEquals(0x0A0B0C,
                installAndResolve(pack, CustomColors.Channel.GRASS));
    }

    @Test
    void deeperCtmColorPropertiesDecoyDoesNotShadowRootConfig() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        // Alphabetically first in the scan: a CTM rule whose file name is
        // color.properties, with a decoy PNG under its own directory. The
        // old suffix match picked this directory and loaded the decoy.
        pack.put("assets/aaa/mcpatcher/ctm/color.properties",
                utf8("matchBlocks=stone\n"));
        pack.put("assets/aaa/mcpatcher/ctm/custom.png", png(0xAA0000));
        pack.put("assets/minecraft/mcpatcher/color.properties",
                utf8("grass.palette=colormap/custom.png\n"));
        pack.put("assets/minecraft/mcpatcher/colormap/custom.png", png(0x123456));

        PackResourceSource source = PackResourceSource.ofMap(pack);
        McPatcherPackScanner.Result result = McPatcherPackScanner.scan(source);
        CustomColors colors = result.index().customColors();
        assertNotNull(colors);
        assertTrue(result.unsupported().isEmpty(),
                () -> "the root color.properties's declared palette is consumed: "
                        + result.unsupported());
        McPatcherRuntime.install(result.index(), source);
        assertEquals(0x123456,
                colors.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, VANILLA));
    }

    @Test
    void declaredPalettePathsAreNormalisedBeforeExactLookup() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/mcpatcher/color.properties",
                utf8("grass.palette=./colormap/grass.png\n"
                        + "foliage.palette=colormap\\\\foliage.png\n"
                        + "water.palette=colormap//water.png\n"));
        // Strict map source: only the canonical slash-separated paths exist.
        pack.put("assets/minecraft/mcpatcher/colormap/grass.png", png(0x101010));
        pack.put("assets/minecraft/mcpatcher/colormap/foliage.png", png(0x202020));
        pack.put("assets/minecraft/mcpatcher/colormap/water.png", png(0x303030));

        PackResourceSource source = PackResourceSource.ofMap(pack);
        McPatcherPackScanner.Result result = McPatcherPackScanner.scan(source);
        assertTrue(result.unsupported().isEmpty(),
                () -> "declared palette spellings consume the canonical PNGs: "
                        + result.unsupported());
        McPatcherPackIndex index = result.index();
        CustomColors colors = index.customColors();
        assertNotNull(colors);
        McPatcherRuntime.install(index, source);

        assertEquals(0x101010,
                colors.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, VANILLA));
        assertEquals(0x202020,
                colors.resolve(CustomColors.Channel.FOLIAGE, "plains", 0.5, 0.5, VANILLA));
        assertEquals(0x303030,
                colors.resolve(CustomColors.Channel.WATER, "plains", 0.5, 0.5, VANILLA));
    }

    @Test
    void leadingSlashesAndRepeatedDotSegmentsAreStripped() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/mcpatcher/color.properties",
                utf8("grass.palette=/././custom.png\n"));
        pack.put("assets/minecraft/mcpatcher/custom.png", png(0x445566));

        assertEquals(0x445566,
                installAndResolve(pack, CustomColors.Channel.GRASS));
    }

    @Test
    void traversalDeclarationRemainsRefusedAndNeverRead() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/mcpatcher/color.properties",
                utf8("grass=112233\n"
                        + "grass.palette=../escape.png\n"
                        + "water.palette=inside.png\n"));
        pack.put("assets/minecraft/mcpatcher/inside.png", png(0x334455));
        pack.put("assets/minecraft/escape.png", png(0x0077AA));

        PackResourceSource delegate = PackResourceSource.ofMap(pack);
        List<String> reads = new ArrayList<>();
        PackResourceSource recording = new PackResourceSource() {
            @Override
            public List<String> paths() {
                return delegate.paths();
            }

            @Override
            public byte[] read(String path) throws IOException {
                reads.add(path);
                return delegate.read(path);
            }
        };
        McPatcherPackIndex index = McPatcherPackScanner.scan(recording).index();
        CustomColors colors = index.customColors();
        assertNotNull(colors);
        reads.clear();
        McPatcherRuntime.install(index, recording);

        assertNull(colors.palettePath(CustomColors.Channel.GRASS));
        assertTrue(colors.unsupportedKeys().contains("grass.palette"));
        assertEquals(0x112233,
                colors.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, VANILLA));
        assertEquals(0x334455,
                colors.resolve(CustomColors.Channel.WATER, "plains", 0.5, 0.5, VANILLA));
        assertTrue(reads.stream().noneMatch(path -> path.contains("..")),
                () -> "no traversal path may reach the source: " + reads);
        assertFalse(reads.contains("assets/minecraft/escape.png"));
    }
}

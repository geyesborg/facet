package org.soutalab.facet.forge.mcpatcher;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.core.mcpatcher.CustomColors;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.McPatcherPackScanner;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Filesystem contract for the {@code <channel>.palette} traversal refusal:
 * {@link McPatcherRuntime#install} reads the declared colormap through the
 * pack's {@link PackResourceSource}, and for a directory pack
 * ({@link PackResourceSource#ofDirectory}) a value like
 * {@code ../../../../outside.png} used to resolve past the pack root and
 * read a file outside it. The refused value now never reaches the read,
 * the channel falls back to its fixed colour, and a safe sibling
 * declaration keeps loading.
 */
class McPatcherRuntimePaletteTraversalContractTest {

    private static final int OUTSIDE_RGB = 0x0077AA;
    private static final int INSIDE_RGB = 0x334455;

    @TempDir
    Path tmp;

    @AfterEach
    void resetRuntime() {
        McPatcherRuntime.clear();
    }

    private static void writePng(Path file, int rgb) throws IOException {
        BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 2; y++) {
            for (int x = 0; x < 2; x++) {
                image.setRGB(x, y, 0xFF000000 | rgb);
            }
        }
        ImageIO.write(image, "png", file.toFile());
    }

    @Test
    void declaredPaletteCannotEscapeThePackDirectory() throws IOException {
        Path outside = tmp.resolve("outside.png");
        writePng(outside, OUTSIDE_RGB);
        Path mcpatcher = tmp.resolve("pack/assets/minecraft/mcpatcher");
        Files.createDirectories(mcpatcher);
        writePng(mcpatcher.resolve("inside.png"), INSIDE_RGB);
        Files.writeString(mcpatcher.resolve("color.properties"),
                "grass=112233\n"
                        + "grass.palette=../../../../outside.png\n"
                        + "water.palette=inside.png\n",
                StandardCharsets.UTF_8);

        Path packRoot = tmp.resolve("pack");
        PackResourceSource source = PackResourceSource.ofDirectory(packRoot);
        McPatcherPackIndex index = McPatcherPackScanner.scan(source).index();
        CustomColors colors = index.customColors();

        McPatcherRuntime.install(index, source);

        // grass.palette was refused: the channel keeps its fixed colour and
        // outside.png was never decoded into a palette.
        assertTrue(colors.unsupportedKeys().contains("grass.palette"));
        assertEquals(0x112233,
                colors.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999));
        // The safe sibling declaration still loads from inside the pack.
        assertEquals(INSIDE_RGB,
                colors.resolve(CustomColors.Channel.WATER, "plains", 0.5, 0.5, 0x999999));
    }
}

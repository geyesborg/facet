package org.soutalab.facet.impl.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * Pins plain-number spellings for {@code width.<index>=<width>} sidecar
 * entries: the grammar writes plain numbers, but
 * {@code Integer.parseInt}/{@code Float.parseFloat} also accept Java
 * spellings ({@code width.+65}, {@code width.65=+3}, {@code width.65=3f},
 * {@code width.65=0x1.0p1}), installing each as the glyph advance
 * instead of ignoring the garbled entry like other bad entries.
 * Plain forms keep working exactly as before.
 */
class PackFontWidthNumericSpellingContractTest {

    private static byte[] png() throws IOException {
        BufferedImage image = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
        int gx = 65 % 16 * 8;
        int gy = 65 / 16 * 8;
        for (int y = gy; y < gy + 8; y++) {
            for (int x = gx; x < gx + 5; x++) {
                image.setRGB(x, y, 0xFFFFFFFF);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static int width65(String sidecar) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        files.put("optifine/font/ascii.png", png());
        files.put("optifine/font/ascii.properties", sidecar.getBytes(StandardCharsets.UTF_8));
        PackFont.Page page = PackFont.load("textures/font/ascii.png", path -> {
            byte[] bytes = files.get(path);
            return bytes == null ? null : new ByteArrayInputStream(bytes);
        });
        assertNotNull(page);
        assertNotNull(page.metrics());
        int[] widths = new int[256];
        page.metrics().install(widths);
        return widths[65];
    }

    @Test
    void javaNumericSpellingsStayIgnored() throws IOException {
        // Measured advance for glyph 65 is 6; each garbled spelling
        // used to install 3 (or 2 for the hex float) instead.
        assertEquals(6, width65("width.+65=3\n"));
        assertEquals(6, width65("width.65=+3\n"));
        assertEquals(6, width65("width.65=3f\n"));
        assertEquals(6, width65("width.65=3d\n"));
        assertEquals(6, width65("width.65=0x1.0p1\n"));
    }

    @Test
    void plainSpellingsStillApply() throws IOException {
        assertEquals(3, width65("width.65=3\n"));
        assertEquals(3, width65("width.65=3.4\n"));
        assertEquals(5, width65("width.65=5.\n"));
        assertEquals(1, width65("width.65=.5\n"));
        assertEquals(3, width65("width.65=3e0\n"));
        assertEquals(3, width65("width.65= 3 \n"));
    }
}

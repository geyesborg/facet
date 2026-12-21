package org.soutalab.facet.impl.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * Pins any-case recognition of the {@code width.N}/{@code blur} keys in a
 * font sidecar: folder/extension spellings and the blur value already
 * fold case, so {@code WIDTH.65=}/{@code BLUR=true} must apply instead
 * of keeping the measured advance and ignoring the filter. The exact
 * canonical spelling wins when both ship in one file.
 */
class PackFontUppercaseKeysContractTest {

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

    private static PackFont.Page load(String root, String sidecar) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        files.put(root + "/font/ascii.png", png());
        if (sidecar != null) {
            files.put(root + "/font/ascii.properties", sidecar.getBytes(StandardCharsets.UTF_8));
        }
        return PackFont.load("textures/font/ascii.png", path -> {
            byte[] bytes = files.get(path);
            return bytes == null ? null : new ByteArrayInputStream(bytes);
        });
    }

    private static int width65(PackFont.Page page) {
        int[] widths = new int[256];
        page.metrics().install(widths);
        return widths[65];
    }

    @Test
    void uppercaseWidthAndBlurApply() throws IOException {
        PackFont.Page page = load("optifine", "WIDTH.65=3\nBLUR=true\n");
        assertNotNull(page);
        assertNotNull(page.metrics());
        assertEquals(3, width65(page));
        assertTrue(page.metrics().linear());
    }

    @Test
    void uppercaseKeysMakePlainVanillaSheetCustom() throws IOException {
        PackFont.Page page = load("textures", "Width.65=3\n");
        assertNotNull(page);
        assertNotNull(page.metrics());
        assertEquals(3, width65(page));
        assertFalse(page.metrics().linear());
    }

    @Test
    void canonicalSpellingWinsWhenBothShip() throws IOException {
        PackFont.Page page = load("optifine", "WIDTH.65=9\nwidth.65=3\nBLUR=true\nblur=false\n");
        assertNotNull(page);
        assertNotNull(page.metrics());
        assertEquals(3, width65(page));
        assertFalse(page.metrics().linear());
    }

    @Test
    void invalidUppercaseEntriesStayIgnored() throws IOException {
        PackFont.Page page = load("optifine", "WIDTH.65=wide\nWIDTH.999=3\nBLUR=maybe\n");
        assertNotNull(page);
        assertNotNull(page.metrics());
        assertEquals(6, width65(page));
        assertFalse(page.metrics().linear());
    }
}

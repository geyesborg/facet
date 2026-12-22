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
 * Pins ASCII-only case matching for PackFont sidecar keys/values:
 * regionMatches(true)/equalsIgnoreCase also fold Unicode lookalikes
 * (dotless ı to I, long ſ to S), so a w\u0131dth.65= key or a
 * blur=fal\u017Fe value must stay unrecognised, while any-case ASCII
 * spellings keep applying.
 */
class PackFontUnicodeCaseFoldContractTest {

    private static byte[] png(int edge) throws IOException {
        BufferedImage image = new BufferedImage(edge, edge, BufferedImage.TYPE_INT_ARGB);
        int cell = edge / 16;
        int gx = 65 % 16 * cell;
        int gy = 65 / 16 * cell;
        for (int y = gy; y < gy + cell; y++) {
            for (int x = gx; x < gx + cell * 5 / 8; x++) {
                image.setRGB(x, y, 0xFFFFFFFF);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static PackFont.Page load(int edge, String sidecar) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        files.put("optifine/font/ascii.png", png(edge));
        files.put("optifine/font/ascii.properties", sidecar.getBytes(StandardCharsets.ISO_8859_1));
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
    void dotlessIWidthKeyStaysIgnored() throws IOException {
        PackFont.Page page = load(128, "w\\u0131dth.65=3\n");
        assertNotNull(page);
        assertNotNull(page.metrics());
        assertEquals(6, width65(page));
    }

    @Test
    void longSFalseBlurStaysUnrecognised() throws IOException {
        PackFont.Page page = load(256, "blur=fal\\u017Fe\n");
        assertNotNull(page);
        assertNotNull(page.metrics());
        assertTrue(page.metrics().linear());
    }

    @Test
    void anyCaseAsciiSpellingsStillApply() throws IOException {
        PackFont.Page page = load(256, "WIDTH.65=3\nBLUR=FALSE\n");
        assertNotNull(page);
        assertNotNull(page.metrics());
        assertEquals(3, width65(page));
        assertFalse(page.metrics().linear());
    }
}

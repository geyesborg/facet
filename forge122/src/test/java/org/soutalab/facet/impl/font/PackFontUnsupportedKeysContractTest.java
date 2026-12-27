package org.soutalab.facet.impl.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * Pins the staged {@code offsetBold}/{@code blend} sidecar keys (#5734):
 * they are parsed and named on the metrics census instead of being
 * silently ignored, while no consumer applies them yet. An
 * {@code offsetBold} of exactly 1.0 asks for the offset Facet already
 * draws and is not named; garbled entries stay silent like garbled
 * {@code width.*}/{@code blur} entries; a plain vanilla sheet keeps null
 * metrics (the warning still fires at load).
 */
class PackFontUnsupportedKeysContractTest {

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

    private static PackFont.Page load(String root, int edge, String sidecar)
            throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        files.put(root + "/font/ascii.png", png(edge));
        if (sidecar != null) {
            files.put(root + "/font/ascii.properties",
                    sidecar.getBytes(StandardCharsets.UTF_8));
        }
        return PackFont.load("textures/font/ascii.png", path -> {
            byte[] bytes = files.get(path);
            return bytes == null ? null : new ByteArrayInputStream(bytes);
        });
    }

    @Test
    void declaredOffsetBoldAndBlendAreNamedOnTheCensus() throws IOException {
        PackFont.Page page = load("optifine", 256, "offsetBold=0.5\nblend=true\n");
        assertNotNull(page);
        assertNotNull(page.metrics());
        assertEquals(List.of("offsetBold", "blend"), page.metrics().unsupportedKeys());
    }

    @Test
    void anyCaseSpellingsAreNamed() throws IOException {
        PackFont.Page page = load("mcpatcher", 128, "OFFSETBOLD=0\nBLEND=false\n");
        assertNotNull(page);
        assertNotNull(page.metrics());
        assertEquals(List.of("offsetBold", "blend"), page.metrics().unsupportedKeys());
    }

    @Test
    void canonicalSpellingWinsWhenBothShip() throws IOException {
        PackFont.Page page = load("optifine", 128,
                "OFFSETBOLD=2\noffsetBold=1\nBLEND=true\nblend=maybe\n");
        assertNotNull(page);
        assertNotNull(page.metrics());
        // Canonical offsetBold=1 is the offset already drawn; the garbled
        // canonical blend leaves the valid variant able to supply it.
        assertEquals(List.of("blend"), page.metrics().unsupportedKeys());
    }

    @Test
    void offsetBoldOneAndGarbledEntriesStayUnnamed() throws IOException {
        PackFont.Page page = load("optifine", 128,
                "offsetBold=1.0\nblend=maybe\n");
        assertNotNull(page);
        assertNotNull(page.metrics());
        assertEquals(List.of(), page.metrics().unsupportedKeys());

        PackFont.Page garbled = load("optifine", 128,
                "offsetBold=wide\nblend=\n");
        assertNotNull(garbled.metrics());
        assertEquals(List.of(), garbled.metrics().unsupportedKeys());
    }

    @Test
    void noSidecarKeysMeansEmptyCensus() throws IOException {
        PackFont.Page page = load("optifine", 256, null);
        assertNotNull(page);
        assertNotNull(page.metrics());
        assertEquals(List.of(), page.metrics().unsupportedKeys());
    }

    @Test
    void plainVanillaSheetKeepsNullMetrics() throws IOException {
        PackFont.Page page = load("textures", 128, "offsetBold=0.25\nblend=true\n");
        assertNotNull(page);
        assertNull(page.metrics());
    }

    @Test
    void eachDeclarationWarnsOnceAcrossReloads() {
        assertTrue(PackFont.warnUnsupportedOnce("offsetBold=0.125, blend=true"));
        assertFalse(PackFont.warnUnsupportedOnce("offsetBold=0.125, blend=true"),
                "the same declaration must not warn again on the next reload");
        assertTrue(PackFont.warnUnsupportedOnce("offsetBold=0.375"),
                "a changed declaration still warns once");
    }
}

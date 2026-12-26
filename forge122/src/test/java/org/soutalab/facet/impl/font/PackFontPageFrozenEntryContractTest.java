package org.soutalab.facet.impl.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;

/**
 * A loaded font page is frozen at construction: it always names where it
 * came from and carries its sheet, and consumers dereference both. A null
 * path or image must be refused by name there, not installed silently to
 * blow up unnamed in the atlas. Metrics stays nullable: a vanilla page
 * carries none.
 */
class PackFontPageFrozenEntryContractTest {

    private static BufferedImage sheet() {
        return new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
    }

    @Test
    void nullPathIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new PackFont.Page(null, sheet(), null));
        assertEquals("path", e.getMessage());
    }

    @Test
    void nullImageIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new PackFont.Page("mcpatcher/font/ascii.png", null, null));
        assertEquals("image", e.getMessage());
    }

    @Test
    void ordinaryPageWithNullMetricsIsUnchanged() {
        BufferedImage image = sheet();
        PackFont.Page page = new PackFont.Page("textures/font/ascii.png", image, null);
        assertEquals("textures/font/ascii.png", page.path());
        assertEquals(image, page.image());
        assertNull(page.metrics());
    }
}

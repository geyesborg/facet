package org.soutalab.facet.impl.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.awt.image.BufferedImage;
import java.util.Properties;
import org.junit.jupiter.api.Test;

/**
 * Pins width override precedence between canonical {@code width.<index>}
 * entries and case variants: an accepted canonical entry beats any variant,
 * while a malformed or out-of-range canonical entry is ignored and must not
 * suppress a valid variant. Without an accepted canonical entry, the first
 * accepted variant in sorted key order wins.
 */
class PackFontCanonicalWidthPrecedenceContractTest {

    private static final int GLYPH = 65;

    private static int advance(Properties properties) {
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(GLYPH % 16, GLYPH / 16, 0xFFFFFFFF);
        PackFont.Metrics metrics = PackFont.metrics(image, properties, true);
        assertNotNull(metrics);
        int[] widths = new int[256];
        metrics.install(widths);
        return widths[GLYPH];
    }

    @Test
    void malformedCanonicalEntryFallsBackToValidVariant() {
        Properties properties = new Properties();
        properties.setProperty("width.65", "bad");
        properties.setProperty("WIDTH.65", "5");
        assertEquals(5, advance(properties));
    }

    @Test
    void outOfRangeCanonicalEntryFallsBackToValidVariant() {
        Properties properties = new Properties();
        properties.setProperty("width.65", "65");
        properties.setProperty("WIDTH.65", "5");
        assertEquals(5, advance(properties));
    }

    @Test
    void acceptedCanonicalEntryBeatsValidVariant() {
        Properties properties = new Properties();
        properties.setProperty("WIDTH.65", "9");
        properties.setProperty("width.65", "3");
        assertEquals(3, advance(properties));
    }

    @Test
    void malformedVariantLeavesValidCanonicalEntry() {
        Properties properties = new Properties();
        properties.setProperty("WIDTH.65", "bad");
        properties.setProperty("width.65", "5");
        assertEquals(5, advance(properties));
    }

    @Test
    void firstValidVariantInSortedKeyOrderFillsUnsetIndex() {
        Properties properties = new Properties();
        properties.setProperty("width.65", "bad");
        properties.setProperty("WIDTH.65", "3");
        properties.setProperty("Width.65", "5");
        assertEquals(3, advance(properties));
    }
}

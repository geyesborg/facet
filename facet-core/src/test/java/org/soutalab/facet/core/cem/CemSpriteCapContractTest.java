package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Sprites had no cap, where boxes are limited to 512 per part and 4096 per model file: about
 * 50,000 minimal sprites fit under the 4 MiB JSON limit and were accepted. Sprites now take the
 * same caps, refused with the same kind of message as boxes.
 */
class CemSpriteCapContractTest {

    private static String sprites(int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"coordinates\":[0,0,0,1,1,1]}");
        }
        return sb.toString();
    }

    private static String model(String... parts) {
        return "{\"models\":[" + String.join(",", parts) + "]}";
    }

    private static String part(String id, int spriteCount) {
        return "{\"part\":\"head\",\"id\":\"" + id + "\",\"sprites\":[" + sprites(spriteCount) + "]}";
    }

    @Test
    void aPartOverTheSpriteCapIsRefusedLikeABoxOverflow() {
        CemParseException error = assertThrows(CemParseException.class,
                () -> CemModelParser.parse("test", model(part("a", CemLimits.MAX_SPRITES_PER_PART + 1))));
        assertTrue(error.getMessage().contains("sprites count exceeds max " + CemLimits.MAX_SPRITES_PER_PART),
                error.getMessage());
    }

    @Test
    void aModelFileOverTheTotalSpriteCapIsRefused() {
        // nine parts at the per-part cap is 4608 sprites, over the 4096 total
        String[] parts = new String[9];
        for (int i = 0; i < parts.length; i++) {
            parts[i] = part("p" + i, CemLimits.MAX_SPRITES_PER_PART);
        }
        CemParseException error = assertThrows(CemParseException.class,
                () -> CemModelParser.parse("test", model(parts)));
        assertTrue(error.getMessage().contains("Total sprites count exceeds max " + CemLimits.MAX_TOTAL_SPRITES),
                error.getMessage());
    }

    @Test
    void spritesAtTheCapsStillParse() {
        CemProgram atPartCap = CemModelParser.parse("test", model(part("a", CemLimits.MAX_SPRITES_PER_PART)));
        assertEquals(CemLimits.MAX_SPRITES_PER_PART, atPartCap.models().get(0).customPart().sprites().size());
        String[] parts = new String[8];
        for (int i = 0; i < parts.length; i++) {
            parts[i] = part("p" + i, CemLimits.MAX_SPRITES_PER_PART);
        }
        CemProgram atTotalCap = CemModelParser.parse("test", model(parts));
        assertEquals(8, atTotalCap.models().size());
    }
}

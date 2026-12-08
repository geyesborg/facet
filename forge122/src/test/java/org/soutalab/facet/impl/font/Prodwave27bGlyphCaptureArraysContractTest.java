package org.soutalab.facet.impl.font;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for prodwave27b candidate 10: the two non-buffered glyph paths in
 * {@code FacetFontGlyphCapture} (default char and unicode window char) must write
 * the quad straight into the capture arrays instead of building four throwaway
 * {@code float[]}s per glyph only to copy them back out. Values and order are the
 * arrays' original contents, index for index (MAX_VERTICES is 4).
 */
class Prodwave27bGlyphCaptureArraysContractTest {

    @Test
    void glyphPathsAssignCaptureArraysDirectly() throws Exception {
        Path file = Path.of("forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java");
        if (!Files.exists(file)) {
            file = Path.of("../forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java");
        }
        if (!Files.exists(file)) {
            file = Path.of("src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java");
        }
        String source = Files.readString(file, StandardCharsets.UTF_8);
        assertFalse(source.contains("float[] xs ="), "no throwaway xs array may remain");
        assertFalse(source.contains("float[] ys ="), "no throwaway ys array may remain");
        assertFalse(source.contains("float[] us ="), "no throwaway us array may remain");
        assertFalse(source.contains("float[] vs ="), "no throwaway vs array may remain");
        assertTrue(source.contains("positionX[2] = posX + f - 1.0F + (float) k;"),
                "default-char path must assign positionX directly");
        assertTrue(source.contains("textureV[1] = ((float) j + 7.99F) / 128.0F;"),
                "default-char path must assign textureV directly");
        assertTrue(source.contains("positionX[2] = posX + f4 / 2.0F + f5;"),
                "unicode window path must assign positionX directly");
        assertTrue(source.contains("textureV[1] = (f3 + 15.98F) / 256.0F;"),
                "unicode window path must assign textureV directly");
    }
}

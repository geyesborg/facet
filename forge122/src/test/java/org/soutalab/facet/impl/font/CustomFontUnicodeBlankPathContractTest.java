package org.soutalab.facet.impl.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A Unicode-whitespace-only or FS-GS-RS-US-only {@code font.fontFile} value
 * is a literal file name, not a blank setting: {@code String.isBlank} read
 * it as blank at the resolve and atlas gates, so such a font file never
 * resolved even though the ASCII-only strip keeps the name intact.
 */
class CustomFontUnicodeBlankPathContractTest {

    @Test
    void unicodeWhitespaceOnlyPathIsLiteral(@TempDir Path tempDir) throws Exception {
        Path gameDir = tempDir.resolve("game");
        Path fontsDir = Files.createDirectories(gameDir.resolve(CustomFont.DIRECTORY_NAME));
        Path emSpace = Files.write(fontsDir.resolve("\u2003"), new byte[] {0});
        Path fs = Files.write(gameDir.resolve("\u001c"), new byte[] {0});
        Path ideographic = Files.write(gameDir.resolve("\u3000"), new byte[] {0});

        assertEquals(emSpace, CustomFont.resolve("\u2003", gameDir));
        assertEquals(fs, CustomFont.resolve("\u001c", gameDir));
        assertEquals(ideographic, CustomFont.resolve("\u3000", gameDir));
        assertFalse(CustomFont.isAsciiBlank("\u2003"));
        assertFalse(CustomFont.isAsciiBlank("\u001f"));
    }

    @Test
    void canonicalAndAsciiBlankFormsAreUnchanged(@TempDir Path tempDir) throws Exception {
        Path gameDir = tempDir.resolve("game");
        Path fontsDir = Files.createDirectories(gameDir.resolve(CustomFont.DIRECTORY_NAME));
        Path nested = Files.write(fontsDir.resolve("Nested.ttf"), new byte[] {0});

        assertEquals(nested, CustomFont.resolve("Nested.ttf", gameDir));
        assertEquals(nested, CustomFont.resolve(" Nested.ttf ", gameDir));
        assertNull(CustomFont.resolve(null, gameDir));
        assertNull(CustomFont.resolve("", gameDir));
        assertNull(CustomFont.resolve(" \t\r\n\u000b\f", gameDir));
        assertNull(CustomFont.resolve("\u2003missing.ttf", gameDir));
        assertTrue(CustomFont.isAsciiBlank(""));
        assertTrue(CustomFont.isAsciiBlank(" \t\r\n\u000b\f"));
    }
}

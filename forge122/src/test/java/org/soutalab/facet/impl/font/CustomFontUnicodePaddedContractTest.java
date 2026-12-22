package org.soutalab.facet.impl.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A Unicode or separator-padded {@code font.fontFile} path keeps its pad and
 * misses, instead of {@code String.strip} removing it so a padded bare font
 * name resolves to the real file.
 */
class CustomFontUnicodePaddedContractTest {

    @Test
    void unicodeAndSeparatorPaddedPathsMiss(@TempDir Path tempDir) throws Exception {
        Path gameDir = tempDir.resolve("game");
        Path fontsDir = Files.createDirectories(gameDir.resolve(CustomFont.DIRECTORY_NAME));
        Files.write(fontsDir.resolve("Nested.ttf"), new byte[] {0});
        Files.write(gameDir.resolve("root.ttf"), new byte[] {0});

        assertNull(CustomFont.resolve("\u2003Nested.ttf", gameDir));
        assertNull(CustomFont.resolve("Nested.ttf\u2003", gameDir));
        assertNull(CustomFont.resolve("\u001cNested.ttf", gameDir));
        assertNull(CustomFont.resolve("Nested.ttf\u001d", gameDir));
        assertNull(CustomFont.resolve("\u2003root.ttf", gameDir));
    }

    @Test
    void canonicalAndAsciiPaddedPathsAreUnchanged(@TempDir Path tempDir) throws Exception {
        Path gameDir = tempDir.resolve("game");
        Path fontsDir = Files.createDirectories(gameDir.resolve(CustomFont.DIRECTORY_NAME));
        Path inFonts = Files.write(fontsDir.resolve("Nested.ttf"), new byte[] {0});
        Path atRoot = Files.write(gameDir.resolve("root.ttf"), new byte[] {0});

        assertEquals(inFonts, CustomFont.resolve("Nested.ttf", gameDir));
        assertEquals(inFonts, CustomFont.resolve(" Nested.ttf ", gameDir));
        assertEquals(atRoot, CustomFont.resolve("\troot.ttf\r\n", gameDir));
        assertNull(CustomFont.resolve("\u2003", gameDir));
        assertNull(CustomFont.resolve("no-such-font.ttf", gameDir));
        assertEquals("x", CustomFont.asciiStrip("\u000b\fx\f\r"));
        assertEquals("\u2003", CustomFont.asciiStrip("\u2003"));
    }
}

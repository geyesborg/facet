package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A zipped pack whose entries carry Windows backslash separators
 * ({@code assets\minecraft\mcpatcher\ctm\glass.properties}, as some
 * Windows zip tools write them) enumerates in the same {@code /} form
 * the directory source reports and every scanner seat splits on.
 * Listed verbatim, the entry matched no rule folder and the pack
 * silently scanned empty, while the same pack unpacked worked.
 */
class PackResourceSourceZipSeparatorContractTest {

    @TempDir
    Path tempDir;

    private Path zipOf(String... nameThenContent) throws IOException {
        Path zip = tempDir.resolve("pack.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (int i = 0; i < nameThenContent.length; i += 2) {
                out.putNextEntry(new ZipEntry(nameThenContent[i]));
                out.write(nameThenContent[i + 1].getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return zip;
    }

    private static String text(byte[] bytes) {
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    @Test
    void backslashEntriesListAndReadInSlashForm() throws IOException {
        PackResourceSource source = PackResourceSource.ofZip(zipOf(
                "assets\\minecraft\\mcpatcher\\ctm\\glass.properties", "method=ctm\n",
                "assets/minecraft/mcpatcher/ctm/stone.properties", "method=fixed\n",
                "pack.mcmeta", "{}"));
        assertEquals(List.of(
                "assets/minecraft/mcpatcher/ctm/glass.properties",
                "assets/minecraft/mcpatcher/ctm/stone.properties",
                "pack.mcmeta"), source.paths());
        assertEquals("method=ctm\n",
                text(source.read("assets/minecraft/mcpatcher/ctm/glass.properties")));
        assertEquals("method=fixed\n",
                text(source.read("assets/minecraft/mcpatcher/ctm/stone.properties")));
        assertNull(source.read("assets/minecraft/mcpatcher/ctm/absent.properties"));
    }

    @Test
    void canonicalSpellingWinsWhenBothShip() throws IOException {
        PackResourceSource source = PackResourceSource.ofZip(zipOf(
                "assets\\minecraft\\mcpatcher\\ctm\\dirt.properties", "backslash\n",
                "assets/minecraft/mcpatcher/ctm/dirt.properties", "canonical\n"));
        assertEquals(List.of("assets/minecraft/mcpatcher/ctm/dirt.properties"),
                source.paths());
        assertEquals("canonical\n",
                text(source.read("assets/minecraft/mcpatcher/ctm/dirt.properties")));
    }

    @Test
    void backslashDirectoryEntryIsSkipped() throws IOException {
        PackResourceSource source = PackResourceSource.ofZip(zipOf(
                "assets\\minecraft\\", "",
                "assets/minecraft/", "",
                "pack.mcmeta", "{}"));
        assertEquals(List.of("pack.mcmeta"), source.paths());
    }
}

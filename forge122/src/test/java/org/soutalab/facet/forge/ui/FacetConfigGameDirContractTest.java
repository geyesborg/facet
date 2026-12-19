package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The main config lives where the early GPU reader looks first, {@code <gameDir>/config}, not wherever
 * the launcher's working directory happens to be.
 */
class FacetConfigGameDirContractTest {

    private static final String NAME = "facet-options.json";

    @Test
    void withoutAGameDirectoryTheWorkingDirectoryPathIsKept(@TempDir Path root) {
        Path legacy = root.resolve("config").resolve(NAME);
        assertEquals(legacy, FacetConfig.resolveConfigPath(null, legacy, NAME));
    }

    @Test
    void whenTheWorkingDirectoryIsTheGameDirectoryNothingMoves(@TempDir Path game) throws IOException {
        Path legacy = game.resolve("config").resolve(NAME);
        Files.createDirectories(legacy.getParent());
        Files.writeString(legacy, "{\"a\":1}");
        Path resolved = FacetConfig.resolveConfigPath(game, legacy, NAME);
        assertEquals(legacy.toAbsolutePath().normalize(), resolved.toAbsolutePath().normalize());
        assertEquals("{\"a\":1}", Files.readString(resolved));
    }

    @Test
    void anotherWorkingDirectoryReadsTheGameDirectoryFile(@TempDir Path game, @TempDir Path cwd)
            throws IOException {
        Path legacy = cwd.resolve("config").resolve(NAME);
        Files.createDirectories(legacy.getParent());
        Files.writeString(legacy, "{\"old\":true}");
        Path canonical = game.resolve("config").resolve(NAME);
        Files.createDirectories(canonical.getParent());
        Files.writeString(canonical, "{\"new\":true}");

        assertEquals(canonical, FacetConfig.resolveConfigPath(game, legacy, NAME));
        assertEquals("{\"new\":true}", Files.readString(canonical), "an existing game-directory file is never overwritten");
        assertEquals("{\"old\":true}", Files.readString(legacy));
    }

    @Test
    void aWorkingDirectoryFileIsCopiedOnceWhenTheGameDirectoryHasNone(@TempDir Path game, @TempDir Path cwd)
            throws IOException {
        Path legacy = cwd.resolve("config").resolve(NAME);
        Files.createDirectories(legacy.getParent());
        Files.writeString(legacy, "{\"old\":true}");
        Path canonical = game.resolve("config").resolve(NAME);
        assertFalse(Files.exists(canonical));

        assertEquals(canonical, FacetConfig.resolveConfigPath(game, legacy, NAME));
        assertEquals("{\"old\":true}", Files.readString(canonical), "settings carry over");
        assertTrue(Files.exists(legacy), "the old file is left in place");

        Files.writeString(canonical, "{\"edited\":true}");
        FacetConfig.resolveConfigPath(game, legacy, NAME);
        assertEquals("{\"edited\":true}", Files.readString(canonical), "the copy happens once");
    }

    @Test
    void neitherFileMeansTheGameDirectoryPathForTheFirstSave(@TempDir Path game, @TempDir Path cwd) {
        Path legacy = cwd.resolve("config").resolve(NAME);
        assertEquals(game.resolve("config").resolve(NAME), FacetConfig.resolveConfigPath(game, legacy, NAME));
    }
}

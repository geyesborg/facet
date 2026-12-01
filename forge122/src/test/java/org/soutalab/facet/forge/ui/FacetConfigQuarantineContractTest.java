package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The BH25-C1 contract (Neon ruling (b), 2026-12-01): corruption handling is confined
 * to load time. An unusable facet-options.json is quarantined under a unique
 * timestamped name with its bytes preserved, a fresh config takes its place, and the
 * session continues in the normal writable state. If the quarantine rename itself
 * fails, the original is never overwritten: no fresh file is created and every save
 * is rejected. Saves always go through a temp file replaced atomically.
 */
class FacetConfigQuarantineContractTest {

    /** Repo-root-relative source lookup, tolerant of a module-dir working directory. */
    private static Path findRepoFile(String repoRelative) {
        Path direct = Path.of(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Path.of("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Path.of("").toAbsolutePath());
    }

    private static List<Path> quarantineFiles(Path dir) throws IOException {
        try (Stream<Path> entries = Files.list(dir)) {
            return entries
                    .filter(p -> p.getFileName().toString()
                            .startsWith(FacetConfig.DEFAULT_FILE_NAME + ".broken."))
                    .sorted()
                    .toList();
        }
    }

    @Test
    void quarantineNameIsTimestampedAndLaterSavesBehaveNormally(@TempDir Path dir) throws Exception {
        Path path = dir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        String broken = "{ \"quality\": {\"leaves_quality\": \"FANCY\"}, broken";
        Files.writeString(path, broken, StandardCharsets.UTF_8);

        FacetConfig loaded = FacetConfig.load(path);

        List<Path> quarantined = quarantineFiles(dir);
        assertEquals(1, quarantined.size());
        String name = quarantined.get(0).getFileName().toString();
        assertTrue(name.matches("facet-options\\.json\\.broken\\.\\d{8}-\\d{6}(\\.\\d+)?"),
                "quarantine name carries the timestamp: " + name);
        assertEquals(broken, Files.readString(quarantined.get(0), StandardCharsets.UTF_8),
                "quarantined content is byte-identical to the broken original");

        // The fresh config at the original path is a normal writable config:
        // an unrelated later save persists like any other save.
        assertFalse(loaded.isReadOnly());
        loaded.quality.enableVignette = false;
        loaded.save();
        FacetConfig reloaded = FacetConfig.load(path);
        assertFalse(reloaded.quality.enableVignette);
        assertEquals(1, quarantineFiles(dir).size(), "a healthy load adds no quarantine file");
    }

    @Test
    void secondCorruptionGetsASecondQuarantineFileAndLeavesTheFirstUntouched(@TempDir Path dir)
            throws Exception {
        Path path = dir.resolve(FacetConfig.DEFAULT_FILE_NAME);

        String firstBroken = "{ first corruption";
        Files.writeString(path, firstBroken, StandardCharsets.UTF_8);
        FacetConfig.load(path);
        List<Path> afterFirst = quarantineFiles(dir);
        assertEquals(1, afterFirst.size());
        assertEquals(firstBroken, Files.readString(afterFirst.get(0), StandardCharsets.UTF_8));

        // The file corrupts again (e.g. the user restored and re-broke it, or a second
        // bad write landed): the next load must quarantine it under a NEW name.
        String secondBroken = "{ second corruption, different bytes";
        Files.writeString(path, secondBroken, StandardCharsets.UTF_8);
        FacetConfig.load(path);

        List<Path> afterSecond = quarantineFiles(dir);
        assertEquals(2, afterSecond.size(), "each corruption gets its own quarantine file");
        assertEquals(firstBroken, Files.readString(afterFirst.get(0), StandardCharsets.UTF_8),
                "the first quarantine file is never overwritten");
        List<String> contents = new java.util.ArrayList<>();
        for (Path quarantined : afterSecond) {
            contents.add(Files.readString(quarantined, StandardCharsets.UTF_8));
        }
        assertTrue(contents.contains(firstBroken));
        assertTrue(contents.contains(secondBroken));
    }

    @Test
    void failedQuarantineLeavesTheOriginalUntouchedAndBlocksEverySave(@TempDir Path dir)
            throws Exception {
        Path path = dir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        String broken = "{ not valid json";
        Files.writeString(path, broken, StandardCharsets.UTF_8);

        FacetConfig.QuarantineMover realMover = FacetConfig.quarantineMover;
        FacetConfig.quarantineMover = (from, to) -> {
            throw new IOException("simulated rename failure (locked file)");
        };
        FacetConfig loaded;
        try {
            loaded = FacetConfig.load(path);
        } finally {
            FacetConfig.quarantineMover = realMover;
        }

        assertTrue(FacetConfig.isUsable(loaded), "the session still starts, on defaults");
        assertTrue(loaded.isReadOnly(),
                "an un-quarantined original makes the session's config read-only");
        assertEquals(broken, Files.readString(path, StandardCharsets.UTF_8),
                "no fresh config was written over the original");
        assertEquals(0, quarantineFiles(dir).size(), "no quarantine file was created");
        assertThrows(IllegalStateException.class, loaded::save,
                "every later save is rejected while the original is un-quarantined");
        assertEquals(broken, Files.readString(path, StandardCharsets.UTF_8),
                "the rejected save left the original byte-identical");
    }

    @Test
    void savesGoThroughATempFileThatIsAtomicallyReplaced(@TempDir Path dir) throws Exception {
        Path path = dir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        FacetConfig config = FacetConfig.load(path);

        // A stale temp file from an interrupted earlier save must be consumed by the
        // temp-then-replace write, never mistaken for the config itself.
        Path temp = path.resolveSibling(path.getFileName() + ".tmp");
        Files.writeString(temp, "stale garbage", StandardCharsets.UTF_8);

        config.debug.logLinesPerTag = 42;
        config.save();

        assertFalse(Files.exists(temp), "the temp file is moved onto the target, not left behind");
        String written = Files.readString(path, StandardCharsets.UTF_8);
        assertTrue(written.contains("\"log_lines_per_tag\": 42"),
                "the saved file is the complete new config");
        assertEquals(42, FacetConfig.load(path).debug.logLinesPerTag,
                "the saved file parses back cleanly (no half-written JSON)");

        // The write form itself is pinned in the source: temp sibling + atomic move
        // with a plain-replace fallback for filesystems without atomic moves.
        String source = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/forge/ui/FacetConfig.java"),
                StandardCharsets.UTF_8);
        assertTrue(source.contains("target.getFileName() + \".tmp\""),
                "writes go to a .tmp sibling first");
        assertTrue(source.contains("StandardCopyOption.ATOMIC_MOVE"),
                "the temp file replaces the target atomically");
        assertTrue(source.contains("AtomicMoveNotSupportedException"),
                "filesystems without atomic moves fall back to a plain replace");
    }
}

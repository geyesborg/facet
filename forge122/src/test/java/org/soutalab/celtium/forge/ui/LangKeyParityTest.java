package org.soutalab.celtium.forge.ui;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Contract between the shipped language files: {@code ja_JP.lang} must carry exactly the
 * key set of {@code en_US.lang} - no missing keys (the settings screen would fall back to
 * English mid-screen) and no extra keys (dead translations for strings that do not exist).
 * Format placeholders ({@code %s}) and literal {@code \n} breaks must also match per key,
 * because the Japanese text is fed through the same {@code I18n.format} call sites.
 */
class LangKeyParityTest {

    private static final String EN = "en_US.lang";
    private static final String JA = "ja_JP.lang";

    @Test
    void jaJpCoversExactlyTheEnglishKeySet() throws IOException {
        Map<String, String> en = load(EN);
        Map<String, String> ja = load(JA);
        Set<String> missing = new TreeSet<>(en.keySet());
        missing.removeAll(ja.keySet());
        Set<String> extra = new TreeSet<>(ja.keySet());
        extra.removeAll(en.keySet());
        assertTrue(missing.isEmpty(), "keys missing from ja_JP.lang: " + missing);
        assertTrue(extra.isEmpty(), "keys in ja_JP.lang with no English source: " + extra);
        assertEquals(en.size(), ja.size(), "language files must carry the same number of keys");
    }

    @Test
    void placeholdersAndLineBreaksMatchEnglishPerKey() throws IOException {
        Map<String, String> en = load(EN);
        Map<String, String> ja = load(JA);
        List<String> mismatches = new ArrayList<>();
        for (Map.Entry<String, String> entry : en.entrySet()) {
            String jaValue = ja.get(entry.getKey());
            if (jaValue == null) {
                continue; // reported by the key-set test
            }
            if (count(entry.getValue(), "%s") != count(jaValue, "%s")) {
                mismatches.add(entry.getKey() + " (%s count)");
            }
            if (count(entry.getValue(), "\\n") != count(jaValue, "\\n")) {
                mismatches.add(entry.getKey() + " (\\n count)");
            }
        }
        assertTrue(mismatches.isEmpty(), "placeholder mismatches: " + mismatches);
    }

    @Test
    void noEmptyJapaneseValues() throws IOException {
        Map<String, String> ja = load(JA);
        List<String> empty = new ArrayList<>();
        for (Map.Entry<String, String> entry : ja.entrySet()) {
            if (entry.getValue().isEmpty()) {
                empty.add(entry.getKey());
            }
        }
        assertTrue(empty.isEmpty(), "ja_JP.lang values left empty: " + empty);
    }

    private static int count(String text, String needle) {
        int found = 0;
        int from = 0;
        while ((from = text.indexOf(needle, from)) >= 0) {
            found++;
            from += needle.length();
        }
        return found;
    }

    /**
     * Parses a 1.12.2 {@code .lang} file: {@code key=value} lines, {@code #} comments and
     * blank lines skipped, duplicate keys rejected. Loaded from the classpath when the
     * processed resources are present, otherwise straight from the source tree so the
     * test also runs from an IDE working directory.
     */
    private static Map<String, String> load(String fileName) throws IOException {
        List<String> lines = readLines(fileName);
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : lines) {
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int eq = line.indexOf('=');
            assertTrue(eq > 0, "malformed lang line in " + fileName + ": " + line);
            String key = line.substring(0, eq);
            assertFalse(out.containsKey(key), "duplicate key " + key + " in " + fileName);
            out.put(key, line.substring(eq + 1));
        }
        return out;
    }

    private static List<String> readLines(String fileName) throws IOException {
        String resource = "/assets/celtium/lang/" + fileName;
        try (InputStream in = LangKeyParityTest.class.getResourceAsStream(resource)) {
            if (in != null) {
                return readAll(in);
            }
        }
        List<Path> candidates = List.of(
                Path.of("src/main/resources/assets/celtium/lang", fileName),
                Path.of("forge122/src/main/resources/assets/celtium/lang", fileName));
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return Files.readAllLines(candidate, StandardCharsets.UTF_8);
            }
        }
        fail("lang file not found on the classpath (" + resource + ") or in the source tree: " + candidates);
        return List.of(); // unreachable, fail() throws
    }

    private static List<String> readAll(InputStream in) throws IOException {
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
        }
        return lines;
    }
}

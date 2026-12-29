package org.soutalab.facet.core.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Random;

import org.junit.jupiter.api.Test;

/**
 * Second-round perf seat 168 (under #1822): the keep-trailing
 * single-character split behind CEM {@code .jpm} references and
 * hierarchical part paths scanned every character twice (count,
 * then fill). It is now the shared {@link CharSplit} primitive:
 * short values keep that scan, longer values walk the intrinsic
 * {@code indexOf(separator)} between segment starts. Every case
 * pins the exact limit -1 rulings on both routes: leading, doubled
 * and trailing separators keep their empty segments, and a string
 * with no separator (or an empty one) stays a single segment.
 */
class CharSplitContractTest {

    @Test
    void shortValuesKeepEmptySegments() {
        assertArrayEquals(new String[] {"folder", "hat"},
                CharSplit.splitKeepTrailing("folder/hat", '/'));
        assertArrayEquals(new String[] {"", "hat"},
                CharSplit.splitKeepTrailing("/hat", '/'),
                "a leading separator keeps its empty first segment");
        assertArrayEquals(new String[] {"hat", ""},
                CharSplit.splitKeepTrailing("hat/", '/'),
                "a trailing separator keeps its empty last segment");
        assertArrayEquals(new String[] {"a", "", "b"},
                CharSplit.splitKeepTrailing("a//b", '/'),
                "a doubled separator keeps the empty segment between");
        assertArrayEquals(new String[] {"", "", ""},
                CharSplit.splitKeepTrailing("//", '/'));
        assertArrayEquals(new String[] {"hat"},
                CharSplit.splitKeepTrailing("hat", '/'));
        assertArrayEquals(new String[] {""},
                CharSplit.splitKeepTrailing("", '/'));
        assertArrayEquals(new String[] {"a:b", "c"},
                CharSplit.splitKeepTrailing("a:b/c", '/'),
                "colons are not slash separators");
        assertArrayEquals(new String[] {"root", "sub1", "sub2"},
                CharSplit.splitKeepTrailing("root:sub1:sub2", ':'));
        assertArrayEquals(new String[] {"", "sub"},
                CharSplit.splitKeepTrailing(":sub", ':'));
        assertArrayEquals(new String[] {"root", ""},
                CharSplit.splitKeepTrailing("root:", ':'));
    }

    @Test
    void longValuesKeepEmptySegmentsOnTheIndexOfWalk() {
        assertArrayEquals(
                new String[] {"assets", "minecraft", "optifine", "cem", "hat.jpm"},
                CharSplit.splitKeepTrailing("assets/minecraft/optifine/cem/hat.jpm", '/'));
        assertArrayEquals(
                new String[] {"assets", "minecraft", "optifine", "cem", ""},
                CharSplit.splitKeepTrailing("assets/minecraft/optifine/cem/", '/'),
                "a trailing separator keeps its empty last segment on the long route");
        assertArrayEquals(
                new String[] {"", "assets", "", "minecraft", "hat.jpm"},
                CharSplit.splitKeepTrailing("/assets//minecraft/hat.jpm", '/'),
                "leading and doubled separators keep their empties on the long route");
        assertArrayEquals(new String[] {"a".repeat(40)},
                CharSplit.splitKeepTrailing("a".repeat(40), '/'),
                "a long value with no separator stays a single segment");
        assertArrayEquals(
                new String[] {"body", "head", "hat", "brim", "band", "pin", "gem", "tip", "end"},
                CharSplit.splitKeepTrailing("body:head:hat:brim:band:pin:gem:tip:end", ':'),
                "more segments than the presized array still fill in order");
    }

    @Test
    void matchesTheLimitMinusOneOracle() {
        // Deterministic fuzz against String.split(separator, -1), the
        // ruling both routes must keep, over separator-dense and
        // non-ASCII alphabets at lengths crossing the route threshold.
        Random random = new Random(168);
        char[] alphabet = {'a', 'b', '/', ':', '.', 'K', 'K', 'İ', ' ', 'é'};
        for (int trial = 0; trial < 20000; trial++) {
            int length = random.nextInt(48);
            StringBuilder value = new StringBuilder();
            for (int i = 0; i < length; i++) {
                value.append(alphabet[random.nextInt(alphabet.length)]);
            }
            String text = value.toString();
            assertArrayEquals(text.split("/", -1),
                    CharSplit.splitKeepTrailing(text, '/'), text);
            assertArrayEquals(text.split(":", -1),
                    CharSplit.splitKeepTrailing(text, ':'), text);
        }
    }

    @Test
    void longRouteWalksIndexOfInsteadOfRescanning() throws IOException {
        // Structural pin, labelled as such: which route a long value
        // takes is not observable from the segments it returns, so
        // the indexOf walk behind the length threshold is the
        // contract a refactor must not quietly undo.
        String source = Files.readString(findRepoFile(
                "facet-core/src/main/java/org/soutalab/facet/core/util/CharSplit.java"))
                .replace("\r\n", "\n");
        assertTrue(source.contains("value.indexOf(separator, start)"),
                "the long route must walk indexOf between segment starts");
        assertTrue(source.contains("value.length() < 16"),
                "short values must keep the exact-sized scan");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}

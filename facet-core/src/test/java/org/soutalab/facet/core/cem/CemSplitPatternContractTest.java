package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 414 (under #1822): {@code CemModelParser}'s slash/colon
 * helpers ran the compiled patterns' Matcher/list/regex split on every
 * external {@code .jpm} reference and every hierarchical part-path
 * lookup while parsing CEM models. The segments are now scanned in
 * place in two passes (count, then fill an exact-sized array) by
 * {@code splitSlashKeepTrailing} / {@code splitColonKeepTrailing}.
 * Every case pins the exact old limit -1 rulings: leading, doubled and
 * trailing separators keep their empty segments, and a string with no
 * separator (or an empty one) stays a single segment.
 */
class CemSplitPatternContractTest {

    @Test
    void slashSplitKeepsEmptySegments() {
        assertArrayEquals(new String[] {"folder", "hat"},
                CemModelParser.splitSlashKeepTrailing("folder/hat"));
        assertArrayEquals(new String[] {"", "hat"},
                CemModelParser.splitSlashKeepTrailing("/hat"),
                "a leading separator keeps its empty first segment");
        assertArrayEquals(new String[] {"hat", ""},
                CemModelParser.splitSlashKeepTrailing("hat/"),
                "a trailing separator keeps its empty last segment");
        assertArrayEquals(new String[] {"a", "", "b"},
                CemModelParser.splitSlashKeepTrailing("a//b"),
                "a doubled separator keeps the empty segment between");
        assertArrayEquals(new String[] {"", "", ""},
                CemModelParser.splitSlashKeepTrailing("//"));
        assertArrayEquals(new String[] {"hat"},
                CemModelParser.splitSlashKeepTrailing("hat"));
        assertArrayEquals(new String[] {""},
                CemModelParser.splitSlashKeepTrailing(""));
        assertArrayEquals(new String[] {"a:b", "c"},
                CemModelParser.splitSlashKeepTrailing("a:b/c"),
                "colons are not slash separators");
    }

    @Test
    void colonSplitKeepsEmptySegments() {
        assertArrayEquals(new String[] {"root", "sub1", "sub2"},
                CemModelParser.splitColonKeepTrailing("root:sub1:sub2"));
        assertArrayEquals(new String[] {"", "sub"},
                CemModelParser.splitColonKeepTrailing(":sub"),
                "the :sub spelling keeps its empty first segment");
        assertArrayEquals(new String[] {"root", ""},
                CemModelParser.splitColonKeepTrailing("root:"),
                "a trailing separator keeps its empty last segment");
        assertArrayEquals(new String[] {"a", "", "b"},
                CemModelParser.splitColonKeepTrailing("a::b"),
                "a doubled separator keeps the empty segment between");
        assertArrayEquals(new String[] {"", "", ""},
                CemModelParser.splitColonKeepTrailing("::"));
        assertArrayEquals(new String[] {"this"},
                CemModelParser.splitColonKeepTrailing("this"));
        assertArrayEquals(new String[] {""},
                CemModelParser.splitColonKeepTrailing(""));
        assertArrayEquals(new String[] {"a/b", "c"},
                CemModelParser.splitColonKeepTrailing("a/b:c"),
                "slashes are not colon separators");
    }

    @Test
    void splitsDelegateToTheSharedCharSplit() throws IOException {
        // Second-round seat 168: the local two-pass scan is gone and
        // both helpers delegate to the shared CharSplit primitive.
        // Structural pin, labelled as such: the delegation is not
        // observable from the segments returned.
        String source = Files.readString(findRepoFile(
                "facet-core/src/main/java/org/soutalab/facet/core/cem/CemModelParser.java"))
                .replace("\r\n", "\n");
        assertTrue(source.contains("CharSplit.splitKeepTrailing(path, '/')"),
                "the slash split must delegate to CharSplit");
        assertTrue(source.contains("CharSplit.splitKeepTrailing(partPath, ':')"),
                "the colon split must delegate to CharSplit");
        assertTrue(!source.contains("private static String[] splitKeepTrailing"),
                "the local two-pass scan must not return");
        // Long-route rulings through the delegates.
        assertArrayEquals(
                new String[] {"assets", "minecraft", "optifine", "cem", "hat.jpm"},
                CemModelParser.splitSlashKeepTrailing("assets/minecraft/optifine/cem/hat.jpm"));
        assertArrayEquals(
                new String[] {"body", "head", "hat", "brim", "band"},
                CemModelParser.splitColonKeepTrailing("body:head:hat:brim:band"));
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

    @Test
    void resolveJpmPathRulingsUnchanged() {
        String jem = "assets/minecraft/optifine/cem/hat.jem";
        assertEquals("assets/minecraft/optifine/cem/hat.jpm",
                CemModelParser.resolveJpmPath(jem, "hat"));
        assertEquals("assets/minecraft/optifine/cem/hat.jpm",
                CemModelParser.resolveJpmPath(jem, "./hat"));
        assertEquals("assets/minecraft/optifine/shared/hat.jpm",
                CemModelParser.resolveJpmPath(jem, "~/shared/hat"));
        assertEquals("assets/minecraft/folder/hat.jpm",
                CemModelParser.resolveJpmPath(jem, "folder/hat"));
        assertEquals("assets/minecraft/optifine/cem/hat..jpm",
                CemModelParser.resolveJpmPath(jem, "hat..jpm"),
                "a .. substring inside a name is not traversal");
        assertEquals("assets/minecraft/hat/.jpm",
                CemModelParser.resolveJpmPath(jem, "hat/"),
                "the trailing empty segment still reaches the file name");
        assertThrows(CemParseException.class,
                () -> CemModelParser.resolveJpmPath(jem, "../hat"));
        assertThrows(CemParseException.class,
                () -> CemModelParser.resolveJpmPath(jem, "a/../b"));
        assertThrows(CemParseException.class,
                () -> CemModelParser.resolveJpmPath(jem, ""));
    }
}

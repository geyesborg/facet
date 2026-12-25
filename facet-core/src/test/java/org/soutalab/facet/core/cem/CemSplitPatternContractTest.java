package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 168 (under #1822): {@code CemModelParser} recompiled its two
 * constant split patterns on every call through inline
 * {@code String.split} sites — twice in {@code resolveJpmPath} per
 * external {@code .jpm} reference (the same string split for the
 * {@code ..} scan and again for the segment walk, now one split reused
 * for both) and twice in {@code resolvePartPath} per hierarchical
 * part-path lookup. They are now shared {@code static final} patterns
 * compiled from exactly the same text, applied by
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

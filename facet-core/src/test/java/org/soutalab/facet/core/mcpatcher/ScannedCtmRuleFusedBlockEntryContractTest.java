package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A {@code matchBlocks} entry is parsed once when a CTM rule is
 * scanned, but the name scan and the property scan walked the same
 * colons separately and the properties were built as a
 * {@code LinkedHashMap} of {@code LinkedHashSet}s (plus a
 * {@code Set.copyOf} per property and a merge lambda for a repeated
 * property) only to be converted into the flat arrays the match
 * checks walk. One fused scan now builds those arrays directly,
 * intersecting a repeated property by linear search. The rulings are
 * unchanged: namespaced and bare names, duplicate values collapsing,
 * a repeated property keeping only the values every spelling allows
 * (possibly none), and unreadable shapes staying unreadable.
 */
class ScannedCtmRuleFusedBlockEntryContractTest {

    @Test
    void propertyRulingsUnchanged() {
        assertEquals(Map.of(), ScannedCtmRule.blockEntryProperties("wool"));
        assertEquals(Map.of(), ScannedCtmRule.blockEntryProperties("minecraft:wool"));
        assertEquals(Map.of("color", Set.of("white", "red"), "half", Set.of("bottom")),
                ScannedCtmRule.blockEntryProperties(
                        "minecraft:wool:color=white,red:half=bottom"));
        // Duplicate values in one spelling collapse.
        assertEquals(Map.of("color", Set.of("white", "red")),
                ScannedCtmRule.blockEntryProperties("wool:color=white,white,red,white"));
        // A repeated property keeps only the values every spelling
        // allows, in either spelling order.
        assertEquals(Map.of("color", Set.of("white")),
                ScannedCtmRule.blockEntryProperties(
                        "minecraft:wool:color=white,red:color=blue,white"));
        assertEquals(Map.of("color", Set.of("white")),
                ScannedCtmRule.blockEntryProperties(
                        "minecraft:wool:color=blue,white:color=white,red"));
        // An intersection can narrow to nothing; the property stays
        // present with no allowed value rather than vanishing.
        assertEquals(Map.of("color", Set.of()),
                ScannedCtmRule.blockEntryProperties(
                        "minecraft:wool:color=white:color=red"));
        // Many properties and values grow past the initial arrays.
        assertEquals(Map.of("a", Set.of("1", "2", "3", "4", "5"),
                        "b", Set.of("6"), "c", Set.of("7", "8"), "d", Set.of("9")),
                ScannedCtmRule.blockEntryProperties(
                        "mod:block:a=1,2,3,4,5:b=6:c=7,8:d=9"));
    }

    @Test
    void unreadableShapesStayUnreadable() {
        assertNull(ScannedCtmRule.blockEntryProperties("minecraft:wool:"));
        assertNull(ScannedCtmRule.blockEntryProperties("wool:color="));
        assertNull(ScannedCtmRule.blockEntryProperties("wool:color=white,"));
        assertNull(ScannedCtmRule.blockEntryProperties("wool:color=,white"));
        assertNull(ScannedCtmRule.blockEntryProperties("wool:=white"));
        assertNull(ScannedCtmRule.blockEntryProperties(
                "minecraft:wool:color=white:half"));
        assertEquals("minecraft:wool",
                ScannedCtmRule.blockEntryName("minecraft:wool:color=white"));
    }

    @Test
    void entryParseIsOneFusedScan() throws IOException {
        // Second-round seat 160: the fused scan builds the flat
        // property arrays directly; the map-of-sets intermediate and
        // its merge lambda are gone from the entry parse.
        // Structural pin, labelled as such: the intermediate is not
        // observable from the properties returned.
        String source = Files.readString(findRepoFile(
                "facet-core/src/main/java/org/soutalab/facet/core/mcpatcher/ScannedCtmRule.java"))
                .replace("\r\n", "\n");
        assertTrue(source.contains("ParsedProperty[] properties = new ParsedProperty[2];"),
                "the fused scan must build the property arrays directly");
        assertTrue(!source.contains("properties.merge("),
                "the map merge lambda must not return");
        assertTrue(!source.contains("new java.util.LinkedHashSet<>()"),
                "the per-property set intermediate must not return");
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

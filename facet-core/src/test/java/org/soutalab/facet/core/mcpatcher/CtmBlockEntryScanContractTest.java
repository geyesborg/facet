package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Pins the exact {@code matchBlocks} entry rulings the in-place segment
 * scan must keep: namespaced and bare names, property restrictions with
 * duplicate-property intersection, and unreadable shapes (trailing empty
 * segment/value, empty value, missing or leading {@code =}) staying
 * unreadable instead of widening to the plain block.
 */
class CtmBlockEntryScanContractTest {

    @Test
    void entryNamesKeepNamespaceAndDropProperties() {
        assertEquals("wool", ScannedCtmRule.blockEntryName("wool"));
        assertEquals("", ScannedCtmRule.blockEntryName(""));
        assertEquals("minecraft:wool", ScannedCtmRule.blockEntryName("minecraft:wool"));
        assertEquals(":wool", ScannedCtmRule.blockEntryName(":wool"));
        assertEquals("wool", ScannedCtmRule.blockEntryName("wool:color=white"));
        assertEquals("minecraft:wool",
                ScannedCtmRule.blockEntryName("minecraft:wool:color=white,red:half=bottom"));
        assertEquals("minecraft:wool", ScannedCtmRule.blockEntryName("minecraft:wool:"));
        assertEquals("wool", ScannedCtmRule.blockEntryName("wool:"));
        assertEquals("minecraft", ScannedCtmRule.blockEntryName("minecraft::color=white"));
        assertEquals("a=b:wool", ScannedCtmRule.blockEntryName("a=b:wool"));
    }

    @Test
    void propertiesKeepValuesAndIntersectDuplicates() {
        assertEquals(Map.of(), ScannedCtmRule.blockEntryProperties("wool"));
        assertEquals(Map.of(), ScannedCtmRule.blockEntryProperties("minecraft:wool"));
        assertEquals(Map.of("color", Set.of("white", "red")),
                ScannedCtmRule.blockEntryProperties("wool:color=white,red"));
        assertEquals(Map.of("color", Set.of("white", "red"), "half", Set.of("bottom")),
                ScannedCtmRule.blockEntryProperties(
                        "minecraft:wool:color=white,red:half=bottom"));
        assertEquals(Map.of("color", Set.of("white")),
                ScannedCtmRule.blockEntryProperties(
                        "minecraft:wool:color=white,red:color=white,blue"));
        assertEquals(Map.of("color", Set.of("a=b")),
                ScannedCtmRule.blockEntryProperties("wool:color=a=b"));
        assertEquals(Map.of("color", Set.of("white")),
                ScannedCtmRule.blockEntryProperties(":wool:color=white"));
    }

    @Test
    void unreadablePropertiesStayUnreadable() {
        assertNull(ScannedCtmRule.blockEntryProperties("minecraft:wool:"));
        assertNull(ScannedCtmRule.blockEntryProperties("wool:"));
        assertNull(ScannedCtmRule.blockEntryProperties("wool:color="));
        assertNull(ScannedCtmRule.blockEntryProperties("wool:color=white,"));
        assertNull(ScannedCtmRule.blockEntryProperties("wool:color=,white"));
        assertNull(ScannedCtmRule.blockEntryProperties("wool:color=white,,red"));
        // "wool:color" is indistinguishable from a namespaced name, so it
        // carries no properties; a bare trailing property segment only
        // reads unreadable once a namespace is already present (below).
        assertEquals(Map.of(), ScannedCtmRule.blockEntryProperties("wool:color"));
        assertNull(ScannedCtmRule.blockEntryProperties("wool:=white"));
        assertNull(ScannedCtmRule.blockEntryProperties("minecraft::color=white"));
        assertNull(ScannedCtmRule.blockEntryProperties(
                "minecraft:wool:color=white:half"));
    }
}

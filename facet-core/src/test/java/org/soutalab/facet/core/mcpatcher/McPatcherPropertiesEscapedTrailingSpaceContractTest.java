package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * An escaped trailing space is part of the key or value, as in the
 * standard .properties grammar: only unescaped padding is trimmed.
 * Trimming before unescaping dropped the space and left the backslash
 * behind, so {@code name=value\ } read as {@code value\} and
 * {@code key\ =v} stored the key {@code key\}.
 */
class McPatcherPropertiesEscapedTrailingSpaceContractTest {

    @Test
    void anEscapedTrailingSpaceStaysInTheValue() {
        McPatcherProperties p = McPatcherProperties.parse("name=value\\ \nonly=\\ \npadded=value\\   \n");

        assertEquals("value ", p.get("name"));
        assertEquals(" ", p.get("only"));
        assertEquals("value ", p.get("padded"));
    }

    @Test
    void anEscapedTrailingSpaceStaysInTheKey() {
        McPatcherProperties p = McPatcherProperties.parse("key\\ =v\nother\\ :w\n");

        assertEquals("v", p.get("key "));
        assertEquals("w", p.get("other "));
        assertNull(p.get("key\\"));
    }

    @Test
    void unescapedPaddingAndEscapedBackslashAreUnchanged() {
        McPatcherProperties p = McPatcherProperties.parse(
                "a = 1   \nb=2\t\nc=value\\\\ \nd=\\ leading\n");

        assertEquals("1", p.get("a"));
        assertEquals("2", p.get("b"));
        // An escaped backslash before padding: the padding is unescaped
        // and trims, the backslash itself decodes.
        assertEquals("value\\", p.get("c"));
        assertEquals(" leading", p.get("d"));
    }
}

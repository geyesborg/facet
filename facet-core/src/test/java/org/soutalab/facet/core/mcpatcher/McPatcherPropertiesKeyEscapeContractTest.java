package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * A backslash in a {@code .properties} key escapes the next character, as it does
 * in a value: {@code \=}, {@code \:} and {@code \ } no longer end the key, and the
 * key is stored decoded. Keys without a backslash read exactly as before.
 */
class McPatcherPropertiesKeyEscapeContractTest {

    @Test
    void anEscapedEqualsOrColonStaysInTheKey() {
        McPatcherProperties p = McPatcherProperties.parse("nbt.display.Name\\:x=value\nnbt.a\\=b=c\n");

        assertEquals("value", p.get("nbt.display.Name:x"));
        assertEquals("c", p.get("nbt.a=b"));
        assertNull(p.get("nbt.display.Name\\"));
        assertNull(p.get("nbt.a\\"));
    }

    @Test
    void anEscapedSpaceStaysInTheKey() {
        McPatcherProperties p = McPatcherProperties.parse("my\\ key = v\n");

        assertEquals("v", p.get("my key"));
        assertNull(p.get("my\\"));
    }

    @Test
    void aDoubledBackslashIsAnEscapedBackslashAndTheSeparatorStillWorks() {
        McPatcherProperties p = McPatcherProperties.parse("key\\\\=v\n");

        assertEquals("v", p.get("key\\"));
    }

    @Test
    void unicodeAndNewlineEscapesDecodeInKeys() {
        McPatcherProperties p = McPatcherProperties.parse("k\\u0041=1\n");

        assertEquals("1", p.get("kA"));
    }

    @Test
    void keysWithoutBackslashesAndValueEscapesAreUnchanged() {
        McPatcherProperties p = McPatcherProperties.parse(
                "method=fixed\ntiles : 0\nmatchBlocks stone\nnbt.x=a\\:b\\=c\n");

        assertEquals("fixed", p.get("method"));
        assertEquals("0", p.get("tiles"));
        assertEquals("stone", p.get("matchBlocks"));
        assertEquals("a:b=c", p.get("nbt.x"));
    }

    @Test
    void aDuplicateKeyWrittenWithAndWithoutEscapeIsTheSameKey() {
        McPatcherProperties p = McPatcherProperties.parse("a\\:b=1\na\\u003Ab=2\n");

        assertEquals(java.util.List.of("1", "2"), p.getAll("a:b"));
        assertEquals("2", p.get("a:b"));
    }
}

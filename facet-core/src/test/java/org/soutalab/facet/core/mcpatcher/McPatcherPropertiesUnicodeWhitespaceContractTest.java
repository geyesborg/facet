package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * The key/value separator and the continuation-line indent are ASCII
 * whitespace, the same {@code \s} set {@code tokens()} splits values
 * on. {@code Character.isWhitespace} also separates on Unicode spaces
 * and FS-GS-RS-US controls, so {@code method<em space>fixed} landed as
 * {@code method=fixed} while {@code method=<em space>fixed} kept the
 * em space inside the value.
 */
class McPatcherPropertiesUnicodeWhitespaceContractTest {

    @Test
    void aUnicodeSpaceDoesNotSeparateKeyAndValue() {
        for (String sep : new String[] {"\u2003", "\u3000", "\u2028", "\u001C"}) {
            McPatcherProperties p = McPatcherProperties.parse("method" + sep + "fixed\n");

            assertNull(p.get("method"), "separator U+" + Integer.toHexString(sep.charAt(0)));
            assertEquals("", p.get("method" + sep + "fixed"));
        }
    }

    @Test
    void aUnicodeSpaceAfterTheSeparatorStaysInTheValue() {
        McPatcherProperties p = McPatcherProperties.parse("method = \u2003fixed\n");

        assertEquals("\u2003fixed", p.get("method"));
    }

    @Test
    void aUnicodeSpaceContinuationIndentIsNotStripped() {
        McPatcherProperties p = McPatcherProperties.parse("method=fix\\\n\u3000ed\n");

        assertEquals("fix\u3000ed", p.get("method"));
    }

    @Test
    void asciiSeparatorsAndContinuationAreUnchanged() {
        McPatcherProperties p = McPatcherProperties.parse(
                "a=1\nb 2\nc\t3\nd : 4\ne = 5\nf=fix\\\n   ed\ng=\u2003kept\n");

        assertEquals("1", p.get("a"));
        assertEquals("2", p.get("b"));
        assertEquals("3", p.get("c"));
        assertEquals("4", p.get("d"));
        assertEquals("5", p.get("e"));
        assertEquals("fixed", p.get("f"));
        assertEquals("\u2003kept", p.get("g"));
    }
}

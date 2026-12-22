package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.ConstDirectiveParser.ConstDirective;

/**
 * GLSL whitespace is ASCII (space/tab/CR/LF/VT/FF), but the parser
 * skipped and separated on {@code Character.isWhitespace} and trimmed
 * with {@code String.trim}, so an em/ideographic space before
 * {@code const} and FS-GS-RS-US separators between const/type/key
 * landed as a directive. Canonical space/tab forms are unchanged.
 */
class ConstDirectiveUnicodeWhitespaceContractTest {

    private static List<String> keys(String source) {
        return ConstDirectiveParser.findDirectives(source).stream().map(ConstDirective::getKey).toList();
    }

    @Test
    void unicodeSpaceBeforeConstMintsNoDirective() {
        assertTrue(keys("\u2003const int a = 1;\n").isEmpty());
        assertTrue(keys("\u3000const int a = 1;\n").isEmpty());
        assertEquals(List.of("a"), keys("const int a = 1;\u2003const int b = 2;\n"));
    }

    @Test
    void controlSeparatorsMintNoDirective() {
        assertTrue(keys("const\u001Cint a = 1;\n").isEmpty());
        assertTrue(keys("const int\u001Da = 1;\n").isEmpty());
        assertTrue(keys("const int a\u001E= 1;\n").isEmpty());
        assertTrue(keys("const int a =\u001F1;\n").isEmpty());
    }

    @Test
    void controlWrappedGlslIntIsRefused() {
        assertThrows(NumberFormatException.class, () -> ConstDirectiveParser.parseGlslInt("\u001C1\u001C"));
        assertEquals(1, ConstDirectiveParser.parseGlslInt(" 1 "));
    }

    @Test
    void canonicalFormsAreUnchanged() {
        assertEquals(List.of("a"), keys("const int a = 1;\n"));
        assertEquals(List.of("a"), keys("const\tint\ta\t=\t1;\n"));
        assertEquals(List.of("a"), keys("  const int a = 1;\n"));
        assertTrue(keys("\u00A0const int a = 1;\n").isEmpty());
    }
}

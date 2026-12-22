package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A control-padded declarator in a loose uniform list
 * ({@code uniform float \u001cfoo;}) is not the canonical
 * declarator: GLSL whitespace is ASCII, so it drops like an
 * em-space pad instead of landing through {@code String.trim}.
 */
class PackSpirvCompilerControlPaddedDeclaratorContractTest {

    private static List<String> names(String listText) {
        return PackSpirvCompiler.parseDeclarators(listText).stream()
                .map(PackSpirvCompiler.Declarator::name)
                .toList();
    }

    @Test
    void controlPaddedDeclaratorsDrop() {
        assertEquals(List.of(), names("\u001cfoo"));
        assertEquals(List.of(), names("foo\u001d"));
        assertEquals(List.of("bar"), names("\u0001foo, bar"));
        assertEquals(List.of(), names("\u001ffoo[4]\u001f"));
        assertEquals(List.of(), names("\u2003foo"));
    }

    @Test
    void controlPaddedInitializerKeepsItsPad() {
        List<PackSpirvCompiler.Declarator> declarators =
                PackSpirvCompiler.parseDeclarators("foo = \u001c1.0");
        assertEquals(1, declarators.size());
        assertEquals("\u001c1.0", declarators.get(0).initializer());
    }

    @Test
    void canonicalAndAsciiPaddedAreUnchanged() {
        assertEquals(List.of("foo"), names("foo"));
        assertEquals(List.of("foo", "bar"), names(" foo , bar "));
        assertEquals(List.of("foo"), names("\tfoo\r\n"));
        assertEquals(List.of("foo"), names("foo[4]"));
        List<PackSpirvCompiler.Declarator> declarators =
                PackSpirvCompiler.parseDeclarators("foo = 1.0, bar[2]");
        assertEquals(2, declarators.size());
        assertEquals("1.0", declarators.get(0).initializer());
        assertEquals("2", declarators.get(1).sizeToken());
        assertEquals(List.of(), names(""));
        assertEquals(List.of(), names("foo bar"));
    }
}

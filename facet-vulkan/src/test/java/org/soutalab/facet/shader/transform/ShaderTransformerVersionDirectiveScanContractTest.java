package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Contract for the #version scan in {@link ShaderTransformer}: the
 * indexOf candidate pass must keep the old pattern's rulings exactly
 * (#version, regex whitespace, ASCII digits, optional whitespace plus
 * profile word) - match and digit bounds included, because the hoist
 * splice replaces the whole match and the callers parse the digits.
 */
class ShaderTransformerVersionDirectiveScanContractTest {

    private static void assertDirective(String source, int start, int end,
                                        String digits) {
        int[] found = ShaderTransformer.findVersionDirective(source);
        assertArrayEquals(new int[] {start, end,
                source.indexOf(digits, start), source.indexOf(digits, start) + digits.length()},
                found, source);
    }

    @Test
    void directiveBoundsAndDigits() {
        assertDirective("#version 330 core\nvoid main(){}", 0, 17, "330");
        assertDirective("#version 130\nvoid main(){}", 0, 17, "130");
        assertDirective("// head\n#version\t450 compatibility\nbody", 8, 34, "450");
        assertDirective("#version 007", 0, 12, "007");
        // Digits glued to a word end the match at the digits; the
        // profile group needs whitespace before its word.
        assertDirective("#version 330core rest", 0, 12, "330");
        // The profile word is consumed whole, digits and underscore too.
        assertDirective("#version 130 core2_x rest", 0, 20, "130");
        // Every regex-whitespace spelling opens both slots.
        assertDirective("#version\u000B330\fcore", 0, 17, "330");
        assertDirective("#version\r\n330\rcore", 0, 18, "330");
    }

    @Test
    void whitespaceWithoutWordStaysOutsideMatch() {
        assertDirective("#version 130 \n// body", 0, 12, "130");
        assertDirective("#version 130 ", 0, 12, "130");
        // A non-ASCII space opens neither slot.
        assertDirective("#version 130\u00A0core", 0, 12, "130");
        assertNull(ShaderTransformer.findVersionDirective("#version\u00A0130 core"));
    }

    @Test
    void failedSpellingsDoNotHideLaterDirective() {
        assertDirective("#version abc\n#version 330 core", 13, 30, "330");
        assertDirective("#version#version 450", 8, 20, "450");
        assertDirective("x#version 130", 1, 13, "130");
        assertNull(ShaderTransformer.findVersionDirective("void main(){}"));
        assertNull(ShaderTransformer.findVersionDirective("#version"));
        assertNull(ShaderTransformer.findVersionDirective("#version "));
        assertNull(ShaderTransformer.findVersionDirective("#version core"));
        assertNull(ShaderTransformer.findVersionDirective("#versions 330 core"));
        assertNull(ShaderTransformer.findVersionDirective(""));
    }
}

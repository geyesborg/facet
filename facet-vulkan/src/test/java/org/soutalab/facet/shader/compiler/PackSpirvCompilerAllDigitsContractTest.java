package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the in-place digit scan in {@link PackSpirvCompiler}:
 * judging a declarator's array-size token must keep the
 * {@code chars().allMatch(Character::isDigit)} ruling exactly -
 * Unicode digits count, superscripts and signs do not, and the empty
 * token reads as all-digits - while numeric and symbolic sizes still
 * resolve through the loose-uniform scan as before.
 */
class PackSpirvCompilerAllDigitsContractTest {

    @Test
    void asciiAndEmptyTokens() {
        assertTrue(PackSpirvCompiler.allDigits(""));
        assertTrue(PackSpirvCompiler.allDigits("0"));
        assertTrue(PackSpirvCompiler.allDigits("16"));
        assertTrue(PackSpirvCompiler.allDigits("1024"));
        assertFalse(PackSpirvCompiler.allDigits("N"));
        assertFalse(PackSpirvCompiler.allDigits("MAX_LIGHTS"));
        assertFalse(PackSpirvCompiler.allDigits("12a"));
        assertFalse(PackSpirvCompiler.allDigits("a12"));
        assertFalse(PackSpirvCompiler.allDigits("+12"));
        assertFalse(PackSpirvCompiler.allDigits("-1"));
        assertFalse(PackSpirvCompiler.allDigits(" 12"));
        assertFalse(PackSpirvCompiler.allDigits("1_000"));
    }

    @Test
    void unicodeDigitRulingUnchanged() {
        // Character.isDigit accepts these, so the scan must too.
        assertTrue(PackSpirvCompiler.allDigits("\uFF11\uFF12"));
        assertTrue(PackSpirvCompiler.allDigits("\u0661\u0662"));
        assertTrue(PackSpirvCompiler.allDigits("1\u0968"));
        // Superscript two is numeric but not a digit.
        assertFalse(PackSpirvCompiler.allDigits("\u00B2"));
        assertFalse(PackSpirvCompiler.allDigits("1\u00B2"));
        assertFalse(PackSpirvCompiler.allDigits("\u212A"));
        assertFalse(PackSpirvCompiler.allDigits("\u0130"));
    }

    @Test
    void numericAndSymbolicSizesStillResolve() {
        List<PackSpirvCompiler.LooseUniform> uniforms = PackSpirvCompiler.scanLooseUniforms(
                "#define COUNT 4\n"
                        + "uniform float a[COUNT], b[16], c;\n");
        assertEquals(List.of("a", "b", "c"),
                uniforms.stream().map(PackSpirvCompiler.LooseUniform::name).toList());
        assertEquals(List.of(4, 16, 0),
                uniforms.stream().map(PackSpirvCompiler.LooseUniform::arrayLength).toList());
    }
}

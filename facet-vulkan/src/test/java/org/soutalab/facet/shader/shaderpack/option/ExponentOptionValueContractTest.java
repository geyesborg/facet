package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableList;

/**
 * An exponent part is part of the number: {@code #define OPT 1e3} and
 * {@code const float sunPathRotation = 1e1;} stopped the value at the
 * mantissa and were rejected for the trailing exponent, so the option never
 * landed. Plain, fractional, signed and f-suffixed forms are unchanged, and
 * a word-like suffix still ends the number at the mantissa.
 */
class ExponentOptionValueContractTest {

    private static List<String> stringOptionDefaults(String... lines) {
        OptionAnnotatedSource source = new OptionAnnotatedSource(ImmutableList.copyOf(lines));
        return source.getStringOptions().values().stream()
                .map(option -> option.getName() + "=" + option.getDefaultValue())
                .sorted()
                .toList();
    }

    @Test
    void exponentDefineAndConstValuesLand() {
        assertEquals(List.of("OPT=1e3", "sunPathRotation=1e1"), stringOptionDefaults(
                "#define OPT 1e3 // [1e3 2e3]",
                "const float sunPathRotation = 1e1; // [0 1e1 2e1]"));
    }

    @Test
    void signedFractionalAndSuffixedExponentsLand() {
        assertEquals(List.of("A=1.5e-2", "B=2E+1", "C=-3e2f", "D=4.0e0f"), stringOptionDefaults(
                "#define A 1.5e-2 // [1.5e-2 3e-2]",
                "#define B 2E+1 // [2E+1 4E+1]",
                "#define C -3e2f // [-3e2f 0]",
                "#define D 4.0e0f // [4.0e0f 8.0]"));
    }

    @Test
    void plainFormsAreUnchangedAndWordSuffixStillRejects() {
        assertEquals(List.of("OPT=2", "SCALE=0.5f"), stringOptionDefaults(
                "#define OPT 2 // [1 2 3]",
                "#define SCALE 0.5f // [0.5f 1.0f]"));

        OptionAnnotatedSource rejected = new OptionAnnotatedSource(ImmutableList.of(
                "#define OPT 1else // [1else 2]"));
        assertTrue(rejected.getStringOptions().isEmpty(), rejected.getStringOptions().toString());
    }
}

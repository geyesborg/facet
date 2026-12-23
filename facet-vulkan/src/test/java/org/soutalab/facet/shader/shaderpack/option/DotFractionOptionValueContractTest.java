package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableList;

/**
 * A GLSL fractional constant may omit the digits on either side of the
 * dot ({@code .5}, {@code 5.}), the same spellings the slider bracket
 * grammar already accepts. {@code ParsedString.takeNumber} required
 * digits on both sides, so {@code #define OPT .5} took no number and
 * {@code const float sunPathRotation = 5.;} stopped at the mantissa;
 * both lines were rejected and the option never landed. Plain,
 * fractional, exponent and f-suffixed forms are unchanged, and a dot
 * with no digits on either side still rejects.
 */
class DotFractionOptionValueContractTest {

    private static List<String> stringOptionDefaults(String... lines) {
        OptionAnnotatedSource source = new OptionAnnotatedSource(ImmutableList.copyOf(lines));
        return source.getStringOptions().values().stream()
                .map(option -> option.getName() + "=" + option.getDefaultValue())
                .sorted()
                .toList();
    }

    @Test
    void leadingAndTrailingDotDefineAndConstValuesLand() {
        assertEquals(List.of("OPT=.5", "sunPathRotation=5."), stringOptionDefaults(
                "#define OPT .5 // [.25 .5 1.]",
                "const float sunPathRotation = 5.; // [0. 5. 10.]"));
    }

    @Test
    void signedSuffixedAndExponentDotFractionsLand() {
        assertEquals(List.of("A=-.5", "B=5.f", "C=.5e2", "D=1.e1", "E=-.5e-2f"),
                stringOptionDefaults(
                        "#define A -.5 // [-.5 0]",
                        "#define B 5.f // [5.f 10.]",
                        "#define C .5e2 // [.5e2 1e2]",
                        "#define D 1.e1 // [1.e1 2.e1]",
                        "#define E -.5e-2f // [-.5e-2f 0]"));
    }

    @Test
    void plainFormsAreUnchangedAndBareDotsStillReject() {
        assertEquals(List.of("OPT=2", "SCALE=0.5f"), stringOptionDefaults(
                "#define OPT 2 // [1 2 3]",
                "#define SCALE 0.5f // [0.5f 1.0f]"));

        for (String line : List.of(
                "#define OPT . // [. 1]",
                "#define OPT -. // [-. 1]",
                "#define OPT .e3 // [.e3 1]",
                "#define OPT 1.else // [1.else 2]",
                "#define OPT 1..2 // [1..2 2]",
                "#define OPT .5.5 // [.5.5 1]",
                "const float sunPathRotation = .; // [. 5.]")) {
            OptionAnnotatedSource rejected = new OptionAnnotatedSource(ImmutableList.of(line));
            assertTrue(rejected.getStringOptions().isEmpty(),
                    line + " -> " + rejected.getStringOptions());
        }
    }
}

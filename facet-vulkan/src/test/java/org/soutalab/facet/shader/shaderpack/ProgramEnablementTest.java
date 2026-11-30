package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.values.ImmutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code program.<dim>/<name>.enabled} evaluator (NEON-PACK-DIAGNOSIS
 * T1-3): the old seat read the value through
 * {@code OptionValues.getBooleanValueOrDefault}, which defaults an unknown
 * option to true, so every compound gate ({@code FXAA && !RETRO_FILTER}) and
 * every option the user had not touched evaluated to enabled. The evaluator
 * must resolve the pack grammar itself, and an option the pack does not
 * declare must keep the gate closed.
 */
class ProgramEnablementTest {

    private static OptionValues values(Map<String, Boolean> booleans, Map<String, String> strings) {
        OptionSet empty = OptionSet.builder().build();
        return new OptionValues() {
            @Override
            public OptionalBoolean getBooleanValue(String name) {
                Boolean value = booleans.get(name);
                return value == null ? OptionalBoolean.DEFAULT
                        : value ? OptionalBoolean.TRUE : OptionalBoolean.FALSE;
            }

            @Override
            public Optional<String> getStringValue(String name) {
                return Optional.ofNullable(strings.get(name));
            }

            @Override
            public int getOptionsChanged() {
                return 0;
            }

            @Override
            public MutableOptionValues mutableCopy() {
                throw new UnsupportedOperationException();
            }

            @Override
            public ImmutableOptionValues toImmutable() {
                throw new UnsupportedOperationException();
            }

            @Override
            public OptionSet getOptionSet() {
                return empty;
            }
        };
    }

    private static OptionValues empty() {
        return values(Map.of(), Map.of());
    }

    @Test
    void literalsAndAbsenceMeanWhatTheySay() {
        assertTrue(ProgramEnablement.evaluate(null, empty()));
        assertTrue(ProgramEnablement.evaluate("", empty()));
        assertTrue(ProgramEnablement.evaluate("true", empty()));
        assertFalse(ProgramEnablement.evaluate("false", empty()));
    }

    @Test
    void bareOptionFollowsItsValue() {
        // BSL's shape: program.world0/composite2.enabled = MOTION_BLUR.
        assertTrue(ProgramEnablement.evaluate("MOTION_BLUR",
                values(Map.of("MOTION_BLUR", true), Map.of())));
        assertFalse(ProgramEnablement.evaluate("MOTION_BLUR",
                values(Map.of("MOTION_BLUR", false), Map.of())));
    }

    @Test
    void unknownOptionKeepsTheGateClosed() {
        // The regression seat: getBooleanValueOrDefault answered true for a
        // bare unknown option, and for a compound gate whose unknown operand
        // stood in a positive position.
        assertFalse(ProgramEnablement.evaluate("RETRO_FILTER", empty()));
        assertFalse(ProgramEnablement.evaluate("FXAA && RETRO_FILTER",
                values(Map.of("FXAA", true), Map.of())));
        assertFalse(ProgramEnablement.evaluate("RETRO_FILTER || SHADOW",
                values(Map.of("SHADOW", false), Map.of())));
    }

    @Test
    void compoundExpressionsCompose() {
        // BSL's shape: program.world0/composite6.enabled = FXAA && !RETRO_FILTER.
        OptionValues fxaaOnly = values(Map.of("FXAA", true), Map.of());
        assertTrue(ProgramEnablement.evaluate("FXAA && !RETRO_FILTER", fxaaOnly));
        OptionValues both = values(Map.of("FXAA", true, "RETRO_FILTER", true), Map.of());
        assertFalse(ProgramEnablement.evaluate("FXAA && !RETRO_FILTER", both));
        assertTrue(ProgramEnablement.evaluate("FXAA || RETRO_FILTER", both));
        assertFalse(ProgramEnablement.evaluate("!(FXAA || RETRO_FILTER)", both));
        assertTrue(ProgramEnablement.evaluate("(FXAA && !RETRO_FILTER) || DOF",
                values(Map.of("FXAA", true, "DOF", false), Map.of())));
    }

    @Test
    void numericComparisonsReadStringOptions() {
        // Complementary's shape: COLORED_LIGHTING == 0 gates shadowcomp.
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING == 0",
                values(Map.of(), Map.of("COLORED_LIGHTING", "0"))));
        assertFalse(ProgramEnablement.evaluate("COLORED_LIGHTING == 0",
                values(Map.of(), Map.of("COLORED_LIGHTING", "2"))));
        assertTrue(ProgramEnablement.evaluate("SHADOW_QUALITY == -1",
                values(Map.of(), Map.of("SHADOW_QUALITY", "-1"))));
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING != 0",
                values(Map.of(), Map.of("COLORED_LIGHTING", "2"))));
        // An undefined numeric option satisfies only !=.
        assertTrue(ProgramEnablement.evaluate("UNDEFINED_LEVEL != 0", empty()));
        assertFalse(ProgramEnablement.evaluate("UNDEFINED_LEVEL == 0", empty()));
    }

    @Test
    void bareNumericOptionIsItsValue() {
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING",
                values(Map.of(), Map.of("COLORED_LIGHTING", "2"))));
        assertFalse(ProgramEnablement.evaluate("COLORED_LIGHTING",
                values(Map.of(), Map.of("COLORED_LIGHTING", "0"))));
    }
}

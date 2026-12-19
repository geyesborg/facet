package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.BooleanOption;
import org.soutalab.facet.shader.shaderpack.option.OptionLocation;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.OptionType;
import org.soutalab.facet.shader.shaderpack.option.StringOption;
import org.soutalab.facet.shader.shaderpack.option.values.ImmutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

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
 *
 * <p>The defaults seat (shadow hunts H2-01 / C4-09): the changed-value maps
 * hold only deviations, so an option the user never touched is absent from
 * them — the evaluator must read the declared default, or every numeric
 * gate is false at the pack's own default settings. Comparisons take an
 * option or a literal on either side, and the disabled-set match accepts
 * the bare and the folder-qualified spelling of a program name.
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

    private static OptionLocation testLocation() {
        return new OptionLocation(AbsolutePackPath.fromAbsolutePath("/program-enablement-test"), 0);
    }

    private static OptionSet declaredOptions() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addStringOption(testLocation(),
                StringOption.create(OptionType.DEFINE, "COLORED_LIGHTING", "[0 1 2]", "2"));
        builder.addStringOption(testLocation(),
                StringOption.create(OptionType.DEFINE, "WATER_QUALITY", "[0 1 2]", "2"));
        builder.addStringOption(testLocation(),
                StringOption.create(OptionType.DEFINE, "SHADOW_QUALITY", "[-1 0 1]", "-1"));
        builder.addBooleanOption(testLocation(),
                new BooleanOption(OptionType.DEFINE, "MOTION_BLUR", null, true));
        builder.addBooleanOption(testLocation(),
                new BooleanOption(OptionType.DEFINE, "DOF", null, false));
        return builder.build();
    }

    private static OptionValues atDefaults() {
        return new MutableOptionValues(declaredOptions(), Map.of());
    }

    private static OptionValues changed(Map<String, String> changes) {
        return new MutableOptionValues(declaredOptions(), changes);
    }

    @Test
    void declaredDefaultsDriveNumericComparisons() {
        // The H2-01 seat: the user changed nothing, so the changed-value
        // maps are empty and every value below comes from the declaration.
        OptionValues defaults = atDefaults();
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING == 2", defaults));
        assertFalse(ProgramEnablement.evaluate("COLORED_LIGHTING == 0", defaults));
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING > 0", defaults));
        assertTrue(ProgramEnablement.evaluate("SHADOW_QUALITY == -1", defaults));
        assertFalse(ProgramEnablement.evaluate("SHADOW_QUALITY >= 0", defaults));
        // A declared boolean option compares numerically through its default.
        assertTrue(ProgramEnablement.evaluate("MOTION_BLUR == 1", defaults));
        assertTrue(ProgramEnablement.evaluate("DOF == 0", defaults));
    }

    @Test
    void bareNumericOptionReadsItsDeclaredDefault() {
        // C4-09: program.shadowcomp.enabled = COLORED_LIGHTING, written bare.
        OptionValues defaults = atDefaults();
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING", defaults));
        assertTrue(ProgramEnablement.evaluate("MOTION_BLUR", defaults));
        assertFalse(ProgramEnablement.evaluate("DOF", defaults));
    }

    @Test
    void zeroDefaultKeepsTheGateClosed() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addStringOption(testLocation(),
                StringOption.create(OptionType.DEFINE, "COLORED_LIGHTING", "[0 1 2]", "0"));
        OptionValues defaults = new MutableOptionValues(builder.build(), Map.of());
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING == 0", defaults));
        assertFalse(ProgramEnablement.evaluate("COLORED_LIGHTING != 0", defaults));
        assertFalse(ProgramEnablement.evaluate("COLORED_LIGHTING", defaults));
    }

    @Test
    void explicitChangeOverridesTheDeclaredDefault() {
        OptionValues changed = changed(Map.of("COLORED_LIGHTING", "0"));
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING == 0", changed));
        assertFalse(ProgramEnablement.evaluate("COLORED_LIGHTING == 2", changed));
        assertFalse(ProgramEnablement.evaluate("COLORED_LIGHTING", changed));
        // A boolean option changed away from its default wins the same way.
        OptionValues blurOff = changed(Map.of("MOTION_BLUR", "false"));
        assertFalse(ProgramEnablement.evaluate("MOTION_BLUR", blurOff));
        assertTrue(ProgramEnablement.evaluate("MOTION_BLUR == 0", blurOff));
        // Changing an option back to its declared default is the default
        // again: the changed-value maps drop default-equal entries.
        OptionValues backToDefault = changed(Map.of("COLORED_LIGHTING", "2"));
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING == 2", backToDefault));
    }

    @Test
    void comparisonsAcceptOperandsOnEitherSide() {
        OptionValues defaults = atDefaults();
        // Identifier on the right: both sides resolve through defaults.
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING == WATER_QUALITY", defaults));
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING != SHADOW_QUALITY", defaults));
        // Literal on the left.
        assertTrue(ProgramEnablement.evaluate("0 < COLORED_LIGHTING", defaults));
        assertTrue(ProgramEnablement.evaluate("2 <= COLORED_LIGHTING", defaults));
        assertFalse(ProgramEnablement.evaluate("0 == COLORED_LIGHTING", defaults));
        // Boolean literals as operands.
        assertTrue(ProgramEnablement.evaluate("MOTION_BLUR == true", defaults));
        assertTrue(ProgramEnablement.evaluate("DOF == false", defaults));
        // An undefined operand still equals nothing.
        assertFalse(ProgramEnablement.evaluate("COLORED_LIGHTING == UNDEFINED_LEVEL", defaults));
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING != UNDEFINED_LEVEL", defaults));
        // Composition still applies around the widened comparisons.
        assertTrue(ProgramEnablement.evaluate(
                "COLORED_LIGHTING == WATER_QUALITY && !DOF", defaults));
    }

    @Test
    void disabledMatchingAcceptsBothSpellings() {
        // Entries keep the pack's spelling; consumers ask per program.
        assertTrue(ProgramEnablement.isDisabled(Set.of("composite"), "world0/composite"));
        assertTrue(ProgramEnablement.isDisabled(Set.of("world0/composite"), "world0/composite"));
        assertTrue(ProgramEnablement.isDisabled(Set.of("composite"), "composite"));
        // A qualified entry disables only its own folder's program.
        assertFalse(ProgramEnablement.isDisabled(Set.of("world1/composite"), "world0/composite"));
        assertFalse(ProgramEnablement.isDisabled(Set.of("world0/composite"), "composite"));
        assertFalse(ProgramEnablement.isDisabled(Set.of(), "world0/composite"));
        assertFalse(ProgramEnablement.isDisabled(Set.of("composite"), null));
    }

    @Test
    void definedTestsDeclarationNotValue() {
        // INT-14: packs gate passes with the preprocessor form defined(NAME).
        // Before this, "defined" parsed as an ordinary option name, the "("
        // then failed to parse as an operator, and the gate always read off.
        OptionValues defaults = atDefaults();
        // Declared options are defined whatever their value — DOF defaults
        // to false and is still defined.
        assertTrue(ProgramEnablement.evaluate("defined(MOTION_BLUR)", defaults));
        assertTrue(ProgramEnablement.evaluate("defined(DOF)", defaults));
        assertTrue(ProgramEnablement.evaluate("defined(COLORED_LIGHTING)", defaults));
        assertTrue(ProgramEnablement.evaluate("defined ( SHADOW_QUALITY )", defaults));
        assertTrue(ProgramEnablement.evaluate("defined WATER_QUALITY", defaults));
        assertFalse(ProgramEnablement.evaluate("defined(UNDEFINED_LEVEL)", defaults));
        assertTrue(ProgramEnablement.evaluate("!defined(UNDEFINED_LEVEL)", defaults));
        assertFalse(ProgramEnablement.evaluate("!defined(MOTION_BLUR)", defaults));
        // defined() composes with the rest of the grammar.
        assertTrue(ProgramEnablement.evaluate("defined(COLORED_LIGHTING) && COLORED_LIGHTING == 2", defaults));
        assertFalse(ProgramEnablement.evaluate("defined(UNDEFINED_LEVEL) && COLORED_LIGHTING == 2", defaults));
        assertTrue(ProgramEnablement.evaluate("defined(UNDEFINED_LEVEL) || COLORED_LIGHTING == 2", defaults));
    }

    @Test
    void definedReadsSuppliedValuesAsDeclarations() {
        // The anonymous harness declares nothing in its OptionSet; a name
        // carrying a supplied value still counts as defined, mirroring how
        // a #define reaches the preprocessor.
        assertTrue(ProgramEnablement.evaluate("defined(MOTION_BLUR)",
                values(Map.of("MOTION_BLUR", false), Map.of())));
        assertTrue(ProgramEnablement.evaluate("defined(WATER_QUALITY)",
                values(Map.of(), Map.of("WATER_QUALITY", "1"))));
        assertFalse(ProgramEnablement.evaluate("defined(MOTION_BLUR)", empty()));
    }

    @Test
    void signedOptionReferenceNegatesTheValue() {
        // INT-14: the identifier scan used to consume '-' as a name
        // character, so -OPT looked up an option literally called "-OPT"
        // (never declared) and the gate read off. The sign is an operator.
        OptionValues defaults = atDefaults();
        // SHADOW_QUALITY defaults to -1, so its negation is 1.
        assertTrue(ProgramEnablement.evaluate("-SHADOW_QUALITY == 1", defaults));
        assertTrue(ProgramEnablement.evaluate("-COLORED_LIGHTING == -2", defaults));
        assertFalse(ProgramEnablement.evaluate("-COLORED_LIGHTING == 2", defaults));
        // A negated boolean reads by its numeric value: -DOF is 0 (off),
        // -MOTION_BLUR is -1 (on, like any nonzero gate value).
        assertFalse(ProgramEnablement.evaluate("-DOF", defaults));
        assertTrue(ProgramEnablement.evaluate("-MOTION_BLUR", defaults));
        // Negative literals still parse as numbers, not signed identifiers.
        assertTrue(ProgramEnablement.evaluate("SHADOW_QUALITY == -1", defaults));
    }

    @Test
    void parenthesisedOperandKeepsItsNumericReading() {
        // A parenthesised operand used to return only its truthiness, so
        // the trailing operator failed the end-of-input check and the gate
        // read off for every option value.
        OptionValues defaults = atDefaults();
        assertTrue(ProgramEnablement.evaluate("(COLORED_LIGHTING) == 2", defaults));
        assertFalse(ProgramEnablement.evaluate("(COLORED_LIGHTING) == 0", defaults));
        assertTrue(ProgramEnablement.evaluate("((COLORED_LIGHTING)) == 2", defaults));
        // A comparison inside the parentheses compares by its result.
        assertTrue(ProgramEnablement.evaluate("(COLORED_LIGHTING == 2) == true", defaults));
        assertFalse(ProgramEnablement.evaluate("(COLORED_LIGHTING == 0) == true", defaults));
        // A signed operand inside the parentheses keeps its sign.
        assertTrue(ProgramEnablement.evaluate("(-COLORED_LIGHTING) < 0", defaults));
        assertTrue(ProgramEnablement.evaluate("(-COLORED_LIGHTING) == -2", defaults));
        assertTrue(ProgramEnablement.evaluate("-(COLORED_LIGHTING) == -2", defaults));
        // Parentheses on the right side, and boolean options in parentheses.
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING == (2)", defaults));
        assertTrue(ProgramEnablement.evaluate("COLORED_LIGHTING == (WATER_QUALITY)", defaults));
        assertTrue(ProgramEnablement.evaluate("2 == (COLORED_LIGHTING)", defaults));
        assertTrue(ProgramEnablement.evaluate("(MOTION_BLUR) == true", defaults));
        assertTrue(ProgramEnablement.evaluate("(DOF) == false", defaults));
        // Composition around a parenthesised comparison still applies.
        assertTrue(ProgramEnablement.evaluate("(COLORED_LIGHTING) == 2 && !DOF", defaults));
        assertTrue(ProgramEnablement.evaluate("!(COLORED_LIGHTING == 0)", defaults));
        assertTrue(ProgramEnablement.evaluate("(MOTION_BLUR)", defaults));
        assertFalse(ProgramEnablement.evaluate("(DOF)", defaults));
        // An undefined parenthesised operand still equals nothing.
        assertFalse(ProgramEnablement.evaluate("(UNDEFINED_LEVEL) == 0", defaults));
        assertTrue(ProgramEnablement.evaluate("(UNDEFINED_LEVEL) != 0", defaults));
    }

    @Test
    void glslSpelledNumbersReadAsTheirValue() {
        // A float option value or literal can be spelled 1.0f or 1e2 in GLSL (option discovery
        // accepts the f suffix). The literal scanner stopped at the f / e, stranding it, so the
        // gate failed to parse and read as off, and a != gate read on.
        OptionValues floatOption = values(Map.of(), Map.of("QUALITY", "1.0f", "SCALE", "1e2"));
        assertTrue(ProgramEnablement.evaluate("QUALITY == 1", floatOption));
        assertFalse(ProgramEnablement.evaluate("QUALITY != 1", floatOption));
        assertTrue(ProgramEnablement.evaluate("QUALITY >= 1 && QUALITY < 2", floatOption));
        assertTrue(ProgramEnablement.evaluate("SCALE == 100", floatOption));

        OptionValues plain = values(Map.of(), Map.of("QUALITY", "1"));
        assertTrue(ProgramEnablement.evaluate("QUALITY == 1.0f", plain));
        assertTrue(ProgramEnablement.evaluate("QUALITY == 1.0F", plain));
        assertTrue(ProgramEnablement.evaluate("QUALITY == 1f", plain));
        assertFalse(ProgramEnablement.evaluate("QUALITY != 1.0f", plain));
        assertTrue(ProgramEnablement.evaluate("QUALITY < 1e2", plain));
        assertTrue(ProgramEnablement.evaluate("QUALITY > 1e-1", plain));
        assertTrue(ProgramEnablement.evaluate("QUALITY == 0.1e1", plain));
        assertTrue(ProgramEnablement.evaluate("QUALITY == 1E0", plain));
        assertTrue(ProgramEnablement.evaluate("-QUALITY == -1.0f", plain));
        assertTrue(ProgramEnablement.evaluate("QUALITY == 1 && QUALITY != 2.5f", plain));

        // Plain numbers, a name that merely starts with e or f, and booleans are unaffected.
        assertTrue(ProgramEnablement.evaluate("QUALITY == 1", plain));
        assertFalse(ProgramEnablement.evaluate("QUALITY == 2", plain));
        OptionValues named = values(Map.of("FAST", true), Map.of("E", "1"));
        assertTrue(ProgramEnablement.evaluate("FAST", named));
        assertTrue(ProgramEnablement.evaluate("E == 1", named));
    }

    @Test
    void malformedGateFailsClosedEvenNegated() {
        // A missing operand used to read as a synthetic false that a leading
        // negation flipped to true, so a malformed gate ran its program
        // unconditionally. Malformed means off, negated or not.
        OptionValues values = values(Map.of("MOTION_BLUR", true), Map.of("QUALITY", "2"));
        assertFalse(ProgramEnablement.evaluate("!", values));
        assertFalse(ProgramEnablement.evaluate("!QUALITY ==", values));
        assertFalse(ProgramEnablement.evaluate("!defined()", values));
        assertFalse(ProgramEnablement.evaluate("!(QUALITY ==)", values));
        assertFalse(ProgramEnablement.evaluate("!()", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY || !", values));
        assertFalse(ProgramEnablement.evaluate("!QUALITY ||",
                values(Map.of(), Map.of("QUALITY", "0"))));
        // The unnegated malformed forms stay off, as before.
        assertFalse(ProgramEnablement.evaluate("QUALITY ==", values));
        assertFalse(ProgramEnablement.evaluate("defined()", values));
        assertFalse(ProgramEnablement.evaluate("(QUALITY ==)", values));
        // A missing closing parenthesis is malformed too, not a gate that
        // happens to evaluate.
        assertFalse(ProgramEnablement.evaluate("(QUALITY == 2", values));
        assertFalse(ProgramEnablement.evaluate("!(QUALITY == 0", values));
        assertFalse(ProgramEnablement.evaluate("((QUALITY == 2)", values));

        // Well-formed negated gates still track the option.
        assertFalse(ProgramEnablement.evaluate("!MOTION_BLUR", values));
        assertTrue(ProgramEnablement.evaluate("!MOTION_BLUR",
                values(Map.of("MOTION_BLUR", false), Map.of())));
        assertFalse(ProgramEnablement.evaluate("!(QUALITY == 2)", values));
        assertTrue(ProgramEnablement.evaluate("!(QUALITY == 0)", values));
        assertFalse(ProgramEnablement.evaluate("!defined(MOTION_BLUR)", values));
        assertTrue(ProgramEnablement.evaluate("!defined(UNDEFINED_LEVEL)", values));
        assertTrue(ProgramEnablement.evaluate("!QUALITY",
                values(Map.of(), Map.of("QUALITY", "0"))));
        assertFalse(ProgramEnablement.evaluate("!QUALITY", values));
    }

    @Test
    void overDeepGateFailsClosedInsteadOfOverflowing() {
        // parseUnary recursed per ! and parseParenthesised per (, with no
        // cap, so a hostile gate overflowed the stack out of pack load.
        // Over-deep nesting is malformed: off, even when the even count
        // would otherwise open the gate.
        OptionValues values = values(Map.of("MOTION_BLUR", true), Map.of());
        assertFalse(ProgramEnablement.evaluate("!".repeat(10_000) + "MOTION_BLUR", values));
        assertFalse(ProgramEnablement.evaluate(
                "(".repeat(10_000) + "MOTION_BLUR" + ")".repeat(10_000), values));
        assertFalse(ProgramEnablement.evaluate("!(".repeat(10_000) + "MOTION_BLUR"
                + ")".repeat(10_000), values));
        assertFalse(ProgramEnablement.evaluate(
                "-(".repeat(10_000) + "1" + ")".repeat(10_000) + " == -1", values));

        // Shallow nesting still tracks the option.
        assertTrue(ProgramEnablement.evaluate("!".repeat(100) + "MOTION_BLUR", values));
        assertFalse(ProgramEnablement.evaluate("!".repeat(101) + "MOTION_BLUR", values));
        assertTrue(ProgramEnablement.evaluate(
                "(".repeat(100) + "MOTION_BLUR" + ")".repeat(100), values));
        assertTrue(ProgramEnablement.evaluate("!(".repeat(50) + "MOTION_BLUR"
                + ")".repeat(50), values));

        // Flat chains are not nesting and stay uncapped.
        assertTrue(ProgramEnablement.evaluate(
                "MOTION_BLUR && ".repeat(1_000) + "MOTION_BLUR", values));
        assertTrue(ProgramEnablement.evaluate(
                "(MOTION_BLUR) || ".repeat(1_000) + "MOTION_BLUR", values));
    }
}

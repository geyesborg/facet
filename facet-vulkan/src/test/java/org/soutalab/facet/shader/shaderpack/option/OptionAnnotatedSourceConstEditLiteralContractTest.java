package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.OptionalBoolean;
import org.soutalab.facet.shader.shaderpack.option.values.ImmutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;

/**
 * Editing a {@code const} option line replaced the default value with
 * {@code String.replaceFirst(Pattern.quote(currentValue),
 * Matcher.quoteReplacement(newValue))}: a literal first-occurrence
 * replacement after the {@code =}, recompiled as a regex on every const
 * option line of every annotated file whenever option values are applied.
 * The literal scan that replaces it must keep exactly those rulings: only
 * the first occurrence after the {@code =} changes (the bracket list in
 * the trailing comment keeps the default spelling), a dot in the default
 * is literal text rather than a wildcard, and {@code $}/{@code \} in a
 * supplied value are inserted literally rather than read as group
 * references or escapes.
 */
class OptionAnnotatedSourceConstEditLiteralContractTest {

    private static OptionValues values(Map<String, String> strings,
                                       Map<String, Boolean> booleans) {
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
                return strings.size() + booleans.size();
            }

            @Override
            public MutableOptionValues mutableCopy() {
                return null;
            }

            @Override
            public ImmutableOptionValues toImmutable() {
                return null;
            }

            @Override
            public OptionSet getOptionSet() {
                return null;
            }
        };
    }

    @Test
    void constStringEditReplacesOnlyFirstOccurrenceAfterEquals() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "const int shadowMapResolution = 1024; // [1024 2048]\n");

        assertEquals("const int shadowMapResolution = 2048; // [1024 2048]\n",
                source.apply(values(Map.of("shadowMapResolution", "2048"), Map.of())));
    }

    @Test
    void constStringEditTreatsDotInDefaultAsLiteral() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "const float sunPathRotation = .5; // [.5 1.]\n");

        assertEquals("const float sunPathRotation = 1.; // [.5 1.]\n",
                source.apply(values(Map.of("sunPathRotation", "1."), Map.of())));
    }

    @Test
    void constStringEditInsertsDollarAndBackslashLiterally() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "const float ambientOcclusionLevel = 0.5; // [0.5 1.0]\n");

        assertEquals("const float ambientOcclusionLevel = $1\\path; // [0.5 1.0]\n",
                source.apply(values(Map.of("ambientOcclusionLevel", "$1\\path"), Map.of())));
    }

    @Test
    void constBooleanEditReplacesOnlyFirstOccurrenceAfterEquals() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "const bool shadowHardwareFiltering = true; // [true false]\n");

        assertEquals("const bool shadowHardwareFiltering = false; // [true false]\n",
                source.apply(values(Map.of(), Map.of("shadowHardwareFiltering", false))));
    }
}

package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.values.ImmutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;

/**
 * A string option value writes plain decimal, the spelling the gate's
 * own literals take. Bare {@code Double.parseDouble} also accepted the
 * Java-only hex float ({@code 0x1.8p1} = 3) and {@code d}/{@code D}
 * double suffix ({@code 1.0d}) as canonical, so each opened the program
 * gate instead of reading as no numeric value like other garbled
 * values. Plain forms, including the {@code f}/{@code F} suffix, are
 * unchanged.
 */
class ProgramGateOptionValueNumericSpellingContractTest {

    private static OptionValues values(Map<String, String> strings) {
        OptionSet empty = OptionSet.builder().build();
        return new OptionValues() {
            @Override
            public OptionalBoolean getBooleanValue(String name) {
                return OptionalBoolean.DEFAULT;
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

    @Test
    void javaSpellingsReadAsNoNumber() {
        for (String spelling : new String[] {
                "0x1.8p1", "0x1p4", "-0x1.8p1", "+0x1p4",
                "1.0d", "1d", "1.0D", "2D"}) {
            OptionValues quality = values(Map.of("QUALITY", spelling));
            assertFalse(ProgramEnablement.evaluate("QUALITY", quality), spelling);
            assertFalse(ProgramEnablement.evaluate("QUALITY > 0", quality), spelling);
            assertFalse(ProgramEnablement.evaluate("QUALITY == 3", quality), spelling);
            assertFalse(ProgramEnablement.evaluate("QUALITY == 1", quality), spelling);
        }
    }

    @Test
    void plainDecimalValuesUnchanged() {
        assertTrue(ProgramEnablement.evaluate("QUALITY == 2",
                values(Map.of("QUALITY", "2"))));
        assertTrue(ProgramEnablement.evaluate("QUALITY == -1",
                values(Map.of("QUALITY", "-1"))));
        assertTrue(ProgramEnablement.evaluate("QUALITY == 2.5",
                values(Map.of("QUALITY", "+2.5"))));
        assertTrue(ProgramEnablement.evaluate("QUALITY > 0",
                values(Map.of("QUALITY", ".5"))));
        assertTrue(ProgramEnablement.evaluate("QUALITY == 5",
                values(Map.of("QUALITY", "5."))));
        assertTrue(ProgramEnablement.evaluate("QUALITY == 1000",
                values(Map.of("QUALITY", "1e3"))));
        assertTrue(ProgramEnablement.evaluate("QUALITY == 1",
                values(Map.of("QUALITY", "1.0f"))));
        assertTrue(ProgramEnablement.evaluate("QUALITY == 1",
                values(Map.of("QUALITY", "1.0F"))));
        assertFalse(ProgramEnablement.evaluate("QUALITY",
                values(Map.of("QUALITY", "0"))));
        assertFalse(ProgramEnablement.evaluate("QUALITY",
                values(Map.of("QUALITY", "garbage"))));
    }
}

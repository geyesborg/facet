package org.soutalab.facet.shader.shaderpack.option.values;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.OptionalBoolean;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;

import com.google.common.collect.ImmutableMap;

/**
 * The frozen option-values table stored its constructor arguments
 * unchecked: a null option set or value table froze into the entry and
 * only surfaced later as an unnamed {@code NullPointerException} inside
 * a lookup, the changed count, or {@code mutableCopy}, naming neither
 * the table nor the argument. The constructor now refuses each null by
 * name, like the neighbouring frozen entries.
 */
class ImmutableOptionValuesFrozenEntryContractTest {

    private static OptionSet options() {
        return OptionSet.builder().build();
    }

    @Test
    void nullOptionsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new ImmutableOptionValues(null, ImmutableMap.of(), ImmutableMap.of()));
        assertEquals("options", e.getMessage());
    }

    @Test
    void nullBooleanValuesRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new ImmutableOptionValues(options(), null, ImmutableMap.of()));
        assertEquals("booleanValues", e.getMessage());
    }

    @Test
    void nullStringValuesRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new ImmutableOptionValues(options(), ImmutableMap.of(), null));
        assertEquals("stringValues", e.getMessage());
    }

    @Test
    void validEntryReadsAsBefore() {
        OptionSet options = options();
        ImmutableOptionValues values = new ImmutableOptionValues(options,
                ImmutableMap.of("BLOOM", true), ImmutableMap.of("QUALITY", "HIGH"));
        assertSame(options, values.getOptionSet());
        assertEquals(OptionalBoolean.TRUE, values.getBooleanValue("BLOOM"));
        assertEquals(OptionalBoolean.DEFAULT, values.getBooleanValue("UNKNOWN"));
        assertEquals(Optional.of("HIGH"), values.getStringValue("QUALITY"));
        assertEquals(Optional.empty(), values.getStringValue("UNKNOWN"));
        assertEquals(2, values.getOptionsChanged());
        assertSame(values, values.toImmutable());
    }
}

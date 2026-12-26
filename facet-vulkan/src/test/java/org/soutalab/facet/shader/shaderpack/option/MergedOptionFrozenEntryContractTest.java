package org.soutalab.facet.shader.shaderpack.option;

import com.google.common.collect.ImmutableSet;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A merged option is the frozen entry the option table, menu and pending
 * values all read. It must never freeze a null option, a null location or
 * an empty location set: those used to be accepted here and only blew up
 * unnamed later, on merge or on a consumer's dereference.
 */
class MergedOptionFrozenEntryContractTest {

    private static OptionLocation location(int line) {
        return new OptionLocation(AbsolutePackPath.fromAbsolutePath("/merged-option-test"), line);
    }

    private static BooleanOption bool() {
        return new BooleanOption(OptionType.DEFINE, "FEATURE", null, true);
    }

    private static StringOption string() {
        return StringOption.create(OptionType.DEFINE, "MODE", "[LOW HIGH]", "LOW");
    }

    @Test
    void booleanEntryRefusesNullOptionAndLocationByName() {
        NullPointerException option = assertThrows(NullPointerException.class,
                () -> new MergedBooleanOption(location(0), null));
        assertEquals("option", option.getMessage());
        NullPointerException location = assertThrows(NullPointerException.class,
                () -> new MergedBooleanOption(null, bool()));
        assertEquals("location", location.getMessage());
    }

    @Test
    void booleanEntryRefusesNullOrEmptyLocationsByName() {
        NullPointerException option = assertThrows(NullPointerException.class,
                () -> new MergedBooleanOption(null, ImmutableSet.of(location(0))));
        assertEquals("option", option.getMessage());
        NullPointerException locations = assertThrows(NullPointerException.class,
                () -> new MergedBooleanOption(bool(), null));
        assertEquals("locations", locations.getMessage());
        IllegalArgumentException empty = assertThrows(IllegalArgumentException.class,
                () -> new MergedBooleanOption(bool(), ImmutableSet.of()));
        assertTrue(empty.getMessage().contains("locations"));
    }

    @Test
    void stringEntryRefusesNullOptionAndLocationByName() {
        NullPointerException option = assertThrows(NullPointerException.class,
                () -> new MergedStringOption(location(0), null));
        assertEquals("option", option.getMessage());
        NullPointerException location = assertThrows(NullPointerException.class,
                () -> new MergedStringOption(null, string()));
        assertEquals("location", location.getMessage());
    }

    @Test
    void stringEntryRefusesNullOrEmptyLocationsByName() {
        NullPointerException option = assertThrows(NullPointerException.class,
                () -> new MergedStringOption(null, ImmutableSet.of(location(0))));
        assertEquals("option", option.getMessage());
        NullPointerException locations = assertThrows(NullPointerException.class,
                () -> new MergedStringOption(string(), null));
        assertEquals("locations", locations.getMessage());
        IllegalArgumentException empty = assertThrows(IllegalArgumentException.class,
                () -> new MergedStringOption(string(), ImmutableSet.of()));
        assertTrue(empty.getMessage().contains("locations"));
    }

    @Test
    void mergeRefusesNullOtherByNameAndStillMergesGenuineEntries() {
        MergedBooleanOption booleanEntry = new MergedBooleanOption(location(0), bool());
        NullPointerException booleanOther = assertThrows(NullPointerException.class,
                () -> booleanEntry.merge(null));
        assertEquals("other", booleanOther.getMessage());
        MergedBooleanOption mergedBoolean = booleanEntry.merge(new MergedBooleanOption(location(1), bool()));
        assertNotNull(mergedBoolean);
        assertEquals(2, mergedBoolean.getLocations().size());

        MergedStringOption stringEntry = new MergedStringOption(location(0), string());
        NullPointerException stringOther = assertThrows(NullPointerException.class,
                () -> stringEntry.merge(null));
        assertEquals("other", stringOther.getMessage());
        MergedStringOption mergedString = stringEntry.merge(new MergedStringOption(location(1), string()));
        assertNotNull(mergedString);
        assertEquals(2, mergedString.getLocations().size());
    }
}

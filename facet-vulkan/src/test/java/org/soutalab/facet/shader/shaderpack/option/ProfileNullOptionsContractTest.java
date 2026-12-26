package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;

/**
 * Whether a missing option table was an error depended on profile
 * emptiness: {@code Builder.build(OptionSet)} and
 * {@code Profile.matches(...)} only dereferenced their arguments inside
 * the per-entry loop, so an entry-less profile built at precedence 0
 * against a null option set and matched everything against null
 * options/values, while a profile with entries died unnamed on the
 * same calls. Both now refuse a null table by name before the loop.
 * Production always passes a real option set ({@code ProfileSet.parse}
 * / {@code scan}), so no pack behaviour changes.
 */
class ProfileNullOptionsContractTest {

    @Test
    void buildRefusesNullOptionSetEvenWhenEmpty() {
        assertThrows(NullPointerException.class,
                () -> new Profile.Builder("High").build(null));
        assertThrows(NullPointerException.class,
                () -> new Profile.Builder("High").option("SHADOWS", "true").build(null));
    }

    @Test
    void matchesRefusesNullOptionsOrValuesEvenWhenEmpty() {
        Profile empty = new Profile.Builder("High").build();
        OptionSet options = OptionSet.builder().build();

        assertThrows(NullPointerException.class,
                () -> empty.matches(null, new MutableOptionValues(options, Map.of())));
        assertThrows(NullPointerException.class, () -> empty.matches(options, null));
        assertThrows(NullPointerException.class, () -> empty.matches(null, null));
    }

    @Test
    void wellFormedEmptyProfileAnswersAsBefore() {
        OptionSet options = OptionSet.builder().build();
        Profile empty = new Profile.Builder("High").build(options);

        assertEquals(0, empty.precedence);
        assertTrue(empty.matches(options, new MutableOptionValues(options, Map.of())));
    }
}

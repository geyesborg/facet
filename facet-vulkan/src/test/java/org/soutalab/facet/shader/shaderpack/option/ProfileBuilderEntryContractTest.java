package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A profile's tables freeze at build(), but the builder never checked the
 * entries going in. An empty profile name, option id, or disabled program
 * froze in as a phantom nothing can select, match, or disable - the
 * properties parser and {@code ProfileSet.parse} already refuse or drop
 * those empty forms - while a null name froze in unchecked and null
 * option/program entries died unnamed in the Immutable copy at build().
 * The builder now refuses null/empty entries by name where they are
 * added. An empty option value is deliberately still stored: a pack may
 * declare it as an allowed spelling.
 */
class ProfileBuilderEntryContractTest {

    @Test
    void nullOrEmptyProfileNameIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new Profile.Builder(null));
        assertThrows(IllegalArgumentException.class, () -> new Profile.Builder(""));
    }

    @Test
    void nullOrEmptyOptionIdAndNullValueAreRefused() {
        Profile.Builder builder = new Profile.Builder("High");
        assertThrows(IllegalArgumentException.class, () -> builder.option(null, "true"));
        assertThrows(IllegalArgumentException.class, () -> builder.option("", "true"));
        assertThrows(IllegalArgumentException.class, () -> builder.option("SHADOWS", null));
    }

    @Test
    void nullOrEmptyDisabledProgramIsRefused() {
        Profile.Builder builder = new Profile.Builder("High");
        assertThrows(IllegalArgumentException.class, () -> builder.disableProgram(null));
        assertThrows(IllegalArgumentException.class, () -> builder.disableProgram(""));
    }

    @Test
    void nullIncludeIsRefused() {
        Profile.Builder builder = new Profile.Builder("High");
        assertThrows(IllegalArgumentException.class, () -> builder.addAll(null));
    }

    @Test
    void wellFormedProfileAnswersAsBefore() {
        Profile profile = new Profile.Builder("High")
                .option("SHADOWS", "true")
                .option("QUALITY", "")
                .disableProgram("composite")
                .disableProgram("composite")
                .build();

        assertEquals("High", profile.name);
        assertEquals(List.of("SHADOWS", "QUALITY"), List.copyOf(profile.optionValues.keySet()));
        assertEquals("", profile.optionValues.get("QUALITY"));
        assertEquals(List.of("composite"), profile.disabledPrograms);
        assertEquals(2, profile.precedence);
    }
}

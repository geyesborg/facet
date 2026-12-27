package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * StringOption.create returns null for a missing allowed-values list, but
 * that null return also swallowed a null type, name or default whenever the
 * comment had no bracket, while the same call with a bracket died in the
 * constructor (unnamed for the default, on defaultValue.equals). Whether a
 * missing identity/default was an error depended on the comment shape.
 * The frozen inputs are now refused by name before the bracket check; a
 * null comment with genuine inputs still returns null.
 */
class StringOptionCreateNullEntryContractTest {

    @Test
    void nullTypeRefusedByNameWithoutBracket() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> StringOption.create(null, "QUALITY", "no list here", "1"));
        assertEquals("type", e.getMessage());
    }

    @Test
    void nullNameRefusedByNameWithoutBracket() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> StringOption.create(OptionType.DEFINE, null, null, "1"));
        assertEquals("name", e.getMessage());
    }

    @Test
    void nullDefaultRefusedByNameWithoutBracket() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> StringOption.create(OptionType.DEFINE, "QUALITY", "no list here", null));
        assertEquals("defaultValue", e.getMessage());
    }

    @Test
    void nullDefaultRefusedByNameWithBracket() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> StringOption.create(OptionType.DEFINE, "QUALITY", "[0 1]", null));
        assertEquals("defaultValue", e.getMessage());
    }

    @Test
    void genuineInputsAndMissingListUnchanged() {
        assertNull(StringOption.create(OptionType.DEFINE, "QUALITY", null, "1"));
        assertNull(StringOption.create(OptionType.DEFINE, "QUALITY", "no list here", "1"));

        StringOption option = StringOption.create(OptionType.CONST, "QUALITY", "[0 1]", "1");
        assertEquals(OptionType.CONST, option.getType());
        assertEquals("QUALITY", option.getName());
        assertEquals("1", option.getDefaultValue());
    }
}

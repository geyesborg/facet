package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * BaseOption refused a null name by name but froze an empty one: the
 * annotation parser only ever hands over a takeWord() name (null or a
 * non-empty word), so an empty name only arrives by direct construction,
 * where it registers in the option tables under a key no directive,
 * profile token or menu element can name. Refuse it where it freezes;
 * real names and the nullable comment stay legal.
 */
class BaseOptionEmptyNameContractTest {

    @Test
    void booleanOptionRefusesEmptyNameByName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new BooleanOption(OptionType.DEFINE, "", null, true));
        assertTrue(e.getMessage().contains("name"), e.getMessage());
    }

    @Test
    void stringOptionRefusesEmptyNameByName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> StringOption.create(OptionType.CONST, "", "[0 1]", "1"));
        assertTrue(e.getMessage().contains("name"), e.getMessage());
    }

    @Test
    void genuineNamesAndNullableCommentStillConstruct() {
        BooleanOption bool = new BooleanOption(OptionType.DEFINE, "QUALITY", null, true);
        assertEquals("QUALITY", bool.getName());
        assertTrue(bool.getComment().isEmpty());

        StringOption string = StringOption.create(OptionType.CONST, "QUALITY", "[0 1]", "1");
        assertEquals("QUALITY", string.getName());
    }
}

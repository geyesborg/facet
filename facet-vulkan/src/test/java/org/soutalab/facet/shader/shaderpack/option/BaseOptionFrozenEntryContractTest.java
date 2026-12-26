package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * BaseOption's type and name are annotated {@code @NotNull} and the name is
 * the key the frozen option tables register and look up by, but the
 * constructor froze a null type or name unchecked: the entry landed in the
 * tables and registration/lookup died later with an unnamed NPE instead of
 * the construction refusing it by name. Comment stays nullable.
 */
class BaseOptionFrozenEntryContractTest {

    @Test
    void booleanOptionRefusesNullTypeByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new BooleanOption(null, "QUALITY", null, true));
        assertEquals("type", e.getMessage());
    }

    @Test
    void booleanOptionRefusesNullNameByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new BooleanOption(OptionType.DEFINE, null, null, true));
        assertEquals("name", e.getMessage());
    }

    @Test
    void stringOptionRefusesNullTypeByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> StringOption.create(null, "QUALITY", "[0 1]", "1"));
        assertEquals("type", e.getMessage());
    }

    @Test
    void stringOptionRefusesNullNameByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> StringOption.create(OptionType.DEFINE, null, "[0 1]", "1"));
        assertEquals("name", e.getMessage());
    }

    @Test
    void genuineEntriesAndNullableCommentStillConstruct() {
        BooleanOption bool = new BooleanOption(OptionType.DEFINE, "QUALITY", null, true);
        assertEquals(OptionType.DEFINE, bool.getType());
        assertEquals("QUALITY", bool.getName());
        assertTrue(bool.getComment().isEmpty());

        StringOption string = StringOption.create(OptionType.CONST, "QUALITY", "[0 1]", "1");
        assertEquals(OptionType.CONST, string.getType());
        assertEquals("QUALITY", string.getName());
    }
}

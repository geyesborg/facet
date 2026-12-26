package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A bare {@code nbt.<path>} predicate stores a null map value and the
 * matcher reads that as an existence check, but a present
 * {@code NbtValue} is the comparison form: a null value inside it froze
 * into the entry only to die unnamed in {@code stripQuotes} at match
 * time. It is now refused by name where it is built; an empty value
 * stays legal, as the tokenizer itself produces it for
 * {@code nbt.<path>=}.
 */
class NbtValueFrozenEntryContractTest {

    @Test
    void nullValueIsRefusedByName() {
        for (boolean literal : new boolean[] {false, true}) {
            NullPointerException refused = assertThrows(NullPointerException.class,
                    () -> new PropertiesTokenizer.NbtValue(null, literal));
            assertTrue(refused.getMessage().contains("needs a value"),
                    refused.getMessage());
        }
    }

    @Test
    void genuineAndEmptyValuesKeepTheirShape() {
        PropertiesTokenizer.NbtValue genuine =
                new PropertiesTokenizer.NbtValue("foo", true);
        assertEquals("foo", genuine.value());
        assertTrue(genuine.literal());

        PropertiesTokenizer.NbtValue empty =
                new PropertiesTokenizer.NbtValue("", false);
        assertEquals("", empty.value());
        assertFalse(empty.literal());
    }

    @Test
    void parsedPredicatesKeepComparisonAndBareForms() {
        PropertiesTokenizer.ParsedBlockIdentifier parsed =
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:stick[nbt.display.Name=foo,nbt.Enchantments]");
        assertEquals("foo",
                parsed.nbtProperties().get("nbt.display.Name").value());
        assertTrue(parsed.nbtProperties().containsKey("nbt.Enchantments"));
        assertNull(parsed.nbtProperties().get("nbt.Enchantments"));
    }
}

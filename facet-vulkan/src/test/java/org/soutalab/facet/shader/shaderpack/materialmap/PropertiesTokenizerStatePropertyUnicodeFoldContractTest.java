package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * {@code splitBaseEntry} lower-cased block-entry state property keys and
 * values with {@code String.toLowerCase}, which also folds the Kelvin
 * sign (U+212A) to k, so a kelvin-spelled value such as
 * {@code type=dar\u212aoak} stored as {@code dark_oak} and narrowed the
 * entry to that state instead of staying a distinct unmatched value like
 * any other mistyped one. Only ASCII case folds now; uppercase ASCII
 * keys and values still land lowercase and typo values are unchanged.
 */
class PropertiesTokenizerStatePropertyUnicodeFoldContractTest {

    @Test
    void kelvinStateValueStaysDistinct() {
        var parsed = PropertiesTokenizer.parseBlockIdentifier(
                "minecraft:leaves:type=dar\u212aoak");
        assertEquals(Map.of("type", "dar\u212aoak"), parsed.stateProperties(),
                "kelvin-spelled state value must not fold to dark_oak");
    }

    @Test
    void canonicalFormsUnchanged() {
        assertEquals(Map.of("type", "dark_oak"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:leaves:type=dark_oak").stateProperties());
        assertEquals(Map.of("type", "dark_oak"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:leaves:TYPE=DARK_OAK").stateProperties(),
                "uppercase ASCII key and value still fold");
        assertEquals(Map.of("type", "junk"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:leaves:type=junk").stateProperties(),
                "typo value unchanged");
    }
}

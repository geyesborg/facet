package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;

/**
 * The material-map meta segment parsed with bare {@code Integer.parseInt}
 * (and {@code startsWithNumeric} routes on {@code Character.isDigit}), so a
 * {@code block.properties} meta written {@code minecraft:stone:+1},
 * {@code minecraft:stone:-0}, or with non-ASCII digits (Arabic-Indic,
 * fullwidth) landed as the plain metadata id instead of refusing as
 * malformed metadata like {@code minecraft:stone:garbage} already does.
 * Plain forms are unchanged.
 */
class IdMapMetaNumericSpellingContractTest {

    @Test
    void javaAndUnicodeSpellingsRefuseAsMalformedMeta() {
        for (String entry : new String[] {
                "minecraft:stone:+1",
                "minecraft:stone:1,+2",
                "minecraft:stone:-0",
                "minecraft:stone:-00",
                "minecraft:stone:\u0661",
                "minecraft:stone:\uff11",
                "minecraft:stone:1,\u0662"}) {
            assertThrows(IllegalArgumentException.class, () -> BlockEntry.parse(entry), entry);
        }
    }

    @Test
    void plainMetaFormsAreUnchanged() {
        assertEquals(Set.of(0), BlockEntry.parse("minecraft:stone:0").getMetas());
        assertEquals(Set.of(1, 2), BlockEntry.parse("minecraft:stone:1,2").getMetas());
        assertEquals(Set.of(1), BlockEntry.parse("minecraft:stone:01").getMetas());
        assertEquals(Set.of(-1), BlockEntry.parse("minecraft:stone:-1").getMetas());
    }
}

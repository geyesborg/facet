package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Per-biome Custom Colors keys follow the same precedence the bare
 * keys already rule: the exact lowercase spelling wins when both
 * ship. The per-biome loop stored every spelling into one map in
 * file order, so a later {@code WATER.PLAINS=} overrode an earlier
 * {@code water.plains=} purely by coming after it, while the bare
 * {@code GRASS=}/{@code grass=} pair kept the exact spelling.
 * Non-canonical spellings among themselves keep last-in-file order,
 * and a garbled exact spelling does not block a valid variant.
 */
class CustomColorsPerBiomeExactSpellingContractTest {

    private static int waterPlains(CustomColors colors) {
        return colors.resolve(CustomColors.Channel.WATER, "plains", 0.5, 0.5, 0xABCDEF);
    }

    @Test
    void exactLowercasePerBiomeSpellingWinsInEitherOrder() {
        assertEquals(0x111111, waterPlains(CustomColors.parse(McPatcherProperties.parse(
                "water.plains=111111\nWATER.PLAINS=222222\n"))));
        assertEquals(0x111111, waterPlains(CustomColors.parse(McPatcherProperties.parse(
                "WATER.PLAINS=222222\nwater.plains=111111\n"))));
        // A namespaced segment is a variant spelling too.
        assertEquals(0x111111, waterPlains(CustomColors.parse(McPatcherProperties.parse(
                "water.plains=111111\nwater.minecraft\\:plains=222222\n"))));
    }

    @Test
    void variantSpellingsAmongThemselvesKeepLastInFileOrder() {
        assertEquals(0x222222, waterPlains(CustomColors.parse(McPatcherProperties.parse(
                "WATER.PLAINS=111111\nWater.Plains=222222\n"))));
        assertEquals(0x111111, waterPlains(CustomColors.parse(McPatcherProperties.parse(
                "Water.Plains=222222\nWATER.PLAINS=111111\n"))));
    }

    @Test
    void garbledExactSpellingDoesNotBlockAValidVariant() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "water.plains=not-a-colour\nWATER.PLAINS=445566\n"));
        assertEquals(0x445566, waterPlains(colors));
        assertEquals(List.of("water.plains"), colors.unsupportedKeys());
        assertNull(colors.palettePath(CustomColors.Channel.WATER));
    }
}

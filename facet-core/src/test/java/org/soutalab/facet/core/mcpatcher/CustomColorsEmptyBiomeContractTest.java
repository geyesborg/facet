package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A per-biome colour key with an empty biome segment
 * ({@code grass.=RRGGBB}) can never match the biome name
 * {@link CustomColors#resolve} looks up. It was stored under the
 * empty name and counted as honoured, so the colour stayed dead
 * with nothing recorded; it now lands in
 * {@link CustomColors#unsupportedKeys()} like other garbled keys,
 * while named-biome colours resolve exactly as before.
 */
class CustomColorsEmptyBiomeContractTest {

    @Test
    void emptyBiomeSegmentIsRecordedUnsupportedNotStored() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "grass.=112233\nfoliage. =445566\nwater.plains=778899\n"));

        assertTrue(colors.unsupportedKeys().contains("grass."),
                "empty biome segment is garbled, not honoured: " + colors.unsupportedKeys());
        assertTrue(colors.unsupportedKeys().contains("foliage."),
                "blank biome segment is garbled, not honoured: " + colors.unsupportedKeys());
        assertEquals(0x778899,
                colors.resolve(CustomColors.Channel.WATER, "minecraft:plains", 0.5, 0.5, 0x999999),
                "named-biome colour still resolves");
        assertEquals(0x999999,
                colors.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999),
                "the empty-segment colour reaches no biome");
    }

    @Test
    void namedBiomeKeysStayHonoured() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "grass.plains=112233\ngrass=445566\n"));

        assertTrue(colors.unsupportedKeys().isEmpty(),
                "canonical keys stay honoured: " + colors.unsupportedKeys());
        assertEquals(0x112233,
                colors.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999));
        assertEquals(0x445566,
                colors.resolve(CustomColors.Channel.GRASS, "desert", 0.5, 0.5, 0x999999));
    }
}

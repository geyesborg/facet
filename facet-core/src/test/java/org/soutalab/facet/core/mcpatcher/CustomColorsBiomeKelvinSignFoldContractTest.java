package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Per-biome colour keys and the lookup biome name lowercase ASCII
 * only: {@code String.toLowerCase} also folds the Kelvin sign
 * (U+212A) to {@code k}, so a {@code grass.dar<U+212A>_forest} key
 * matched {@code minecraft:dark_forest} instead of staying a
 * differing name like other Unicode spellings.
 */
class CustomColorsBiomeKelvinSignFoldContractTest {

    private static int grass(String props, String biome) {
        return CustomColors.parse(McPatcherProperties.parse(props))
                .resolve(CustomColors.Channel.GRASS, biome, 0.5, 0.5, 0x999999);
    }

    @Test
    void kelvinSignBiomeKeyStaysADifferingName() {
        String props = "grass=112233\ngrass.dar\u212A_forest=445566\n";
        assertEquals(0x112233, grass(props, "minecraft:dark_forest"));
        assertEquals(0x112233, grass(props, "dark_forest"));
    }

    @Test
    void kelvinSignLookupStaysADifferingName() {
        String props = "grass=112233\ngrass.dark_forest=445566\n";
        assertEquals(0x112233, grass(props, "dar\u212A_forest"));
        assertEquals(0x445566, grass(props, "minecraft:dark_forest"));
    }

    @Test
    void plainBiomeSpellingsAreUnchanged() {
        String props = "grass=112233\ngrass.plains=445566\ngrass.DARK_FOREST=778899\n";
        assertEquals(0x445566, grass(props, "plains"));
        assertEquals(0x445566, grass(props, "minecraft:plains"));
        assertEquals(0x445566, grass(props, "PLAINS"));
        assertEquals(0x778899, grass(props, "minecraft:dark_forest"));
        assertEquals(0x112233, grass(props, "desert"));
        assertEquals(0x112233, grass(props, null));
    }
}

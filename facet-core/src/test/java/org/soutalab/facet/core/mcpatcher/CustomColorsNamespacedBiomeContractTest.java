package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A per-biome colour key whose biome segment carries a namespace
 * ({@code grass.minecraft\:plains}, the colon escaped because a bare
 * colon separates key from value) was stored whole, while
 * {@link CustomColors#resolve} drops the namespace from the name it
 * looks up, so the colour never resolved yet the key counted as
 * honoured. The segment now drops its namespace the same way, a
 * namespace with nothing after it is recorded unsupported like the
 * empty segment, and plain biome keys resolve exactly as before.
 */
class CustomColorsNamespacedBiomeContractTest {

    @Test
    void namespacedBiomeSegmentResolves() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "grass.minecraft\\:plains=112233\n"
                        + "foliage.mymod\\:desert=445566\n"
                        + "water.plains=778899\n"));

        assertTrue(colors.unsupportedKeys().isEmpty(),
                "namespaced biome keys are honoured: " + colors.unsupportedKeys());
        assertEquals(0x112233,
                colors.resolve(CustomColors.Channel.GRASS, "minecraft:plains", 0.5, 0.5, 0x999999),
                "namespaced grass colour resolves for the biome");
        assertEquals(0x112233,
                colors.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999),
                "and for the namespace-free spelling");
        assertEquals(0x445566,
                colors.resolve(CustomColors.Channel.FOLIAGE, "desert", 0.5, 0.5, 0x999999),
                "a modded namespace is dropped the same way resolve drops it");
        assertEquals(0x778899,
                colors.resolve(CustomColors.Channel.WATER, "minecraft:plains", 0.5, 0.5, 0x999999),
                "plain biome key still resolves");
        assertEquals(0x999999,
                colors.resolve(CustomColors.Channel.GRASS, "desert", 0.5, 0.5, 0x999999),
                "other biomes keep the fallback");
    }

    @Test
    void namespaceWithNoBiomeIsRecordedUnsupported() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "water.minecraft\\:=112233\ngrass.plains=445566\n"));

        assertTrue(colors.unsupportedKeys().contains("water.minecraft:"),
                "namespace with no biome after it is garbled, not honoured: "
                        + colors.unsupportedKeys());
        assertEquals(0x445566,
                colors.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999),
                "named-biome colour still resolves");
        assertEquals(0x999999,
                colors.resolve(CustomColors.Channel.WATER, "plains", 0.5, 0.5, 0x999999),
                "the garbled colour reaches no biome");
    }
}

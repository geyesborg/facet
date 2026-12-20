package org.soutalab.facet.forge.mcpatcher;

import java.util.List;

import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.CustomColors;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.McPatcherProperties;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract tests for the Custom Colors {@code lilypad=} item form
 * (round 23 F47, follow-up to the F39 block seat).
 *
 * <p>The held/inventory lily pad reaches the colour seat as a block
 * state with no world and no position — vanilla's item colour handler
 * delegates to {@code BlockColors.colorMultiplier(state, null, null,
 * tintIndex)}, which {@code BlockColorsCustomColorsMixin} wraps into
 * {@link McPatcherRuntime#customColor}. Because {@code lilypad=} is a
 * fixed colour it must answer on that null-world call too, not only
 * in-world; these tests pin that item-form path against the real
 * registered block and a real {@code color.properties} parse installed
 * through the production {@code install} seat.</p>
 */
class McPatcherLilypadItemColorContractTest {

    private static final int VANILLA = 0x208030;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @AfterEach
    void clearRuntime() {
        McPatcherRuntime.clear();
    }

    private static void install(String colorProperties) {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(colorProperties));
        McPatcherRuntime.install(
                new McPatcherPackIndex(List.of(), List.of(), List.of(), colors), null);
    }

    @Test
    void itemFormAnswersThePackColourWithoutAWorld() {
        install("lilypad=445566\n");
        assertEquals(0x445566, McPatcherRuntime.customColor(
                Blocks.WATERLILY.getDefaultState(), null, null, VANILLA));
    }

    @Test
    void itemFormStaysVanillaWhenThePackDeclaresNoLilypad() {
        install("grass=112233\n");
        assertEquals(VANILLA, McPatcherRuntime.customColor(
                Blocks.WATERLILY.getDefaultState(), null, null, VANILLA));
    }

    @Test
    void itemFormStaysVanillaWhenTheLilypadValueIsGarbled() {
        install("lilypad=not-a-colour\n");
        assertEquals(VANILLA, McPatcherRuntime.customColor(
                Blocks.WATERLILY.getDefaultState(), null, null, VANILLA));
    }

    @Test
    void otherBlocksStayVanillaOnTheNullWorldCall() {
        install("lilypad=445566\n");
        assertEquals(VANILLA, McPatcherRuntime.customColor(
                Blocks.GRASS.getDefaultState(), null, null, VANILLA));
        assertEquals(VANILLA, McPatcherRuntime.customColor(
                Blocks.STONE.getDefaultState(), null, null, VANILLA));
    }
}

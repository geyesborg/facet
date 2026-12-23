package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Mixed-case {@code .png} extensions: the scanner indexes a sheet in
 * any ASCII case ({@code endsWithPng}), but enumeration probed only
 * the base spelling and the other uniform case, so
 * {@code zombie2.Png} was indexed yet unreachable and its slot read
 * as the gap that stops enumeration for every later skin. All eight
 * spellings are now probed, base spelling first, then the uniform
 * {@code .png}/{@code .PNG}, then the mixed spellings, so existing
 * both-ship outcomes are unchanged.
 */
class RandomEntityVariantsMixedCaseExtensionContractTest {

    private static final String DIR = "assets/minecraft/optifine/random/entity/zombie/";
    private static final String VANILLA = "assets/minecraft/textures/entity/zombie/zombie.png";

    @Test
    void mixedCaseSlotsEnumerateInsteadOfReadingAsGap() {
        assertEquals(List.of(DIR + "zombie.png", DIR + "zombie2.Png", DIR + "zombie3.pNg"),
                RandomEntityVariants.enumerate(DIR + "zombie.png",
                        Set.of(DIR + "zombie2.Png", DIR + "zombie3.pNg")::contains));
        assertEquals(List.of(DIR + "zombie.png", DIR + "zombie_2.PnG", DIR + "zombie_3.png"),
                RandomEntityVariants.enumerate(DIR + "zombie.png",
                        Set.of(DIR + "zombie_2.PnG", DIR + "zombie_3.png")::contains));
        assertEquals(List.of(DIR + "zombie2.png", DIR + "zombie2.2.Png", DIR + "zombie2.3.png"),
                RandomEntityVariants.enumerate(DIR + "zombie2.png",
                        Set.of(DIR + "zombie2.2.Png", DIR + "zombie2.3.png")::contains));
    }

    @Test
    void mixedCaseSkinOneIsFoundInPackSpace() {
        assertEquals(List.of(DIR + "zombie.Png", DIR + "zombie2.png"),
                RandomEntityVariants.enumerate(VANILLA, DIR + "zombie.png",
                        Set.of(DIR + "zombie.Png", DIR + "zombie2.png")::contains));
    }

    @Test
    void uniformAndBaseSpellingsStillWinBothShip() {
        assertEquals(List.of(DIR + "zombie.png", DIR + "zombie2.png", DIR + "zombie3.PNG"),
                RandomEntityVariants.enumerate(DIR + "zombie.png",
                        Set.of(DIR + "zombie2.png", DIR + "zombie2.Png",
                                DIR + "zombie3.PNG", DIR + "zombie3.PnG")::contains));
        assertEquals(List.of(DIR + "zombie.Png", DIR + "zombie2.Png", DIR + "zombie3.pNG"),
                RandomEntityVariants.enumerate(DIR + "zombie.Png",
                        Set.of(DIR + "zombie2.png", DIR + "zombie2.Png",
                                DIR + "zombie3.pNG")::contains));
    }

    @Test
    void trueGapStillStopsEnumeration() {
        assertEquals(List.of(DIR + "zombie.png"),
                RandomEntityVariants.enumerate(DIR + "zombie.png",
                        Set.of(DIR + "zombie3.Png")::contains));
    }
}

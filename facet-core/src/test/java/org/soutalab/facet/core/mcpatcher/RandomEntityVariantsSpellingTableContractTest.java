package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The eight ASCII-case {@code .png} spellings are constants, so they
 * are tabled once instead of being rebuilt with a
 * {@code StringBuilder} per spelling on every enumeration, and the
 * alternate {@code .PROPERTIES} extension is a constant instead of
 * an upper-case copy of a constant suffix per lookup. Probe order is
 * unchanged: the base's own spelling first, then the uniform
 * {@code .png}/{@code .PNG}, then the six mixed spellings in mask
 * order, with the base spelling not repeated.
 */
class RandomEntityVariantsSpellingTableContractTest {

    private static final String DIR = "assets/minecraft/optifine/random/entity/zombie/";
    private static final String VANILLA = "assets/minecraft/textures/entity/zombie/zombie.png";
    private static final List<String> TAIL = List.of(
            ".png", ".PNG", ".Png", ".pNg", ".PNg", ".pnG", ".PnG", ".pNG");

    /** The skin-1 probe sequence for a base carrying {@code preferred}. */
    private static List<String> skinOneProbes(String preferred) {
        List<String> probed = new ArrayList<>();
        RandomEntityVariants.enumerate(VANILLA, DIR + "zombie" + preferred, path -> {
            probed.add(path);
            return false;
        });
        return probed.subList(0, 8);
    }

    @Test
    void probeOrderIsBaseThenUniformThenMixedForEveryBaseSpelling() {
        for (String preferred : TAIL) {
            List<String> expected = new ArrayList<>();
            expected.add(DIR + "zombie" + preferred);
            for (String spelling : TAIL) {
                if (!spelling.equals(preferred)) {
                    expected.add(DIR + "zombie" + spelling);
                }
            }
            assertEquals(expected, skinOneProbes(preferred), preferred);
        }
    }

    @Test
    void enumerationOutcomesAreUnchanged() {
        // The base spelling is probed first at every slot, so the
        // .Png slot 2 beats the .png one when both ship.
        assertEquals(List.of(DIR + "zombie.Png", DIR + "zombie2.Png", DIR + "zombie3.pNG"),
                RandomEntityVariants.enumerate(VANILLA, DIR + "zombie.Png",
                        Set.of(DIR + "zombie.Png", DIR + "zombie2.png",
                                DIR + "zombie2.Png", DIR + "zombie3.pNG")::contains));
        assertEquals(List.of(DIR + "zombie.png"),
                RandomEntityVariants.enumerate(DIR + "zombie.png",
                        Set.of(DIR + "zombie3.Png")::contains));
    }

    @Test
    void propertiesAlternateCaseIsTheOtherUniformSpelling() {
        assertEquals("mob/zombie.PROPERTIES",
                RandomEntityVariants.resolvePropertiesPath("mob/zombie.properties",
                        Set.of("mob/zombie.PROPERTIES")::contains));
        assertEquals("mob/zombie.properties",
                RandomEntityVariants.resolvePropertiesPath("mob/zombie.PROPERTIES",
                        Set.of("mob/zombie.properties")::contains));
        // A mixed-case candidate alternates to lowercase, never to a
        // mixed or upper spelling of its own.
        assertEquals("mob/zombie.properties",
                RandomEntityVariants.resolvePropertiesPath("mob/zombie.Properties",
                        Set.of("mob/zombie.properties", "mob/zombie.PROPERTIES")::contains));
        assertNull(RandomEntityVariants.resolvePropertiesPath("mob/zombie.Properties",
                Set.of("mob/zombie.PROPERTIES")::contains));
        assertEquals("mob/zombie.properties",
                RandomEntityVariants.resolvePropertiesPath("mob/zombie.properties",
                        Set.of("mob/zombie.properties", "mob/zombie.PROPERTIES")::contains));
    }
}

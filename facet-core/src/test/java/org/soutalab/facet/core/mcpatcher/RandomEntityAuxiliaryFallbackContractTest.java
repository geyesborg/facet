package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Contract tests for the auxiliary-layer rows of the Random Entities
 * parent-properties fallback: {@code creeper_armor} (charged overlay),
 * {@code pig_saddle}, {@code vex_charging} and {@code dragon_exploding}
 * are 1.12.2 auxiliary layers of a mob that already has a base texture,
 * like the {@code spider_eyes} / {@code wolf_collar} layers the table
 * already carried. Without their suffix rows a pack randomising the
 * parent mob left those layers on skin 1, because their missing
 * {@code .properties} had no parent to fall back to. Distinct-mob stems
 * that merely share a parent prefix ({@code guardian_elder},
 * {@code evoker_fangs}, {@code horse_armor_iron}) are not auxiliary
 * layers and keep no fallback.
 */
class RandomEntityAuxiliaryFallbackContractTest {

    @Test
    void allTwelveAuxiliarySuffixesStripToTheParent() {
        List<String> suffixes = List.of(
                "_eyes", "_overlay", "_tame", "_angry",
                "_collar", "_fur", "_invulnerable", "_shooting",
                "_armor", "_saddle", "_charging", "_exploding");
        for (String suffix : suffixes) {
            assertEquals("assets/minecraft/mcpatcher/mob/wolf.properties",
                    RandomEntityVariants.fallbackPropertiesPath(
                            "assets/minecraft/mcpatcher/mob/wolf" + suffix + ".properties"),
                    "should strip " + suffix);
        }
        assertNull(RandomEntityVariants.fallbackPropertiesPath(
                "assets/minecraft/mcpatcher/mob/wolf.properties"));
        assertNull(RandomEntityVariants.fallbackPropertiesPath(
                "assets/minecraft/mcpatcher/mob/_armor.properties"),
                "must not strip the entire stem");
    }

    @Test
    void realAuxiliaryStemsFallBackToTheirParentMob() {
        assertEquals("mob/creeper.properties",
                RandomEntityVariants.fallbackPropertiesPath("mob/creeper_armor.properties"));
        assertEquals("mob/pig.properties",
                RandomEntityVariants.fallbackPropertiesPath("mob/pig_saddle.properties"));
        assertEquals("mob/vex.properties",
                RandomEntityVariants.fallbackPropertiesPath("mob/vex_charging.properties"));
        assertEquals("mob/dragon.properties",
                RandomEntityVariants.fallbackPropertiesPath("mob/dragon_exploding.properties"));

        Set<String> creeperOnly = Set.of("mob/creeper.properties");
        assertEquals("mob/creeper.properties",
                RandomEntityVariants.resolvePropertiesPath(
                        "mob/creeper_armor.properties", creeperOnly::contains),
                "creeper_armor falls back to the parent creeper.properties");
        Set<String> creeperBoth = Set.of("mob/creeper.properties", "mob/creeper_armor.properties");
        assertEquals("mob/creeper_armor.properties",
                RandomEntityVariants.resolvePropertiesPath(
                        "mob/creeper_armor.properties", creeperBoth::contains),
                "direct creeper_armor properties wins over fallback");
    }

    @Test
    void distinctMobStemsKeepNoFallback() {
        assertNull(RandomEntityVariants.fallbackPropertiesPath("mob/guardian_elder.properties"));
        assertNull(RandomEntityVariants.fallbackPropertiesPath("mob/evoker_fangs.properties"));
        assertNull(RandomEntityVariants.fallbackPropertiesPath("mob/horse_armor_iron.properties"));
        assertNull(RandomEntityVariants.fallbackPropertiesPath("mob/rabbit_brown.properties"));
    }
}

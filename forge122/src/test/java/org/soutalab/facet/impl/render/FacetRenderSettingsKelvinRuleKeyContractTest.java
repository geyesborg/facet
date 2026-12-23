package org.soutalab.facet.impl.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.ui.FacetConfig;

/**
 * A Kelvin-sign entity-distance rule key used to fold to the plain
 * one: {@code FacetRenderSettings.apply} lower-cased
 * {@code namespace:path} keys with {@code String.toLowerCase}, which
 * folds the Kelvin sign (U+212A) to {@code k}, so
 * {@code minecraf\u212a:zombie} was stored as {@code minecraft:zombie}
 * and culled real zombies instead of missing like any other
 * non-ASCII key spelling. ASCII-only lowercasing in that seat;
 * ASCII any-case registry keys still normalise and the class-name
 * fallback stays case-sensitive.
 */
class FacetRenderSettingsKelvinRuleKeyContractTest {

    @Test
    void kelvinRuleKeyMissesThePlainEntity() {
        FacetConfig config = new FacetConfig();
        config.elements.entityMaxDistanceByType.put("minecraf\u212a:zombie", 7.0);
        config.elements.entityMaxDistanceByType.put("MINECRAF\u212a:SKELETON", 9.0);

        FacetRenderSettings.apply(config);

        assertNull(FacetRenderSettings.distanceTable().ruleFor("minecraft:zombie"));
        assertNull(FacetRenderSettings.distanceTable().ruleFor("minecraft:skeleton"));
    }

    @Test
    void asciiAnyCaseRegistryKeyStillNormalises() {
        FacetConfig config = new FacetConfig();
        config.elements.entityMaxDistanceByType.put("  Minecraft:Zombie  ", 7.0);

        FacetRenderSettings.apply(config);

        assertEquals(7.0,
                FacetRenderSettings.distanceTable().ruleFor("minecraft:zombie").maxDistanceBlocks());
    }

    @Test
    void otherNonAsciiAndClassNameKeysAreUnchanged() {
        FacetConfig config = new FacetConfig();
        config.elements.entityMaxDistanceByType.put("min\u00e9craft:zombie", 7.0);
        config.elements.entityMaxDistanceByType.put("SomeModdedEntity", 12.0);

        FacetRenderSettings.apply(config);

        assertNull(FacetRenderSettings.distanceTable().ruleFor("minecraft:zombie"));
        assertEquals(12.0,
                FacetRenderSettings.distanceTable().ruleFor("SomeModdedEntity").maxDistanceBlocks());
        assertNull(FacetRenderSettings.distanceTable().ruleFor("somemoddedentity"));
    }
}

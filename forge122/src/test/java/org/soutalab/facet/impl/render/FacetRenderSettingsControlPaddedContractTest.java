package org.soutalab.facet.impl.render;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.ui.FacetConfig;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Control-padded render-settings keys: key whitespace is ASCII, so a control pad keeps its pad and
 * misses like an em-space pad instead of landing as the canonical entity rule or particle rate.
 */
class FacetRenderSettingsControlPaddedContractTest {

    @Test
    void aControlPaddedEntityKeyDoesNotNameTheEntity() {
        FacetConfig config = new FacetConfig();
        config.elements.entityMaxDistanceByType.put("\u001cminecraft:zombie", 7.0);
        config.elements.entityMaxDistanceByType.put("minecraft:skeleton\u001d", 9.0);

        FacetRenderSettings.apply(config);

        assertNull(FacetRenderSettings.distanceTable().ruleFor("minecraft:zombie"));
        assertNull(FacetRenderSettings.distanceTable().ruleFor("minecraft:skeleton"));
    }

    @Test
    void aControlPaddedParticleKeyIsIgnoredAndTheDefaultStillApplies() {
        FacetConfig config = new FacetConfig();
        config.elements.particleSpawnRate = 0.5;
        config.elements.particleSpawnRateByType.put("\u001c9", 0.0);
        config.elements.particleSpawnRateByType.put("4\u0001", 0.0);

        FacetRenderSettings.apply(config);

        assertEquals(0.5, FacetRenderSettings.particleBudget().rateFor(9));
        assertEquals(0.5, FacetRenderSettings.particleBudget().rateFor(4));
        assertTrue(FacetRenderSettings.particleBudget().throttledTypes().isEmpty());
    }

    @Test
    void anAsciiPaddedKeyStillLandsAsCanonical() {
        FacetConfig config = new FacetConfig();
        config.elements.entityMaxDistanceByType.put(" \tMinecraft:Zombie\r\n", 7.0);
        config.elements.particleSpawnRateByType.put("\u000b9\f", 0.25);

        FacetRenderSettings.apply(config);

        assertEquals(7.0, FacetRenderSettings.distanceTable().ruleFor("minecraft:zombie").maxDistanceBlocks());
        assertEquals(0.25, FacetRenderSettings.particleBudget().rateFor(9));
    }
}

package org.soutalab.facet.impl.render;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.ui.FacetConfig;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Particle-rate key spellings: a key that is not a plain ASCII particle id
 * is a config typo and the default rate still applies, like the
 * control-padded keys. Bare {@code Integer.parseInt} also accepted a
 * leading {@code +} and non-ASCII digits, so those spellings landed as the
 * canonical particle rate instead of missing.
 */
class FacetRenderSettingsParticleKeyNumericSpellingContractTest {

    @Test
    void plusSignedAndUnicodeDigitParticleKeysAreIgnoredAndTheDefaultStillApplies() {
        FacetConfig config = new FacetConfig();
        config.elements.particleSpawnRate = 0.5;
        config.elements.particleSpawnRateByType.put("+9", 0.0);
        config.elements.particleSpawnRateByType.put("\u0669", 0.0);
        config.elements.particleSpawnRateByType.put("\uff19", 0.0);
        config.elements.particleSpawnRateByType.put("\u0661\u0662", 0.0);
        config.elements.particleSpawnRateByType.put("-0", 0.0);
        config.elements.particleSpawnRateByType.put("+0", 0.0);

        FacetRenderSettings.apply(config);

        assertEquals(0.5, FacetRenderSettings.particleBudget().rateFor(9));
        assertEquals(0.5, FacetRenderSettings.particleBudget().rateFor(12));
        assertEquals(0.5, FacetRenderSettings.particleBudget().rateFor(0));
        assertTrue(FacetRenderSettings.particleBudget().throttledTypes().isEmpty());
    }

    @Test
    void canonicalParticleKeysStillLand() {
        FacetConfig config = new FacetConfig();
        config.elements.particleSpawnRate = 0.5;
        config.elements.particleSpawnRateByType.put("9", 0.25);
        config.elements.particleSpawnRateByType.put(" 04 ", 0.125);
        config.elements.particleSpawnRateByType.put("garbled", 0.0);
        config.elements.particleSpawnRateByType.put("2147483648", 0.0);

        FacetRenderSettings.apply(config);

        assertEquals(0.25, FacetRenderSettings.particleBudget().rateFor(9));
        assertEquals(0.125, FacetRenderSettings.particleBudget().rateFor(4));
        assertEquals(0.5, FacetRenderSettings.particleBudget().rateFor(7));
    }
}

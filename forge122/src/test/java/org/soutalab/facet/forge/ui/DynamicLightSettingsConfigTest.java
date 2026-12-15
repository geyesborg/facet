package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #1752, groups 3 and 4 (tinted half): the lighting section's new
 * fields default to the pre-change behaviour (every category on, no
 * overrides, coloured lights Added) and survive a save/load round trip,
 * executed against the real config store.
 */
class DynamicLightSettingsConfigTest {

    @Test
    void group3And4DefaultsReproduceThePreChangeBehaviour() {
        FacetConfig config = new FacetConfig();
        assertTrue(config.lighting.dynamicLightOwnHand);
        assertTrue(config.lighting.dynamicLightOtherPlayers);
        assertTrue(config.lighting.dynamicLightDroppedItems);
        assertTrue(config.lighting.dynamicLightMobs);
        assertTrue(config.lighting.dynamicLightBurning);
        assertTrue(config.lighting.dynamicLightItemOverrides.isEmpty());
        assertTrue(config.lighting.dynamicLightEntityOverrides.isEmpty());
        assertEquals(FacetConfig.ColoredLightsMode.ADDED, config.lighting.coloredLightsMode,
                "Added is the historical coloured-light mapping, so it is the default");
    }

    @Test
    void group3And4FieldsRoundTrip(@TempDir Path tempDir) {
        Path path = tempDir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        FacetConfig config = FacetConfig.load(path);
        config.lighting.dynamicLightOtherPlayers = false;
        config.lighting.dynamicLightBurning = false;
        config.lighting.dynamicLightItemOverrides = List.of("minecraft:glowstone_dust=9");
        config.lighting.dynamicLightEntityOverrides = List.of("minecraft:blaze=14");
        config.lighting.coloredLightsMode = FacetConfig.ColoredLightsMode.TINTED;
        config.save();

        FacetConfig reloaded = FacetConfig.load(path);
        assertTrue(reloaded.lighting.dynamicLightOwnHand);
        assertFalse(reloaded.lighting.dynamicLightOtherPlayers);
        assertFalse(reloaded.lighting.dynamicLightBurning);
        assertEquals(List.of("minecraft:glowstone_dust=9"), reloaded.lighting.dynamicLightItemOverrides);
        assertEquals(List.of("minecraft:blaze=14"), reloaded.lighting.dynamicLightEntityOverrides);
        assertEquals(FacetConfig.ColoredLightsMode.TINTED, reloaded.lighting.coloredLightsMode);
    }
}

package org.soutalab.facet.impl.render;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.ui.FacetConfig;
import org.soutalab.facet.impl.render.entity.FacetRenderDistanceTable;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The settings-to-controls bridge (issue #429 sections 12 and 13): what a {@code FacetConfig} snapshot turns
 * into for the entity distance table and the particle spawn budget. The bridge is the only place a config key
 * becomes a decision, so a typo in a key or an out-of-range value is caught here rather than in a session.
 */
class FacetRenderSettingsTest {

    @Test
    void theDefaultConfigLeavesEveryControlAtVanilla() {
        FacetRenderSettings.apply(new FacetConfig());

        FacetRenderDistanceTable table = FacetRenderSettings.distanceTable();
        assertFalse(table.isCullingAnything(), "no element toggle and no rule means nothing is culled");
        assertFalse(FacetRenderSettings.particleBudget().isThrottlingAnything());
        assertTrue(FacetRenderSettings.particlesEnabled());
        assertTrue(FacetRenderSettings.blockEntitiesEnabled());
        assertFalse(FacetRenderSettings.particleTickPolicy().asyncTickEnabled());
        assertTrue(FacetRenderSettings.particleLightCache().enabled());
    }

    @Test
    void theElementsSectionReachesTheControls() {
        FacetConfig config = new FacetConfig();
        config.elements.drawEntities = true;
        config.elements.drawParticles = false;
        config.elements.drawBlockEntities = false;
        config.elements.entityMaxDistanceBlocks = 48.0;
        config.elements.entityMaxYDifferenceBlocks = 8.0;
        config.elements.particleSpawnRate = 0.25;
        config.elements.asyncParticleTick = true;
        config.elements.particleLightCache = false;
        config.elements.entityMaxDistanceByType.put("minecraft:zombie", 16.0);
        config.elements.particleSpawnRateByType.put("9", 0.5);

        FacetRenderSettings.apply(config);

        assertFalse(FacetRenderSettings.particlesEnabled());
        assertFalse(FacetRenderSettings.blockEntitiesEnabled());
        assertTrue(FacetRenderSettings.particleTickPolicy().asyncTickEnabled());
        assertFalse(FacetRenderSettings.particleLightCache().enabled());
        assertEquals(16.0, FacetRenderSettings.distanceTable().ruleFor("minecraft:zombie").maxDistanceBlocks());
        assertEquals(48.0, FacetRenderSettings.distanceTable().defaultRule().maxDistanceBlocks());
        assertEquals(0.25, FacetRenderSettings.particleBudget().rateFor(0));
        assertEquals(0.5, FacetRenderSettings.particleBudget().rateFor(9));
        assertEquals(0.25, FacetRenderSettings.particleBudget().rateFor(4),
                "an unlisted type keeps the configured default spawn rate");
    }

    @Test
    void aParticleKeyThatIsNotANumberIsIgnoredAndTheDefaultStillApplies() {
        FacetConfig config = new FacetConfig();
        config.elements.particleSpawnRate = 0.5;
        config.elements.particleSpawnRateByType.put("smoke", 0.0);

        FacetRenderSettings.apply(config);

        assertEquals(0.5, FacetRenderSettings.particleBudget().rateFor(3));
        assertTrue(FacetRenderSettings.particleBudget().throttledTypes().isEmpty());
    }

    @Test
    void aNullConfigFallsBackToTheVanillaDefaults() {
        FacetRenderSettings.apply(null);

        assertTrue(FacetRenderSettings.particlesEnabled());
        assertTrue(FacetRenderSettings.blockEntitiesEnabled());
        assertFalse(FacetRenderSettings.particleBudget().isThrottlingAnything());
        assertFalse(FacetRenderSettings.distanceTable().isCullingAnything());
    }

    @Test
    void aRuleWithoutADistanceStillCarriesTheTablesVerticalLimit() {
        FacetConfig config = new FacetConfig();
        config.elements.entityMaxYDifferenceBlocks = 4.0;
        config.elements.entityMaxDistanceByType.put("minecraft:item", 40.0);

        FacetRenderSettings.apply(config);

        FacetRenderDistanceTable.Rule rule = FacetRenderSettings.distanceTable().ruleFor("minecraft:item");
        assertTrue(rule.hasYLimit());
        assertEquals(4.0, rule.maxYDifferenceBlocks());
        assertEquals(40.0, rule.maxDistanceBlocks());
    }

    @Test
    void aPaddedOrCapitalisedRegistryKeyStillNamesTheEntity() {
        FacetConfig config = new FacetConfig();
        config.elements.entityMaxDistanceByType.put("  Minecraft:Zombie  ", 7.0);

        FacetRenderSettings.apply(config);

        FacetRenderDistanceTable.Rule rule = FacetRenderSettings.distanceTable().ruleFor("minecraft:zombie");
        assertEquals(7.0, rule.maxDistanceBlocks());
    }

    @Test
    void aClassNameFallbackIsTrimmedButKeepsItsCase() {
        FacetConfig config = new FacetConfig();
        config.elements.entityMaxDistanceByType.put("  SomeModdedEntity  ", 12.0);

        FacetRenderSettings.apply(config);

        assertEquals(12.0, FacetRenderSettings.distanceTable().ruleFor("SomeModdedEntity").maxDistanceBlocks());
        assertNull(FacetRenderSettings.distanceTable().ruleFor("somemodedentity"),
                "a class simple name is case-sensitive: folding it could name a different mod entity");
    }

    @Test
    void theSummaryNamesBothControls() {
        Map<String, Double> typed = new LinkedHashMap<>();
        typed.put("minecraft:zombie", 8.0);
        FacetConfig config = new FacetConfig();
        config.elements.entityMaxDistanceByType.putAll(typed);
        FacetRenderSettings.apply(config);

        String summary = FacetRenderSettings.summary();
        assertTrue(summary.contains("entityDistanceTable"), summary);
        assertTrue(summary.contains("particleSpawnBudget"), summary);
    }
}

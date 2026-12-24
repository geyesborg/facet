package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.BiomeCategories;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The biome_category mapping (bundle L-H): the representative dictionary
 * type sets of the vanilla biomes land on the pack categories the packs
 * compare against, not on the host TempCategory classes the feeder used to
 * supply (desert read as CAT_JUNGLE, ocean as CAT_NONE, plains / forest /
 * the End as CAT_EXTREME_HILLS).
 */
class BiomeCategoryMappingTest {

    private static int category(String... typeNames) {
        return BiomeCategoryMapping.categoryFor(Set.of(typeNames));
    }

    @Test
    void desertIsDesertNotJungle() {
        assertEquals(BiomeCategories.DESERT.ordinal(), category("HOT", "DRY", "SANDY"));
    }

    @Test
    void oceanIsOceanNotNone() {
        assertEquals(BiomeCategories.OCEAN.ordinal(), category("OCEAN"));
    }

    @Test
    void plainsAndForestAreNotExtremeHills() {
        assertEquals(BiomeCategories.PLAINS.ordinal(), category("PLAINS"));
        assertEquals(BiomeCategories.FOREST.ordinal(), category("FOREST"));
    }

    @Test
    void theEndIsTheEnd() {
        assertEquals(BiomeCategories.THE_END.ordinal(), category("END"));
    }

    @Test
    void theNetherOutranksItsClimate() {
        // The Nether is HOT + DRY: the dimension type must win over the desert rule.
        assertEquals(BiomeCategories.NETHER.ordinal(), category("HOT", "DRY", "NETHER"));
    }

    @Test
    void mesaOutranksTheDesertRule() {
        assertEquals(BiomeCategories.MESA.ordinal(), category("HOT", "DRY", "SANDY", "MESA"));
    }

    @Test
    void savannaOutranksTheDesertRule() {
        assertEquals(BiomeCategories.SAVANNA.ordinal(), category("HOT", "DRY", "SAVANNA", "SPARSE"));
    }

    @Test
    void snowyConiferousIsTaigaAndSnowyOpenIsIcy() {
        assertEquals(BiomeCategories.TAIGA.ordinal(), category("SNOWY", "CONIFEROUS", "FOREST"));
        assertEquals(BiomeCategories.TAIGA.ordinal(), category("COLD", "CONIFEROUS", "FOREST"));
        assertEquals(BiomeCategories.ICY.ordinal(), category("SNOWY", "COLD"));
    }

    @Test
    void hillsAreExtremeHills() {
        assertEquals(BiomeCategories.EXTREME_HILLS.ordinal(), category("MOUNTAIN", "HILLS"));
    }

    @Test
    void waterAndWetlandForms() {
        assertEquals(BiomeCategories.RIVER.ordinal(), category("RIVER"));
        assertEquals(BiomeCategories.SWAMP.ordinal(), category("WET", "SWAMP"));
        assertEquals(BiomeCategories.JUNGLE.ordinal(), category("HOT", "WET", "DENSE", "JUNGLE"));
        assertEquals(BiomeCategories.BEACH.ordinal(), category("BEACH"));
        assertEquals(BiomeCategories.MUSHROOM.ordinal(), category("MUSHROOM", "BEACH"));
    }

    @Test
    void undergroundOutranksItsSurfaceTypesButNotItsDimension() {
        // A modded cave biome carries UNDERGROUND alongside copied
        // surface types; it must not read as forest/plains/hills.
        assertEquals(BiomeCategories.UNDERGROUND.ordinal(),
                category("UNDERGROUND", "FOREST", "PLAINS", "HILLS"));
        assertEquals(BiomeCategories.UNDERGROUND.ordinal(), category("UNDERGROUND"));
        // The dimension identity still wins over the cave form.
        assertEquals(BiomeCategories.NETHER.ordinal(), category("UNDERGROUND", "NETHER", "HOT", "DRY"));
        assertEquals(BiomeCategories.THE_END.ordinal(), category("UNDERGROUND", "END"));
    }

    @Test
    void unclassifiedIsNone() {
        assertEquals(BiomeCategories.NONE.ordinal(), category());
        assertEquals(BiomeCategories.NONE.ordinal(), category("VOID"));
    }

    @Test
    void precipitationFollowsSnowEnablementFirst() {
        // Snow biomes have canRain false: reading canRain first reported them NONE.
        assertEquals(2, BiomeCategoryMapping.precipitationFor(true, false));
        assertEquals(2, BiomeCategoryMapping.precipitationFor(true, true));
        assertEquals(1, BiomeCategoryMapping.precipitationFor(false, true));
        assertEquals(0, BiomeCategoryMapping.precipitationFor(false, false));
    }
}

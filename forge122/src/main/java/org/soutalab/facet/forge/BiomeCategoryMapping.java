package org.soutalab.facet.forge;

import org.soutalab.facet.shader.parsing.BiomeCategories;

import java.util.Set;

/**
 * Maps a biome's Forge {@code BiomeDictionary} types onto the pack-facing
 * {@link BiomeCategories} ordinal the {@code biome_category} uniform carries,
 * and decides the {@code biome_precipitation} form. Pure functions of the
 * type-name set, so the mapping is unit-testable without a running game
 * (the feeder converts the dictionary's types to their names).
 *
 * <p>The feeder used to supply {@code Biome.getTempCategory().ordinal()} -
 * the host's four temperature classes (OCEAN=0, COLD=1, MEDIUM=2, WARM=3) -
 * which the packs read as Iris categories: the desert (WARM) compared equal
 * to CAT_JUNGLE, the ocean (OCEAN) to CAT_NONE, and plains / forests / the
 * End (all MEDIUM) to CAT_EXTREME_HILLS. The priority chain below is ordered
 * so the specific dimension and terrain types win over the broad climate
 * ones: the Nether's HOT+DRY must not become a desert, a mesa's SANDY must
 * not become one either, and a savanna's HOT+DRY is a savanna first.
 */
public final class BiomeCategoryMapping {

    private BiomeCategoryMapping() {
    }

    /** The pack category ordinal for a biome carrying the given dictionary type names. */
    public static int categoryFor(Set<String> typeNames) {
        if (typeNames.contains("NETHER")) {
            return BiomeCategories.NETHER.ordinal();
        }
        if (typeNames.contains("END")) {
            return BiomeCategories.THE_END.ordinal();
        }
        if (typeNames.contains("UNDERGROUND")) {
            // A modded cave biome carries UNDERGROUND alongside the
            // surface types its author copied (FOREST, PLAINS, HILLS),
            // so without this row it read as that surface category -
            // or NONE - and the UNDERGROUND ordinal the packs compare
            // against was unreachable. The dimension types above still
            // win: a Nether or End cave is that dimension first. No
            // vanilla biome carries UNDERGROUND, so vanilla categories
            // are unchanged.
            return BiomeCategories.UNDERGROUND.ordinal();
        }
        if (typeNames.contains("MUSHROOM")) {
            return BiomeCategories.MUSHROOM.ordinal();
        }
        if (typeNames.contains("OCEAN")) {
            return BiomeCategories.OCEAN.ordinal();
        }
        if (typeNames.contains("RIVER")) {
            return BiomeCategories.RIVER.ordinal();
        }
        if (typeNames.contains("SWAMP")) {
            return BiomeCategories.SWAMP.ordinal();
        }
        if (typeNames.contains("MESA")) {
            return BiomeCategories.MESA.ordinal();
        }
        if (typeNames.contains("JUNGLE")) {
            return BiomeCategories.JUNGLE.ordinal();
        }
        if (typeNames.contains("BEACH")) {
            return BiomeCategories.BEACH.ordinal();
        }
        if (typeNames.contains("SNOWY")) {
            return typeNames.contains("CONIFEROUS")
                    ? BiomeCategories.TAIGA.ordinal()
                    : BiomeCategories.ICY.ordinal();
        }
        if (typeNames.contains("CONIFEROUS")) {
            return BiomeCategories.TAIGA.ordinal();
        }
        if (typeNames.contains("SAVANNA")) {
            return BiomeCategories.SAVANNA.ordinal();
        }
        if (typeNames.contains("SANDY")
                || (typeNames.contains("HOT") && typeNames.contains("DRY"))) {
            return BiomeCategories.DESERT.ordinal();
        }
        if (typeNames.contains("HILLS")) {
            return BiomeCategories.EXTREME_HILLS.ordinal();
        }
        if (typeNames.contains("MOUNTAIN")) {
            return BiomeCategories.MOUNTAIN.ordinal();
        }
        if (typeNames.contains("FOREST")) {
            return BiomeCategories.FOREST.ordinal();
        }
        if (typeNames.contains("PLAINS")) {
            return BiomeCategories.PLAINS.ordinal();
        }
        return BiomeCategories.NONE.ordinal();
    }

    /**
     * The precipitation form the packs compare against PPT_NONE / PPT_RAIN /
     * PPT_SNOW: snow where the biome enables snow of its own, rain where it
     * can rain, none elsewhere. Reading {@code canRain()} first - as the
     * feeder used to - makes every snow biome report NONE, because the
     * host's canRain is false exactly where snow is enabled.
     */
    public static int precipitationFor(boolean enableSnow, boolean canRain) {
        if (enableSnow) {
            return 2;
        }
        return canRain ? 1 : 0;
    }
}

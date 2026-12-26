package org.soutalab.facet.core.mcpatcher;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the {@code map.*}/{@code dye.*} parse (#2730):
 * entries land by vanilla table index, era aliases name the same
 * entries, and unknown or garbled keys stay recorded unsupported.
 */
class CustomColorsMapDyeContractTest {

    @Test
    void mapAndDyeEntriesLandByTableIndex() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "map.grass=112233\nmap.white_terracotta=445566\n"
                        + "dye.red=778899\ndye.black=AABBCC\n"));
        assertEquals(Map.of(1, 0x112233, 36, 0x445566), colors.mapColors());
        assertEquals(Map.of(14, 0x778899, 15, 0xAABBCC), colors.dyeColors());
        assertEquals(List.of(), colors.unsupportedKeys());
        assertFalse(colors.isEmpty());
    }

    @Test
    void eraAliasesNameTheSameEntries() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "map.snow=010203\nmap.adobe=040506\nmap.silver=070809\n"
                        + "map.lightBlue=0A0B0C\n"
                        + "map.silver_stained_hardened_clay=0D0E0F\n"
                        + "dye.silver=101112\ndye.lightBlue=131415\n"));
        assertEquals(Map.of(8, 0x010203, 15, 0x040506, 22, 0x070809,
                17, 0x0A0B0C, 44, 0x0D0E0F), colors.mapColors());
        assertEquals(Map.of(8, 0x101112, 3, 0x131415), colors.dyeColors());
        assertEquals(List.of(), colors.unsupportedKeys());
    }

    @Test
    void exactCanonicalSpellingWinsOverAliasAndCaseVariants() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "map.white=111111\nMAP.WHITE=222222\nmap.snow=333333\n"
                        + "dye.light_gray=444444\ndye.silver=555555\n"));
        assertEquals(Map.of(8, 0x111111), colors.mapColors());
        assertEquals(Map.of(8, 0x444444), colors.dyeColors());
    }

    @Test
    void unknownAndGarbledKeysStayUnsupported() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "map.podzol=112233\nmap.grass=garbled\ndye.chartreuse=445566\n"
                        + "dye.red=12345\nparticle.water=778899\n"));
        assertEquals(Map.of(), colors.mapColors());
        assertEquals(Map.of(), colors.dyeColors());
        assertEquals(List.of("map.podzol", "map.grass", "dye.chartreuse",
                "dye.red", "particle.water"), colors.unsupportedKeys());
        assertTrue(colors.isEmpty());
    }
}

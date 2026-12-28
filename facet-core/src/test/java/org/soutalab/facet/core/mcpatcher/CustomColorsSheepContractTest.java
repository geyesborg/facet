package org.soutalab.facet.core.mcpatcher;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the {@code sheep.*} parse (#2743 slice 1):
 * entries land by dye metadata beside {@code dye.*}, era aliases
 * name the same entries, unknown or garbled keys stay recorded
 * unsupported, and {@code collar.*}/{@code text.*} remain named
 * unsupported for their own slices.
 */
class CustomColorsSheepContractTest {

    @Test
    void sheepEntriesLandByDyeMetadata() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "sheep.white=E6E6E6\nsheep.red=FF8000\nsheep.black=191919\n"));
        assertEquals(Map.of(0, 0xE6E6E6, 14, 0xFF8000, 15, 0x191919),
                colors.sheepColors());
        assertEquals(List.of(), colors.unsupportedKeys());
        assertFalse(colors.isEmpty());
    }

    @Test
    void sheepOnlyPackIsNotEmpty() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "sheep.pink=FFC0CB\n"));
        assertEquals(Map.of(6, 0xFFC0CB), colors.sheepColors());
        assertFalse(colors.isEmpty());
    }

    @Test
    void eraAliasesAndCanonicalSpellingFollowDyeRulings() {
        CustomColors aliasFirst = CustomColors.parse(McPatcherProperties.parse(
                "sheep.silver=101112\nsheep.lightBlue=131415\n"));
        assertEquals(Map.of(8, 0x101112, 3, 0x131415), aliasFirst.sheepColors());
        assertEquals(List.of(), aliasFirst.unsupportedKeys());

        CustomColors canonicalFirst = CustomColors.parse(McPatcherProperties.parse(
                "sheep.light_gray=444444\nsheep.silver=555555\n"
                        + "SHEEP.LIGHT_GRAY=666666\n"));
        assertEquals(Map.of(8, 0x444444), canonicalFirst.sheepColors());

        CustomColors aliasThenCanonical = CustomColors.parse(
                McPatcherProperties.parse(
                        "sheep.silver=555555\nsheep.light_gray=444444\n"));
        assertEquals(Map.of(8, 0x444444), aliasThenCanonical.sheepColors());
    }

    @Test
    void sheepAndDyeAreSeparateTables() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "dye.red=111111\nsheep.red=222222\n"));
        assertEquals(Map.of(14, 0x111111), colors.dyeColors());
        assertEquals(Map.of(14, 0x222222), colors.sheepColors());
        assertEquals(List.of(), colors.unsupportedKeys());
    }

    @Test
    void unknownGarbledCollarAndTextStayUnsupported() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "sheep.podzol=112233\nsheep.red=garbled\nsheep.=445566\n"
                        + "collar.red=778899\ntext.sign=AABBCC\n"));
        assertEquals(Map.of(), colors.sheepColors());
        assertEquals(List.of("sheep.podzol", "sheep.red", "sheep.",
                "collar.red", "text.sign"), colors.unsupportedKeys());
        assertTrue(colors.isEmpty());
    }
}

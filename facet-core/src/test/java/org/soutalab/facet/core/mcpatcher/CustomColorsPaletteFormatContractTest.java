package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Custom Colors {@code palette.format} (round 23 F53): the era
 * {@code vanilla} value names the climate sampling Facet already
 * performs, so it is honoured and leaves the unsupported-key warn
 * list; {@code grid} needs biome-id/height inputs the resolve seat
 * does not carry, so it stays recorded unsupported (support
 * follow-up queued) with the declared format still exposed; garbled
 * values stay unsupported instead of silently widening to vanilla.
 */
class CustomColorsPaletteFormatContractTest {

    @Test
    void vanillaIsHonouredAndSilent() {
        CustomColors colors = CustomColors.parse(
                McPatcherProperties.parse("palette.format=vanilla\ngrass=112233\n"));
        assertEquals("vanilla", colors.paletteFormat());
        assertEquals(List.of(), colors.unsupportedKeys());
    }

    @Test
    void vanillaSpellingIsTrimmedAndCaseInsensitive() {
        CustomColors colors = CustomColors.parse(
                McPatcherProperties.parse("palette.format= Vanilla \n"));
        assertEquals("vanilla", colors.paletteFormat());
        assertEquals(List.of(), colors.unsupportedKeys());
        assertTrue(colors.isEmpty(), "format alone declares no colour");
    }

    @Test
    void gridStaysUnsupportedButIsRecorded() {
        CustomColors colors = CustomColors.parse(
                McPatcherProperties.parse("palette.format=grid\ngrass=112233\n"));
        assertEquals("grid", colors.paletteFormat());
        assertEquals(List.of("palette.format"), colors.unsupportedKeys());
    }

    @Test
    void garbledFormatStaysUnsupported() {
        CustomColors colors = CustomColors.parse(
                McPatcherProperties.parse("palette.format=diagonal\n"));
        assertNull(colors.paletteFormat());
        assertEquals(List.of("palette.format"), colors.unsupportedKeys());
    }

    @Test
    void absentFormatIsNullAndSilent() {
        CustomColors colors = CustomColors.parse(
                McPatcherProperties.parse("grass=112233\n"));
        assertNull(colors.paletteFormat());
        assertEquals(List.of(), colors.unsupportedKeys());
    }
}

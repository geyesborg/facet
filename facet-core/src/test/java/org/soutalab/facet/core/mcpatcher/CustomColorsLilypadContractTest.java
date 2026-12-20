package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Custom Colors {@code lilypad=} (round 23 F39, follow-up named in
 * #2151): the real OptiFine fixed lily-pad colour parses, counts as
 * honoured content (so it leaves the unsupported-key warn list), and a
 * garbled value stays reported instead of silently widening. The
 * block-colour consumer seat is {@code McPatcherRuntime.customColor};
 * no palette/biome forms are invented for this key.
 */
class CustomColorsLilypadContractTest {

    @Test
    void lilypadParsesAndIsHonoured() {
        CustomColors colors = CustomColors.parse(
                McPatcherProperties.parse("lilypad=445566\n"));
        assertEquals(0x445566, colors.lilypad());
        assertFalse(colors.isEmpty(), "lilypad alone is Custom Colors content");
        assertEquals(List.of(), colors.unsupportedKeys());
    }

    @Test
    void hashPrefixedLilypadParses() {
        CustomColors colors = CustomColors.parse(
                McPatcherProperties.parse("lilypad=#A1B2C3\n"));
        assertEquals(0xA1B2C3, colors.lilypad());
        assertEquals(List.of(), colors.unsupportedKeys());
    }

    @Test
    void garbledLilypadStaysUnsupported() {
        CustomColors colors = CustomColors.parse(
                McPatcherProperties.parse("lilypad=not-a-colour\n"));
        assertNull(colors.lilypad());
        assertTrue(colors.isEmpty());
        assertEquals(List.of("lilypad"), colors.unsupportedKeys());
    }

    @Test
    void absentLilypadIsNullAndSilent() {
        CustomColors colors = CustomColors.parse(
                McPatcherProperties.parse("grass=112233\n"));
        assertNull(colors.lilypad());
        assertEquals(List.of(), colors.unsupportedKeys());
    }
}

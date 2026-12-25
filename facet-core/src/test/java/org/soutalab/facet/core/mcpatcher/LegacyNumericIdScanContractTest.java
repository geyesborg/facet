package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@code LegacyNumericIdResolver.numericId(String)} runs for every
 * token {@code resolve} checks, named tokens included. It used to
 * trim a copy, lower-case a second copy and strip the
 * {@code minecraft:} prefix into a third before reading the digits.
 * It now scans the token in place on bounds, as
 * {@code isNumericForm} already did, so a named token allocates
 * nothing on its way to reading as no id. The rulings are the old
 * reading's exactly: ASCII trim, ASCII-case prefix (the Kelvin sign
 * still differs), ASCII digits only, and an id past {@code int}
 * range reads as no id.
 */
class LegacyNumericIdScanContractTest {

    @Test
    void bareAndPrefixedIdsReadAsBefore() {
        assertEquals(20, LegacyNumericIdResolver.numericId("20"));
        assertEquals(311, LegacyNumericIdResolver.numericId("minecraft:311"));
        assertEquals(20, LegacyNumericIdResolver.numericId("MINECRAFT:20"));
        assertEquals(20, LegacyNumericIdResolver.numericId("MineCraft:20"));
        assertEquals(20, LegacyNumericIdResolver.numericId("  minecraft:20\t"));
        assertEquals(20, LegacyNumericIdResolver.numericId("\u000B20\f"));
        assertEquals(20, LegacyNumericIdResolver.numericId("00020"));
        assertEquals(0, LegacyNumericIdResolver.numericId("0"));
        assertEquals(Integer.MAX_VALUE,
                LegacyNumericIdResolver.numericId("2147483647"));
    }

    @Test
    void nonIdsStillReadAsNoId() {
        assertNull(LegacyNumericIdResolver.numericId(""));
        assertNull(LegacyNumericIdResolver.numericId("   "));
        assertNull(LegacyNumericIdResolver.numericId("stone"));
        assertNull(LegacyNumericIdResolver.numericId("minecraft:stone"));
        assertNull(LegacyNumericIdResolver.numericId("minecraft:"));
        assertNull(LegacyNumericIdResolver.numericId("modid:20"));
        // The Kelvin sign folds to k under String.toLowerCase; here
        // it stays a differing namespace.
        assertNull(LegacyNumericIdResolver.numericId("minecraf\u212a:20"));
        assertNull(LegacyNumericIdResolver.numericId("20:5"));
        assertNull(LegacyNumericIdResolver.numericId("+20"));
        assertNull(LegacyNumericIdResolver.numericId("-20"));
        assertNull(LegacyNumericIdResolver.numericId("2147483648"));
        assertNull(LegacyNumericIdResolver.numericId("99999999999999999999"));
        // Non-ASCII digits are not era digits.
        assertNull(LegacyNumericIdResolver.numericId("\u0662\u0660"));
        // Control padding is not properties whitespace.
        assertNull(LegacyNumericIdResolver.numericId("\u000120"));
        assertNull(LegacyNumericIdResolver.numericId("20\u0001"));
    }

    @Test
    void numericFormRulingsUnchanged() {
        assertTrue(LegacyNumericIdResolver.isNumericForm("20:5"));
        assertTrue(LegacyNumericIdResolver.isNumericForm("minecraft:20:5:6"));
        assertTrue(LegacyNumericIdResolver.isNumericForm("-20"));
        assertTrue(LegacyNumericIdResolver.isNumericForm("2147483648"));
        assertFalse(LegacyNumericIdResolver.isNumericForm("20"));
        assertFalse(LegacyNumericIdResolver.isNumericForm("minecraft:20"));
        assertFalse(LegacyNumericIdResolver.isNumericForm("stone"));
        assertFalse(LegacyNumericIdResolver.isNumericForm("minecraf\u212a:20"));
    }

    @Test
    void resolvePassesNamedTokensThroughAndResolvesNumericOnes() {
        String named = new String("minecraft:stone");
        LegacyNumericIdResolver registry = new LegacyNumericIdResolver() {
            @Override public String blockName(int id) {
                return id == 20 ? "minecraft:glass" : null;
            }
            @Override public String itemName(int id) { return null; }
        };
        var result = LegacyNumericIdResolver.resolve(
                List.of(named, "MINECRAFT:20"), false, registry);
        assertNull(result.refusedToken());
        assertSame(named, result.tokens().get(0));
        assertEquals("minecraft:glass", result.tokens().get(1));
    }
}

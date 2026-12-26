package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link DimensionId} lookup tries the exact spelling before the locale
 * lower-case: every table key is already lower-case, so an exact hit is
 * the entry the folded lookup would return, and only a miss pays for the
 * fold. Resolution must stay identical for exact, mixed-case, and
 * Unicode-fold spellings, and custom names still pass through untouched.
 */
class DimensionIdExactLookupContractTest {

    private static final Map<String, DimensionId> SPELLINGS = Map.ofEntries(
            Map.entry("minecraft:overworld", DimensionId.OVERWORLD),
            Map.entry("overworld", DimensionId.OVERWORLD),
            Map.entry("minecraft:the_nether", DimensionId.NETHER),
            Map.entry("nether", DimensionId.NETHER),
            Map.entry("the_nether", DimensionId.NETHER),
            Map.entry("minecraft:nether", DimensionId.NETHER),
            Map.entry("minecraft:the_end", DimensionId.END),
            Map.entry("the end", DimensionId.END),
            Map.entry("the_end", DimensionId.END),
            Map.entry("end", DimensionId.END),
            Map.entry("minecraft:end", DimensionId.END));

    @Test
    void exactSpellingsResolve() {
        SPELLINGS.forEach((spelling, dimension) ->
                assertEquals(Optional.of(dimension), DimensionId.fromName(spelling), spelling));
    }

    @Test
    void mixedCaseSpellingsStillFold() {
        SPELLINGS.forEach((spelling, dimension) -> {
            assertEquals(Optional.of(dimension),
                    DimensionId.fromName(spelling.toUpperCase(Locale.ROOT)), spelling);
            assertEquals(Optional.of(dimension),
                    DimensionId.fromName(Character.toUpperCase(spelling.charAt(0))
                            + spelling.substring(1)), spelling);
        });
        assertEquals("minecraft:the_end", DimensionId.canonicalize("The End"));
        assertEquals("minecraft:the_nether", DimensionId.canonicalize("MINECRAFT:THE_NETHER"));
    }

    @Test
    void kelvinSignSpellingStaysCustom() {
        // No accepted spelling contains k, so the locale lower-case
        // folding U+212A to k never landed on a key; the exact-first
        // path must keep that spelling custom, not resolve it.
        assertEquals(Optional.empty(), DimensionId.fromName("minecraf\u212A:overworld"));
        assertEquals("minecraf\u212A:overworld",
                DimensionId.canonicalize("minecraf\u212A:overworld"));
    }

    @Test
    void customNamesPassThroughUntouched() {
        for (String custom : new String[] {"legend", "the_nether_realm", "Twilight_Forest",
                "minecraft:overworld2", " overworld", "overworld ", "", "0", "-1"}) {
            assertEquals(Optional.empty(), DimensionId.fromName(custom), custom);
            assertEquals(custom, DimensionId.canonicalize(custom), custom);
        }
        assertEquals("legacy:dimension_7", DimensionId.canonicalize(null, 7));
        assertEquals("minecraft:the_nether", DimensionId.canonicalize(null, -1));
    }

    @Test
    void nullNameStillRefused() {
        assertThrows(NullPointerException.class, () -> DimensionId.fromName(null));
        assertThrows(NullPointerException.class, () -> DimensionId.canonicalize(null));
    }
}

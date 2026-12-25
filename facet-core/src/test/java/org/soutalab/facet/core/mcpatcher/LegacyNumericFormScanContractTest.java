package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@code isNumericForm} scans the token in place on bounds instead of
 * lower-casing a copy, trimming a second copy and splitting it into a
 * segment array. The rulings are the split reading's exactly: the
 * same ASCII trim, the same ASCII-case {@code minecraft:} prefix (a
 * Kelvin-sign spelling still differs), each colon segment an optional
 * sign over one or more ASCII digits, and a lone segment still
 * deferring to {@code numericId}. Folded-metadata, signed and
 * overflow forms refuse by name; named, empty-segment, sign-only,
 * control-padded and non-ASCII-digit forms pass through as named
 * tokens; canonical ids still resolve.
 */
class LegacyNumericFormScanContractTest {

    private static final LegacyNumericIdResolver RESOLVER = new LegacyNumericIdResolver() {
        @Override public String blockName(int id) { return "minecraft:block" + id; }
        @Override public String itemName(int id) { return "minecraft:item" + id; }
    };

    private static LegacyNumericIdResolver.Resolution resolve(String token) {
        return LegacyNumericIdResolver.resolve(List.of(token), false, RESOLVER);
    }

    @Test
    void foldedSignedAndOverflowFormsRefuseByName() {
        assertEquals("20:5", resolve("20:5").refusedToken());
        assertEquals("20:5:6", resolve("20:5:6").refusedToken());
        assertEquals("minecraft:20:5", resolve("minecraft:20:5").refusedToken());
        assertEquals("MINECRAFT:20:5", resolve("MINECRAFT:20:5").refusedToken());
        assertEquals(" 20:5\t", resolve(" 20:5\t").refusedToken());
        assertEquals("20:+5:-6", resolve("20:+5:-6").refusedToken());
        assertEquals("020:05", resolve("020:05").refusedToken());
        assertEquals("+20", resolve("+20").refusedToken());
        assertEquals("-20", resolve("-20").refusedToken());
        assertEquals("minecraft:+20", resolve("minecraft:+20").refusedToken());
        assertEquals("2147483648", resolve("2147483648").refusedToken());
        assertEquals(List.of(), resolve("20:5").tokens());
    }

    @Test
    void namedAndMalformedFormsPassThrough() {
        assertEquals(List.of("20:foo"), resolve("20:foo").tokens());
        assertEquals(List.of("20:"), resolve("20:").tokens());
        assertEquals(List.of(":20"), resolve(":20").tokens());
        assertEquals(List.of("20::5"), resolve("20::5").tokens());
        assertEquals(List.of("20:+"), resolve("20:+").tokens());
        assertEquals(List.of("20:-"), resolve("20:-").tokens());
        assertEquals(List.of("modid:20"), resolve("modid:20").tokens());
        assertEquals(List.of("minecraf\u212A:20:5"), resolve("minecraf\u212A:20:5").tokens());
        assertEquals(List.of("minecraft:glass"), resolve("minecraft:glass").tokens());
        assertEquals(List.of("minecraft:"), resolve("minecraft:").tokens());
        assertEquals(List.of("glass"), resolve("glass").tokens());
        assertEquals(List.of(""), resolve("").tokens());
        assertEquals(List.of("  "), resolve("  ").tokens());
        assertEquals(List.of("+"), resolve("+").tokens());
        assertEquals(List.of(":"), resolve(":").tokens());
        assertEquals(List.of("\u001C20:5"), resolve("\u001C20:5").tokens());
        assertEquals(List.of("20:5\u001C"), resolve("20:5\u001C").tokens());
        assertEquals(List.of("\u200320:5"), resolve("\u200320:5").tokens());
        assertEquals(List.of("\u0662\u0660:\u0665"), resolve("\u0662\u0660:\u0665").tokens());
        assertEquals(List.of("20 :5"), resolve("20 :5").tokens());
        assertEquals(List.of("20: 5"), resolve("20: 5").tokens());
        assertNull(resolve("20:foo").refusedToken());
    }

    @Test
    void canonicalIdsStillResolve() {
        assertEquals(List.of("minecraft:block20"), resolve("20").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("020").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("minecraft:20").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("MINECRAFT:20").tokens());
        assertEquals(List.of("minecraft:block20"), resolve(" 20 ").tokens());
    }
}

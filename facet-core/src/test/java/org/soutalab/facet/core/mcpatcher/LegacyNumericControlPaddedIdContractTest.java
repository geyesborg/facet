package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A control-padded legacy numeric id used to resolve as canonical:
 * {@code numericId} and {@code isNumericForm} trimmed tokens with
 * {@code String.trim}, which removes every control at or below
 * space, so a pad surviving the properties/token layers (a
 * properties unicode escape decodes to it, e.g.
 * {@code matchBlocks=<FS>20}) landed as the registry name even
 * though properties whitespace is ASCII, and a control-padded
 * signed/metadata form refused by name as if canonical. An
 * em-space pad already passed through as a named token. Trim ASCII
 * whitespace (space/tab/CR/LF/VT/FF) only; canonical, ASCII-padded,
 * leading-zero, named, signed, metadata and overflow forms are
 * unchanged.
 */
class LegacyNumericControlPaddedIdContractTest {

    private static final LegacyNumericIdResolver RESOLVER = new LegacyNumericIdResolver() {
        @Override public String blockName(int id) { return "minecraft:block" + id; }
        @Override public String itemName(int id) { return "minecraft:item" + id; }
    };

    private static LegacyNumericIdResolver.Resolution resolve(String token) {
        return LegacyNumericIdResolver.resolve(List.of(token), false, RESOLVER);
    }

    @Test
    void controlPaddedIdsPassThroughAsNamedTokens() {
        assertEquals(List.of("\u001c20"), resolve("\u001c20").tokens());
        assertEquals(List.of("20\u001d"), resolve("20\u001d").tokens());
        assertEquals(List.of("minecraft:20\u001d"), resolve("minecraft:20\u001d").tokens());
        assertEquals(List.of("\u000120"), resolve("\u000120").tokens());
        assertNull(resolve("\u001c20").refusedToken());
        assertNull(resolve("20\u001d").refusedToken());
    }

    @Test
    void controlPaddedSignedAndMetadataFormsAreNotCanonical() {
        assertEquals(List.of("\u001c-20"), resolve("\u001c-20").tokens());
        assertEquals(List.of("\u001c20:5"), resolve("\u001c20:5").tokens());
        assertEquals(List.of("2147483648\u001d"), resolve("2147483648\u001d").tokens());
        assertNull(resolve("\u001c20:5").refusedToken());
    }

    @Test
    void validNeighbourFormsAreUnchanged() {
        assertEquals(List.of("minecraft:block20"), resolve("20").tokens());
        assertEquals(List.of("minecraft:block20"), resolve(" 20 ").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("\t20\t").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("\u000B20\f").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("020").tokens());
        assertEquals(List.of("minecraft:block20"), resolve("minecraft:20").tokens());
        assertEquals(List.of("glass"), resolve("glass").tokens());
        assertEquals(List.of("\u200320"), resolve("\u200320").tokens());

        assertEquals("-20", resolve("-20").refusedToken());
        assertEquals("+20", resolve("+20").refusedToken());
        assertEquals("20:5", resolve("20:5").refusedToken());
        assertEquals("2147483648", resolve("2147483648").refusedToken());
    }
}

package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SkyLayer.ParseResult retained whatever warnings list a direct caller
 * passed: mutating the producer's list after construction moved the
 * held result, and warnings() handed that same mutable list back out.
 * parse() froze its own list through valid()/rejected(), but the public
 * record did not - unlike the sibling SkyPackScanner.Result and
 * MobPackScanner.Result. The compact constructor now freezes the
 * warnings, keeping the parser's order.
 */
class SkyLayerParseResultFrozenTableContractTest {

    @Test
    void producerMutationDoesNotMoveHeldResult() {
        List<String> warnings = new ArrayList<>(List.of("first", "second"));
        SkyLayer.ParseResult result =
                new SkyLayer.ParseResult(null, "rejected", warnings);

        warnings.clear();
        warnings.add("late");

        assertFalse(result.isValid());
        assertEquals("rejected", result.rejectionReason());
        assertEquals(List.of("first", "second"), result.warnings());
    }

    @Test
    void accessorHandsOutFrozenWarnings() {
        SkyLayer.ParseResult result = new SkyLayer.ParseResult(
                null, "rejected", new ArrayList<>(List.of("only")));

        assertThrows(UnsupportedOperationException.class,
                () -> result.warnings().add("late"));
        assertThrows(UnsupportedOperationException.class,
                () -> result.warnings().set(0, "rewritten"));
        assertThrows(UnsupportedOperationException.class,
                () -> result.warnings().remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> result.warnings().clear());
        assertEquals(List.of("only"), result.warnings());
    }

    @Test
    void nullWarningsRefusedAtConstruction() {
        assertThrows(NullPointerException.class,
                () -> new SkyLayer.ParseResult(null, "rejected", null));
        List<String> withNull = new ArrayList<>();
        withNull.add(null);
        assertThrows(NullPointerException.class,
                () -> new SkyLayer.ParseResult(null, "rejected", withNull));
    }

    @Test
    void parseWarningsKeepContentOrderAndFreeze() {
        SkyLayer.ParseResult result = SkyLayer.parse(
                McPatcherProperties.parse(
                        "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n"
                                + "bogusKey=1\n"),
                "assets/minecraft/optifine/sky/world0/sky1.properties",
                SkyLayer.Profile.OPTIFINE_G5);

        assertTrue(result.isValid());
        assertEquals(List.of("unknown key 'bogusKey' ignored"), result.warnings());
        assertThrows(UnsupportedOperationException.class,
                () -> result.warnings().add("late"));
    }
}

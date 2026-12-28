package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@code faces=} names are recognised in any ASCII case, in place:
 * the refusal check and the resolver's per-rule face match compare
 * the token as written instead of paying a {@code toLowerCase} copy
 * per token (per rule evaluation, for the resolver). Rulings are the
 * lower-cased switch's, not narrowed: no face name contains k, so a
 * Kelvin-sign spelling never landed as one; dotted capital I folds
 * to i plus a combining dot, never the plain i in {@code sides};
 * fullwidth and long-s spellings stay unrecognised. The resolver's
 * generic name equality keeps the original lower-casing for a
 * non-ASCII token, so those folds still land there.
 */
class CtmFaceNameScanContractTest {

    private static CtmRule ruleWithFaces(String... faces) {
        return new CtmRule(CtmRule.Method.FIXED, List.of(0), CtmRule.Connect.BLOCK,
                List.of(), List.of(), List.of(), List.of(faces), List.of(),
                Integer.MIN_VALUE, Integer.MAX_VALUE, null, "face-scan",
                false, 1, false, 0, List.of(), 0);
    }

    private static String refusal(String faces) {
        return CtmRule.facesBiomesRefusal(
                McPatcherProperties.parse("faces=" + faces + "\n"));
    }

    @Test
    void everyFaceNameInAnyAsciiCaseIsAccepted() {
        for (String good : new String[] {
                "all", "ALL", "Sides", "top", "TOP", "Bottom", "up", "UP",
                "down", "Down", "north", "NORTH", "South", "east", "EAST",
                "west", "WeSt", "north south", "TOP bottom"}) {
            assertNull(refusal(good), good);
        }
    }

    @Test
    void garbledAndLookalikeFaceNamesStillRefuse() {
        for (String bad : new String[] {
                "side", "tops", "northh", "nort", "up2", "alll", "banana",
                "\u017fides", "s\u0130des", "\uff53ides", "n\u00f6rth",
                "\u212a", "north \u017fouth"}) {
            String refusal = refusal(bad);
            assertNotNull(refusal, bad);
            assertTrue(refusal.contains("faces="), bad);
        }
        assertNotNull(refusal(""));
    }

    @Test
    void resolverMatchesFaceNamesInPlace() {
        assertTrue(CtmResolver.faceMatches(ruleWithFaces("ALL"), "north"));
        assertTrue(CtmResolver.faceMatches(ruleWithFaces("Top"), "up"));
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("top"), "down"));
        assertTrue(CtmResolver.faceMatches(ruleWithFaces("BOTTOM"), "down"));
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("bottom"), "up"));
        for (String side : new String[] {"north", "south", "east", "west"}) {
            assertTrue(CtmResolver.faceMatches(ruleWithFaces("SiDeS"), side), side);
        }
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("sides"), "up"));
        assertTrue(CtmResolver.faceMatches(ruleWithFaces("NORTH"), "north"));
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("north"), "south"));
        // The token folds; the queried face name does not, exactly as
        // the lower-cased token compared against it ruled.
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("north"), "NORTH"));
        assertTrue(CtmResolver.faceMatches(ruleWithFaces(), "north"));
        assertTrue(CtmResolver.faceMatches(ruleWithFaces("north"), null));
    }

    @Test
    void resolverLookalikesKeepTheLowerCasedRuling() {
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("\u017fides"), "north"));
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("s\u0130des"), "north"));
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("\uff53ides"), "north"));
        // Generic equality keeps the original Unicode fold whole.
        assertTrue(CtmResolver.faceMatches(ruleWithFaces("\u212a"), "k"));
        assertTrue(CtmResolver.faceMatches(ruleWithFaces("\u0130"), "i\u0307"));
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("\u0130"), "i"));
    }

    @Test
    void sameLengthNearMissesStillMiss() {
        for (String bad : new String[] {"nortx", "sidex", "botton", "dowm", "wesx"}) {
            assertNotNull(refusal(bad), bad);
        }
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("west"), "east"));
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("sides"), "down"));
        assertTrue(CtmResolver.faceMatches(ruleWithFaces("west"), "west"));
    }

    @Test
    void foldableTokenAgainstItselfKeepsTheLowerCasedRuling() {
        // The token folds; the queried face name does not. An exact
        // shortcut ahead of the fold would flip every false below.
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("NORTH"), "NORTH"));
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("SIDES"), "SIDES"));
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("TOP"), "TOP"));
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("BOTTOM"), "BOTTOM"));
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("\u0130"), "\u0130"));
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("\u212a"), "\u212a"));
        assertFalse(CtmResolver.faceMatches(ruleWithFaces("\u00c9"), "\u00c9"));
        // The group name still matches any face, and a token whose
        // fold is itself still matches itself through the fold.
        assertTrue(CtmResolver.faceMatches(ruleWithFaces("ALL"), "ALL"));
        assertTrue(CtmResolver.faceMatches(ruleWithFaces("\u00e9"), "\u00e9"));
        assertTrue(CtmResolver.faceMatches(ruleWithFaces("north\u00e9"), "north\u00e9"));
    }

}

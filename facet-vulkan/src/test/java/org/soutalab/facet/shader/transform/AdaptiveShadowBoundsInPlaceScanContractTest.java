package org.soutalab.facet.shader.transform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 369 under #1822: {@code checksBounds} lower-cased the whole
 * PCF helper body (and the coordinate name) on every candidate helper
 * to look for four ASCII bounds markers, throwing both copies away.
 * The body is now scanned in place, ASCII case-insensitively; a body
 * or coordinate carrying a non-ASCII character keeps the old
 * lower-casing path whole, so a Unicode fold into a marker resolves
 * exactly as before and which helpers count as already guarded is
 * unchanged.
 */
class AdaptiveShadowBoundsInPlaceScanContractTest {

    /** The pre-change copying implementation, kept as the oracle. */
    private static boolean oracle(String body, String coordinate) {
        String lowerBody = body.toLowerCase(Locale.ROOT);
        String coord = coordinate.toLowerCase(Locale.ROOT);
        return lowerBody.contains("shadowbounds") || lowerBody.contains("issampleinshadowmap")
            || lowerBody.contains("abs(" + coord + ".x)")
            || (lowerBody.contains(coord + ".x>") && lowerBody.contains(coord + ".x<")
                && lowerBody.contains(coord + ".y>") && lowerBody.contains(coord + ".y<"));
    }

    @Test
    void pinnedGuardSpellingsKeepTheirRulings() {
        // Bounds helpers, any ASCII case.
        assertTrue(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ if (!shadowBounds(pos)) return 1.0; }", "shadowPos"));
        assertTrue(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ if (!IsSampleInShadowMap(POS)) return 1.0; }", "shadowPos"));
        // Centered X test, coordinate case folded both ways.
        assertTrue(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ if (ABS(ShadowPos.X) > 0.5) return 1.0; }", "shadowPos"));
        assertTrue(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ if (abs(shadowpos.x) > 0.5) return 1.0; }", "SHADOWPOS"));
        // Explicit comparisons on both axes; all four are required.
        assertTrue(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ if (p.x>0.0 && p.x<1.0 && p.y>0.0 && p.y<1.0) {} }", "p"));
        assertFalse(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ if (p.x>0.0 && p.x<1.0 && p.y>0.0) {} }", "p"));
        // No marker at all, and near misses stay unguarded.
        assertFalse(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ return texture2DShadow(shadowtex, shadowPos); }", "shadowPos"));
        assertFalse(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ if (abs(shadowPos.y) > 0.5) return 1.0; }", "shadowPos"));
        assertFalse(AdaptiveShadowBoundsTransformer.checksBounds("", "shadowPos"));
        // A Unicode fold into a marker still counts, via the old path:
        // the Kelvin sign in the body folds to the coordinate's k.
        assertTrue(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ if (abs(pos\u212a.x) > 0.5) return 1.0; }", "posk"));
    }

    @Test
    void generatedBodiesMatchTheCopyingOracle() {
        String[] fragments = {
            "", " ", "{", "}", "shadowBounds", "SHADOWBOUNDS", "shadowbound",
            "isSampleInShadowMap", "ISSAMPLEINSHADOWMAP", "abs(", "ABS(",
            "shadowPos", "SHADOWPOS", "shadowpos", ".x)", ".X)", ".x>", ".x<",
            ".y>", ".y<", ".z>", "pos", "p", "texture", "\u212a", "\u00e9",
            "shadowBounds\u212a", "abs (", "abs(shadowPos.x )",
            "A\u03a3", "a\u03c2", "a\u03c3", "abs(A\u03a3.x)",
        };
        String[] coordinates = {"shadowPos", "SHADOWPOS", "p", "", "pos\u212a", "A\u03a3"};
        int checked = 0;
        for (String coord : coordinates) {
            for (String a : fragments) {
                for (String b : fragments) {
                    for (String c : fragments) {
                        String body = a + b + c;
                        assertEquals(oracle(body, coord),
                            AdaptiveShadowBoundsTransformer.checksBounds(body, coord),
                            () -> "body=<" + body + "> coord=<" + coord + ">");
                        checked++;
                    }
                }
            }
        }
        assertTrue(checked > 100_000, "generated coverage shrank: " + checked);
    }

    @Test
    void authoredAndLongBodiesKeepTheirRulings() {
        assertTrue(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ if (!shadowBounds(shadowPos)) return 1.0; }", "shadowPos"));
        assertTrue(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ if (!SHADOWBOUNDS(shadowPos)) return 1.0; }", "shadowPos"));
        assertTrue(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ if (shadowbounds) return 1.0; }", "shadowPos"));
        // Contextual folding: a coordinate ending in capital sigma
        // folds to final sigma alone but non-final sigma inside the
        // body before ".x", so the exact authored spelling in the
        // body is NOT a folded hit and the helper stays unguarded.
        // The exact coordinate scan must not return true ahead of
        // the folded search for a non-ASCII coordinate.
        assertFalse(AdaptiveShadowBoundsTransformer.checksBounds(
            "abs(A\u03a3.x)", "A\u03a3"));
        assertFalse(AdaptiveShadowBoundsTransformer.checksBounds(
            "A\u03a3.x>A\u03a3.x<A\u03a3.y>A\u03a3.y<", "A\u03a3"));
        // The folded spelling does count: the body already carrying
        // the final-sigma form the coordinate folds to.
        assertTrue(AdaptiveShadowBoundsTransformer.checksBounds(
            "abs(a\u03c2.x)", "A\u03a3"));
        // An ASCII coordinate in a non-ASCII body still hits exactly,
        // and an ASCII helper name beside non-ASCII text still counts.
        assertTrue(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ \u03a3 abs(pos.x) }", "pos"));
        assertTrue(AdaptiveShadowBoundsTransformer.checksBounds(
            "{ \u03a3 shadowBounds(pos) }", "pos"));
        String longUnguarded = "{ return texture2DShadow(shadowtex, shadowPos); } ".repeat(6);
        assertTrue(longUnguarded.length() > 192);
        assertFalse(AdaptiveShadowBoundsTransformer.checksBounds(
            longUnguarded, "shadowPos"));
        assertTrue(AdaptiveShadowBoundsTransformer.checksBounds(
            longUnguarded + "shadowBounds(shadowPos);", "shadowPos"));
    }

}

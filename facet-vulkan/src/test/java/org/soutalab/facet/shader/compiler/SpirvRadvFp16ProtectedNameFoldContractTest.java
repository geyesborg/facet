package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The RADV FP16 pass protects depth/shadow sampler names from lowering.
 * The check folds only ASCII A-Z in place instead of lower-casing a copy
 * of every binding and OpName; the needles contain neither 'i' nor 'k',
 * so no non-ASCII character can fold into a match the old
 * toLowerCase(Locale.ROOT) test would have found. Unicode lookalikes
 * (long s, fullwidth letters, Kelvin sign, dotted capital I) therefore
 * stay unprotected, exactly as before.
 */
class SpirvRadvFp16ProtectedNameFoldContractTest {

    private static boolean protectedName(String name) throws Exception {
        Method method = SpirvRadvFp16Pass.class
                .getDeclaredMethod("isProtectedDepthOrShadowName", String.class);
        method.setAccessible(true);
        return (Boolean) method.invoke(null, name);
    }

    /** The pre-change implementation, kept as the oracle. */
    private static boolean oracle(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.startsWith("depthtex")
                || lower.startsWith("gdepthtex")
                || lower.startsWith("shadowtex")
                || lower.equals("shadow")
                || lower.equals("watershadow")
                || lower.contains("depthtex")
                || lower.contains("shadowtex");
    }

    @Test
    void protectedNamesMatchInAnyAsciiCase() throws Exception {
        for (String name : new String[] {
                "depthtex", "depthtex0", "DEPTHTEX1", "gdepthtex", "GDepthTex",
                "shadowtex", "shadowtex0", "SHADOWTEX", "myShadowTexSampler",
                "xdepthtex", "shadow", "SHADOW", "Shadow", "watershadow",
                "WaterShadow", "WATERSHADOW"}) {
            assertTrue(protectedName(name), name);
        }
    }

    @Test
    void otherNamesAndUnicodeLookalikesStayUnprotected() throws Exception {
        assertFalse(protectedName(null));
        for (String name : new String[] {
                "", "depth", "depthte", "shadowte", "shadows", "shadow1",
                "watershadows", "water_shadow", "gtexture", "colortex0",
                "ſhadow", "ſhadowtex", "ｓhadowtex", "shadowte\u212A",
                "depthte\u212A", "\u0130shadow", "shadow\u0130",
                " depthtex", "depthtex ", " shadow", "\u001Cshadow"}) {
            // " depthtex" / "depthtex " contain the needle, so the oracle
            // protects them; they are checked against it below instead.
            assertEquals(oracle(name), protectedName(name), name);
        }
        assertFalse(protectedName("ſhadowtex"));
        assertFalse(protectedName("ｓhadowtex"));
        assertFalse(protectedName("shadows"));
    }

    @Test
    void matchesLowercaseOracleAcrossMutations() throws Exception {
        String[] needles = {"depthtex", "gdepthtex", "shadowtex", "shadow", "watershadow"};
        String[] affixes = {"", "x", "0", "_", "my", "Sampler", " ", "\u001C", "ſ", "\u212A"};
        for (String needle : needles) {
            for (String prefix : affixes) {
                for (String suffix : affixes) {
                    for (String variant : new String[] {
                            needle, needle.toUpperCase(Locale.ROOT),
                            Character.toUpperCase(needle.charAt(0)) + needle.substring(1)}) {
                        String name = prefix + variant + suffix;
                        assertEquals(oracle(name), protectedName(name), name);
                    }
                }
            }
            // One-character substitutions at every position.
            for (int i = 0; i < needle.length(); i++) {
                for (char replacement : new char[] {'x', 'ſ', '\u212A', '\u0130', 'Ａ'}) {
                    String name = needle.substring(0, i) + replacement + needle.substring(i + 1);
                    assertEquals(oracle(name), protectedName(name), name);
                }
            }
        }
    }
}

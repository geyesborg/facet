package org.soutalab.facet.shader.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

/**
 * The stage-union fragment-output remap finds its declarations with one
 * {@code indexOf("layout")} candidate pass instead of a whole-fragment
 * regex scan plus a synchronized {@code StringBuffer} copy of the entire
 * fragment on every stage compile. The candidate parse rules exactly as
 * the pattern it replaced
 * ({@code layout\s*\(\s*location\s*=\s*TOKEN\s*\)\s*out\s+TYPE\s+NAME\s*;}):
 * regex whitespace only (a non-breaking-space gap never matches), ASCII
 * word runs for type and name, hex/octal/{@code u} location spellings, a
 * refused candidate advancing by one so a declaration inside it is still
 * found. A fragment nothing rewrites in comes back as the same instance;
 * the discard-slot claim and both loud failures keep their match order.
 */
class FragOutputRemapCandidateScanContractTest {

    private static String remap(String fragment, int[] remap, int unionSize) throws Exception {
        Method method = FacetPackCompiler.class.getDeclaredMethod(
                "remapFragOutputs", String.class, int[].class, int.class, String.class);
        method.setAccessible(true);
        try {
            return (String) method.invoke(null, fragment, remap, unionSize, "gbuffers_terrain");
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw e;
        }
    }

    @Test
    void declarationsRemapAndSurroundingTextIsKept() throws Exception {
        int[] remap = {2, 5};
        assertEquals("layout (location = 5) out vec4 packOutput;\nvoid main() {}\n",
                remap("layout (location = 1) out vec4 packOutput;\nvoid main() {}\n", remap, 6));
        // No whitespace is required around the punctuation, and the
        // rewritten declaration is respelled in the canonical form.
        assertEquals("layout (location = 2) out vec4 iris_FragData0;",
                remap("layout(location=0)out vec4 iris_FragData0;", remap, 6));
        // Tabs and newlines are regex whitespace in every gap.
        assertEquals("layout (location = 5) out vec4 packOutput;",
                remap("layout\t(\nlocation\t=\t1\n)\tout\nvec4\tpackOutput\t;", remap, 6));
        // Two declarations rewrite in one pass, in order.
        assertEquals("layout (location = 2) out vec4 a;\nlayout (location = 5) out vec4 b;\n",
                remap("layout (location = 0) out vec4 a;\nlayout (location = 1) out vec4 b;\n",
                        remap, 6));
    }

    @Test
    void untouchedFragmentsComeBackAsTheSameInstance() throws Exception {
        int[] remap = {2, 5};
        String noLayout = "void main() { gl_FragColor = vec4(1.0); }\n";
        assertSame(noLayout, remap(noLayout, remap, 6));
        // A layout block is not a fragment-output declaration.
        String block = "layout(std140) uniform U { mat4 m; };\n";
        assertSame(block, remap(block, remap, 6));
        // Invalid octal stays for the shader compiler, uncopied.
        String invalidOctal = "layout (location = 08) out vec4 packOutput;\n";
        assertSame(invalidOctal, remap(invalidOctal,
                new int[] {2, 3, 4, 5, 6, 7, 8, 9, 12}, 13));
        // A location/index mismatch stays untouched.
        String mismatch = "layout (location = 0) out vec4 iris_FragData1;\n";
        assertSame(mismatch, remap(mismatch, remap, 6));
    }

    @Test
    void nearMissSpellingsNeverMatch() throws Exception {
        int[] remap = {2, 5};
        String[] nearMisses = {
            // A non-breaking space is not regex whitespace.
            "layout\u00A0(location = 1) out vec4 packOutput;",
            "layout (location = 1)\u00A0out vec4 packOutput;",
            // 0x with no hex digit, and a doubled u suffix.
            "layout (location = 0x) out vec4 packOutput;",
            "layout (location = 1uu) out vec4 packOutput;",
            // Glued words: the whitespace runs are required.
            "layout (location = 1) outvec4 packOutput;",
            "layout (location = 1) out vec4packOutput;",
            // A non-ASCII name character ends the word run early, so
            // the ';' no longer follows.
            "layout (location = 1) out vec4 packOutputé;",
            // Missing semicolon.
            "layout (location = 1) out vec4 packOutput\n",
        };
        for (String fragment : nearMisses) {
            assertSame(fragment, remap(fragment, remap, 6), fragment);
        }
    }

    @Test
    void declarationInsideARefusedCandidateIsStillFound() throws Exception {
        // The first "layout" candidate fails on its location token; the
        // real declaration nested after it still rewrites.
        assertEquals("layout (location = x layout (location = 5) out vec4 packOutput;",
                remap("layout (location = x layout (location = 1) out vec4 packOutput;",
                        new int[] {2, 5}, 6));
    }

    @Test
    void discardSlotAndLoudFailuresKeepMatchOrder() throws Exception {
        // A transform write past the declared list takes the first free
        // union slot; the next one takes the next free slot.
        assertEquals("layout (location = 0) out vec4 iris_FragData2;\n"
                        + "layout (location = 1) out vec4 iris_FragData3;\n",
                remap("layout (location = 2) out vec4 iris_FragData2;\n"
                        + "layout (location = 3) out vec4 iris_FragData3;\n",
                        new int[] {2, 5}, 6));
        // No free slot left fails loudly.
        IllegalStateException discard = assertThrows(IllegalStateException.class,
                () -> remap("layout (location = 2) out vec4 iris_FragData2;\n",
                        new int[] {0, 1}, 2));
        assertTrue(discard.getMessage().contains("no free slot to discard it into"));
        // A pack's own named output past the declared list fails loudly.
        IllegalStateException named = assertThrows(IllegalStateException.class,
                () -> remap("layout (location = 7) out vec4 packOutput;\n",
                        new int[] {2, 5}, 6));
        assertTrue(named.getMessage().contains("no stage slot exists"));
    }
}

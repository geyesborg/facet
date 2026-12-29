package org.soutalab.facet.shader.shaderpack.include;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Set;

import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableList;

/**
 * Second-round perf audit, seat 273: {@code extensionSpellings} cloned
 * its char template once per spelling (eight clones for a three-letter
 * extension) and collected the spellings in a growing builder, and
 * {@code presentSpelling}'s probe loop cloned per spelling the same
 * way. Each mask forces the case of every extension letter, so one
 * char array re-forced per mask through the shared
 * {@code forceExtensionLetterCase} helper serves every spelling, and
 * the known spelling count fills one exact-size array. Spelling list,
 * preference order, identity and refusal rulings are unchanged.
 */
class ShaderPackSourceNamesSpellingReuseContractTest {

    @Test
    void oneArrayServesEveryMaskInTurn() {
        char[] spelling = "composite.FsH".toCharArray();
        int dot = "composite".length();
        // Preference-order masks for three letters: 0, 7, 1, 2, 3, 4, 5, 6.
        String[] expected = {
                "composite.fsh", "composite.FSH", "composite.Fsh", "composite.fSh",
                "composite.FSh", "composite.fsH", "composite.FsH", "composite.fSH",
        };
        int[] masks = {0, 7, 1, 2, 3, 4, 5, 6};
        for (int i = 0; i < masks.length; i++) {
            ShaderPackSourceNames.forceExtensionLetterCase(spelling, dot, masks[i]);
            assertEquals(expected[i], new String(spelling), "mask " + masks[i]);
        }
        // Re-forcing is exact from any previous mask, including back to 0.
        ShaderPackSourceNames.forceExtensionLetterCase(spelling, dot, 0);
        assertEquals("composite.fsh", new String(spelling));
    }

    @Test
    void stemDigitsAndNonAsciiAreNeverTouched() {
        char[] spelling = "COMPOSITE.f1ſK".toCharArray();
        int dot = "COMPOSITE".length();
        ShaderPackSourceNames.forceExtensionLetterCase(spelling, dot, 1);
        assertEquals("COMPOSITE.F1ſK", new String(spelling));
        ShaderPackSourceNames.forceExtensionLetterCase(spelling, dot, 0);
        assertEquals("COMPOSITE.f1ſK", new String(spelling));
    }

    @Test
    void spellingListAndOrderAreKept() {
        assertEquals(ImmutableList.of(
                        "composite.fsh", "composite.FSH", "composite.Fsh", "composite.fSh",
                        "composite.FSh", "composite.fsH", "composite.FsH", "composite.fSH"),
                ShaderPackSourceNames.extensionSpellings("composite.FsH"));
        assertEquals(ImmutableList.of("a.b", "a.B"),
                ShaderPackSourceNames.extensionSpellings("a.B"));
        assertEquals(16, ShaderPackSourceNames.extensionSpellings("x.aBcD").size());
        assertEquals(ImmutableList.of("shaders.properties", "shaders.PROPERTIES"),
                ShaderPackSourceNames.extensionSpellings("shaders.properties"));
        assertEquals(ImmutableList.of("shaders.PROPERTIES"),
                ShaderPackSourceNames.extensionSpellings("shaders.PROPERTIES"));
        assertEquals(ImmutableList.of("noext"),
                ShaderPackSourceNames.extensionSpellings("noext"));
        assertEquals(ImmutableList.of("x.123"),
                ShaderPackSourceNames.extensionSpellings("x.123"));
        assertEquals(ImmutableList.of("trailing."),
                ShaderPackSourceNames.extensionSpellings("trailing."));
        // The returned list stays immutable.
        assertThrows(UnsupportedOperationException.class,
                () -> ShaderPackSourceNames.extensionSpellings("composite.fsh")
                        .add("composite.FsH"));
    }

    @Test
    void presentSpellingKeepsPreferenceAndIdentity() {
        String candidate = "composite.fsh";
        assertSame(candidate, ShaderPackSourceNames.presentSpelling(
                Set.of("composite.FSH", candidate), candidate));
        assertEquals("composite.FSH", ShaderPackSourceNames.presentSpelling(
                Set.of("composite.FsH", "composite.FSH"), candidate));
        assertEquals("composite.fSH", ShaderPackSourceNames.presentSpelling(
                Set.of("composite.fSH"), candidate));
        assertEquals("composite.fsh", ShaderPackSourceNames.presentSpelling(
                Set.of("composite.fsh"), "composite.FSH"));
        assertNull(ShaderPackSourceNames.presentSpelling(
                Set.of("unrelated.fsh"), candidate));
        assertNull(ShaderPackSourceNames.presentSpelling(Set.of(), candidate));
    }
}

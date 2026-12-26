package org.soutalab.facet.shader.shaderpack.include;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableList;

/**
 * Perf seat 273 under #1822: {@code extensionSpellings} runs for every
 * candidate program name at pack load (enumeration and
 * {@code ProgramSet} read-back), and built a stem substring, an
 * extension substring, a dedup list with a linear {@code contains}
 * scan, and a {@code StringBuilder} per spelling. The dedup could
 * never fire: each mask forces the case of every extension letter, so
 * two masks differ at the first letter whose bit differs. One char
 * template of the candidate, cloned per spelling,
 * replaces all of it; the spelling list and its preference
 * order are unchanged.
 */
class ShaderPackSourceNamesSpellingTemplateContractTest {

    /** The pre-seat implementation, as the mirror oracle. */
    private static ImmutableList<String> oracle(String candidate) {
        int dot = candidate.lastIndexOf('.');
        if (dot < 0 || dot == candidate.length() - 1) {
            return ImmutableList.of(candidate);
        }
        String stem = candidate.substring(0, dot + 1);
        String extension = candidate.substring(dot + 1);
        int letters = 0;
        for (int i = 0; i < extension.length(); i++) {
            char c = extension.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                letters++;
            }
        }
        if (letters == 0) {
            return ImmutableList.of(candidate);
        }
        if (letters > 4) {
            String upper = stem + extension.toUpperCase(Locale.ROOT);
            return upper.equals(candidate) ? ImmutableList.of(candidate)
                    : ImmutableList.of(candidate, upper);
        }
        ImmutableList.Builder<String> spellings = ImmutableList.builder();
        List<String> seen = new ArrayList<>();
        int allUpper = (1 << letters) - 1;
        for (int pass = 0; pass <= allUpper; pass++) {
            int mask = pass == 0 ? 0 : pass == 1 ? allUpper : pass - 1;
            StringBuilder spelling = new StringBuilder(stem);
            int letter = 0;
            for (int i = 0; i < extension.length(); i++) {
                char c = extension.charAt(i);
                if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                    boolean upper = (mask & (1 << letter)) != 0;
                    spelling.append(upper ? Character.toUpperCase(c) : Character.toLowerCase(c));
                    letter++;
                } else {
                    spelling.append(c);
                }
            }
            String built = spelling.toString();
            if (!seen.contains(built)) {
                seen.add(built);
                spellings.add(built);
            }
        }
        return spellings.build();
    }

    @Test
    void spellingsMatchTheMirrorOracle() {
        String[] candidates = {
                "composite.fsh", "composite.FSH", "composite.Fsh", "final.Vsh",
                "shadow.csh", "gbuffers_terrain.vsh", "a.b", "a.B", "x.ab",
                "x.a1b", "x.1a2B", "x.abcd", "x.ABCD", "x.aBcD",
                "shaders.properties", "shaders.PROPERTIES", "x.abcde",
                "noext", "trailing.", ".fsh", "", ".", "x.123", "x.-_-",
                "dir.with.dots/composite.fsh", "ünïcode.fsh", "x.ésh",
                "x.fßh", "COMPOSITE.fsh", "composite.fsh ", " composite.fsh",
        };
        for (String candidate : candidates) {
            assertEquals(oracle(candidate),
                    ShaderPackSourceNames.extensionSpellings(candidate),
                    candidate);
        }
    }

    @Test
    void canonicalPreferenceOrderIsKept() {
        assertEquals(ImmutableList.of(
                        "composite.fsh", "composite.FSH", "composite.Fsh", "composite.fSh",
                        "composite.FSh", "composite.fsH", "composite.FsH", "composite.fSH"),
                ShaderPackSourceNames.extensionSpellings("composite.fsh"));
        // A mixed-case candidate still enumerates lowercase first.
        assertEquals("composite.fsh",
                ShaderPackSourceNames.extensionSpellings("composite.FsH").get(0));
        assertEquals(8, ShaderPackSourceNames.extensionSpellings("composite.FsH").size());
    }

    @Test
    void longAndLetterlessExtensionsKeepTheirSpellings() {
        assertEquals(ImmutableList.of("shaders.properties", "shaders.PROPERTIES"),
                ShaderPackSourceNames.extensionSpellings("shaders.properties"));
        assertEquals(ImmutableList.of("shaders.PROPERTIES"),
                ShaderPackSourceNames.extensionSpellings("shaders.PROPERTIES"));
        assertEquals(ImmutableList.of("noext"),
                ShaderPackSourceNames.extensionSpellings("noext"));
        assertEquals(ImmutableList.of("x.123"),
                ShaderPackSourceNames.extensionSpellings("x.123"));
    }
}

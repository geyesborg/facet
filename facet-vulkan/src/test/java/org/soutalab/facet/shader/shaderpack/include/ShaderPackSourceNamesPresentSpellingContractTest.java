package org.soutalab.facet.shader.shaderpack.include;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 527 under #1822: program-source enumeration built the whole
 * extension-spelling list for every candidate in every pack directory,
 * even when the canonical lowercase spelling was present and matched
 * the list's first entry. That hit is now one set probe; the shared
 * spelling list and its preference order still decide every other
 * case. Pack load only, below per-PR percentile resolution.
 */
class ShaderPackSourceNamesPresentSpellingContractTest {

    private static String oracle(Set<String> found, String candidate) {
        for (String spelling : ShaderPackSourceNames.extensionSpellings(candidate)) {
            if (found.contains(spelling)) {
                return spelling;
            }
        }
        return null;
    }

    @Test
    void canonicalHitReturnsCandidateItself() {
        String candidate = "composite.fsh";
        assertSame(candidate, ShaderPackSourceNames.presentSpelling(
                Set.of("composite.fsh", "composite.FSH", "final.vsh"), candidate));
        String noExtension = "Composite";
        assertSame(noExtension, ShaderPackSourceNames.presentSpelling(
                Set.of("Composite"), noExtension));
        String trailingDot = "composite.";
        assertSame(trailingDot, ShaderPackSourceNames.presentSpelling(
                Set.of("composite."), trailingDot));
    }

    @Test
    void spellingPreferenceUnchanged() {
        // Canonical beats all-uppercase beats mixed masks.
        assertEquals("composite.fsh", ShaderPackSourceNames.presentSpelling(
                Set.of("composite.FSH", "composite.fsh", "composite.Fsh"), "composite.fsh"));
        assertEquals("composite.FSH", ShaderPackSourceNames.presentSpelling(
                Set.of("composite.Fsh", "composite.FSH"), "composite.fsh"));
        assertEquals("composite.Fsh", ShaderPackSourceNames.presentSpelling(
                Set.of("composite.fSh", "composite.Fsh"), "composite.fsh"));
        // An uppercase-extension candidate still folds to lowercase first.
        assertEquals("composite.fsh", ShaderPackSourceNames.presentSpelling(
                Set.of("composite.FSH", "composite.fsh"), "composite.FSH"));
        assertEquals("composite.FSH", ShaderPackSourceNames.presentSpelling(
                Set.of("composite.FSH"), "composite.Fsh"));
        // Longer extensions keep the two-spelling ruling.
        assertEquals("notes.TXT", ShaderPackSourceNames.presentSpelling(
                Set.of("notes.TXT"), "notes.txt"));
        assertEquals("notes.txt", ShaderPackSourceNames.presentSpelling(
                Set.of("notes.TXT", "notes.txt"), "notes.TXT"));
        // Non-ASCII extension letters are not ASCII case spellings.
        assertEquals("composite.fſh", ShaderPackSourceNames.presentSpelling(
                Set.of("composite.fſh"), "composite.fſh"));
        assertNull(ShaderPackSourceNames.presentSpelling(
                Set.of("final.vsh"), "composite.fsh"));
        assertNull(ShaderPackSourceNames.presentSpelling(Set.of(), "composite.fsh"));
    }

    @Test
    void matchesSpellingListOracleOnSeededCorpus() {
        String[] stems = {"composite", "final", "shadow", "Composite", "", "a.b", "notes"};
        String[] extensions = {"fsh", "FSH", "Fsh", "vsh", "csh", "txt", "properties",
                "PROPERTIES", "", "fſh", "Ksh", "123", "f1h"};
        Random random = new Random(527L);
        for (int i = 0; i < 20_000; i++) {
            String candidate = stems[random.nextInt(stems.length)]
                    + (random.nextBoolean() ? "." : "")
                    + extensions[random.nextInt(extensions.length)];
            Set<String> found = new HashSet<>();
            for (String spelling : ShaderPackSourceNames.extensionSpellings(candidate)) {
                if (random.nextBoolean()) {
                    found.add(spelling);
                }
            }
            if (random.nextBoolean()) {
                found.add(candidate);
            }
            if (random.nextBoolean()) {
                found.add("unrelated.fsh");
            }
            assertEquals(oracle(found, candidate),
                    ShaderPackSourceNames.presentSpelling(found, candidate),
                    candidate + " in " + found);
        }
        // Every candidate shape against every subset of its spellings.
        for (String candidate : List.of("composite.fsh", "composite.FSH", "composite.Fsh",
                "notes.properties", "notes.PROPERTIES", "composite", "composite.",
                ".fsh", "composite.fſh")) {
            List<String> spellings = ShaderPackSourceNames.extensionSpellings(candidate);
            for (int mask = 0; mask < (1 << spellings.size()); mask++) {
                Set<String> found = new HashSet<>();
                for (int bit = 0; bit < spellings.size(); bit++) {
                    if ((mask & (1 << bit)) != 0) {
                        found.add(spellings.get(bit));
                    }
                }
                assertEquals(oracle(found, candidate),
                        ShaderPackSourceNames.presentSpelling(found, candidate),
                        candidate + " mask " + mask);
            }
        }
    }
}

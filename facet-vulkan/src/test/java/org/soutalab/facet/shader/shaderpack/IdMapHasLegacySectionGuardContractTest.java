package org.soutalab.facet.shader.shaderpack;

import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link IdMap#hasLegacySection(String)} after the literal
 * {@code MC_VERSION} guard was put in front of the legacy-directive regex:
 * a block.properties that never mentions the literal skips the multiline
 * scan of the whole file, and when the literal is present the pattern
 * still rules exactly as before (legacy 108xx-112xx directives only).
 */
class IdMapHasLegacySectionGuardContractTest {

    @Test
    void absentOrLiteralFreeInputIsNotLegacy() {
        assertFalse(IdMap.hasLegacySection(null));
        assertFalse(IdMap.hasLegacySection(""));
        assertFalse(IdMap.hasLegacySection("block.1=minecraft:stone\nblock.2=minecraft:dirt\n"));
        // Near-miss spellings never satisfied the pattern either.
        assertFalse(IdMap.hasLegacySection("#if MC_VERSON >= 10800\n"));
        assertFalse(IdMap.hasLegacySection("#if mc_version >= 10800\n"));
    }

    @Test
    void legacyDirectivesStillDetected() {
        assertTrue(IdMap.hasLegacySection("#if MC_VERSION >= 10800\nblock.1=minecraft:tallgrass\n"));
        assertTrue(IdMap.hasLegacySection("#elif MC_VERSION >= 11202\n"));
        assertTrue(IdMap.hasLegacySection("  # ifdef MC_VERSION 10900\n"));
        assertTrue(IdMap.hasLegacySection(
                "block.1=minecraft:stone\n#if MC_VERSION >= 11300\nblock.2=minecraft:grass\n"
                        + "#elif MC_VERSION >= 10800\nblock.2=minecraft:tallgrass\n#endif\n"));
    }

    @Test
    void literalPresentButPatternDoesNotRuleLegacy() {
        // Modern-only version gate: literal present, regex still says no.
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION >= 11300\nblock.1=minecraft:grass\n#endif\n"));
        // The literal alone, or glued to a longer word, is not a directive.
        assertFalse(IdMap.hasLegacySection("MC_VERSION\n"));
        assertFalse(IdMap.hasLegacySection("#if MC_VERSIONX >= 10800\n"));
        assertFalse(IdMap.hasLegacySection("#if XMC_VERSION >= 10800\n"));
        // Not at line start, and a non-legacy directive kind.
        assertFalse(IdMap.hasLegacySection("block.1=x #if MC_VERSION >= 10800\n"));
        assertFalse(IdMap.hasLegacySection("#else MC_VERSION 10800\n"));
        // Legacy number on a different line than the directive.
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION >=\n10800\n"));
    }

    /**
     * A non-spacing mark (U+0301) glued to a letter or digit joins it for
     * the regex {@code \b}: the hand scan once used the ASCII word set
     * alone, so both spellings below read as legacy where the pattern this
     * replaced said no. These two assertions fail on that scan.
     */
    @Test
    void aCombiningMarkGluedToTheGateIsNotLegacy() {
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION\u0301 10800\n"));
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION 10800\u0301\n"));
        assertFalse(IdMap.hasLegacySection("#if\u0301 MC_VERSION 10800\n"));
        assertFalse(IdMap.hasLegacySection("#if x\u0301MC_VERSION 10800\n"));
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION x\u030110800\n"));
    }

    /**
     * Equality corpus against the pattern the hand scan replaced, over the
     * neighbours where a boundary is easy to get wrong: non-spacing marks
     * in every position (on a letter, a digit, an underscore, a space and
     * the start of the text), spacing and enclosing marks (which do not
     * join), and non-ASCII letters that are not word characters for the
     * ASCII {@code \b} (Kelvin sign U+212A, dotted capital I U+0130, a
     * precomposed accented letter).
     */
    @Test
    void equalityWithTheReplacedRegexOverBoundaryNeighbours() {
        Pattern legacy = Pattern.compile(
                "(?m)^\\s*#\\s*(?:if|elif|ifdef|ifndef)\\b[^\\n]*\\bMC_VERSION\\b"
                        + "[^\\n]*\\b1(?:0[89]|1[0-2])\\d{2}\\b");
        String[] corpus = {
                "#if MC_VERSION 10800\n",
                "#if MC_VERSION\u0301 10800\n",
                "#if MC_VERSION 10800\u0301\n",
                "#if MC_VERSION 10800\u0301\u0301\n",
                "#if\u0301 MC_VERSION 10800\n",
                "#ifdef\u0301 MC_VERSION 10800\n",
                "#if x\u0301MC_VERSION 10800\n",
                "#if 9\u0301MC_VERSION 10800\n",
                "#if \u00e9\u0301MC_VERSION 10800\n",
                "#if _\u0301MC_VERSION 10800\n",
                "#if \u0301MC_VERSION 10800\n",
                "#if MC_VERSION x\u030110800\n",
                "#if MC_VERSION _\u030110800\n",
                "#if MC_VERSION \u030110800\n",
                "#if MC_VERSION\u093e 10800\n",
                "#if MC_VERSION 10800\u20dd\n",
                "#if \u212aMC_VERSION 10800\n",
                "#if MC_VERSION\u212a 10800\n",
                "#if MC_VERSION 10800\u212a\n",
                "#if \u0130MC_VERSION 10800\n",
                "#if MC_VERSION\u0130 10800\n",
                "#if MC_VERSION 10800\u0130\n",
                "#if \u00e9MC_VERSION 10800\n",
                "#if MC_VERSION\u00e9 10800\n",
                " \u0301#if MC_VERSION 10800\n",
                "#\u0301if MC_VERSION 10800\n",
                "#if MC_VERSION >= 11300\n#elif MC_VERSION\u0301 >= 10800\n",
                "#if MC_VERSION >= 11300\n#elif MC_VERSION >= 10800\n",
        };
        for (int i = 0; i < corpus.length; i++) {
            assertEquals(legacy.matcher(corpus[i]).find(), IdMap.hasLegacySection(corpus[i]),
                    "corpus entry " + i);
        }
    }
}

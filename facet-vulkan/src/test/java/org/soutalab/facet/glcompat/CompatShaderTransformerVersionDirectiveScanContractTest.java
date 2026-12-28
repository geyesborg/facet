package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 514 (#1822): the {@code #version} directive was found with an
 * unanchored regex the engine retries at every character, in
 * {@code needsTransformation} on every transform call and again in
 * {@code declaredVersion} and {@code fixupVersion}. One
 * {@code indexOf("#version")} candidate pass now parses exactly that
 * pattern's ruling where the literal already matched. The rulings pinned
 * here are the pattern's: only space/tab gaps, ASCII digits and profile
 * word, whitespace with no word after the digits outside the match, and
 * a failed spelling never hiding a later directive. Behaviour is
 * identical by design, so this pins the rulings rather than failing on
 * the original; the equivalence proof is the equality corpus in the
 * issue.
 */
class CompatShaderTransformerVersionDirectiveScanContractTest {

    @Test
    void boundsCoverDirectiveDigitsAndProfile() {
        assertArrayEquals(new int[] {0, 17, 9, 12, 13, 17},
                CompatShaderTransformer.versionDirective("#version 330 core\nvoid main() {}"));
        assertArrayEquals(new int[] {0, 12, 9, 12, -1, -1},
                CompatShaderTransformer.versionDirective("#version 120\nvoid main() {}"));
        // Tab gaps open both slots, and the directive need not lead.
        assertArrayEquals(new int[] {3, 21, 12, 15, 16, 21},
                CompatShaderTransformer.versionDirective("//x#version\t450\tcore1;"));
        // Leading zeros stay in the digit span.
        assertArrayEquals(new int[] {0, 12, 9, 12, -1, -1},
                CompatShaderTransformer.versionDirective("#version 007;"));
    }

    @Test
    void whitespaceWithoutAWordStaysOutsideTheMatch() {
        assertArrayEquals(new int[] {0, 12, 9, 12, -1, -1},
                CompatShaderTransformer.versionDirective("#version 330 ;"));
        assertArrayEquals(new int[] {0, 12, 9, 12, -1, -1},
                CompatShaderTransformer.versionDirective("#version 330  \ncore"));
        // Glued profile letters are not a profile: the match ends at digits.
        assertArrayEquals(new int[] {0, 12, 9, 12, -1, -1},
                CompatShaderTransformer.versionDirective("#version 330core"));
        // A word starting with a digit or underscore is still a profile.
        assertArrayEquals(new int[] {0, 19, 9, 12, 13, 19},
                CompatShaderTransformer.versionDirective("#version 330 9lives;"));
        assertArrayEquals(new int[] {0, 14, 9, 12, 13, 14},
                CompatShaderTransformer.versionDirective("#version 330 _;"));
    }

    @Test
    void failedSpellingsDoNotHideALaterDirective() {
        assertNull(CompatShaderTransformer.versionDirective("void main() {}"));
        assertNull(CompatShaderTransformer.versionDirective("#version\n330 core"));
        assertNull(CompatShaderTransformer.versionDirective("#version  core"));
        assertNull(CompatShaderTransformer.versionDirective("#version330 core"));
        assertArrayEquals(new int[] {11, 28, 20, 23, 24, 28},
                CompatShaderTransformer.versionDirective("#version x #version 330 core"));
        assertArrayEquals(new int[] {9, 26, 18, 21, 22, 26},
                CompatShaderTransformer.versionDirective("#version #version 330 core"));
    }

    @Test
    void nonAsciiDigitsAndProfileLettersNeverMatch() {
        // Arabic-Indic digits are not \d without the Unicode flag.
        assertNull(CompatShaderTransformer.versionDirective("#version ٣٣٠ core"));
        // A non-ASCII profile letter leaves the profile outside the match.
        assertArrayEquals(new int[] {0, 12, 9, 12, -1, -1},
                CompatShaderTransformer.versionDirective("#version 330 écore"));
        // A non-breaking space opens neither gap.
        assertNull(CompatShaderTransformer.versionDirective("#version\u00A0330 core"));
    }

    @Test
    void core330GateKeepsItsRulings() {
        assertFalse(CompatShaderTransformer.needsTransformation(
                "#version 330 core\ngl_FragColor = vec4(1.0);\n"));
        assertFalse(CompatShaderTransformer.needsTransformation(
                "#version\t450\tcore\ngl_FragColor = vec4(1.0);\n"));
        // Glued or longer profile spellings are not core.
        assertTrue(CompatShaderTransformer.needsTransformation(
                "#version 330core\ngl_FragColor = vec4(1.0);\n"));
        assertTrue(CompatShaderTransformer.needsTransformation(
                "#version 330 core2\ngl_FragColor = vec4(1.0);\n"));
        assertTrue(CompatShaderTransformer.needsTransformation(
                "#version 330 compatibility\ngl_FragColor = vec4(1.0);\n"));
    }
}

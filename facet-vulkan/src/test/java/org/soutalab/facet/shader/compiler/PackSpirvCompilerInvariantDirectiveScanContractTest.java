/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@code declareInvariantPosition} finds an existing declaration and the
 * insertion point with candidate passes over the {@code invariant},
 * {@code version} and {@code extension} literals instead of two
 * whole-source regex scans. The rulings pinned here are exactly the old
 * patterns': {@code \binvariant\s+gl_Position\s*;} and the last
 * {@code (?m)^[ \t]*#[ \t]*(?:version|extension)\b[^\n]*\n} match.
 */
class PackSpirvCompilerInvariantDirectiveScanContractTest {

    private static String declare(String source) {
        return PackSpirvCompiler.declareInvariantPosition(source);
    }

    @Test
    void insertsAfterTheLastDirectiveLine() {
        assertEquals("#version 450\n#extension GL_X : enable\ninvariant gl_Position;\nvoid main() {}\n",
                declare("#version 450\n#extension GL_X : enable\nvoid main() {}\n"));
        assertEquals("  #\tversion 450 core\ninvariant gl_Position;\nvoid main() {}\n",
                declare("  #\tversion 450 core\nvoid main() {}\n"));
        // A directive-shaped line later in the source still counts: the old
        // matcher took the last match anywhere, not just the header block.
        assertEquals("#version 450\nvoid main() {}\n#extension GL_Y : enable\ninvariant gl_Position;\n",
                declare("#version 450\nvoid main() {}\n#extension GL_Y : enable\n"));
        // No directive at all: the declaration goes first.
        assertEquals("invariant gl_Position;\nvoid main() {}\n", declare("void main() {}\n"));
        assertEquals("invariant gl_Position;\n", declare(""));
    }

    @Test
    void gluedOrUnterminatedDirectivesDoNotCount() {
        assertEquals("invariant gl_Position;\n#versionX 450\nvoid main() {}\n",
                declare("#versionX 450\nvoid main() {}\n"));
        assertEquals("invariant gl_Position;\n#extensions GL_X\nvoid main() {}\n",
                declare("#extensions GL_X\nvoid main() {}\n"));
        assertEquals("invariant gl_Position;\n#version_1\nvoid main() {}\n",
                declare("#version_1\nvoid main() {}\n"));
        // No newline after the directive line: the old pattern required one.
        assertEquals("invariant gl_Position;\n#version 450", declare("#version 450"));
        // Not at a line start, or a second '#' in the way.
        assertEquals("invariant gl_Position;\nx #version 450\nvoid main() {}\n",
                declare("x #version 450\nvoid main() {}\n"));
        assertEquals("invariant gl_Position;\n# #version 450\nvoid main() {}\n",
                declare("# #version 450\nvoid main() {}\n"));
        assertEquals("invariant gl_Position;\n#define version 1\nvoid main() {}\n",
                declare("#define version 1\nvoid main() {}\n"));
    }

    @Test
    void lineTerminatorsOpenADirectiveLine() {
        // The multiline anchor also opens after CR, NEL, LS and PS, and the
        // match still runs to the next newline.
        assertEquals("foo\r#version 450\ninvariant gl_Position;\nvoid main() {}\n",
                declare("foo\r#version 450\nvoid main() {}\n"));
        assertEquals("foo\u2028#extension GL_X\ninvariant gl_Position;\nvoid main() {}\n",
                declare("foo\u2028#extension GL_X\nvoid main() {}\n"));
        assertEquals("foo\u0085  #version 450\ninvariant gl_Position;\nvoid main() {}\n",
                declare("foo\u0085  #version 450\nvoid main() {}\n"));
    }

    @Test
    void anExistingDeclarationIsReturnedUntouched() {
        String declared = "#version 450\ninvariant gl_Position;\nvoid main() {}\n";
        assertSame(declared, declare(declared));
        String spaced = "invariant\t gl_Position\n;\nvoid main() {}\n";
        assertSame(spaced, declare(spaced));
        // A non-ASCII neighbour is a word boundary for the ASCII \b.
        String accented = "\u00e9invariant gl_Position;\n";
        assertSame(accented, declare(accented));
    }

    @Test
    void nearMissDeclarationsDoNotSuppressInsertion() {
        assertEquals("#version 450\ninvariant gl_Position;\nxinvariant gl_Position;\n",
                declare("#version 450\nxinvariant gl_Position;\n"));
        assertEquals("#version 450\ninvariant gl_Position;\ninvariant gl_Positionx;\n",
                declare("#version 450\ninvariant gl_Positionx;\n"));
        assertEquals("#version 450\ninvariant gl_Position;\ninvariantgl_Position;\n",
                declare("#version 450\ninvariantgl_Position;\n"));
        // A non-breaking-space gap is not regex whitespace.
        assertEquals("#version 450\ninvariant gl_Position;\ninvariant\u00a0gl_Position;\n",
                declare("#version 450\ninvariant\u00a0gl_Position;\n"));
        assertEquals("#version 450\ninvariant gl_Position;\ninvariant gl_Position\n",
                declare("#version 450\ninvariant gl_Position\n"));
        // A refused occurrence does not hide a later real declaration.
        String later = "invariant foo; invariant gl_Position;\n";
        assertSame(later, declare(later));
    }

    @Test
    void nonSpacingMarksJoinTheirBaseForTheBoundary() {
        // A combining mark on a letter or digit base is part of that word
        // for the old pattern's boundary, so this is not a declaration.
        assertEquals("#version 450\ninvariant gl_Position;\ne\u0301invariant gl_Position;\n",
                declare("#version 450\ne\u0301invariant gl_Position;\n"));
        assertEquals("invariant gl_Position;\n1\u0301\u0302invariant gl_Position;\n",
                declare("1\u0301\u0302invariant gl_Position;\n"));
        // A mark on a space, an underscore or nothing is a boundary.
        String spaced = " \u0301invariant gl_Position;\n";
        assertSame(spaced, declare(spaced));
        String underscored = "_\u0301invariant gl_Position;\n";
        assertSame(underscored, declare(underscored));
        String leading = "\u0301invariant gl_Position;\n";
        assertSame(leading, declare(leading));
        // A mark glued to a directive word fails its trailing boundary.
        assertEquals("invariant gl_Position;\n#version\u0301 450\nvoid main() {}\n",
                declare("#version\u0301 450\nvoid main() {}\n"));
        assertEquals("invariant gl_Position;\n#extension\u20d0 GL_X\nvoid main() {}\n",
                declare("#extension\u20d0 GL_X\nvoid main() {}\n"));
    }
}

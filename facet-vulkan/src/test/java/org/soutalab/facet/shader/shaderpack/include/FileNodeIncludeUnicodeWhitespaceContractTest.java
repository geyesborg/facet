package org.soutalab.facet.shader.shaderpack.include;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableList;

/**
 * GLSL whitespace is ASCII: {@link FileNode}'s #include parsing trimmed
 * with {@code String.trim} (every control at or below space) and skipped
 * {@code Character.isWhitespace} (Unicode whitespace plus FS-GS-RS-US),
 * so control/Unicode-padded directives landed as genuine includes. Only
 * ASCII whitespace (space/tab/CR/LF/VT/FF) is trimmed or skipped now;
 * canonical spaced, no-space, tab, VT, bare and comment forms are
 * unchanged, lookalikes stay ignored and padded targets count malformed
 * through the existing counter.
 */
class FileNodeIncludeUnicodeWhitespaceContractTest {

    private static final AbsolutePackPath FILE =
            AbsolutePackPath.fromAbsolutePath("/shaders/main.glsl");
    private static final AbsolutePackPath LIB =
            AbsolutePackPath.fromAbsolutePath("/shaders/lib.glsl");

    private static FileNode node(String... lines) {
        return new FileNode(FILE, ImmutableList.copyOf(lines));
    }

    @Test
    void controlAndUnicodePaddedDirectivesDoNotLand() {
        for (String line : new String[] {
                "\u001c#include \"lib.glsl\"",
                "\u0001#include \"lib.glsl\"",
                "#\u2003include \"lib.glsl\"",
                "#\u001cinclude \"lib.glsl\"",
                "#include\u2003\"lib.glsl\""}) {
            FileNode node = node(line);
            assertTrue(node.getIncludes().isEmpty(), line);
            assertEquals(0, node.getMalformedIncludeLines(), line);
        }
    }

    @Test
    void controlPaddedTargetsCountMalformed() {
        for (String line : new String[] {
                "#include \u001c\"lib.glsl\"",
                "#include \"lib.glsl\"\u001c// comment",
                "#include lib.glsl\u001c",
                "#include\u2003\"lib.glsl\""}) {
            FileNode node = node(line);
            assertTrue(node.getIncludes().isEmpty(), line);
            assertEquals(1, node.getMalformedIncludeLines(), line);
        }
    }

    @Test
    void canonicalFormsAreUnchanged() {
        for (String line : new String[] {
                "#include \"lib.glsl\"",
                "# include \"lib.glsl\"",
                "#include\t\"lib.glsl\"",
                "#include\"lib.glsl\"",
                "  #include \"lib.glsl\"  ",
                "#include \"lib.glsl\" // comment",
                "#include lib.glsl",
                "#include\u000b\"lib.glsl\""}) {
            FileNode node = node(line);
            assertEquals(LIB, node.getIncludes().get(0), line);
            assertEquals(0, node.getMalformedIncludeLines(), line);
        }
        assertTrue(node("#included \"lib.glsl\"").getIncludes().isEmpty());
        assertEquals(1, node("#include").getMalformedIncludeLines());
        assertEquals(1, node("#include \"\"").getMalformedIncludeLines());
        assertEquals(1, node("#include \"lib.glsl").getMalformedIncludeLines());
    }
}

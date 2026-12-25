package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.anarres.cpp.PreprocessorCommand;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The directive-name table behind {@link PropertiesPreprocessor} is
 * frozen in jcpp enum order: {@code cleanLine} recognises a directive
 * by the first name matching at a word boundary, so a holder rewriting
 * an entry must not make a real directive read as a comment (or a
 * comment as a directive) for every later properties file.
 */
class PropertiesPreprocessorDirectiveNamesFrozenTableContractTest {

    @Test
    void namesAreTheEnumDerivationInOrder() {
        List<String> expected = Arrays.stream(PreprocessorCommand.values())
                .map(command -> command.name().replace("PP_", "").toLowerCase(Locale.ROOT))
                .toList();
        assertEquals(expected, PropertiesPreprocessor.DIRECTIVE_NAMES);
        for (String known : List.of("define", "ifdef", "ifndef", "if", "else", "endif")) {
            assertTrue(PropertiesPreprocessor.DIRECTIVE_NAMES.contains(known), known);
        }
    }

    @Test
    void writesThroughTheHandedOutTableRefuse() {
        assertThrows(UnsupportedOperationException.class,
                () -> PropertiesPreprocessor.DIRECTIVE_NAMES.set(0, "renamed"));
        assertThrows(UnsupportedOperationException.class,
                () -> PropertiesPreprocessor.DIRECTIVE_NAMES.add("extra"));
        assertThrows(UnsupportedOperationException.class,
                () -> PropertiesPreprocessor.DIRECTIVE_NAMES.remove(0));
        assertThrows(UnsupportedOperationException.class,
                PropertiesPreprocessor.DIRECTIVE_NAMES::clear);
    }

    @Test
    void cleanLinesRulingsAreUnchanged() {
        assertEquals("#define FOO 1\nkey=val\n",
                PropertiesPreprocessor.cleanLines("#define FOO 1\nkey=val\n"));
        assertEquals("# define FOO 1\n# else\n# endif\n",
                PropertiesPreprocessor.cleanLines("# define FOO 1\n# else\n# endif\n"));
        // Comment lines clean to empty lines, which cleanLines keeps.
        assertEquals("\n\n\nkey=val\n",
                PropertiesPreprocessor.cleanLines(
                        "# just a comment\n#defineX not a directive\n#important note\nkey=val\n"));
    }
}

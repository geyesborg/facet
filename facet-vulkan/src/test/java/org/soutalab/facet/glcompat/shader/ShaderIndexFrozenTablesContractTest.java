package org.soutalab.facet.glcompat.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.antlr.v4.runtime.Token;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GlslTransformUtils;
import org.taumc.glsl.grammar.GLSLParser;

/**
 * {@code ShaderIndex} handed out its live tables: the per-name occurrence
 * and call lists, the global declaration list, and the directive scan's
 * working sets through the {@code Directives} record. One holder clearing
 * or reordering a list desyncs the rename guard in
 * {@code GlslVulkanPreprocess}, which decides a rename is safe by comparing
 * occurrence and call counts. Collection finishes in the constructor and
 * the directive scan runs once, so every handed-out table is frozen.
 */
class ShaderIndexFrozenTablesContractTest {

    private static final String SOURCE =
            "#define FOO(x) helper(x)\n"
                    + "uniform float scale;\n"
                    + "float helper(float v) { return v * scale; }\n"
                    + "void main() { float y = helper(scale); helper(y); }\n";

    private static ShaderIndex index() {
        return new ShaderIndex(GlslTransformUtils.parseFullQuiet(SOURCE), SOURCE);
    }

    @Test
    void occurrenceAndCallListsRefuseMutationAndKeepSourceOrder() {
        ShaderIndex index = index();
        List<Token> occurrences = index.occurrences("helper");
        assertFalse(occurrences.isEmpty());
        int previous = -1;
        for (Token token : occurrences) {
            assertEquals("helper", token.getText());
            assertTrue(token.getStartIndex() > previous);
            previous = token.getStartIndex();
        }
        int occurrenceCount = occurrences.size();
        assertThrows(UnsupportedOperationException.class, () -> occurrences.add(occurrences.get(0)));
        assertThrows(UnsupportedOperationException.class, () -> occurrences.remove(0));
        assertEquals(occurrenceCount, index.occurrences("helper").size());

        List<GLSLParser.Postfix_expressionContext> calls = index.callsTo("helper");
        assertEquals(2, calls.size());
        assertThrows(UnsupportedOperationException.class, () -> calls.add(calls.get(0)));
        assertThrows(UnsupportedOperationException.class, calls::clear);
        assertEquals(2, index.callsTo("helper").size());

        assertTrue(index.occurrences("absentName").isEmpty());
        assertTrue(index.callsTo("absentName").isEmpty());
    }

    @Test
    void globalDeclarationsRefuseMutation() {
        ShaderIndex index = index();
        List<GLSLParser.DeclarationContext> globals = index.globalDeclarations();
        assertEquals(1, globals.size());
        assertTrue(globals.get(0).getText().contains("scale"));
        assertThrows(UnsupportedOperationException.class, () -> globals.add(globals.get(0)));
        assertThrows(UnsupportedOperationException.class, globals::clear);
        assertEquals(1, index.globalDeclarations().size());
    }

    @Test
    void directiveSetsRefuseMutationAndIgnoreProducerWrites() {
        ShaderIndex.Directives directives = index().directives();
        assertTrue(directives.identifiers().contains("helper"));
        assertTrue(directives.definedMacros().contains("FOO"));
        assertTrue(directives.hasConditionalOrMacro());
        assertThrows(UnsupportedOperationException.class, () -> directives.identifiers().add("sentinel"));
        assertThrows(UnsupportedOperationException.class, () -> directives.definedMacros().add("sentinel"));
        assertFalse(directives.identifiers().contains("sentinel"));

        Set<String> names = new HashSet<>(Set.of("alpha"));
        Set<String> macros = new HashSet<>(Set.of("BETA"));
        ShaderIndex.Directives built = new ShaderIndex.Directives(names, macros, true, 3);
        names.add("gamma");
        macros.clear();
        assertEquals(Set.of("alpha"), built.identifiers());
        assertEquals(Set.of("BETA"), built.definedMacros());
        assertThrows(UnsupportedOperationException.class, () -> built.identifiers().remove("alpha"));
    }
}

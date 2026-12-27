package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * The evaluated-conditionals path read the macro operand from just after the
 * {@code '#'}, so the operand group captured the directive name itself:
 * every {@code #ifdef FOO} evaluated {@code defined(ifdef)} (false unless a
 * macro literally named {@code ifdef} existed) and every {@code #ifndef FOO}
 * evaluated {@code !defined(ifndef)} (always true), selecting the wrong
 * branch whenever a conditional block controlled GLSL tokens. A spaced
 * {@code # if} likewise left part of the directive name in the expression.
 */
class CompatShaderTransformerMacroOperandContractTest {

    private static Map<String, String> macros(String... names) {
        final Map<String, String> macros = new HashMap<>();
        for (String name : names) {
            macros.put(name, null);
        }
        return macros;
    }

    @Test
    void ifdefTestsTheNamedMacro() {
        assertTrue(CompatShaderTransformer.evaluateConditionalDirective(
                "#ifdef FOO", "ifdef", 0, macros("FOO"), 330));
        assertFalse(CompatShaderTransformer.evaluateConditionalDirective(
                "#ifdef FOO", "ifdef", 0, macros(), 330));
        // A macro named after the directive must not decide the branch.
        assertFalse(CompatShaderTransformer.evaluateConditionalDirective(
                "#ifdef FOO", "ifdef", 0, macros("ifdef"), 330));
    }

    @Test
    void ifndefTestsTheNamedMacro() {
        assertFalse(CompatShaderTransformer.evaluateConditionalDirective(
                "#ifndef FOO", "ifndef", 0, macros("FOO"), 330));
        assertTrue(CompatShaderTransformer.evaluateConditionalDirective(
                "#ifndef FOO", "ifndef", 0, macros(), 330));
        assertTrue(CompatShaderTransformer.evaluateConditionalDirective(
                "#ifndef FOO", "ifndef", 0, macros("ifndef"), 330));
    }

    @Test
    void spacedAndUppercaseDirectivesRuleTheSame() {
        assertTrue(CompatShaderTransformer.evaluateConditionalDirective(
                "  # ifdef FOO", "ifdef", 2, macros("FOO"), 330));
        assertTrue(CompatShaderTransformer.evaluateConditionalDirective(
                "#IFDEF FOO", "ifdef", 0, macros("FOO"), 330));
        assertFalse(CompatShaderTransformer.evaluateConditionalDirective(
                "\t#\tifndef\tFOO", "ifndef", 1, macros("FOO"), 330));
        // Operand case is the macro's own: FOO defined does not define foo.
        assertFalse(CompatShaderTransformer.evaluateConditionalDirective(
                "#ifdef foo", "ifdef", 0, macros("FOO"), 330));
    }

    @Test
    void spacedIfExpressionStartsAfterTheDirectiveName() {
        assertTrue(CompatShaderTransformer.evaluateConditionalDirective(
                "# if 1", "if", 0, macros(), 330));
        assertFalse(CompatShaderTransformer.evaluateConditionalDirective(
                "#  if 0", "if", 0, macros(), 330));
        assertTrue(CompatShaderTransformer.evaluateConditionalDirective(
                "# elif defined(FOO)", "elif", 0, macros("FOO"), 330));
        assertTrue(CompatShaderTransformer.evaluateConditionalDirective(
                "#if defined(FOO)", "if", 0, macros("FOO"), 330));
    }

    @Test
    void malformedOperandStillRefusesByName() {
        assertThrows(IllegalArgumentException.class, () ->
                CompatShaderTransformer.evaluateConditionalDirective(
                        "#ifdef", "ifdef", 0, macros(), 330));
        assertThrows(IllegalArgumentException.class, () ->
                CompatShaderTransformer.evaluateConditionalDirective(
                        "#ifndef 123", "ifndef", 0, macros(), 330));
    }
}

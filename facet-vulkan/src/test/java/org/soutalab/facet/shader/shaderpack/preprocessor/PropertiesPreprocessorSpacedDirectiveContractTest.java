package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.StringPair;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Whitespace between {@code #} and the directive name is legal
 * preprocessor spelling, and jcpp accepts it. The properties
 * pre-cleaner ({@code PropertiesPreprocessor.cleanLine}) only
 * recognised the glued spelling as a directive and treated every
 * other {@code #} line as a comment, so {@code # ifdef} was dropped
 * while its glued {@code #else}/{@code #endif} survived and the
 * load failed, {@code # define FOO 1} silently never defined the
 * macro, and {@code # if VAL > 1} with spaced {@code # else} /
 * {@code # endif} included both branches. These pins run the spaced
 * forms through the real preprocessor; {@code #} comment lines,
 * including ones whose first word merely starts with a directive
 * name, stay comments.
 */
class PropertiesPreprocessorSpacedDirectiveContractTest {

    private static String preprocess(String source) {
        return PropertiesPreprocessor.preprocessSource(source, List.<StringPair>of());
    }

    @Test
    void spacedIfdefSelectsTheElseBranch() {
        String result = preprocess("""
                # ifdef FOO
                key=on
                #else
                key=off
                #endif
                """);
        assertTrue(result.contains("key=off"), result);
        assertFalse(result.contains("key=on"), result);
    }

    @Test
    void spacedDefineActuallyDefinesTheMacro() {
        String result = preprocess("""
                # define FOO 1
                #ifdef FOO
                key=on
                #endif
                """);
        assertTrue(result.contains("key=on"), result);
    }

    @Test
    void spacedIfElseEndifIncludeOnlyOneBranch() {
        String result = preprocess("""
                #define VAL 2
                # if VAL > 1
                key=big
                # else
                key=small
                # endif
                """);
        assertTrue(result.contains("key=big"), result);
        assertFalse(result.contains("key=small"), result);
    }

    @Test
    void spacedIfndefAndTabSpellingWork() {
        String result = preprocess("#\tifndef FOO\nkey=on\n#\tendif\n");
        assertTrue(result.contains("key=on"), result);
    }

    @Test
    void hashCommentsStayComments() {
        String result = preprocess("""
                # just a comment
                #defineX not a directive
                #important note for pack authors
                key=val
                """);
        assertTrue(result.contains("key=val"), result);
        assertFalse(result.contains("not a directive"), result);
        assertFalse(result.contains("important"), result);
    }

    @Test
    void gluedDirectivesStillWork() {
        String result = preprocess("""
                #define VAL 2
                #if VAL > 1
                key=big
                #else
                key=small
                #endif
                """);
        assertTrue(result.contains("key=big"), result);
        assertFalse(result.contains("key=small"), result);
    }
}

package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 505 (#1822): the vertex stage's index built-ins were renamed
 * by two whole-source regex {@code replaceAll} scans
 * ({@code \bgl_VertexID\b}, then {@code \bgl_InstanceID\b}) plus the
 * intermediate copy between them, on every vertex translation, even
 * though most vertex sources name neither. One candidate pass over the
 * literal occurrences now renames both, with exactly the patterns'
 * word-boundary ruling: a candidate flanked by an ASCII word character
 * is part of a longer identifier and stays verbatim, a source naming
 * neither (or only longer identifiers) comes back as the same
 * instance, and a non-ASCII flank hands the whole source back to the
 * original patterns.
 */
class ModGlslTranslatorVertexInstanceIdSpliceContractTest {

    private static String lower(String source) throws Exception {
        Method method = ModGlslTranslator.class.getDeclaredMethod(
                "lowerVertexInstanceIds", String.class);
        method.setAccessible(true);
        return (String) method.invoke(null, source);
    }

    @Test
    void bothBuiltinsRenameEveryOccurrence() throws Exception {
        assertEquals(
                "int a = gl_VertexIndex + gl_InstanceIndex * 7;"
                        + " gl_VertexIndex; gl_InstanceIndex",
                lower("int a = gl_VertexID + gl_InstanceID * 7;"
                        + " gl_VertexID; gl_InstanceID"));
        assertEquals("gl_VertexIndex", lower("gl_VertexID"));
        assertEquals("gl_InstanceIndex", lower("gl_InstanceID"));
        assertEquals("(gl_VertexIndex)(gl_InstanceIndex)",
                lower("(gl_VertexID)(gl_InstanceID)"));
    }

    @Test
    void longerIdentifiersStayVerbatim() throws Exception {
        String nearMiss = "gl_VertexIDX xgl_VertexID _gl_InstanceID"
                + " gl_InstanceID2 gl_VertexID_ 9gl_InstanceID";
        assertSame(nearMiss, lower(nearMiss));
        assertEquals("gl_VertexIDX gl_VertexIndex gl_InstanceIDx"
                        + " gl_InstanceIndex",
                lower("gl_VertexIDX gl_VertexID gl_InstanceIDx"
                        + " gl_InstanceID"));
    }

    @Test
    void absentBuiltinsReturnTheSameSource() throws Exception {
        String source = "void main() { gl_Position = vec4(0.0); }";
        assertSame(source, lower(source));
        assertSame("", lower(""));
    }

    @Test
    void gluedCandidatesDoNotRenameEitherSide() throws Exception {
        // Each literal is the other's word-character flank, so neither
        // pattern matched here before and neither renames now.
        String glued = "gl_VertexIDgl_InstanceID";
        assertSame(glued, lower(glued));
        assertEquals("gl_VertexIndex gl_InstanceIndex",
                lower("gl_VertexID gl_InstanceID"));
    }

    @Test
    void nonAsciiFlanksKeepThePatternRuling() throws Exception {
        // A non-ASCII neighbour is not a regex word character, so the
        // original patterns rename beside it; the fallback keeps that.
        assertEquals("égl_VertexIndex gl_InstanceIndexé",
                lower("égl_VertexID gl_InstanceIDé"));
        assertEquals("́gl_VertexIndex", lower("́gl_VertexID"));
    }
}

package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * The per-frame alias and standard-name rewrites only compile their
 * word-boundary pattern for a stage that actually spells the name: the bare
 * name is a necessary literal for the pattern, so an absent name cannot
 * match. The rulings are unchanged - declared bare aliases still converge to
 * the canonical member, referenced-but-undeclared standard names are still
 * supplied, and a longer identifier merely containing a standard name is
 * still not that name.
 */
class ModGlslTranslatorPerFrameNameGuardContractTest {

    private static final String FRAGMENT = """
            #version 120
            void main() { gl_FragColor = vec4(1.0); }
            """;

    private static List<String> memberNames(ModGlslTranslator.Result result) {
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        return result.uniforms().stream()
                .map(ModGlslTranslator.UniformMember::name).toList();
    }

    @Test
    void declaredBareAliasStillConvergesAndRewritesReferences() {
        ModGlslTranslator.Result pack = ModGlslTranslator.translatePack("""
                #version 120
                attribute vec3 vaPosition;
                uniform mat4 modelViewMatrix;
                void main() {
                    gl_Position = modelViewMatrix * vec4(vaPosition, 1.0);
                }
                """, FRAGMENT);
        List<String> names = memberNames(pack);
        assertTrue(names.contains("gbufferModelView"), names.toString());
        assertFalse(names.contains("modelViewMatrix"), names.toString());
        assertTrue(pack.vertex().contains("gbufferModelView"), pack.vertex());
        assertFalse(pack.vertex().contains("modelViewMatrix"), pack.vertex());
    }

    @Test
    void declaredButUnreferencedBareAliasStillConverges() {
        // The declaration is stripped before the rewrite, so no stage spells
        // the bare name when the guard runs; the member must still converge.
        ModGlslTranslator.Result pack = ModGlslTranslator.translatePack("""
                #version 120
                attribute vec3 vaPosition;
                uniform mat4 projectionMatrix;
                void main() { gl_Position = vec4(vaPosition, 1.0); }
                """, FRAGMENT);
        List<String> names = memberNames(pack);
        assertTrue(names.contains("gbufferProjection"), names.toString());
        assertFalse(names.contains("projectionMatrix"), names.toString());
    }

    @Test
    void referencedButUndeclaredStandardNamesAreStillSupplied() {
        ModGlslTranslator.Result pack = ModGlslTranslator.translatePack("""
                #version 120
                attribute vec3 vaPosition;
                void main() {
                    gl_Position = projectionMatrix * modelViewMatrix * vec4(vaPosition, 1.0)
                            + vec4(cameraPosition * 0.0, 0.0);
                }
                """, FRAGMENT);
        List<String> names = memberNames(pack);
        assertTrue(names.contains("gbufferProjection"), names.toString());
        assertTrue(names.contains("gbufferModelView"), names.toString());
        assertTrue(names.contains("cameraPosition"), names.toString());
        assertTrue(pack.vertex().contains("gbufferProjection * gbufferModelView"), pack.vertex());
    }

    @Test
    void longerIdentifierContainingAStandardNameIsNotThatName() {
        ModGlslTranslator.Result pack = ModGlslTranslator.translatePack("""
                #version 120
                attribute vec3 vaPosition;
                uniform mat4 myModelViewMatrix;
                uniform float frameTimeCounterExtra;
                void main() {
                    gl_Position = myModelViewMatrix * vec4(vaPosition, 1.0)
                            + vec4(frameTimeCounterExtra * 0.0);
                }
                """, FRAGMENT);
        List<String> names = memberNames(pack);
        assertTrue(names.contains("myModelViewMatrix"), names.toString());
        assertTrue(names.contains("frameTimeCounterExtra"), names.toString());
        assertFalse(names.contains("gbufferModelView"), names.toString());
        assertFalse(names.contains("frameTimeCounter"), names.toString());
        assertTrue(pack.vertex().contains("myModelViewMatrix"), pack.vertex());
    }

    @Test
    void noStandardNameSpelledInjectsNothingAndRepeatsIdentically() {
        String vertex = """
                #version 120
                attribute vec3 vaPosition;
                uniform float gain;
                void main() { gl_Position = vec4(vaPosition * gain, 1.0); }
                """;
        ModGlslTranslator.Result first = ModGlslTranslator.translatePack(vertex, FRAGMENT);
        assertEquals(List.of("gain"), memberNames(first));
        for (int i = 0; i < 3; i++) {
            ModGlslTranslator.Result again = ModGlslTranslator.translatePack(vertex, FRAGMENT);
            assertEquals(first.uniforms(), again.uniforms());
            assertEquals(first.vertex(), again.vertex());
            assertEquals(first.fragment(), again.fragment());
        }
    }
}

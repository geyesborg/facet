package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.capture.GlContextTerms.Terms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The context-terms decision (GLVERSION-DESIGN-2026-11-17.md): the reported version is a property of
 * the created context, decided from the creation request in force. The compatibility floor is
 * 3.3 since the GL45 advertising disposition (2026-11-30): the census measured every gate of the
 * 3.3 surface as backed, so the floor rose to the cap and a core-profile request at or above the
 * cap earns the same version with the profile claim - the cap, never the requested number.
 */
class GlContextTermsTest {

    @AfterEach
    void reset() {
        GlContextTerms.resetForTest();
    }

    @Test
    void defaultTermsAreTheCompatibilityFloor() {
        Terms terms = GlContextTerms.current();
        assertEquals("3.3.0 Facet", terms.versionString());
        assertEquals(3, terms.major());
        assertEquals(3, terms.minor());
        assertFalse(terms.coreProfile());
        assertEquals(GlContextTerms.COMPATIBILITY_PROFILE_BIT, terms.profileMask(),
                "3.3 compatibility terms claim the compatibility bit (issue #438)");
        assertFalse(GlContextTerms.latched());
    }

    @Test
    void compatibilityRequestKeepsTheFloor() {
        // The ambient default (forge_early.cfg's standing 4.6 compatibility request) included: a
        // compatibility context promises the whole legacy surface, whose backed floor is 3.3.
        Terms terms = GlContextTerms.resolve(4, 6, true);
        assertEquals("3.3.0 Facet", terms.versionString());
        assertFalse(terms.coreProfile());
    }

    @Test
    void coreRequestAtOrAboveTheCapEarnsTheCoreTerms() {
        for (int[] request : new int[][] {{3, 3}, {3, 4}, {4, 1}, {4, 6}}) {
            Terms terms = GlContextTerms.resolve(request[0], request[1], false);
            assertEquals("3.3.0 Facet", terms.versionString(),
                    "request " + request[0] + "." + request[1]);
            assertEquals(3, terms.major());
            assertEquals(3, terms.minor());
            assertTrue(terms.coreProfile());
            assertEquals(GlContextTerms.CORE_PROFILE_BIT, terms.profileMask());
        }
    }

    @Test
    void coreRequestBelowTheCapKeepsTheFloor() {
        // This design claims exactly one core point; a 3.1/3.2 core request is not silently upgraded
        // to a claim nobody enumerated - it earns the floor terms, whose profile claim is the
        // compatibility bit, not the core bit.
        for (int[] request : new int[][] {{2, 1}, {3, 0}, {3, 1}, {3, 2}}) {
            Terms terms = GlContextTerms.resolve(request[0], request[1], false);
            assertEquals("3.3.0 Facet", terms.versionString(),
                    "request " + request[0] + "." + request[1]);
            assertFalse(terms.coreProfile());
            assertEquals(GlContextTerms.COMPATIBILITY_PROFILE_BIT, terms.profileMask());
        }
    }

    @Test
    void latchIsFirstWins() {
        GlContextTerms.noteContextRequest(4, 6, false);
        assertTrue(GlContextTerms.latched());
        assertEquals("3.3.0 Facet", GlContextTerms.versionString());

        // A later, different request must not rewrite the terms of the context that already exists.
        GlContextTerms.noteContextRequest(4, 6, true);
        assertEquals("3.3.0 Facet", GlContextTerms.versionString());
        assertTrue(GlContextTerms.current().coreProfile());
    }

    @Test
    void latchOfACompatibilityRequestKeepsTheFloor() {
        GlContextTerms.noteContextRequest(4, 6, true);
        assertTrue(GlContextTerms.latched());
        assertEquals("3.3.0 Facet", GlContextTerms.versionString());
        assertFalse(GlContextTerms.current().coreProfile());
    }

    @Test
    void glslVersionFollowsTheTerms() {
        // The shading-language answer is derived from the same terms on every surface, so it
        // can never again sit beside a different version story (the tracker once said "4.60").
        assertEquals("3.30", GlContextTerms.current().glslVersionString());
        Terms core = GlContextTerms.resolve(4, 6, false);
        assertEquals("3.30", core.glslVersionString());
    }

    @Test
    void versionPseudoExtensionsFollowTheTerms() {
        // The capabilities installer's flags come from the terms: every named version up to
        // 3.3, nothing above it - OpenGL33 reads true beside a "3.3.0 Facet" string, and no
        // unbacked 4.x flag is ever in the list.
        java.util.List<String> names = GlContextTerms.current().versionPseudoExtensions();
        assertEquals(11, names.size());
        assertEquals("OpenGL11", names.get(0));
        assertEquals("OpenGL33", names.get(names.size() - 1));
        assertTrue(names.contains("OpenGL30"));
        assertTrue(names.contains("OpenGL31"));
        assertTrue(names.contains("OpenGL32"));
        assertFalse(names.contains("OpenGL40"));
        assertFalse(names.contains("OpenGL45"));
    }
}

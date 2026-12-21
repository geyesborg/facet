package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The advertised-extension whitelist split out of {@link DirectGlCaptureEntry}
 * into {@link DirectGlCaptureCensus} (issue #449): the advertised list is the
 * whitelist in stable sorted order, the string form is that list space-joined,
 * and the name set adds the context terms' version pseudo-extensions. These
 * tests execute the production methods and judge by the returned values. The
 * entry's delegating methods must answer identically.
 */
final class DirectGlCaptureCensusAdvertisedExtensionsTest {

    private static final List<String> WHITELIST_SORTED = List.of(
            "GL_ARB_buffer_storage",
            "GL_ARB_clip_control",
            "GL_ARB_compute_shader",
            "GL_ARB_copy_image",
            "GL_ARB_framebuffer_object",
            "GL_ARB_multi_draw_indirect",
            "GL_ARB_vertex_array_object",
            "GL_ARB_vertex_buffer_object",
            "GL_EXT_framebuffer_object");

    @AfterEach
    void reset() {
        GlContextTerms.resetForTest();
    }

    @Test
    void advertisedListIsTheWhitelistInStableSortedOrder() {
        assertEquals(WHITELIST_SORTED, DirectGlCaptureCensus.advertisedExtensions());
        assertEquals(String.join(" ", WHITELIST_SORTED),
                DirectGlCaptureCensus.advertisedExtensionsString());
    }

    @Test
    void advertisedNamesAddTheVersionPseudoExtensions() {
        Set<String> names = DirectGlCaptureCensus.advertisedExtensionNames();
        assertTrue(names.containsAll(WHITELIST_SORTED),
                "the name set carries the whole whitelist");
        assertTrue(names.containsAll(GlContextTerms.current().versionPseudoExtensions()),
                "the name set carries the terms' version pseudo-extensions");
        assertFalse(names.contains("GL_ARB_direct_state_access"),
                "nothing outside the whitelist and the versions is advertised");
    }

    @Test
    void returnedCollectionsAreCopiesTheCallerCannotPoison() {
        List<String> names = DirectGlCaptureCensus.advertisedExtensions();
        names.clear();
        assertEquals(WHITELIST_SORTED, DirectGlCaptureCensus.advertisedExtensions(),
                "mutating a returned list does not shrink the whitelist");
        Set<String> set = DirectGlCaptureCensus.advertisedExtensionNames();
        set.clear();
        assertTrue(DirectGlCaptureCensus.advertisedExtensionNames().containsAll(WHITELIST_SORTED),
                "mutating a returned set does not shrink the whitelist");
    }

    @Test
    void entryDelegatesToTheCensus() {
        assertEquals(DirectGlCaptureCensus.advertisedExtensions(),
                DirectGlCaptureEntry.advertisedExtensions());
        assertEquals(DirectGlCaptureCensus.advertisedExtensionsString(),
                DirectGlCaptureEntry.advertisedExtensionsString());
        assertEquals(DirectGlCaptureCensus.advertisedExtensionNames(),
                DirectGlCaptureEntry.advertisedExtensionNames());
    }
}

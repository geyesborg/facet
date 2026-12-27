package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The advertised-extension whitelist never changes, so its sorted order and
 * its space-joined {@code GL_EXTENSIONS} string are built once instead of
 * re-sorting and re-joining on every query. The answers are unchanged: the
 * list form is still a fresh mutable copy a caller cannot poison the
 * whitelist through, and the string form is that list space-joined.
 */
final class DirectGlCaptureCensusAdvertisedExtensionsCacheContractTest {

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

    @Test
    void answersAreTheWhitelistSortedAndJoined() {
        assertEquals(WHITELIST_SORTED, DirectGlCaptureCensus.advertisedExtensions());
        assertEquals(String.join(" ", WHITELIST_SORTED),
                DirectGlCaptureCensus.advertisedExtensionsString());
    }

    @Test
    void stringAnswerIsTheSameInstanceEveryQuery() {
        assertSame(DirectGlCaptureCensus.advertisedExtensionsString(),
                DirectGlCaptureCensus.advertisedExtensionsString(),
                "the joined string is built once, not per query");
    }

    @Test
    void listAnswerIsStillAFreshCopyTheCallerCannotPoison() {
        List<String> first = DirectGlCaptureCensus.advertisedExtensions();
        List<String> second = DirectGlCaptureCensus.advertisedExtensions();
        assertNotSame(first, second, "each query hands back its own list");
        first.clear();
        first.add("GL_FAKE_poison");
        assertEquals(WHITELIST_SORTED, DirectGlCaptureCensus.advertisedExtensions(),
                "mutating a returned list does not shrink the whitelist");
        assertEquals(String.join(" ", WHITELIST_SORTED),
                DirectGlCaptureCensus.advertisedExtensionsString(),
                "mutating a returned list does not change the string answer");
    }
}

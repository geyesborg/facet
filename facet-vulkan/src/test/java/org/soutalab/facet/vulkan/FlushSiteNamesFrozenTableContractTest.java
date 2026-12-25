package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The flush-site name table is frozen in site-id order:
 * {@code flushSiteSummary} labels each per-site count by position, so a
 * holder rewriting an entry must not silently relabel which
 * refusal/order path a count proves.
 */
class FlushSiteNamesFrozenTableContractTest {

    @Test
    void namesAreExactAndInSiteIdOrder() {
        assertEquals(List.of("other", "copy-catch", "unsupported-mode", "drawing-disabled",
                "format-2-run", "raw-write", "bind-framebuffer", "clear", "boundary",
                "present", "terrain-pass", "geometry"), Lane2ImmediateRecorder.FLUSH_SITE_NAMES);
        assertEquals("other", Lane2ImmediateRecorder.FLUSH_SITE_NAMES.get(0));
        assertEquals("geometry", Lane2ImmediateRecorder.FLUSH_SITE_NAMES.get(11));
    }

    @Test
    void writesThroughTheHandedOutTableRefuse() {
        assertThrows(UnsupportedOperationException.class,
                () -> Lane2ImmediateRecorder.FLUSH_SITE_NAMES.set(0, "renamed"));
        assertThrows(UnsupportedOperationException.class,
                () -> Lane2ImmediateRecorder.FLUSH_SITE_NAMES.add("extra"));
        assertThrows(UnsupportedOperationException.class,
                () -> Lane2ImmediateRecorder.FLUSH_SITE_NAMES.remove(0));
        assertThrows(UnsupportedOperationException.class,
                Lane2ImmediateRecorder.FLUSH_SITE_NAMES::clear);
    }
}

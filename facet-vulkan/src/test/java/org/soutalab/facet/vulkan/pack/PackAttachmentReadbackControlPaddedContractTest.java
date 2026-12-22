/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Token whitespace is ASCII: a control-padded readback target, point or
 * region stays unresolved/dropped like an em-space pad already does,
 * instead of landing as canonical because {@code String.trim} (and
 * {@code Float.parseFloat}) removed the pad.
 */
class PackAttachmentReadbackControlPaddedContractTest {

    @Test
    void controlPaddedNamesDoNotLandAsCanonical() {
        PackAttachmentReadbackProbe.Config config =
                PackAttachmentReadbackProbe.parseConfig(
                        "\u001cdepthtex0,colortex0\u001d", null,
                        "\u0001afterCopy,compositeHead", 0, 4, 256);
        assertNotEquals(List.of("depthtex0", "colortex0"), config.targets());
        assertEquals(EnumSet.of(PackAttachmentReadbackProbe.Point.COMPOSITE_HEAD),
                config.points());
    }

    @Test
    void controlPaddedRegionDoesNotLandAsCanonical() {
        PackAttachmentReadbackProbe.Config labelled =
                PackAttachmentReadbackProbe.parseConfig(
                        null, "\u001cpond=0.1,0.2,0.3,0.4", null, 0, 4, 256);
        assertNotEquals("pond", labelled.regions().get(0).label());

        PackAttachmentReadbackProbe.Config coord =
                PackAttachmentReadbackProbe.parseConfig(
                        null, "pond=\u001c0.1,0.2,0.3,0.4", null, 0, 4, 256);
        assertEquals(1, coord.regions().size());
        assertEquals("center", coord.regions().get(0).label());
    }

    @Test
    void canonicalAsciiPaddedAndMalformedAreUnchanged() {
        PackAttachmentReadbackProbe.Config config =
                PackAttachmentReadbackProbe.parseConfig(
                        "depthtex0, colortex0 ,depthtex0",
                        " pond = 0.1 , 0.2 , 0.3 , 0.4 ",
                        "\t\n\u000bafterCopy\f\r,compositeHead,bogus", 0, 4, 256);
        assertEquals(List.of("depthtex0", "colortex0"), config.targets());
        assertEquals(1, config.regions().size());
        assertEquals("pond", config.regions().get(0).label());
        assertEquals(0.1f, config.regions().get(0).x0(), 1.0e-6f);
        assertEquals(EnumSet.of(PackAttachmentReadbackProbe.Point.AFTER_COPY,
                PackAttachmentReadbackProbe.Point.COMPOSITE_HEAD), config.points());

        PackAttachmentReadbackProbe.Config defaults =
                PackAttachmentReadbackProbe.parseConfig(
                        "\u2003depthtex0", "pond=\u20030.1,0.2,0.3,0.4",
                        "\u2003afterCopy", 0, 4, 256);
        assertNotEquals(List.of("depthtex0"), defaults.targets());
        assertEquals("center", defaults.regions().get(0).label());
        assertEquals(EnumSet.allOf(PackAttachmentReadbackProbe.Point.class),
                defaults.points());
    }
}

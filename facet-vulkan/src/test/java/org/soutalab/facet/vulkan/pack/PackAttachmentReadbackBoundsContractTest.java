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
 * The readback config is read from segment bounds in the raw properties
 * instead of regex splits plus trim copies. The grammar is unchanged:
 * ASCII pads trim, control/Unicode pads stay part of the token, empty
 * segments drop to the defaults, and a region's trailing commas still
 * read as four coordinates (the old split dropped trailing empties).
 */
class PackAttachmentReadbackBoundsContractTest {

    @Test
    void canonicalAndAsciiPaddedParseAsBefore() {
        PackAttachmentReadbackProbe.Config config =
                PackAttachmentReadbackProbe.parseConfig(
                        "depthtex0, colortex0 ,depthtex0,,",
                        " pond = 0.1 , 0.2 , 0.3 , 0.4 ; shore=0,0,1,1",
                        "\tAfterCopy\f,compositeHead,bogus,", 0, 4, 256);
        assertEquals(List.of("depthtex0", "colortex0"), config.targets());
        assertEquals(2, config.regions().size());
        assertEquals("pond", config.regions().get(0).label());
        assertEquals(0.1f, config.regions().get(0).x0(), 1.0e-6f);
        assertEquals(0.4f, config.regions().get(0).y1(), 1.0e-6f);
        assertEquals("shore", config.regions().get(1).label());
        assertEquals(EnumSet.of(PackAttachmentReadbackProbe.Point.AFTER_COPY,
                PackAttachmentReadbackProbe.Point.COMPOSITE_HEAD), config.points());
    }

    @Test
    void emptySelectionsKeepDefaults() {
        PackAttachmentReadbackProbe.Config config =
                PackAttachmentReadbackProbe.parseConfig(
                        " , ,\t", " ; ; ", ",,", 0, 4, 256);
        assertEquals(List.of("depthtex0", "depthtex1", "depthtex2"),
                config.targets());
        assertEquals(1, config.regions().size());
        assertEquals("center", config.regions().get(0).label());
        assertEquals(EnumSet.allOf(PackAttachmentReadbackProbe.Point.class),
                config.points());
    }

    @Test
    void trailingRegionCommasStillReadAsFourCoords() {
        for (String regions : List.of("pond=0.1,0.2,0.3,0.4,",
                "pond=0.1,0.2,0.3,0.4,,", " pond=0.1,0.2,0.3,0.4, ")) {
            PackAttachmentReadbackProbe.Config config =
                    PackAttachmentReadbackProbe.parseConfig(
                            null, regions, null, 0, 4, 256);
            assertEquals(1, config.regions().size(), regions);
            assertEquals("pond", config.regions().get(0).label(), regions);
        }
        // A padded empty segment is not an empty segment: five coords.
        PackAttachmentReadbackProbe.Config padded =
                PackAttachmentReadbackProbe.parseConfig(
                        null, "pond=0.1,0.2,0.3,0.4, ,", null, 0, 4, 256);
        assertEquals("center", padded.regions().get(0).label());
    }

    @Test
    void malformedRegionsDropAndDefaultsReturn() {
        for (String regions : List.of("pond=0.1,0.2,0.3", "pond=0.1,,0.3,0.4",
                "pond=", "pond=,,,", "=0.1,0.2,0.3,0.4", " =0.1,0.2,0.3,0.4",
                "pond", "pond=0.4,0.2,0.3,0.4", "pond=0.1,0.2,0.3,bogus",
                "pond=0.1,0.2,0.3,0.4,0.5")) {
            PackAttachmentReadbackProbe.Config config =
                    PackAttachmentReadbackProbe.parseConfig(
                            null, regions, null, 0, 4, 256);
            assertEquals(1, config.regions().size(), regions);
            assertEquals("center", config.regions().get(0).label(), regions);
        }
    }

    @Test
    void controlAndUnicodePadsStayUnresolved() {
        PackAttachmentReadbackProbe.Config config =
                PackAttachmentReadbackProbe.parseConfig(
                        "\u001cdepthtex0,\u2006colortex0",
                        "pond=\u001c0.1,0.2,0.3,0.4",
                        "\u0001afterCopy,compo\u017fiteHead,deferredEx\u0131t,compositeHead",
                        0, 4, 256);
        assertNotEquals(List.of("depthtex0", "colortex0"), config.targets());
        assertEquals("center", config.regions().get(0).label());
        assertEquals(EnumSet.of(PackAttachmentReadbackProbe.Point.COMPOSITE_HEAD),
                config.points());
    }
}

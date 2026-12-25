package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code PackAttachmentReadbackProbe.Config} froze its target and region
 * lists at the parse site but handed its working {@code EnumSet} of
 * capture points over bare, so any holder could add or remove a point
 * after parsing and change which frame points the armed probe captures
 * at, while the other two tables refused the same write. All three
 * tables are now frozen in the record itself, the points copy keeping
 * {@code EnumSet}'s capture-order iteration.
 */
class PackAttachmentReadbackConfigFrozenTableContractTest {

    @Test
    void parsedPointsAreFrozenInCaptureOrder() {
        PackAttachmentReadbackProbe.Config config = PackAttachmentReadbackProbe.parseConfig(
                "colortex0", "centre=0.4,0.4,0.6,0.6", "compositeHead,afterCopy", 0, 4, 256);

        assertEquals(List.of("colortex0"), config.targets());
        assertEquals(1, config.regions().size());
        // Named in reverse order, read back in capture (enum) order.
        assertEquals(List.of(PackAttachmentReadbackProbe.Point.AFTER_COPY,
                        PackAttachmentReadbackProbe.Point.COMPOSITE_HEAD),
                List.copyOf(config.points()));

        assertThrows(UnsupportedOperationException.class,
                () -> config.points().add(PackAttachmentReadbackProbe.Point.BEFORE_HAND));
        assertThrows(UnsupportedOperationException.class,
                () -> config.points().remove(PackAttachmentReadbackProbe.Point.AFTER_COPY));
        assertThrows(UnsupportedOperationException.class,
                () -> config.targets().add("depthtex0"));
        assertThrows(UnsupportedOperationException.class,
                () -> config.regions().clear());
        assertEquals(EnumSet.of(PackAttachmentReadbackProbe.Point.AFTER_COPY,
                PackAttachmentReadbackProbe.Point.COMPOSITE_HEAD), config.points());
    }

    @Test
    void constructorCopiesEveryTableItIsHanded() {
        List<String> targets = new ArrayList<>(List.of("depthtex0"));
        List<PackAttachmentReadbackProbe.Region> regions = new ArrayList<>(
                List.of(new PackAttachmentReadbackProbe.Region("centre", 0.4f, 0.4f, 0.6f, 0.6f)));
        EnumSet<PackAttachmentReadbackProbe.Point> points =
                EnumSet.of(PackAttachmentReadbackProbe.Point.AFTER_COPY);

        PackAttachmentReadbackProbe.Config config =
                new PackAttachmentReadbackProbe.Config(targets, regions, points, 1, 2, 3);

        // The producer keeping and moving its working tables must not
        // move the installed configuration.
        targets.add("depthtex1");
        regions.clear();
        points.add(PackAttachmentReadbackProbe.Point.COMPOSITE_HEAD);

        assertEquals(List.of("depthtex0"), config.targets());
        assertEquals(1, config.regions().size());
        assertEquals(EnumSet.of(PackAttachmentReadbackProbe.Point.AFTER_COPY), config.points());
        assertThrows(UnsupportedOperationException.class, () -> config.points().clear());
    }

    @Test
    void defaultsStayWholeAndFrozen() {
        PackAttachmentReadbackProbe.Config config =
                PackAttachmentReadbackProbe.parseConfig(null, null, null, 0, 4, 256);

        assertEquals(List.of("depthtex0", "depthtex1", "depthtex2"), config.targets());
        assertEquals(1, config.regions().size());
        assertEquals(EnumSet.allOf(PackAttachmentReadbackProbe.Point.class), config.points());
        assertThrows(UnsupportedOperationException.class,
                () -> config.points().remove(PackAttachmentReadbackProbe.Point.AFTER_COPY));
    }
}

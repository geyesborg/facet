package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Contract for the CameraSection.of single-entry intern (issue #1822 next24):
 * repeated calls with an equal value return the shared instance, any component
 * difference (down to raw float bits) produces the correct fresh value, and
 * the section/fraction split itself is unchanged.
 */
class CameraSection1822Next24ContractTest {

    private static CameraPose pose(double x, double y, double z) {
        return new CameraPose(x, y, z, 0f, 0f);
    }

    @Test
    void splitMatchesFloorSectionsAndRemainders() {
        CameraSection s = CameraSection.of(pose(10.25, 64.5, -3.75));
        assertEquals(0, s.x());
        assertEquals(4, s.y());
        assertEquals(-1, s.z());
        assertEquals(10.25f, s.fracX());
        assertEquals(0.5f, s.fracY());
        assertEquals(12.25f, s.fracZ());
    }

    @Test
    void repeatedEqualPoseReturnsSameInstance() {
        CameraSection first = CameraSection.of(pose(100.5, 70.25, -200.75));
        CameraSection second = CameraSection.of(pose(100.5, 70.25, -200.75));
        assertSame(first, second);
    }

    @Test
    void singleEntryCellEvictsOnDifferentValue() {
        CameraSection a1 = CameraSection.of(pose(1.5, 2.5, 3.5));
        CameraSection.of(pose(17.5, 2.5, 3.5));
        CameraSection a2 = CameraSection.of(pose(1.5, 2.5, 3.5));
        assertNotSame(a1, a2);
        assertEquals(a1, a2);
        assertSame(a2, CameraSection.of(pose(1.5, 2.5, 3.5)));
    }

    @Test
    void tinyFractionDifferenceProducesFreshValue() {
        CameraSection a = CameraSection.of(pose(8.0, 8.0, 8.0));
        CameraSection b = CameraSection.of(pose(8.0 + 1.0 / 1024.0, 8.0, 8.0));
        assertNotSame(a, b);
        assertEquals((float) (8.0 + 1.0 / 1024.0), b.fracX());
    }

    @Test
    void negativeZeroFractionIsNotMergedWithPositiveZero() {
        CameraSection negative = CameraSection.of(pose(-0.0, 0.0, 0.0));
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(negative.fracX()));
        CameraSection positive = CameraSection.of(pose(0.0, 0.0, 0.0));
        assertNotSame(negative, positive);
        assertEquals(Float.floatToRawIntBits(0.0f), Float.floatToRawIntBits(positive.fracX()));
    }
}

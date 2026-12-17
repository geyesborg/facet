package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822: Lane2ImmediateRecorder.viewport packed its group viewport key as
 * {@code (x << 42) ^ (y << 21) ^ (width << 10) ^ height}. The shifted fields overlapped, so
 * distinct rectangles collided at realistic sizes - 1920x1080 and 1921x56 at the same origin
 * gave one key - and a batch offered after such a viewport change merged into the open group
 * and drew under the group's viewport. The key is now four exact 16-bit fields. These pins
 * judge {@code facet$viewportKey} by its return values.
 */
class Lane2ViewportKeyContractTest {

    private static long key(int x, int y, int width, int height) {
        return Lane2ImmediateRecorder.facet$viewportKey(x, y, width, height);
    }

    @Test
    void theReportedCollisionPairNowDiffers() {
        assertNotEquals(key(0, 0, 1920, 1080), key(0, 0, 1921, 56));
    }

    @Test
    void theSameRectangleGivesTheSameKey() {
        assertEquals(key(12, -7, 854, 480), key(12, -7, 854, 480));
    }

    @Test
    void eachFieldDiscriminatesOnItsOwn() {
        long base = key(100, 200, 1920, 1080);
        assertNotEquals(base, key(101, 200, 1920, 1080));
        assertNotEquals(base, key(100, 201, 1920, 1080));
        assertNotEquals(base, key(100, 200, 1921, 1080));
        assertNotEquals(base, key(100, 200, 1920, 1081));
    }

    @Test
    void negativeOriginsStayDistinct() {
        assertNotEquals(key(-1, 0, 640, 480), key(1, 0, 640, 480));
        assertNotEquals(key(0, -1, 640, 480), key(0, 1, 640, 480));
        assertNotEquals(key(-1, 0, 640, 480), key(0, -1, 640, 480));
        assertNotEquals(key(-1, -1, 640, 480), key(-2, -1, 640, 480));
    }

    @Test
    void boundarySizesStayDistinct() {
        Set<Long> keys = new HashSet<>();
        int[] sizes = {0, 65535};
        for (int w : sizes) {
            for (int h : sizes) {
                keys.add(key(0, 0, w, h));
            }
        }
        assertEquals(4, keys.size());
    }

    @Test
    void realisticRectanglesNeverCollide() {
        int[] origins = {-64, 0, 64};
        int[] sizes = {1, 56, 480, 640, 854, 1080, 1920, 1921, 4096};
        Set<Long> keys = new HashSet<>();
        int count = 0;
        for (int x : origins) {
            for (int y : origins) {
                for (int w : sizes) {
                    for (int h : sizes) {
                        assertTrue(keys.add(key(x, y, w, h)),
                                "collision at " + x + "," + y + " " + w + "x" + h);
                        count++;
                    }
                }
            }
        }
        assertEquals(count, keys.size());
    }
}

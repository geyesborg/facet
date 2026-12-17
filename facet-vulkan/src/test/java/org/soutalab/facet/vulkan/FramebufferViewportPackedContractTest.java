package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822: the packed viewport form went stale or truncated. {@code set()} range-checked only
 * width/height, packed x/y unchecked while the decode sign-extends 16 bits, and an invalid or
 * oversize size left the previous packed rectangle marked seen while the raw fields moved, so
 * {@code currentViewport()} served the stale rectangle. These cases pin the matrix: negative
 * size leaves state unchanged (GL INVALID_VALUE), an unrepresentable rectangle updates the raw
 * fields but clears {@code seen} so {@code packed()} answers -1, and {@code initialize()}
 * clears {@code seen} too.
 */
class FramebufferViewportPackedContractTest {

    private final FramebufferViewportState viewport = FramebufferViewportState.current();
    private int[] before;
    private boolean seenBefore;

    @BeforeEach
    void save() {
        this.before = new int[] {this.viewport.x(), this.viewport.y(),
                this.viewport.width(), this.viewport.height()};
        this.seenBefore = this.viewport.seen();
    }

    @AfterEach
    void restore() {
        if (this.seenBefore) {
            this.viewport.set(this.before[0], this.before[1], this.before[2], this.before[3]);
        } else {
            this.viewport.initialize(this.before[0], this.before[1], this.before[2], this.before[3]);
        }
    }

    private static long pack(int x, int y, int width, int height) {
        return ((long) (x & 0xFFFF) << 48) | ((long) (y & 0xFFFF) << 32)
                | ((long) (width & 0xFFFF) << 16) | (height & 0xFFFF);
    }

    @Test
    void representableRectanglesPackExactlyIncludingSignedEdges() {
        this.viewport.set(10, 20, 640, 480);
        assertTrue(this.viewport.seen());
        assertEquals(pack(10, 20, 640, 480), this.viewport.packed());

        this.viewport.set(-32768, 32767, 65535, 0);
        assertTrue(this.viewport.seen());
        assertEquals(pack(-32768, 32767, 65535, 0), this.viewport.packed());
    }

    @Test
    void negativeSizeLeavesStateUnchanged() {
        this.viewport.set(10, 20, 640, 480);
        long packed = this.viewport.packed();
        long version = this.viewport.version();

        this.viewport.set(1, 2, -1, 480);
        this.viewport.set(1, 2, 640, -1);

        assertEquals(10, this.viewport.x());
        assertEquals(20, this.viewport.y());
        assertEquals(640, this.viewport.width());
        assertEquals(480, this.viewport.height());
        assertTrue(this.viewport.seen());
        assertEquals(packed, this.viewport.packed());
        assertEquals(version, this.viewport.version());
    }

    @Test
    void unrepresentableRectangleClearsSeenInsteadOfTruncatingOrGoingStale() {
        this.viewport.set(10, 20, 640, 480);

        // x past the signed 16-bit decode range used to read back as a negative x.
        this.viewport.set(40000, 20, 640, 480);
        assertEquals(40000, this.viewport.x(), "raw fields still move");
        assertFalse(this.viewport.seen());
        assertEquals(-1L, this.viewport.packed());

        this.viewport.set(10, -40000, 640, 480);
        assertFalse(this.viewport.seen());
        assertEquals(-1L, this.viewport.packed());

        // Oversize width/height used to leave the previous packed rectangle seen.
        this.viewport.set(10, 20, 640, 480);
        assertTrue(this.viewport.seen());
        this.viewport.set(10, 20, 65536, 480);
        assertEquals(65536, this.viewport.width());
        assertFalse(this.viewport.seen());
        assertEquals(-1L, this.viewport.packed());
        this.viewport.set(10, 20, 640, 65536);
        assertFalse(this.viewport.seen());
        assertEquals(-1L, this.viewport.packed());

        // A representable rectangle again re-arms the packed form.
        this.viewport.set(10, 20, 640, 480);
        assertTrue(this.viewport.seen());
        assertEquals(pack(10, 20, 640, 480), this.viewport.packed());
    }

    @Test
    void initializeClearsSeen() {
        this.viewport.set(10, 20, 640, 480);
        assertTrue(this.viewport.seen());

        this.viewport.initialize(0, 0, 1280, 720);
        assertEquals(1280, this.viewport.width());
        assertFalse(this.viewport.seen());
        assertEquals(-1L, this.viewport.packed());
    }
}

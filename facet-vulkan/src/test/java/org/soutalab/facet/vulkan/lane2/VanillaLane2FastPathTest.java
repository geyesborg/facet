package org.soutalab.facet.vulkan.lane2;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.vulkan.hal.FrameLinearRingAccess;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The SoA append contract of {@link VanillaLane2FastPath} over a fake ring. */
class VanillaLane2FastPathTest {

    /** A bump-allocating fake ring over one heap buffer, honouring the access seam only. */
    private static final class FakeRing implements FrameLinearRingAccess {
        private final ByteBuffer memory;
        private final long base;
        private long used;

        FakeRing(int capacity) {
            this.memory = MemoryUtil.memAlloc(capacity);
            this.base = MemoryUtil.memAddress(this.memory);
        }

        @Override public int slots() { return 1; }
        @Override public long slotCapacity(int slot) { return this.memory.capacity(); }

        @Override public long alloc(int slot, long size, long alignment) {
            long aligned = (this.used + alignment - 1) & -alignment;
            if (aligned + size > this.memory.capacity()) {
                return -1L;
            }
            this.used = aligned + size;
            return aligned;
        }

        @Override public long used(int slot) { return this.used; }
        @Override public long mappedAddress(int slot, long offset) { return this.base + offset; }

        byte byteAt(long offset) { return MemoryUtil.memGetByte(this.base + offset); }
        void free() { MemoryUtil.memFree(this.memory); }
    }

    @Test
    void appendsBytesAndSoaRow() {
        FakeRing ring = new FakeRing(4096);
        ByteBuffer source = MemoryUtil.memAlloc(64);
        try {
            long sourceAddress = MemoryUtil.memAddress(source);
            for (int i = 0; i < 64; i++) {
                MemoryUtil.memPutByte(sourceAddress + i, (byte) i);
            }
            VanillaLane2FastPath path = new VanillaLane2FastPath();
            assertTrue(path.append(ring, 0, 0x1122334455667788L, sourceAddress, 4, 16, 2, 7));
            assertEquals(1, path.size());
            assertEquals(0x1122334455667788L, path.stateKey(0));
            assertEquals(0, path.offset(0));
            assertEquals(4, path.vertexCount(0));
            assertEquals(2, path.formatId(0));
            assertEquals(7, path.drawMode(0));
            assertEquals(16, path.stride(0));
            assertEquals(63, ring.byteAt(path.offset(0) + 63));
            assertEquals(1, path.appended());
            assertEquals(0, path.refused());
        } finally {
            MemoryUtil.memFree(source);
            ring.free();
        }
    }

    @Test
    void refusesWhenRingIsFullAndWritesNoRow() {
        FakeRing ring = new FakeRing(64);
        ByteBuffer source = MemoryUtil.memAlloc(256);
        try {
            long sourceAddress = MemoryUtil.memAddress(source);
            VanillaLane2FastPath path = new VanillaLane2FastPath();
            assertFalse(path.append(ring, 0, 1L, sourceAddress, 16, 16, 1, 4));
            assertEquals(0, path.size());
            assertEquals(1, path.refused());
        } finally {
            MemoryUtil.memFree(source);
            ring.free();
        }
    }

    @Test
    void drainsWorldThenGuiInAppendOrder() {
        FakeRing ring = new FakeRing(8192);
        ByteBuffer source = MemoryUtil.memAlloc(64);
        try {
            long sourceAddress = MemoryUtil.memAddress(source);
            VanillaLane2FastPath path = new VanillaLane2FastPath();
            assertTrue(path.append(ring, 0, 11L, sourceAddress, 2, 16, 1, 4));
            assertTrue(path.append(ring, 0, 22L, sourceAddress, 3, 16, 2, 7));
            path.markWorldEnd();
            assertTrue(path.append(ring, 0, 33L, sourceAddress, 4, 16, 6, 4));
            java.util.List<Long> replayed = new java.util.ArrayList<>();
            VanillaLane2FastPath.ReplaySink sink = (key, address, count, stride, formatId, drawMode) -> {
                replayed.add(key);
                assertEquals(ring.mappedAddress(0, path.offset(replayed.size() - 1)), address);
            };
            assertEquals(2, path.drainWorld(ring, 0, sink));
            assertEquals(java.util.List.of(11L, 22L), replayed);
            // A second world drain in the same frame replays nothing.
            assertEquals(0, path.drainWorld(ring, 0, sink));
            assertEquals(1, path.drainGui(ring, 0, sink));
            assertEquals(java.util.List.of(11L, 22L, 33L), replayed);
            // The GUI drain closed the frame.
            assertEquals(0, path.size());
            assertEquals(0, path.worldEndIndex());
        } finally {
            MemoryUtil.memFree(source);
            ring.free();
        }
    }

    /** A snapshot whose every field carries {@code marker}, so a mix-up between rows is visible in any field. */
    private static VanillaLane2FastPath.StateSnapshot snapshot(long stateKey, int texture, int marker) {
        int[] state = new int[16];
        java.util.Arrays.fill(state, marker);
        float[] projection = new float[16];
        java.util.Arrays.fill(projection, marker);
        float[] modelView = new float[16];
        java.util.Arrays.fill(modelView, marker + 100);
        return new VanillaLane2FastPath.StateSnapshot(
                stateKey, state, texture, null,
                projection, modelView, null, 0x935E,
                null, null, null, null, null, null, 0, null,
                null, false, false, 0.0f, 0.0f,
                0, 0, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 1.0f,
                0L, -1L, null, false);
    }

    /**
     * The mixed-state contract the direct executor stands on: two batches offered
     * under different GL states inside one window keep their own snapshots - by
     * identity and by value - in append order, across both window drains. This is
     * the case the re-offer replay got wrong by rebuilding state from the live
     * mirrors at replay time (the second batch's state overwrote the first's).
     */
    @Test
    void mixedStatesInOneWindowKeepTheirOwnSnapshots() {
        FakeRing ring = new FakeRing(8192);
        ByteBuffer source = MemoryUtil.memAlloc(64);
        try {
            long sourceAddress = MemoryUtil.memAddress(source);
            VanillaLane2FastPath path = new VanillaLane2FastPath();
            VanillaLane2FastPath.StateSnapshot first = snapshot(101L, 7, 1);
            VanillaLane2FastPath.StateSnapshot second = snapshot(202L, 9, 2);
            assertTrue(path.append(ring, 0, 11L, sourceAddress, 2, 16, 1, 4, first));
            assertTrue(path.append(ring, 0, 22L, sourceAddress, 2, 16, 1, 4, second));
            path.markWorldEnd();
            // A snapshot-less row (the legacy append) reports no snapshot.
            assertTrue(path.append(ring, 0, 33L, sourceAddress, 2, 16, 6, 4));
            assertEquals(null, path.snapshot(2));

            java.util.List<Integer> executed = new java.util.ArrayList<>();
            VanillaLane2FastPath.RowSink sink = (row, address) -> {
                executed.add(row);
                VanillaLane2FastPath.StateSnapshot snap = path.snapshot(row);
                if (row == 0) {
                    org.junit.jupiter.api.Assertions.assertSame(first, snap);
                    assertEquals(101L, snap.stateKey);
                    assertEquals(7, snap.texture);
                    assertEquals(1, snap.state[3]);
                    assertEquals(1.0f, snap.projection[5]);
                } else if (row == 1) {
                    org.junit.jupiter.api.Assertions.assertSame(second, snap);
                    assertEquals(202L, snap.stateKey);
                    assertEquals(9, snap.texture);
                    assertEquals(2, snap.state[3]);
                    assertEquals(102.0f, snap.modelView[5]);
                } else {
                    assertEquals(null, snap);
                }
            };
            assertEquals(2, path.drainWorldRows(ring, 0, sink));
            assertEquals(java.util.List.of(0, 1), executed);
            assertEquals(1, path.drainGuiRows(ring, 0, sink));
            assertEquals(java.util.List.of(0, 1, 2), executed);
            // The GUI drain closed the frame and released the snapshot references.
            assertEquals(0, path.size());
        } finally {
            MemoryUtil.memFree(source);
            ring.free();
        }
    }

    @Test
    void windowsAndReset() {
        FakeRing ring = new FakeRing(8192);
        ByteBuffer source = MemoryUtil.memAlloc(64);
        try {
            long sourceAddress = MemoryUtil.memAddress(source);
            VanillaLane2FastPath path = new VanillaLane2FastPath();
            assertTrue(path.append(ring, 0, 1L, sourceAddress, 2, 16, 1, 4));
            assertTrue(path.append(ring, 0, 2L, sourceAddress, 2, 16, 1, 4));
            path.markWorldEnd();
            assertTrue(path.append(ring, 0, 3L, sourceAddress, 2, 16, 6, 4));
            assertEquals(3, path.size());
            assertEquals(2, path.worldEndIndex());
            // Second row starts after the first row's 32 bytes, 16-aligned.
            assertEquals(32, path.offset(1));
            path.reset();
            assertEquals(0, path.size());
            assertEquals(0, path.worldEndIndex());
            assertEquals(3, path.appended());
        } finally {
            MemoryUtil.memFree(source);
            ring.free();
        }
    }
}

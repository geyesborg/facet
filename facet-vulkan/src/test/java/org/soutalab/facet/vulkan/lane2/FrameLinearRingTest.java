package org.soutalab.facet.vulkan.lane2;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The vanilla linear ring's stream contract (final-form Step 4): commands
 * append in accept order with their byte spans laid end to end, each command
 * carries the offer's own 64-bit state key, and the frame's two window marks -
 * world end, GUI end - are taken at most once each, at the first call, so the
 * window a command belongs to is read off its index against the marks. A
 * frame turnover snapshots the finished frame's readings before it resets, so
 * the frame that just ended stays readable at the boundary.
 */
class FrameLinearRingTest {

    @Test
    void commandsAppendInAcceptOrderWithEndToEndByteSpans() {
        FrameLinearRing ring = new FrameLinearRing();
        ring.beginFrame(1L);
        assertEquals(0, ring.append(0x1122L, 3, 7, 4, 28));
        assertEquals(1, ring.append(0x3344L, 5, 4, 2, 28));
        assertEquals(2, ring.size());
        assertEquals(0, ring.byteOffsetAt(0));
        assertEquals(112, ring.byteLengthAt(0));
        assertEquals(112, ring.byteOffsetAt(1), "the second span starts where the first ended");
        assertEquals(56, ring.byteLengthAt(1));
        assertEquals(168, ring.byteSize());
        assertEquals(0x1122L, ring.stateKeyAt(0));
        assertEquals(0x3344L, ring.stateKeyAt(1));
        assertEquals(3, ring.formatIdAt(0));
        assertEquals(7, ring.drawModeAt(0));
        assertEquals(4, ring.vertexCountAt(0));
        assertEquals(2, ring.vertexCountAt(1));
    }

    @Test
    void windowMarksAreTakenOnceEachInOrder() {
        FrameLinearRing ring = new FrameLinearRing();
        ring.beginFrame(1L);
        ring.append(1L, 1, 7, 4, 28);
        ring.append(2L, 1, 7, 4, 28);
        ring.markWorldEnd();
        assertEquals(2, ring.worldEndIndex(), "the world window is the commands before the mark");
        assertEquals(1, ring.closedWindows());
        ring.append(3L, 1, 7, 4, 28);
        ring.markWorldEnd();
        assertEquals(2, ring.worldEndIndex(), "a second world mark in one frame moves nothing");
        ring.markGuiEnd();
        assertEquals(3, ring.guiEndIndex());
        assertEquals(2, ring.closedWindows());
        ring.markGuiEnd();
        assertEquals(3, ring.guiEndIndex(), "a second GUI mark in one frame moves nothing");
    }

    @Test
    void aFrameWithoutAWorldPassClosesOnlyTheGuiWindow() {
        FrameLinearRing ring = new FrameLinearRing();
        ring.beginFrame(1L);
        ring.append(1L, 1, 7, 4, 28);
        ring.markGuiEnd();
        assertEquals(-1, ring.worldEndIndex(), "a menu frame has no world window");
        assertEquals(1, ring.guiEndIndex());
        assertEquals(1, ring.closedWindows());
    }

    @Test
    void beginFrameSnapshotsTheFinishedFrameAndResets() {
        FrameLinearRing ring = new FrameLinearRing();
        ring.beginFrame(1L);
        ring.append(1L, 1, 7, 4, 28);
        ring.append(2L, 1, 7, 2, 28);
        ring.markWorldEnd();
        ring.markGuiEnd();
        ring.beginFrame(2L);
        assertEquals(2L, ring.frameId());
        assertEquals(0, ring.size());
        assertEquals(0, ring.byteSize());
        assertEquals(-1, ring.worldEndIndex());
        assertEquals(-1, ring.guiEndIndex());
        assertEquals(2, ring.lastFrameSize(), "the finished frame stays readable after the turnover");
        assertEquals(168, ring.lastFrameByteSize());
        assertEquals(2, ring.lastFrameClosedWindows());
    }

    @Test
    void theStreamGrowsPastItsInitialCapacity() {
        FrameLinearRing ring = new FrameLinearRing();
        ring.beginFrame(1L);
        for (int i = 0; i < 2100; i++) {
            ring.append(i, 1, 7, 1, 28);
        }
        assertEquals(2100, ring.size());
        assertEquals(2099 * 28, ring.byteOffsetAt(2099));
        assertEquals(2099L, ring.stateKeyAt(2099));
        assertEquals(2100 * 28, ring.byteSize());
    }
}

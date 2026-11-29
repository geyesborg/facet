package org.soutalab.celtium.vulkan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;

/**
 * The fade-out rule of the alpha-aware expansion
 * ({@link TopologyIndexEmitter#indexCount(int, int, TopologyIndexEmitter.VertexAlpha)}):
 * in a line strip or loop, a segment whose far end has alpha 0 while its near end is still
 * visible is a pen move, not an edge, and is dropped; everything else - above all the fade-in
 * segments that follow it, which are real edges - is kept.
 * <p>
 * The centrepiece is the block-selection outline's own stream, reconstructed from the game's
 * bytecode and confirmed byte-for-byte against the stream the renderer receives (the
 * line-stream dump's 48 batches): eighteen vertices whose alpha column is
 * {@code 0, 102 x10, 0, 102, 0, 102, 0, 102, 0}. Its four fade-out segments are the retraced
 * top-left edge, the two face diagonals and the closing pen-up; its twelve real edges must all
 * survive, because the outline is the picture this rule exists to leave intact.
 */
class TopologyIndexEmitterFadeOutTest {

    /** The selection outline's alpha column, v0..v17 (102 = the game's 0.4 alpha as a byte). */
    private static final int[] SELECTION_ALPHAS =
            {0, 102, 102, 102, 102, 102, 102, 102, 102, 102, 102, 0, 102, 0, 102, 0, 102, 0};

    private static TopologyIndexEmitter.VertexAlpha alphas(int... values) {
        return vertexIndex -> values[vertexIndex];
    }

    /** Expands through the alpha-aware emitter into native scratch and reads the sequence back. */
    private static int[] expand(int glMode, int vertexCount, int baseVertex,
            TopologyIndexEmitter.VertexAlpha alpha) {
        int count = TopologyIndexEmitter.indexCount(glMode, vertexCount, alpha);
        assertTrue(count >= 0, "mode " + glMode + " count " + vertexCount + " was refused");
        long address = MemoryUtil.nmemAlloc(Math.max(count, 1) * 4L);
        try {
            int written = TopologyIndexEmitter.writeIndices(glMode, vertexCount, baseVertex, address, alpha);
            assertEquals(count, written, "written count disagrees with the alpha-aware indexCount");
            int[] result = new int[count];
            for (int i = 0; i < count; i++) {
                result[i] = MemoryUtil.memGetInt(address + (long) i * 4L);
            }
            return result;
        } finally {
            MemoryUtil.nmemFree(address);
        }
    }

    @Test
    void thePredicateNamesExactlyTheFadeOutShape() {
        assertTrue(TopologyIndexEmitter.isFadeOutSegment(102, 0));
        assertTrue(TopologyIndexEmitter.isFadeOutSegment(1, 0));
        assertTrue(TopologyIndexEmitter.isFadeOutSegment(255, 0));
        assertFalse(TopologyIndexEmitter.isFadeOutSegment(0, 102), "a fade-in is a real edge");
        assertFalse(TopologyIndexEmitter.isFadeOutSegment(102, 102), "a held alpha is a real edge");
        assertFalse(TopologyIndexEmitter.isFadeOutSegment(0, 0), "an invisible pair is not a fade-out");
        assertFalse(TopologyIndexEmitter.isFadeOutSegment(102, 1), "a fade that stops above zero stays");
    }

    @Test
    void theSelectionOutlineLosesOnlyItsPenMoves() {
        int[] expanded = expand(GL11.GL_LINE_STRIP, 18, 0, alphas(SELECTION_ALPHAS));
        // The classic expansion is 34 indices; the four fade-out segments (v10->v11, v12->v13,
        // v14->v15, v16->v17) take eight of them away.
        assertEquals(26, expanded.length);
        assertArrayEquals(new int[] {
                0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10,
                11, 12, 13, 14, 15, 16}, expanded);
        // The twelve edges of the box, named so a regression says which one went missing:
        // bottom (1-2, 2-3, 3-4, 4-5), left-front vertical (5-6), top (6-7, 7-8, 8-9, 9-10),
        // and the three fade-in verticals (11-12, 13-14, 15-16).
        int[][] edges = {{1, 2}, {2, 3}, {3, 4}, {4, 5}, {5, 6}, {6, 7}, {7, 8}, {8, 9},
                {9, 10}, {11, 12}, {13, 14}, {15, 16}};
        for (int[] edge : edges) {
            boolean present = false;
            for (int i = 0; i + 1 < expanded.length; i += 2) {
                present |= expanded[i] == edge[0] && expanded[i + 1] == edge[1];
            }
            assertTrue(present, "edge " + edge[0] + "->" + edge[1] + " was dropped");
        }
    }

    @Test
    void fadeInAndHeldSegmentsAreKept() {
        // 0 -> 102 fades in (a real edge), 102 -> 102 holds.
        assertArrayEquals(new int[] {0, 1, 1, 2},
                expand(GL11.GL_LINE_STRIP, 3, 0, alphas(0, 102, 102)));
        // 0 -> 0 is invisible but is not the fade-out shape; the rule leaves it alone.
        assertArrayEquals(new int[] {0, 1, 1, 2},
                expand(GL11.GL_LINE_STRIP, 3, 0, alphas(0, 0, 102)));
    }

    @Test
    void aStripOfOneFadeOutExpandsToNothing() {
        assertEquals(0, TopologyIndexEmitter.indexCount(
                GL11.GL_LINE_STRIP, 2, alphas(102, 0)));
        assertArrayEquals(new int[0], expand(GL11.GL_LINE_STRIP, 2, 0, alphas(102, 0)));
    }

    @Test
    void aLoopDropsItsFadeOutsIncludingTheClosingSegment() {
        // The closing segment runs v3 -> v0: 102 -> 0 fades out and drops, while the fade-in
        // that opens the loop (v0 -> v1, 0 -> 102) is an edge and stays.
        assertArrayEquals(new int[] {0, 1, 1, 2, 2, 3},
                expand(GL11.GL_LINE_LOOP, 4, 0, alphas(0, 102, 102, 102)));
        // A mid-loop fade-out drops, and the closing segment after it (0 -> 102) stays.
        assertArrayEquals(new int[] {0, 1, 1, 2, 3, 0},
                expand(GL11.GL_LINE_LOOP, 4, 0, alphas(102, 102, 102, 0)));
    }

    @Test
    void theBaseVertexShiftsTheKeptSegments() {
        assertArrayEquals(new int[] {
                100, 101, 101, 102, 102, 103, 103, 104, 104, 105, 105, 106, 106, 107, 107, 108,
                108, 109, 109, 110, 111, 112, 113, 114, 115, 116},
                expand(GL11.GL_LINE_STRIP, 18, 100, alphas(SELECTION_ALPHAS)));
    }

    @Test
    void aNullAlphaIsTheClassicExpansion() {
        assertArrayEquals(new int[] {0, 1, 1, 2, 2, 3},
                expand(GL11.GL_LINE_STRIP, 4, 0, null));
        assertEquals(TopologyIndexEmitter.indexCount(GL11.GL_LINE_LOOP, 7),
                TopologyIndexEmitter.indexCount(GL11.GL_LINE_LOOP, 7, null));
    }

    @Test
    void otherModesNeverConsultTheAlpha() {
        // An alpha column that would fade every segment changes nothing outside the line
        // strip/loop modes: a triangle strip's faded vertex still bounds area, and a line
        // list's pairs are independent draws, not a path with pen moves.
        TopologyIndexEmitter.VertexAlpha fading = alphas(102, 0, 102, 0, 102);
        assertEquals(TopologyIndexEmitter.indexCount(GL11.GL_TRIANGLE_STRIP, 5),
                TopologyIndexEmitter.indexCount(GL11.GL_TRIANGLE_STRIP, 5, fading));
        assertArrayEquals(new int[] {0, 1, 2, 3},
                expand(GL11.GL_LINES, 4, 0, alphas(102, 0, 102, 0)));
        assertEquals(TopologyIndexEmitter.indexCount(GL11.GL_QUADS, 4),
                TopologyIndexEmitter.indexCount(GL11.GL_QUADS, 4, fading));
    }

    @Test
    void refusalsSurviveTheAlphaAwareForm() {
        assertEquals(-1, TopologyIndexEmitter.indexCount(GL11.GL_LINE_STRIP, 1, alphas(102)));
        assertEquals(-1, TopologyIndexEmitter.indexCount(GL11.GL_LINE_LOOP, 1, alphas(102)));
        assertEquals(-1, TopologyIndexEmitter.indexCount(9999, 10, alphas(1, 1, 1, 1, 1, 1, 1, 1, 1, 1)));
        assertEquals(0, TopologyIndexEmitter.indexCount(GL11.GL_LINE_STRIP, 0, alphas()));
    }

    @Test
    void nativeAlphaReadsTheByteAtTheNamedOffset() {
        int stride = 16;
        long address = MemoryUtil.nmemAlloc(3L * stride);
        try {
            for (int vertex = 0; vertex < 3; vertex++) {
                for (int b = 0; b < stride; b++) {
                    MemoryUtil.memPutByte(address + (long) vertex * stride + b, (byte) 0);
                }
            }
            MemoryUtil.memPutByte(address + 15, (byte) 102);
            MemoryUtil.memPutByte(address + stride + 15, (byte) 0);
            MemoryUtil.memPutByte(address + 2L * stride + 15, (byte) 255);
            TopologyIndexEmitter.VertexAlpha alpha =
                    TopologyIndexEmitter.nativeAlpha(address, stride, 15);
            assertEquals(102, alpha.alphaAt(0));
            assertEquals(0, alpha.alphaAt(1));
            assertEquals(255, alpha.alphaAt(2), "the byte is read unsigned");
        } finally {
            MemoryUtil.nmemFree(address);
        }
    }

    @Test
    void countsAndWritesAgreeAcrossAlphaPatterns() {
        int[][] patterns = {
                {102, 102, 102, 102},
                {0, 0, 0, 0},
                {102, 0, 102, 0, 102, 0},
                {0, 102, 0, 102, 0},
                {255, 1, 0, 1, 255},
        };
        for (int[] pattern : patterns) {
            expand(GL11.GL_LINE_STRIP, pattern.length, 0, alphas(pattern));
            expand(GL11.GL_LINE_LOOP, pattern.length, 0, alphas(pattern));
        }
    }
}

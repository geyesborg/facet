package org.soutalab.facet.glcompat.recording;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL30;

/**
 * Contract for the fixed-size DRAW_BUFFERS command: the replay buffer holds eight
 * entries, so oversized or negative capture counts must be bounded before they can
 * overflow recording, processing, or replay and read into the next command.
 */
class DrawBuffersReplayBoundsContractTest {

    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;

    @Test
    void oversizedRecordedDrawBuffersClampsToEightThroughProcessor() {
        int[] source = new int[12];
        for (int i = 0; i < source.length; i++) {
            source[i] = GL_COLOR_ATTACHMENT0 + i;
        }
        CommandBuffer raw = new CommandBuffer();
        raw.writeDrawBuffers(source.length, IntBuffer.wrap(source));
        assertEquals(40, raw.size(), "the command stays one fixed-size record");

        raw.resetRead();
        CommandBuffer copied = new CommandBuffer();
        assertDoesNotThrow(() -> CommandBufferProcessor.copyCommand(raw, copied));
        assertEquals(40, copied.size());

        copied.resetRead();
        assertEquals(GLCommand.DRAW_BUFFERS, copied.readInt());
        assertEquals(8, copied.readInt(), "the recorded count is bounded to the record's eight slots");
        for (int i = 0; i < 8; i++) {
            assertEquals(GL_COLOR_ATTACHMENT0 + i, copied.readInt());
        }
        assertEquals(false, copied.hasRemaining());
    }

    @Test
    void negativeRecordedDrawBuffersRecordsNoEntriesWithoutOverflow() {
        CommandBuffer raw = new CommandBuffer();
        assertDoesNotThrow(() -> raw.writeDrawBuffers(-3, IntBuffer.wrap(new int[] {GL_COLOR_ATTACHMENT0})));
        assertEquals(40, raw.size());

        raw.resetRead();
        assertEquals(GLCommand.DRAW_BUFFERS, raw.readInt());
        assertEquals(0, raw.readInt());
        for (int i = 0; i < 8; i++) {
            assertEquals(0, raw.readInt());
        }
    }

    @Test
    void replayClampsAnOversizedCountInsteadOfOverflowingTheReplayBuffer() {
        ByteBuffer commands = BufferUtils.createByteBuffer(40);
        commands.putInt(GLCommand.DRAW_BUFFERS);
        commands.putInt(12);
        for (int i = 0; i < 8; i++) {
            commands.putInt(GL_COLOR_ATTACHMENT0 + i);
        }
        commands.flip();
        assertDoesNotThrow(() -> CommandBufferExecutor.execute(commands, null, null, null));
    }
}

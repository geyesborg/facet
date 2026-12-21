package org.soutalab.facet.glcompat.recording;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLSMTextures;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memGetInt;

/**
 * Display-list behavior for the pixel-unpack-buffer (offset) forms of
 * glTexImage2D and glTexSubImage2D (q-facet-v040-2447). The pixel source
 * is the bound PIXEL_UNPACK_BUFFER at execution time, so the commands
 * carry only scalars plus the 64-bit offset (stored as a hi/lo int pair;
 * the command stream has no long form) and record like any other
 * command. The GLSM entries record their RAW caller arguments before
 * the format/type remap, so the playback re-entry remaps exactly once.
 */
class TexOffsetDisplayListTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final long OFFSET = 0x1_0000_0020L;

    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780215;

    private LightStateRegister register;

    @BeforeEach
    void attach() {
        this.register = new LightStateRegister();
        DirectGlDispatcher.attachRegister(this.register);
    }

    @AfterEach
    void detach() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlDispatcher.attachRegister(null);
        this.register.close();
    }

    @Test
    void serializedFormsRoundTrip() {
        CommandRecorder recorder = new CommandRecorder();
        recorder.recordTexImage2DOffset(GL_TEXTURE_2D, 0, GL_RGBA, 4, 8, 0, GL_RGBA, GL_UNSIGNED_BYTE, OFFSET);
        recorder.recordTexSubImage2DOffset(GL_TEXTURE_2D, 0, 1, 2, 4, 8, GL_RGBA, GL_UNSIGNED_BYTE, OFFSET);
        assertEquals(2, recorder.getCommandCount());

        CommandBuffer out = new CommandBuffer();
        CommandBuffer raw = recorder.getBuffer();
        raw.resetRead();
        while (raw.hasRemaining()) {
            CommandBufferProcessor.copyCommand(raw, out);
        }
        assertEquals(88, out.size());

        long ptr = out.address();
        long end = ptr + out.size();
        int[] expected = {GLCommand.TEX_IMAGE_2D_OFFSET, GLCommand.TEX_SUB_IMAGE_2D_OFFSET};
        int i = 0;
        while (ptr < end) {
            int cmd = memGetInt(ptr);
            assertEquals(expected[i++], cmd, "opcode at stream index " + (i - 1));
            assertEquals(44, GLCommand.getCommandSize(cmd, ptr));
            ptr += GLCommand.getCommandSize(cmd, ptr);
        }
        assertEquals(expected.length, i);
        assertEquals(end, ptr, "size walk must end exactly at the buffer end");

        out.resetRead();
        assertEquals(GLCommand.TEX_IMAGE_2D_OFFSET, out.readInt());
        assertEquals(GL_TEXTURE_2D, out.readInt());
        assertEquals(0, out.readInt());
        assertEquals(GL_RGBA, out.readInt());
        assertEquals(4, out.readInt());
        assertEquals(8, out.readInt());
        assertEquals(0, out.readInt());
        assertEquals(GL_RGBA, out.readInt());
        assertEquals(GL_UNSIGNED_BYTE, out.readInt());
        assertEquals(1, out.readInt(), "offset hi word");
        assertEquals(0x20, out.readInt(), "offset lo word");

        recorder.free();
        out.free();
    }

    @Test
    void offsetFormsCompileAndReplayWithoutThrowing() {
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        assertDoesNotThrow(() -> {
            GLSMTextures.glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 4, 4, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
            GLSMTextures.glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 4, 4, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
        }, "recording the PBO offset forms into a display list must not throw");
        DisplayListManager.glEndList();

        assertDoesNotThrow(() -> DisplayListManager.glCallList(LIST_ID),
                "replaying the recorded PBO offset forms must not throw");
    }
}

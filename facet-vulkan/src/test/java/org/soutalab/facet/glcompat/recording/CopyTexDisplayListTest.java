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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memGetInt;

/**
 * Display-list behavior for the framebuffer-sourced copy commands
 * (q-facet-v040-2446): glCopyTexImage2D/1D and
 * glCopyTexSubImage2D/1D/3D. They carry only scalar parameters - the
 * pixel source is the framebuffer at execution time - so they record
 * like any other command, but were guarded by a recording-time
 * UnsupportedOperationException in GLSMTextures. The contract: inside
 * GL_COMPILE the calls are recorded without throwing, and glCallList
 * replays them through the GLSM entries without throwing.
 */
class CopyTexDisplayListTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_1D = 0x0DE0;
    private static final int GL_TEXTURE_3D = 0x806F;
    private static final int GL_RGBA = 0x1908;

    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780214;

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
        recorder.recordCopyTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 1, 2, 4, 8, 0);
        recorder.recordCopyTexSubImage2D(GL_TEXTURE_2D, 0, 3, 4, 5, 6, 7, 8);
        recorder.recordCopyTexImage1D(GL_TEXTURE_1D, 0, GL_RGBA, 1, 2, 4, 0);
        recorder.recordCopyTexSubImage1D(GL_TEXTURE_1D, 0, 3, 4, 5, 6);
        recorder.recordCopyTexSubImage3D(GL_TEXTURE_3D, 0, 1, 2, 3, 4, 5, 6, 7);
        assertEquals(5, recorder.getCommandCount());

        CommandBuffer out = new CommandBuffer();
        CommandBuffer raw = recorder.getBuffer();
        raw.resetRead();
        while (raw.hasRemaining()) {
            CommandBufferProcessor.copyCommand(raw, out);
        }
        assertEquals(36 + 36 + 32 + 28 + 40, out.size());

        int[] expected = {
            GLCommand.COPY_TEX_IMAGE_2D, GLCommand.COPY_TEX_SUB_IMAGE_2D, GLCommand.COPY_TEX_IMAGE_1D,
            GLCommand.COPY_TEX_SUB_IMAGE_1D, GLCommand.COPY_TEX_SUB_IMAGE_3D
        };
        long ptr = out.address();
        long end = ptr + out.size();
        int i = 0;
        while (ptr < end) {
            int cmd = memGetInt(ptr);
            assertEquals(expected[i++], cmd, "opcode at stream index " + (i - 1));
            ptr += GLCommand.getCommandSize(cmd, ptr);
        }
        assertEquals(expected.length, i);
        assertEquals(end, ptr, "size walk must end exactly at the buffer end");

        out.resetRead();
        assertEquals(GLCommand.COPY_TEX_IMAGE_2D, out.readInt());
        assertEquals(GL_TEXTURE_2D, out.readInt());
        assertEquals(0, out.readInt());
        assertEquals(GL_RGBA, out.readInt());
        assertEquals(1, out.readInt());
        assertEquals(2, out.readInt());
        assertEquals(4, out.readInt());
        assertEquals(8, out.readInt());
        assertEquals(0, out.readInt());
        assertEquals(GLCommand.COPY_TEX_SUB_IMAGE_2D, out.readInt());
        recorder.free();
        out.free();
    }

    @Test
    void copyTexCommandsCompileAndReplayWithoutThrowing() {
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        assertDoesNotThrow(() -> {
            GLSMTextures.glCopyTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 0, 0, 4, 4, 0);
            GLSMTextures.glCopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 0, 0, 4, 4);
            GLSMTextures.glCopyTexImage1D(GL_TEXTURE_1D, 0, GL_RGBA, 0, 0, 4, 0);
            GLSMTextures.glCopyTexSubImage1D(GL_TEXTURE_1D, 0, 0, 0, 0, 4);
            GLSMTextures.glCopyTexSubImage3D(GL_TEXTURE_3D, 0, 0, 0, 0, 0, 0, 4, 4);
        }, "recording the CopyTex family into a display list must not throw");
        DisplayListManager.glEndList();

        assertDoesNotThrow(() -> DisplayListManager.glCallList(LIST_ID),
                "replaying the recorded CopyTex family must not throw");
        assertFalse(DisplayListManager.isRecording());
    }
}

package org.soutalab.facet.glcompat.recording;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLSMTextures;
import org.soutalab.facet.glcompat.GLStateManager;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Display-list behavior for {@code glPixelStorei} and
 * {@code glBindMultiTextureEXT} (q-facet-v040-2445). Both are pure state
 * setters that were guarded by a recording-time
 * {@code UnsupportedOperationException} in GLSMTextures, so any mod
 * compiling them into a display list crashed at compile time. The
 * contract: inside GL_COMPILE the calls are recorded and live state is
 * left untouched; at glCallList the recorded values land (and the
 * multi-texture bind restores the previously active unit).
 */
class TextureStateDisplayListTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_PACK_ALIGNMENT = 0x0D05;
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE1 = 0x84C1;

    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780213;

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
        recorder.recordPixelStorei(GL_PACK_ALIGNMENT, 1);
        recorder.recordBindMultiTextureEXT(GL_TEXTURE1, GL_TEXTURE_2D, 0);
        assertEquals(2, recorder.getCommandCount());

        CommandBuffer out = new CommandBuffer();
        CommandBuffer raw = recorder.getBuffer();
        raw.resetRead();
        while (raw.hasRemaining()) {
            CommandBufferProcessor.copyCommand(raw, out);
        }
        assertEquals(28, out.size());

        long ptr = out.address();
        assertEquals(GLCommand.PIXEL_STORE_I, org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memGetInt(ptr));
        assertEquals(12, GLCommand.getCommandSize(GLCommand.PIXEL_STORE_I, ptr));
        ptr += 12;
        assertEquals(GLCommand.BIND_MULTI_TEXTURE_EXT, org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memGetInt(ptr));
        assertEquals(16, GLCommand.getCommandSize(GLCommand.BIND_MULTI_TEXTURE_EXT, ptr));

        out.resetRead();
        assertEquals(GLCommand.PIXEL_STORE_I, out.readInt());
        assertEquals(GL_PACK_ALIGNMENT, out.readInt());
        assertEquals(1, out.readInt());
        assertEquals(GLCommand.BIND_MULTI_TEXTURE_EXT, out.readInt());
        assertEquals(GL_TEXTURE1, out.readInt());
        assertEquals(GL_TEXTURE_2D, out.readInt());
        assertEquals(0, out.readInt());
        assertFalse(out.hasRemaining());

        recorder.free();
        out.free();
    }

    @Test
    void textureStateIsCompiledNotExecutedAndAppliesOnCall() {
        GLContextState ctx = GLStateManager.ctx();
        int alignmentBefore = ctx.pixelPackState.alignment();
        int activeUnitBefore = GLSMTextures.getActiveTextureUnit();

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        assertDoesNotThrow(() -> {
            GLSMTextures.glPixelStorei(GL_PACK_ALIGNMENT, 1);
            GLSMTextures.glBindMultiTextureEXT(GL_TEXTURE1, GL_TEXTURE_2D, 0);
        }, "recording these state setters into a display list must not throw");
        DisplayListManager.glEndList();

        assertEquals(alignmentBefore, ctx.pixelPackState.alignment(),
                "compile must not execute glPixelStorei");
        assertEquals(activeUnitBefore, GLSMTextures.getActiveTextureUnit(),
                "compile must not execute glBindMultiTextureEXT");

        try {
            DisplayListManager.glCallList(LIST_ID);

            assertEquals(1, ctx.pixelPackState.alignment());
            assertEquals(activeUnitBefore, GLSMTextures.getActiveTextureUnit(),
                    "playback of glBindMultiTextureEXT must restore the previously active unit");
        } finally {
            GLSMTextures.glPixelStorei(GL_PACK_ALIGNMENT, alignmentBefore);
            org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR.getError();
        }
    }
}

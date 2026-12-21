package org.soutalab.facet.glcompat.recording;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLSMTextures;
import org.soutalab.facet.glcompat.recording.commands.TexImage1DCmd;
import org.soutalab.facet.glcompat.recording.commands.TexImage3DCmd;
import org.soutalab.facet.glcompat.recording.commands.TexSubImage1DCmd;
import org.soutalab.facet.glcompat.recording.commands.TexSubImage3DCmd;
import org.soutalab.facet.glcompat.states.PixelStoreState;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Display-list behavior for the client pixel-data texture commands of
 * the 1D/3D family (q-facet-v040-2449): glTexImage1D, glTexImage3D
 * (ByteBuffer and IntBuffer spellings), glTexSubImage1D and
 * glTexSubImage3D. They were the last GLSMTextures entries still
 * throwing while a display list recorded; they now record as complex
 * commands modeled on the 2D pair, with the pixel data deep-copied at
 * record time. The contract: the snapshot is an independent copy, and
 * compiling the calls into a list and replaying them does not throw.
 */
class TexImage13DDisplayListTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_TEXTURE_1D = 0x0DE0;
    private static final int GL_TEXTURE_3D = 0x806F;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_UNSIGNED_INT = 0x1405;

    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780216;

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

    private static ByteBuffer pixels(int bytes) {
        ByteBuffer buf = BufferUtils.createByteBuffer(bytes);
        for (int i = 0; i < bytes; i++) {
            buf.put((byte) i);
        }
        buf.flip();
        return buf;
    }

    @Test
    void snapshotsAreIndependentCopies() {
        ByteBuffer source = pixels(16);
        TexImage1DCmd cmd = TexImage1DCmd.fromByteBuffer(
                GL_TEXTURE_1D, 0, GL_RGBA, 4, 0, GL_RGBA, GL_UNSIGNED_BYTE, source, PixelStoreState.DEFAULT);
        assertNotNull(cmd.pixels());
        assertEquals(16, cmd.pixels().remaining());
        source.put(0, (byte) 0x7F);
        assertEquals(0, cmd.pixels().get(0), "snapshot must not observe later writes to the source buffer");
        cmd.delete();

        IntBuffer ints = BufferUtils.createIntBuffer(8);
        for (int i = 0; i < 8; i++) {
            ints.put(i);
        }
        ints.flip();
        TexImage3DCmd cmd3 = TexImage3DCmd.fromIntBuffer(
                GL_TEXTURE_3D, 0, GL_RGBA, 2, 2, 2, 0, GL_RGBA, GL_UNSIGNED_INT, ints, PixelStoreState.DEFAULT);
        assertNotNull(cmd3.pixels());
        assertEquals(32, cmd3.pixels().remaining(), "8 ints snapshot to 32 bytes");
        cmd3.delete();

        TexSubImage1DCmd sub1 = TexSubImage1DCmd.fromByteBuffer(
                GL_TEXTURE_1D, 0, 0, 4, GL_RGBA, GL_UNSIGNED_BYTE, pixels(16), PixelStoreState.DEFAULT);
        assertEquals(16, sub1.pixels().remaining());
        sub1.delete();

        TexSubImage3DCmd sub3 = TexSubImage3DCmd.fromByteBuffer(
                GL_TEXTURE_3D, 0, 0, 0, 0, 2, 2, 2, GL_RGBA, GL_UNSIGNED_BYTE, pixels(32), PixelStoreState.DEFAULT);
        assertEquals(32, sub3.pixels().remaining());
        sub3.delete();
    }

    @Test
    void texImage13DFamilyCompilesAndReplaysWithoutThrowing() {
        IntBuffer ints = BufferUtils.createIntBuffer(8);
        for (int i = 0; i < 8; i++) {
            ints.put(i);
        }
        ints.flip();

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        assertDoesNotThrow(() -> {
            GLSMTextures.glTexImage1D(GL_TEXTURE_1D, 0, GL_RGBA, 4, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels(16));
            GLSMTextures.glTexImage3D(GL_TEXTURE_3D, 0, GL_RGBA, 2, 2, 2, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels(32));
            GLSMTextures.glTexImage3D(GL_TEXTURE_3D, 0, GL_RGBA, 2, 2, 2, 0, GL_RGBA, GL_UNSIGNED_INT, ints);
            GLSMTextures.glTexSubImage1D(GL_TEXTURE_1D, 0, 0, 4, GL_RGBA, GL_UNSIGNED_BYTE, pixels(16));
            GLSMTextures.glTexSubImage3D(GL_TEXTURE_3D, 0, 0, 0, 0, 2, 2, 2, GL_RGBA, GL_UNSIGNED_BYTE, pixels(32));
        }, "recording the 1D/3D pixel-data forms into a display list must not throw");
        DisplayListManager.glEndList();

        assertDoesNotThrow(() -> DisplayListManager.glCallList(LIST_ID),
                "replaying the recorded 1D/3D pixel-data forms must not throw");
    }
}

package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL15;
import org.soutalab.facet.glcompat.GLSMBuffers;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutorTest.FakeSink;

/**
 * {@code nglMapBuffer} is the native-address spelling of the same map
 * {@code glMapBuffer} performs, but it skipped the map preamble: a write
 * map through it never recorded the buffer in {@code writeMappedBuffers}
 * and never invalidated FFP derived data, so {@code glUnmapBuffer} had
 * nothing to notify when the writes landed. Both spellings now run the
 * one preamble; a read-only map still records nothing.
 */
final class NglMapBufferBookkeepingContractTest {

    /** Ids far outside every counter in play: never gen'd through the store. */
    private static final int WRITE_MAPPED = 1_700_601;
    private static final int READ_MAPPED = 1_700_602;

    @BeforeEach
    void connectSingleton() {
        DirectGlExecutor.EXECUTOR.setSink(new FakeSink());
    }

    @AfterEach
    void disconnectSingleton() {
        GLStateManager.ctx().writeMappedBuffers.remove(WRITE_MAPPED);
        GLStateManager.ctx().writeMappedBuffers.remove(READ_MAPPED);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        DirectGlExecutor.EXECUTOR.setSink(null);
    }

    @Test
    void nglWriteMapRecordsTheBufferAndReadOnlyMapDoesNot() {
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, WRITE_MAPPED);
        GLSMBuffers.nglMapBuffer(GL15.GL_ARRAY_BUFFER, GL15.GL_WRITE_ONLY);
        assertTrue(GLStateManager.ctx().writeMappedBuffers.contains(WRITE_MAPPED),
                "a write map through nglMapBuffer must be recorded like glMapBuffer's, "
                        + "or unmap cannot invalidate derived data for the writes");

        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, READ_MAPPED);
        GLSMBuffers.nglMapBuffer(GL15.GL_ARRAY_BUFFER, GL15.GL_READ_ONLY);
        assertFalse(GLStateManager.ctx().writeMappedBuffers.contains(READ_MAPPED),
                "a read-only map writes nothing, so it records nothing");
    }
}

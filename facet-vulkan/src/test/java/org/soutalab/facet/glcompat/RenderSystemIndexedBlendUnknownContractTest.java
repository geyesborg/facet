package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822: RenderSystem.blendFuncSeparatei writes per-buffer blend factors through the
 * executor; like GLSMBlend.glBlendFuncSeparatei it must mark the cached blend function
 * unknown, or a later unindexed re-set matching the cache is elided and the buffers
 * stay diverged instead of broadcasting back to uniform.
 */
class RenderSystemIndexedBlendUnknownContractTest {

    @BeforeEach
    void clearUnknown() {
        GLStateManager.getBlendState().clearFuncUnknownState();
    }

    @AfterEach
    void restoreUnknown() {
        GLStateManager.getBlendState().clearFuncUnknownState();
    }

    @Test
    void indexedWriteBeyondBufferZeroMarksCachedFuncUnknown() {
        assertFalse(GLStateManager.getBlendState().isFuncUnknown());
        RenderSystem.blendFuncSeparatei(2, GL11.GL_ONE, GL11.GL_ZERO,
                GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        assertTrue(GLStateManager.getBlendState().isFuncUnknown(),
                "per-buffer write the cache does not hold must mark the cached func unknown");
    }

    @Test
    void indexedWriteToBufferZeroMarksCachedFuncUnknown() {
        assertFalse(GLStateManager.getBlendState().isFuncUnknown());
        RenderSystem.blendFuncSeparatei(0, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                GL11.GL_ONE, GL11.GL_ZERO);
        assertTrue(GLStateManager.getBlendState().isFuncUnknown(),
                "buffer-0 write bypassing the cache must mark the cached func unknown");
    }
}

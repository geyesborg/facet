package org.soutalab.facet.vulkan;

import java.lang.reflect.Field;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Issue #6554: {@link FramebufferAttachmentTable#textureDeleted(int)} had no production
 * caller, so a deleted texture stayed recorded as a framebuffer attachment - forward colour
 * and depth maps, MRT slots and reverse lookup maps - and the self-healing resolutions kept
 * answering (or resurrecting) a dead attachment. Both deletion settles clear the table now:
 * the raw {@code glDeleteTextures} route through
 * {@link CaptureUploadContext#deleteTextureRecords(int)}, and the executor route through
 * {@code DirectGlResourceStore.deleteTextures} (GLSM's deferred-delete flush).
 */
class FramebufferAttachmentTextureDeletedRoutingContractTest {

    // Names far above the Integer cache and neighbouring tests', so the shared
    // singletons cannot collide with them.
    private static final int FBO = 1_514_001;
    private static final int TEX_COLOR = 1_515_001;
    private static final int TEX_DEPTH = 1_515_002;

    @AfterEach
    void forgetRecords() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.framebufferDeleted(FBO);
        table.textureDeleted(TEX_COLOR);
        table.textureDeleted(TEX_DEPTH);
    }

    @Test
    void rawGlDeleteTexturesSettlesTheAttachmentTable() throws Exception {
        Object previous = installedField().get(null);
        installedField().set(null, newCaptureEntry());
        try {
            FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
            table.attachColor(FBO, 0, TEX_COLOR);
            table.attachDepth(FBO, TEX_DEPTH);

            long names = MemoryUtil.nmemAlloc(2L * Integer.BYTES);
            try {
                MemoryUtil.memPutInt(names, TEX_COLOR);
                MemoryUtil.memPutInt(names + Integer.BYTES, TEX_DEPTH);
                DirectGlCaptureEntry.deleteObjects("glDeleteTextures", 2, names);
            } finally {
                MemoryUtil.nmemFree(names);
            }

            assertEquals(0, table.colorTexture(FBO),
                    "the deleted colour texture must not stay a framebuffer attachment");
            assertEquals(0, table.depthTexture(FBO),
                    "the deleted depth texture must not stay a framebuffer attachment");
            assertFalse(table.attachesColor(FBO, TEX_COLOR));
            assertEquals(0, table.framebufferForColorTexture(TEX_COLOR),
                    "the colour reverse lookup must not resurrect the deleted attachment");
            assertEquals(0, table.framebufferForDepthTexture(TEX_DEPTH),
                    "the depth reverse lookup must not resurrect the deleted attachment");
        } finally {
            installedField().set(null, previous);
        }
    }

    @Test
    void executorDeleteTexturesSettlesTheAttachmentTable() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO, 0, TEX_COLOR);
        table.attachDepth(FBO, TEX_DEPTH);

        DirectGlExecutor.EXECUTOR.deleteTextures(TEX_COLOR);
        DirectGlExecutor.EXECUTOR.deleteTextures(TEX_DEPTH);
        // The raw and executor routes can both settle the same name; a repeated delete is harmless.
        DirectGlExecutor.EXECUTOR.deleteTextures(TEX_COLOR);

        assertEquals(0, table.colorTexture(FBO),
                "the executor's deletion must clear the colour attachment record");
        assertEquals(0, table.depthTexture(FBO),
                "the executor's deletion must clear the depth attachment record");
        assertFalse(table.attachesColor(FBO, TEX_COLOR));
        assertEquals(0, table.framebufferForColorTexture(TEX_COLOR),
                "the colour reverse lookup must not resurrect the deleted attachment");
        assertEquals(0, table.framebufferForDepthTexture(TEX_DEPTH),
                "the depth reverse lookup must not resurrect the deleted attachment");
    }

    private static DirectGlCaptureEntry newCaptureEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        return ctor.newInstance();
    }

    private static Field installedField() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        return installed;
    }
}

package org.soutalab.celtium.glcompat;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL30;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The framebuffer-attachment half of the texture lifetime rules (rewrite-regression audit
 * pre-0.2 item W8).
 *
 * <p>The rule is GL's bookkeeping, kept by {@link GLSMTextureLifetime}: a texture attached to a
 * framebuffer slot is referenced by that slot, re-attaching the same texture to the same slot
 * is not a second reference, and detaching (attaching 0, or deleting the framebuffer) drops the
 * reference. A texture whose deletion was deferred while attached stays in the
 * {@code DEFERRED_ATTACHED} state until its <em>last</em> slot drops it, and only then is its
 * release scheduled; a deferred texture with no attachment is scheduled at once. Deleting a
 * framebuffer also unbinds it: a draw/read binding left pointing at a deleted name would read
 * another framebuffer's attachments.
 *
 * <p>The deferred state and the reference counts are the state machine's private ledgers, so
 * they are read by reflection; everything else goes through the package's own entry points
 * ({@code trackFramebufferAttachment}, {@code markDeferred}, {@code glDeleteFramebuffers})
 * against the lazily created primary context state, with ids far outside any other test's
 * range, and every ledger entry this test creates is removed again afterwards.
 */
class FramebufferAttachmentLifetimeContractTest {

    private static final int FBO_A = 920_001;
    private static final int FBO_B = 920_002;
    private static final int TEX_A = 910_001;
    private static final int TEX_B = 910_002;
    private static final int TEX_C = 910_003;

    @AfterEach
    void removeLedgerEntries() throws Exception {
        GLContextState ctx = GLStateManager.ctx();
        ctx.framebufferTextures.remove(FBO_A);
        ctx.framebufferTextures.remove(FBO_B);
        if (ctx.drawFramebuffer == FBO_A || ctx.drawFramebuffer == FBO_B) ctx.drawFramebuffer = 0;
        if (ctx.readFramebuffer == FBO_A || ctx.readFramebuffer == FBO_B) ctx.readFramebuffer = 0;
        deferred().remove(TEX_A);
        deferred().remove(TEX_B);
        deferred().remove(TEX_C);
        references().remove(TEX_A);
        references().remove(TEX_B);
        references().remove(TEX_C);
    }

    @Test
    void attachingCountsOneReferencePerSlotAndDetachingDropsIt() throws Exception {
        GLContextState ctx = GLStateManager.ctx();
        GLSMTextureLifetime.trackFramebufferAttachment(ctx, FBO_A, GL30.GL_COLOR_ATTACHMENT0, TEX_A);
        assertEquals(1, references().get(TEX_A), "one slot holds one reference");
        GLSMTextureLifetime.trackFramebufferAttachment(ctx, FBO_A, GL30.GL_COLOR_ATTACHMENT0, TEX_A);
        assertEquals(1, references().get(TEX_A),
                "re-attaching the same texture to the same slot is not a second reference");
        GLSMTextureLifetime.trackFramebufferAttachment(ctx, FBO_A, GL30.GL_COLOR_ATTACHMENT1, TEX_A);
        assertEquals(2, references().get(TEX_A), "a second slot is a second reference");
        GLSMTextureLifetime.trackFramebufferAttachment(ctx, FBO_A, GL30.GL_COLOR_ATTACHMENT0, 0);
        assertEquals(1, references().get(TEX_A), "attaching 0 detaches and drops the reference");
        GLSMTextureLifetime.trackFramebufferAttachment(ctx, FBO_A, GL30.GL_COLOR_ATTACHMENT1, 0);
        assertEquals(0, references().get(TEX_A), "the last detach drops the last reference");
        assertFalse(references().containsKey(TEX_A), "a fully detached texture leaves the ledger");
    }

    @Test
    void aDeferredTextureStaysAttachedUntilItsLastSlotDropsIt() throws Exception {
        GLContextState ctx = GLStateManager.ctx();
        GLSMTextureLifetime.trackFramebufferAttachment(ctx, FBO_A, GL30.GL_COLOR_ATTACHMENT0, TEX_B);
        GLSMTextureLifetime.trackFramebufferAttachment(ctx, FBO_B, GL30.GL_COLOR_ATTACHMENT0, TEX_B);
        GLSMTextureLifetime.markDeferred(TEX_B);
        assertEquals(GLSMTextureLifetime.DEFERRED_ATTACHED, deferred().get(TEX_B),
                "a deferred texture with attachments waits in the attached state");
        GLSMTextureLifetime.trackFramebufferAttachment(ctx, FBO_A, GL30.GL_COLOR_ATTACHMENT0, 0);
        assertEquals(GLSMTextureLifetime.DEFERRED_ATTACHED, deferred().get(TEX_B),
                "one remaining slot still holds the texture: no release is scheduled yet");
        GLSMTextureLifetime.trackFramebufferAttachment(ctx, FBO_B, GL30.GL_COLOR_ATTACHMENT0, 0);
        long state = deferred().get(TEX_B);
        assertTrue(state >= 0,
                "dropping the last slot schedules the release (a frame index, not the attached marker)");
    }

    @Test
    void aDeferredTextureWithNoAttachmentIsScheduledAtOnce() throws Exception {
        GLSMTextureLifetime.markDeferred(TEX_C);
        long state = deferred().get(TEX_C);
        assertTrue(state >= 0,
                "nothing holds an unattached texture, so its release is scheduled immediately");
    }

    @Test
    void deletingAFramebufferDropsItsSlotsAndUnbindsIt() throws Exception {
        GLContextState ctx = GLStateManager.ctx();
        GLSMTextureLifetime.trackFramebufferAttachment(ctx, FBO_A, GL30.GL_COLOR_ATTACHMENT0, TEX_A);
        GLSMTextureLifetime.trackFramebufferAttachment(ctx, FBO_A, GL30.GL_DEPTH_ATTACHMENT, TEX_A);
        GLSMTextureLifetime.markDeferred(TEX_A);
        assertEquals(GLSMTextureLifetime.DEFERRED_ATTACHED, deferred().get(TEX_A));
        ctx.drawFramebuffer = FBO_A;
        ctx.readFramebuffer = FBO_A;

        GLSMFramebuffer.glDeleteFramebuffers(FBO_A);

        assertFalse(ctx.framebufferTextures.containsKey(FBO_A),
                "the deleted framebuffer's slot record is gone");
        assertEquals(0, ctx.drawFramebuffer, "the draw binding no longer names the deleted framebuffer");
        assertEquals(0, ctx.readFramebuffer, "the read binding no longer names the deleted framebuffer");
        assertEquals(0, references().get(TEX_A),
                "both of the deleted framebuffer's slots dropped their references");
        assertTrue(deferred().get(TEX_A) >= 0,
                "with its last holder gone, the deferred texture's release is scheduled");
    }

    private static Int2LongOpenHashMap deferred() throws Exception {
        Field field = GLSMTextureLifetime.class.getDeclaredField("deferredDeleteTextures");
        field.setAccessible(true);
        return (Int2LongOpenHashMap) field.get(null);
    }

    private static Int2IntOpenHashMap references() throws Exception {
        Field field = GLSMTextureLifetime.class.getDeclaredField("textureFramebufferRefs");
        field.setAccessible(true);
        return (Int2IntOpenHashMap) field.get(null);
    }
}

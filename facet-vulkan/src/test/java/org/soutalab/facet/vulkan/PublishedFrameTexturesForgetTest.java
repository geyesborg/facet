package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Regression test for issue #1730: forgetting a GL texture name that was never registered must not
 * grow the direct-indexed identity tables. Before the fix, {@code forgetDepthTexture(170000002)}
 * allocated a {@code long[170000003]} (about 1.36 GB) just to record an absence and threw
 * {@link OutOfMemoryError}. These tests execute the production code path and judge by return values;
 * on the unfixed code the high-name cases fail by exhausting the heap.
 */
class PublishedFrameTexturesForgetTest {

    /** The exact foreign high-numbered name from the issue's RawFboIdentityProbe reproduction. */
    private static final int FOREIGN_HIGH_NAME = 170000002;

    @Test
    void forgettingAnUnregisteredHighDepthNameDoesNotAllocate() {
        PublishedFrameTextures record = new PublishedFrameTextures();
        record.forgetDepthTexture(FOREIGN_HIGH_NAME);
        assertEquals(Long.MIN_VALUE, record.identityForDepthTexture(FOREIGN_HIGH_NAME));
    }

    @Test
    void forgettingAnUnregisteredHighColourNameDoesNotAllocate() {
        PublishedFrameTextures record = new PublishedFrameTextures();
        record.forgetColorTexture(FOREIGN_HIGH_NAME);
        assertEquals(Long.MIN_VALUE, record.identityForColorTexture(FOREIGN_HIGH_NAME));
        assertEquals(-1, record.attachmentSlotForTexture(FOREIGN_HIGH_NAME));
    }

    @Test
    void forgettingAHighNameLeavesRegisteredRecordsUntouched() {
        PublishedFrameTextures record = new PublishedFrameTextures();
        record.bindColorTexture(42L, 100, 256, 256);
        record.bindDepthTexture(42L, 101);
        record.forgetDepthTexture(FOREIGN_HIGH_NAME);
        record.forgetColorTexture(FOREIGN_HIGH_NAME);
        assertEquals(100, record.colorTextureName(42L));
        assertEquals(101, record.depthTexture(42L));
        assertEquals(42L, record.identityForColorTexture(100));
        assertEquals(42L, record.identityForDepthTexture(101));
    }

    @Test
    void forgettingARegisteredNameStillClearsIt() {
        PublishedFrameTextures record = new PublishedFrameTextures();
        record.bindColorTexture(42L, 100, 256, 256);
        record.bindDepthTexture(42L, 101);
        record.forgetColorTexture(100);
        record.forgetDepthTexture(101);
        assertEquals(Long.MIN_VALUE, record.identityForColorTexture(100));
        assertEquals(Long.MIN_VALUE, record.identityForDepthTexture(101));
        assertEquals(0, record.colorTextureName(42L));
        assertEquals(0, record.depthTexture(42L));
    }

    @Test
    void aHighNameCanStillBeRegisteredAfterBeingForgotten() {
        PublishedFrameTextures record = new PublishedFrameTextures();
        record.forgetDepthTexture(5000);
        record.bindDepthTexture(42L, 5000);
        assertEquals(42L, record.identityForDepthTexture(5000),
                "the clearing guard must not block a later real registration above the initial table size");
        record.forgetDepthTexture(5000);
        assertEquals(Long.MIN_VALUE, record.identityForDepthTexture(5000));
    }
}

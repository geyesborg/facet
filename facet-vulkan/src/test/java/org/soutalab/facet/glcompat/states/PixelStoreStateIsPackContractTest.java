package org.soutalab.facet.glcompat.states;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

/**
 * Executes {@link PixelStoreState#isPack}, the classification every
 * {@code glPixelStorei} runs before the tracked state updates: the eight
 * pack pnames classify as pack, their eight unpack twins and unknown
 * pnames do not. The classification is a switch over the pack pnames
 * rather than a boxed {@code Set<Integer>} membership test, so the
 * per-upload ask neither boxes the pname nor hash-probes; these answers
 * pin that the switch did not move the classification.
 */
class PixelStoreStateIsPackContractTest {

    @Test
    void theEightPackPnamesClassifyAsPack() {
        assertTrue(PixelStoreState.isPack(GL11.GL_PACK_ALIGNMENT));
        assertTrue(PixelStoreState.isPack(GL11.GL_PACK_ROW_LENGTH));
        assertTrue(PixelStoreState.isPack(GL11.GL_PACK_SKIP_ROWS));
        assertTrue(PixelStoreState.isPack(GL11.GL_PACK_SKIP_PIXELS));
        assertTrue(PixelStoreState.isPack(GL12.GL_PACK_IMAGE_HEIGHT));
        assertTrue(PixelStoreState.isPack(GL12.GL_PACK_SKIP_IMAGES));
        assertTrue(PixelStoreState.isPack(GL11.GL_PACK_SWAP_BYTES));
        assertTrue(PixelStoreState.isPack(GL11.GL_PACK_LSB_FIRST));
    }

    @Test
    void unpackTwinsAndUnknownPnamesAreNotPack() {
        assertFalse(PixelStoreState.isPack(GL11.GL_UNPACK_ALIGNMENT));
        assertFalse(PixelStoreState.isPack(GL11.GL_UNPACK_ROW_LENGTH));
        assertFalse(PixelStoreState.isPack(GL11.GL_UNPACK_SKIP_ROWS));
        assertFalse(PixelStoreState.isPack(GL11.GL_UNPACK_SKIP_PIXELS));
        assertFalse(PixelStoreState.isPack(GL12.GL_UNPACK_IMAGE_HEIGHT));
        assertFalse(PixelStoreState.isPack(GL12.GL_UNPACK_SKIP_IMAGES));
        assertFalse(PixelStoreState.isPack(GL11.GL_UNPACK_SWAP_BYTES));
        assertFalse(PixelStoreState.isPack(GL11.GL_UNPACK_LSB_FIRST));
        assertFalse(PixelStoreState.isPack(0));
        assertFalse(PixelStoreState.isPack(-1));
        assertFalse(PixelStoreState.isPack(GL11.GL_TEXTURE_2D));
    }
}

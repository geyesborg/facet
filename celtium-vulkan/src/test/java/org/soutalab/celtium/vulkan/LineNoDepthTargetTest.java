package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The line no-depth switch (R-134) edits exactly one population: the selection outline's strip.
 * <p>
 * The A/B it serves compares one scene under two depth conditions, so the edit must not move
 * anything else in the frame: the gate is the family the dump proved the outline arrives in
 * ({@code POSITION_COLOR}), the strip mode vanilla issues it with, and the eighteen vertices
 * {@code RenderGlobal.drawBoundingBox} emits. A wider gate (every line batch, every count)
 * would change other draws between the two arms and the comparison would read them instead.
 * The second pin is the mechanism itself: clearing the captured depth-test slot must separate
 * the edited batch's state key from the unedited one, or the batch would merge into the
 * depth-tested group and the picture would never change.
 */
class LineNoDepthTargetTest {

    @Test
    void theSelectionStripIsTheTarget() {
        assertTrue(Lane2ImmediateRecorder.celtium$lineNoDepthTarget(
                VulkanImmediateFormats.POSITION_COLOR, GL11.GL_LINE_STRIP, 18));
    }

    @Test
    void neighbouringShapesAreNotTheTarget() {
        int format = VulkanImmediateFormats.POSITION_COLOR;
        // The other line modes, even at the strip's count.
        assertFalse(Lane2ImmediateRecorder.celtium$lineNoDepthTarget(format, GL11.GL_LINES, 18));
        assertFalse(Lane2ImmediateRecorder.celtium$lineNoDepthTarget(format, GL11.GL_LINE_LOOP, 18));
        // The strip mode at any other count.
        assertFalse(Lane2ImmediateRecorder.celtium$lineNoDepthTarget(format, GL11.GL_LINE_STRIP, 17));
        assertFalse(Lane2ImmediateRecorder.celtium$lineNoDepthTarget(format, GL11.GL_LINE_STRIP, 19));
        assertFalse(Lane2ImmediateRecorder.celtium$lineNoDepthTarget(format, GL11.GL_LINE_STRIP, 2));
        // Triangle and quad modes at the strip's count.
        assertFalse(Lane2ImmediateRecorder.celtium$lineNoDepthTarget(format, GL11.GL_TRIANGLES, 18));
        assertFalse(Lane2ImmediateRecorder.celtium$lineNoDepthTarget(format, GL11.GL_QUADS, 18));
        // The strip's mode and count under another layout.
        assertFalse(Lane2ImmediateRecorder.celtium$lineNoDepthTarget(
                VulkanImmediateFormats.POSITION_TEX_COLOR, GL11.GL_LINE_STRIP, 18));
        assertFalse(Lane2ImmediateRecorder.celtium$lineNoDepthTarget(
                VulkanImmediateFormats.POSITION, GL11.GL_LINE_STRIP, 18),
                "the sky plane's layout is the sky switch's population, not this one's");
    }

    @Test
    void clearingTheDepthSlotSeparatesTheKey() {
        // The strip's captured state as the line-stream dump read it (blend on, depth test on,
        // depth write off, depth function 515), in the captured array's own layout.
        int[] offered = new int[16];
        offered[0] = 1;      // blend
        offered[3] = 1;      // depth test
        offered[4] = 0;      // depth write
        offered[7] = 515;    // depth function GL_LEQUAL
        int[] edited = offered.clone();
        edited[3] = 0;

        long offeredKey = Lane2ImmediateRecorder.celtium$stateKey(
                VulkanImmediateFormats.POSITION_COLOR, offered);
        long editedKey = Lane2ImmediateRecorder.celtium$stateKey(
                VulkanImmediateFormats.POSITION_COLOR, edited);
        assertNotEquals(offeredKey, editedKey,
                "the depth-off edit must key the strip apart from its depth-tested group");
        assertEquals(0L, editedKey & Lane2ImmediateRecorder.LINE_KEY_BIT,
                "the raw state key never carries the line flag - the accept path sets it afterwards");
    }
}

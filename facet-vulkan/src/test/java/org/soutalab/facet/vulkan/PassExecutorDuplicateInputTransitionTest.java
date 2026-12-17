package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Which inputs {@code PassExecutor.recordPass} transitions to their sampled layout (#1822), judged by
 * the return value of the pure helper the recording path calls.
 * <p>
 * The resolved inputs carry a pre-pass layout snapshot the transition loop never updates. A pass that
 * listed the same target twice recorded a second barrier whose oldLayout was the stale pre-pass layout,
 * not the sampled layout the first barrier had already left the image in. Binding one texture to two
 * sampler slots is legitimate, so the duplicate is not rejected; only its repeat transition is skipped.
 */
class PassExecutorDuplicateInputTransitionTest {

    private static PublishedFrameTextures.NamedTargetTexture tex(String name, long image, boolean depth) {
        return new PublishedFrameTextures.NamedTargetTexture(name, image, image + 100L, 7L, 64, 64,
                depth ? VK_FORMAT_D32_SFLOAT : VK_FORMAT_R8G8B8A8_UNORM, depth, false,
                VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, 1L);
    }

    private static PublishedFrameTextures.NamedTargetTexture[] inputs(
            PublishedFrameTextures.NamedTargetTexture... inputs) {
        return inputs;
    }

    @Test
    void aSingleInputTransitions() {
        assertTrue(PassExecutor.isFirstInputTransition(inputs(tex("a", 1L, false)), 0));
    }

    @Test
    void theFirstIndexAlwaysTransitions() {
        var a = tex("a", 1L, false);
        assertTrue(PassExecutor.isFirstInputTransition(inputs(a, a, a), 0));
    }

    // Was a second barrier with the stale pre-pass oldLayout.
    @Test
    void aRepeatedInputDoesNotTransitionAgain() {
        var a = tex("a", 1L, false);
        var list = inputs(a, a, a);
        assertFalse(PassExecutor.isFirstInputTransition(list, 1));
        assertFalse(PassExecutor.isFirstInputTransition(list, 2));
    }

    @Test
    void aRepeatedDepthInputDoesNotTransitionAgain() {
        var d = tex("d", 2L, true);
        assertFalse(PassExecutor.isFirstInputTransition(inputs(d, d), 1));
    }

    // A different aspect and sampled layout is its own transition.
    @Test
    void theSameImageWithADifferentDepthFlagTransitions() {
        assertTrue(PassExecutor.isFirstInputTransition(inputs(tex("a", 1L, false), tex("a", 1L, true)), 1));
    }

    @Test
    void distinctImagesEachTransition() {
        var list = inputs(tex("a", 1L, false), tex("b", 2L, false));
        assertTrue(PassExecutor.isFirstInputTransition(list, 0));
        assertTrue(PassExecutor.isFirstInputTransition(list, 1));
    }

    @Test
    void aRepeatAfterADistinctInputDoesNotTransitionAgain() {
        var a = tex("a", 1L, false);
        var list = inputs(a, tex("b", 2L, false), a);
        assertTrue(PassExecutor.isFirstInputTransition(list, 1));
        assertFalse(PassExecutor.isFirstInputTransition(list, 2));
    }
}

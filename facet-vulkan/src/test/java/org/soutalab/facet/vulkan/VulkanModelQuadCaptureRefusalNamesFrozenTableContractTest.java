package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The model-quad refusal name table is frozen in reason-id order:
 * {@code facet$refuse} labels each refusal counter by position, so a
 * holder rewriting an entry must not silently relabel which refusal
 * a count proves.
 */
class VulkanModelQuadCaptureRefusalNamesFrozenTableContractTest {

    @Test
    void namesAreExactAndInReasonIdOrder() {
        assertEquals(List.of("unknown-list", "unknown-texture", "degenerate-quad"),
                VulkanModelQuadCapture.REFUSAL_NAMES);
        assertEquals("unknown-list", VulkanModelQuadCapture.REFUSAL_NAMES.get(0));
        assertEquals("degenerate-quad", VulkanModelQuadCapture.REFUSAL_NAMES.get(2));
    }

    @Test
    void writesThroughTheHandedOutTableRefuse() {
        assertThrows(UnsupportedOperationException.class,
                () -> VulkanModelQuadCapture.REFUSAL_NAMES.set(0, "renamed"));
        assertThrows(UnsupportedOperationException.class,
                () -> VulkanModelQuadCapture.REFUSAL_NAMES.add("extra"));
        assertThrows(UnsupportedOperationException.class,
                () -> VulkanModelQuadCapture.REFUSAL_NAMES.remove(0));
        assertThrows(UnsupportedOperationException.class,
                VulkanModelQuadCapture.REFUSAL_NAMES::clear);
    }
}

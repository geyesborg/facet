package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link SamplerBorderColor.Resolved}'s own contract: the record documents
 * exactly the shapes {@link SamplerBorderColor#resolve} can return -
 * transparent black with zero components (wanted or not), or a custom colour
 * with finite components and at least one non-zero - so a directly
 * constructed value outside those shapes is refused instead of reaching
 * {@code VkSamplerCreateInfo} as an unmapped enum, a non-finite custom
 * chain, or a colour the border enum says is not there.
 */
class SamplerBorderColorResolvedContractTest {

    private static final int BLACK = SamplerBorderColor.VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK;
    private static final int CUSTOM = SamplerBorderColor.VK_BORDER_COLOR_FLOAT_CUSTOM_EXT;

    @Test
    void shapesResolveCanReturnStayAccepted() {
        SamplerBorderColor.Resolved black =
                new SamplerBorderColor.Resolved(BLACK, 0.0f, 0.0f, 0.0f, 0.0f, false);
        assertFalse(black.custom());
        assertFalse(black.wantedButUnsupported());

        SamplerBorderColor.Resolved unsupported =
                new SamplerBorderColor.Resolved(BLACK, 0.0f, 0.0f, 0.0f, 0.0f, true);
        assertFalse(unsupported.custom());
        assertTrue(unsupported.wantedButUnsupported());

        // Finite components outside [0, 1] pass through resolve unchanged,
        // so they stay accepted here too.
        SamplerBorderColor.Resolved custom =
                new SamplerBorderColor.Resolved(CUSTOM, 2.0f, -0.5f, 0.0f, 1.0f, false);
        assertTrue(custom.custom());
        assertEquals(2.0f, custom.red());
        assertEquals(-0.5f, custom.green());
        assertFalse(custom.wantedButUnsupported());
    }

    @Test
    void shapesResolveCannotReturnAreRefused() {
        // An enum resolve never maps to.
        assertThrows(IllegalArgumentException.class,
                () -> new SamplerBorderColor.Resolved(1, 0.0f, 0.0f, 0.0f, 0.0f, false));
        // A colour riding a transparent-black border would be silently dropped.
        assertThrows(IllegalArgumentException.class,
                () -> new SamplerBorderColor.Resolved(BLACK, 1.0f, 0.0f, 0.0f, 0.0f, false));
        assertThrows(IllegalArgumentException.class,
                () -> new SamplerBorderColor.Resolved(BLACK, 0.0f, 0.0f, 0.0f, 1.0f, true));
        // A custom chain for transparent black, and custom yet unserved.
        assertThrows(IllegalArgumentException.class,
                () -> new SamplerBorderColor.Resolved(CUSTOM, 0.0f, 0.0f, 0.0f, 0.0f, false));
        assertThrows(IllegalArgumentException.class,
                () -> new SamplerBorderColor.Resolved(CUSTOM, 1.0f, 1.0f, 1.0f, 1.0f, true));
        // Non-finite components resolve folds to zero before deciding.
        assertThrows(IllegalArgumentException.class,
                () -> new SamplerBorderColor.Resolved(CUSTOM, Float.NaN, 0.5f, 0.0f, 0.0f, false));
        assertThrows(IllegalArgumentException.class,
                () -> new SamplerBorderColor.Resolved(
                        CUSTOM, 0.5f, Float.POSITIVE_INFINITY, 0.0f, 0.0f, false));
        assertThrows(IllegalArgumentException.class,
                () -> new SamplerBorderColor.Resolved(
                        BLACK, 0.0f, 0.0f, Float.NEGATIVE_INFINITY, 0.0f, false));
    }
}

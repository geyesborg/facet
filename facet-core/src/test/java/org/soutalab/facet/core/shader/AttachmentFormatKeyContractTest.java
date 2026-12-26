package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@link AttachmentFormatKey#FORMAT_UNDEFINED} marks an absent depth or stencil
 * attachment only. A colour slot always names the format its attachment renders
 * into, and a negative value names no Vulkan format at all, so neither may freeze
 * into a key pipelines are created against.
 */
class AttachmentFormatKeyContractTest {

    @Test
    void undefinedOrNegativeColourFormatIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new AttachmentFormatKey(List.of(44, 0), 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> AttachmentFormatKey.of(new int[]{-1}, 0, 0));
    }

    @Test
    void negativeDepthOrStencilFormatIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new AttachmentFormatKey(List.of(44), -1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new AttachmentFormatKey(List.of(44), 0, -1));
    }

    @Test
    void namedColourAndAbsentOrNamedDepthStencilStillFreeze() {
        AttachmentFormatKey colourOnly = AttachmentFormatKey.of(new int[]{37, 44}, 0, 0);
        assertEquals(2, colourOnly.colorAttachmentCount());
        assertFalse(colourOnly.hasDepth());
        assertFalse(colourOnly.hasStencil());

        AttachmentFormatKey withDepthStencil = new AttachmentFormatKey(List.of(44), 126, 127);
        assertTrue(withDepthStencil.hasDepth());
        assertTrue(withDepthStencil.hasStencil());
    }
}

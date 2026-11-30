package org.soutalab.celtium.vulkan.lane2;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.soutalab.celtium.core.state.RenderStateKey;
import org.soutalab.celtium.vulkan.NativeRasterState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The seam census C-5 contract: the register key's stencil-test, scissor-test,
 * logic-op and polygon-mode fields are written only by the converter's
 * {@code syncToRegister}, which publishes the excursion's outcome as a whole key.
 * The mirror's own {@code publishKey} used to rebuild the key from the mirrored
 * fields alone, so every mirrored write (a blend toggle, a colour mask) reset
 * those four fields to the Builder defaults and the next excursion was seeded
 * with the guest's state silently gone. They now pass through from the current
 * key; the register stays their single holder between excursions.
 */
class PublishKeyPreservationContractTest {

    private Lane2StateMirror mirror;

    @BeforeEach
    void resetHousehold() {
        // Clear any flush hook a neighbouring test left on the shared ledger before
        // the reset below writes through it.
        NativeRasterState.current().beforeChange(null);
        this.mirror = Lane2StateMirror.current();
        this.mirror.reset();
    }

    /** A key in the shape the converter's syncToRegister publishes it: the four fields set. */
    private void publishExcursionKey() {
        this.mirror.register().setKey(RenderStateKey.builder()
                .depthTestEnabled(true)
                .depthWriteEnabled(true)
                .stencilTestEnabled(true)
                .scissorTestEnabled(true)
                .logicOpEnabled(true)
                .polygonMode(RenderStateKey.POLYGON_LINE)
                .build());
    }

    @Test
    void mirrorPublishesDoNotClobberTheConverterOwnedFields() {
        publishExcursionKey();
        this.mirror.setBlendEnabled(true);
        RenderStateKey key = this.mirror.register().key();
        assertTrue(key.blendEnabled());
        assertTrue(key.stencilTestEnabled(), "publishKey reset the stencil bit the excursion left");
        assertTrue(key.scissorTestEnabled(), "publishKey reset the scissor bit the excursion left");
        assertTrue(key.logicOpEnabled(), "publishKey reset the logic-op bit the excursion left");
        assertEquals(RenderStateKey.POLYGON_LINE, key.polygonMode(),
                "publishKey reset the polygon mode the excursion left");

        this.mirror.setColorMask(false, true, true, true);
        key = this.mirror.register().key();
        assertEquals(0b1110, key.colorWriteMask());
        assertTrue(key.stencilTestEnabled());
        assertTrue(key.scissorTestEnabled());
        assertTrue(key.logicOpEnabled());
        assertEquals(RenderStateKey.POLYGON_LINE, key.polygonMode());
    }

    @Test
    void resetReturnsTheConverterOwnedFieldsToTheDefaults() {
        publishExcursionKey();
        this.mirror.reset();
        assertEquals(RenderStateKey.DEFAULT, this.mirror.register().key());
    }
}

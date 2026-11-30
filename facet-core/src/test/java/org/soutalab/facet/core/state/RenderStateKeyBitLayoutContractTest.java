package org.soutalab.facet.core.state;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The render state key's documented bit positions (rewrite-regression audit
 * pre-0.2 item A4).
 *
 * <p>The original failure was a key whose hash bit was read as the line flag, so a
 * plain draw state could render as three lines. The descendant key,
 * {@link RenderStateKey}, publishes an exact layout in its own contract: flags at
 * bits 0..5, cull at 6..7, polygon mode at 8..9, colour write mask at 10..13,
 * active texture unit at 14..17, bits 18..31 spare. {@code LightStateRegisterTest}
 * already pins the default's fields, a builder round-trip and the spare-bit
 * rejection; what it cannot catch is a layout that is self-consistent but moved -
 * the accessors and the builder would agree with each other and disagree with
 * every reader that trusts the published positions. This pins the positions
 * themselves: each field alone lands on exactly its documented bits, maximum
 * values never bleed into a neighbour, and the whole field space maps to
 * distinct keys.
 */
class RenderStateKeyBitLayoutContractTest {

    /** A builder with every default-off field off, so each assertion starts from 0. */
    private static RenderStateKey.Builder blank() {
        return RenderStateKey.builder()
                .depthTestEnabled(false)
                .depthWriteEnabled(false)
                .colorWriteMask(0);
    }

    @Test
    void eachFlagOccupiesExactlyItsDocumentedBit() {
        assertEquals(1 << 0, blank().blendEnabled(true).build().value(), "blend is bit 0");
        assertEquals(1 << 1, blank().depthTestEnabled(true).build().value(), "depth test is bit 1");
        assertEquals(1 << 2, blank().depthWriteEnabled(true).build().value(), "depth write is bit 2");
        assertEquals(1 << 3, blank().stencilTestEnabled(true).build().value(), "stencil test is bit 3");
        assertEquals(1 << 4, blank().scissorTestEnabled(true).build().value(), "scissor test is bit 4");
        assertEquals(1 << 5, blank().logicOpEnabled(true).build().value(), "logic op is bit 5");
    }

    @Test
    void eachFieldOccupiesExactlyItsDocumentedBits() {
        assertEquals(3 << 6, blank().cullMode(RenderStateKey.CULL_FRONT_AND_BACK).build().value(),
                "cull mode fills bits 6..7 and nothing else");
        assertEquals(2 << 8, blank().polygonMode(RenderStateKey.POLYGON_POINT).build().value(),
                "polygon mode fills bits 8..9 and nothing else");
        assertEquals(0xF << 10, blank().colorWriteMask(0xF).build().value(),
                "the colour write mask fills bits 10..13 and nothing else");
        assertEquals(15 << 14, blank().activeTextureUnit(15).build().value(),
                "the active texture unit fills bits 14..17 and nothing else");
    }

    @Test
    void theFullyLoadedKeyStaysInsideTheDocumented18Bits() {
        RenderStateKey key = RenderStateKey.builder()
                .blendEnabled(true)
                .depthTestEnabled(true)
                .depthWriteEnabled(true)
                .stencilTestEnabled(true)
                .scissorTestEnabled(true)
                .logicOpEnabled(true)
                .cullMode(RenderStateKey.CULL_FRONT_AND_BACK)
                .polygonMode(RenderStateKey.POLYGON_POINT)
                .colorWriteMask(0xF)
                .activeTextureUnit(15)
                .build();
        assertEquals(0x3FEFF, key.value(),
                "every field at its maximum composes without overlap: bits 0..17 all set"
                        + " except bit 8 (polygon mode's maximum is 2, 0b10, so the field's low"
                        + " bit stays clear), and the spare bits are untouched");
        assertEquals(0, key.value() & 0xFFFC0000, "bits 18..31 stay zero");
    }

    @Test
    void theDefaultKeyHasItsDocumentedValue() {
        assertEquals((1 << 1) | (1 << 2) | (0xF << 10), RenderStateKey.DEFAULT.value(),
                "the shipping default is depth test + depth write + full colour mask, nothing else");
    }

    @Test
    void distinctStatesNeverShareAKey() {
        Set<RenderStateKey> keys = new HashSet<>();
        int[] polygonModes = {
                RenderStateKey.POLYGON_FILL, RenderStateKey.POLYGON_LINE, RenderStateKey.POLYGON_POINT};
        for (int cull = 0; cull <= 3; cull++) {
            for (int polygon : polygonModes) {
                for (int mask = 0; mask <= 0xF; mask++) {
                    for (int unit = 0; unit <= 15; unit++) {
                        keys.add(blank().cullMode(cull).polygonMode(polygon)
                                .colorWriteMask(mask).activeTextureUnit(unit).build());
                    }
                }
            }
        }
        assertEquals(4 * 3 * 16 * 16, keys.size(),
                "no two distinct field combinations collapse onto one key:"
                        + " a shared key would make the pipeline cache serve one state's pipeline for another");
        assertTrue(keys.stream().allMatch(key -> (key.value() & 0xFFFC0000) == 0),
                "no combination reaches into the spare bits");
    }
}

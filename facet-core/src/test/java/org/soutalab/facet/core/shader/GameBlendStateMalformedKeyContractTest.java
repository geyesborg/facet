package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A blend key is a bare {@code int} carried through the capture ledger and the pipeline
 * lookup, so decoding is where a key {@link GameBlendState#pack} could never have produced
 * must be refused by name instead of crashing on an enum ordinal or silently decoding as a
 * captured state. The raw keys below are built by mutating real {@code pack()} keys.
 */
class GameBlendStateMalformedKeyContractTest {

    private static final int ADD = 0x8006;
    private static final int RGBA = AttachmentBlendSpec.WRITE_RGBA;
    private static final int OFF = GameBlendState.pack(false, 1, 0, 1, 0, ADD, ADD, RGBA);
    private static final int SRC_ALPHA_BLEND =
            GameBlendState.pack(true, 0x302, 0x303, 1, 0x303, ADD, ADD, RGBA);

    @Test
    void aKeyWithoutTheCapturedBitIsNotACapturedState() {
        int uncaptured = SRC_ALPHA_BLEND & Integer.MAX_VALUE;
        assertThrows(IllegalArgumentException.class,
                () -> GameBlendState.toAttachmentBlendSpec(uncaptured));
        int maskOnly = RGBA << 27;
        assertThrows(IllegalArgumentException.class,
                () -> GameBlendState.toAttachmentBlendSpec(maskOnly),
                "a bare colour mask must not decode as captured disabled blending");
    }

    @Test
    void aDisabledKeyCarryingFactorBitsIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> GameBlendState.toAttachmentBlendSpec(OFF | 1 << 1),
                "pack() drops the factors of disabled blending");
    }

    @Test
    void aFactorOrdinalPastTheEnumIsRefusedByName() {
        int badSrc = (SRC_ALPHA_BLEND & ~(0x1F << 1)) | 31 << 1;
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> GameBlendState.toAttachmentBlendSpec(badSrc));
        assertTrue(e.getMessage().contains("srcColorFactor"), e.getMessage());
    }

    @Test
    void anEquationOrdinalPastTheEnumIsRefusedByName() {
        int badOp = (SRC_ALPHA_BLEND & ~(0x7 << 21)) | 7 << 21;
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> GameBlendState.toAttachmentBlendSpec(badOp));
        assertTrue(e.getMessage().contains("colorOp"), e.getMessage());
    }

    @Test
    void theEnabledOneZeroAddFormIsRefusedAsNonCanonical() {
        int one = BlendFactor.ONE.ordinal();
        int canonical = OFF | 1 | one << 1 | one << 11;
        assertThrows(IllegalArgumentException.class,
                () -> GameBlendState.toAttachmentBlendSpec(canonical),
                "pack() canonicalises ONE/ZERO under ADD to the disabled key");
    }

    @Test
    void realPackKeysStillDecodeUnchanged() {
        assertEquals(new AttachmentBlendSpec(false,
                        BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD,
                        BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD, RGBA),
                GameBlendState.toAttachmentBlendSpec(OFF));
        assertEquals(new AttachmentBlendSpec(true,
                        BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA, BlendOp.ADD,
                        BlendFactor.ONE, BlendFactor.ONE_MINUS_SRC_ALPHA, BlendOp.ADD, RGBA),
                GameBlendState.toAttachmentBlendSpec(SRC_ALPHA_BLEND));
    }
}

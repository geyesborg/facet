package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link BlendStateSpec#flattenedToFirstDeclared()} is the fallback a device
 * without {@code independentBlend} is served: its result must carry one shared
 * state on every attachment, or differing per-attachment states reach the
 * pipeline as VUID-VkPipelineColorBlendStateCreateInfo-pAttachments-00605.
 * A spec whose every write mask is empty is not automatically uniform - the
 * entries can still differ in blend function, which is exactly what
 * {@link BlendStateSpec#underGameState} leaves behind when the game's colour
 * mask is empty (scope padding beside an inheriting slot masked to nothing).
 * Flattening such a spec must still produce the one shared state; returning
 * it unchanged kept the differing entries the fallback exists to remove.
 */
class BlendStateSpecAllNoWriteFlattenContractTest {

    /** A mask-empty entry whose blend function is not the no-write padding's. */
    private static AttachmentBlendSpec maskedAlphaBlend() {
        return new AttachmentBlendSpec(true,
                BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA, BlendOp.ADD,
                BlendFactor.ONE, BlendFactor.ONE_MINUS_SRC_ALPHA, BlendOp.ADD,
                0);
    }

    @Test
    void allNoWriteDifferingSpecFlattensToOneSharedState() {
        BlendStateSpec declared = new BlendStateSpec(List.of(
                AttachmentBlendSpec.noWrite(), maskedAlphaBlend()));
        assertFalse(declared.uniformAcrossAttachments(),
                "empty write masks do not make differing blend functions uniform");
        BlendStateSpec flattened = declared.flattenedToFirstDeclared();
        assertEquals(2, flattened.attachmentCount(), "flattening keeps the attachment count");
        assertTrue(flattened.uniformAcrossAttachments(),
                "the fallback spec can never trip VUID 00605");
        for (int i = 0; i < flattened.attachmentCount(); i++) {
            assertEquals(0, flattened.forAttachment(i).colorWriteMask(),
                    "flattening an all-no-write spec still writes nothing");
        }
    }

    @Test
    void gameMaskEmptyRouteFlattensToOneSharedState() {
        // Scope padding beside a declared slot that inherits the game's state,
        // with the game's colour mask empty: both entries end mask-empty but
        // with different blend functions.
        BlendStateSpec declared = new BlendStateSpec(List.of(
                AttachmentBlendSpec.noWrite(), AttachmentBlendSpec.opaque()));
        int gameBlend = GameBlendState.pack(true, 0x302, 0x303, 1, 0x303,
                0x8006, 0x8006, 0);
        BlendStateSpec underGame = declared.underGameState(gameBlend, 0b10);
        assertFalse(underGame.uniformAcrossAttachments(),
                "the empty game mask leaves differing mask-empty entries");
        BlendStateSpec flattened = underGame.flattenedToFirstDeclared();
        assertTrue(flattened.uniformAcrossAttachments(),
                "the fallback spec can never trip VUID 00605");
        for (int i = 0; i < flattened.attachmentCount(); i++) {
            assertEquals(0, flattened.forAttachment(i).colorWriteMask(),
                    "flattening still writes nothing");
        }
    }

    @Test
    void declaredEntryStillWinsOverPadding() {
        BlendStateSpec declared = new BlendStateSpec(List.of(
                AttachmentBlendSpec.noWrite(), AttachmentBlendSpec.alphaBlend(),
                maskedAlphaBlend()));
        BlendStateSpec flattened = declared.flattenedToFirstDeclared();
        for (int i = 0; i < flattened.attachmentCount(); i++) {
            assertEquals(AttachmentBlendSpec.alphaBlend(), flattened.forAttachment(i),
                    "the first declared entry is the shared state");
        }
    }

    @Test
    void alreadyUniformAllNoWriteSpecIsUnchanged() {
        BlendStateSpec declared = new BlendStateSpec(List.of(
                AttachmentBlendSpec.noWrite(), AttachmentBlendSpec.noWrite()));
        assertSame(declared, declared.flattenedToFirstDeclared(),
                "a uniform spec needs no flattening");
    }
}

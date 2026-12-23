package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** The packed blend state a captured draw carries, and what it does to a program's own spec. */
class GameBlendStateContractTest {

    private static final int ADD = 0x8006;
    private static final int RGBA = AttachmentBlendSpec.WRITE_RGBA;

    private static int blend(int src, int dst, int srcAlpha, int dstAlpha) {
        return GameBlendState.pack(true, src, dst, srcAlpha, dstAlpha, ADD, ADD, RGBA);
    }

    private static final int OFF = GameBlendState.pack(false, 1, 0, 1, 0, ADD, ADD, RGBA);

    @Test
    void everyFactorAndEquationSurvivesThePacking() {
        int[] gl = {0, 1, 0x300, 0x301, 0x302, 0x303, 0x304, 0x305, 0x306, 0x307, 0x308};
        BlendFactor[] factors = {BlendFactor.ZERO, BlendFactor.ONE, BlendFactor.SRC_COLOR,
                BlendFactor.ONE_MINUS_SRC_COLOR, BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA,
                BlendFactor.DST_ALPHA, BlendFactor.ONE_MINUS_DST_ALPHA, BlendFactor.DST_COLOR,
                BlendFactor.ONE_MINUS_DST_COLOR, BlendFactor.SRC_ALPHA_SATURATE};
        int[] glOps = {0x8006, 0x8007, 0x8008, 0x800A, 0x800B};
        BlendOp[] ops = {BlendOp.ADD, BlendOp.MIN, BlendOp.MAX, BlendOp.SUBTRACT, BlendOp.REVERSE_SUBTRACT};
        for (int i = 0; i < gl.length; i++) {
            for (int j = 0; j < glOps.length; j++) {
                int other = (i + 3) % gl.length;
                int otherOp = (j + 1) % glOps.length;
                int key = GameBlendState.pack(true, gl[i], gl[other], gl[other], gl[i],
                        glOps[j], glOps[otherOp], 0b0101);
                assertEquals(new AttachmentBlendSpec(true, factors[i], factors[other], ops[j],
                                factors[other], factors[i], ops[otherOp], 0b0101),
                        GameBlendState.toAttachmentBlendSpec(key));
            }
        }
    }

    @Test
    void statesThatDrawTheSamePictureShareOneKey() {
        assertEquals(OFF, GameBlendState.pack(false, 0x302, 0x303, 1, 0, ADD, ADD, RGBA),
                "the factors of disabled blending do nothing");
        assertEquals(OFF, blend(1, 0, 1, 0), "ONE, ZERO replaces the target, like disabled blending");
        assertNotEquals(OFF, blend(1, 0, 1, 1), "the alpha half still mixes");
        assertNotEquals(GameBlendState.UNKNOWN, OFF, "a captured state is told from no state");
    }

    @Test
    void anInexpressibleStateIsUnknownRatherThanWrong() {
        assertEquals(GameBlendState.UNKNOWN, blend(0x8001, 1, 1, 0), "constant colour");
        assertEquals(GameBlendState.UNKNOWN, blend(1, 0x88F9, 1, 0), "dual source");
        assertEquals(GameBlendState.UNKNOWN,
                GameBlendState.pack(true, 1, 1, 1, 1, 0x1234, ADD, RGBA), "an equation GL does not have");
    }

    @Test
    void aDrawOverridesOnlyTheAttachmentsThatInherit() {
        AttachmentBlendSpec declared = AttachmentBlendSpec.opaque();
        BlendStateSpec spec = new BlendStateSpec(List.of(
                AttachmentBlendSpec.alphaBlend(), AttachmentBlendSpec.noWrite(), declared));
        BlendStateSpec result = spec.underGameState(blend(1, 1, 1, 1), 0b011);

        assertEquals(new AttachmentBlendSpec(true, BlendFactor.ONE, BlendFactor.ONE, BlendOp.ADD,
                BlendFactor.ONE, BlendFactor.ONE, BlendOp.ADD, RGBA), result.forAttachment(0),
                "the charged creeper's additive aura");
        assertEquals(AttachmentBlendSpec.noWrite(), result.forAttachment(1),
                "an attachment the program does not write stays unwritten");
        assertEquals(declared, result.forAttachment(2), "the pack's own rule stands");
    }

    @Test
    void theColourMaskReachesEveryAttachment() {
        BlendStateSpec spec = BlendStateSpec.uniform(AttachmentBlendSpec.alphaBlend(), 2);
        int depthOnly = GameBlendState.pack(true, 0x302, 0x303, 1, 0, ADD, ADD, 0);
        BlendStateSpec result = spec.underGameState(depthOnly, 0b01);
        assertEquals(0, result.forAttachment(0).colorWriteMask());
        assertEquals(0, result.forAttachment(1).colorWriteMask());
    }

    @Test
    void aStateThatChangesNothingKeepsTheProgramsOwnSpec() {
        BlendStateSpec opaque = BlendStateSpec.opaque(2);
        assertSame(opaque, opaque.underGameState(OFF, 0b11), "ordinary mobs share the plain pipeline");
        assertSame(opaque, opaque.underGameState(GameBlendState.UNKNOWN, 0b11));
        assertSame(opaque, opaque.underGameState(blend(1, 1, 1, 1), 0),
                "a program whose rule is fixed does not follow the game");
    }

    @Test
    void theLedgerCarriesTheStateAndClearsItWithTheSlot() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(4);
        int additive = blend(1, 1, 1, 1);
        ledger.capture(Lane2CaptureLedger.InputKind.MODEL, true, true, 4, 24, 7, 0, true,
                Lane2CaptureLedger.SkySubStage.NONE, false, additive);
        Lane2CaptureLedger.Input first = ledger.inputs().get(0);
        assertEquals(additive, first.gameBlend());
        assertFalse(first.equals(new Lane2CaptureLedger.Input(1L, Lane2CaptureLedger.InputKind.MODEL,
                true, true, 4, 24, 7, 0, true, Lane2CaptureLedger.SkySubStage.NONE, false)),
                "two draws that differ in blending are different inputs");
        ledger.reset();
        ledger.capture(Lane2CaptureLedger.InputKind.MODEL, true, true, 4, 24, 7, 0, true,
                Lane2CaptureLedger.SkySubStage.NONE);
        assertEquals(GameBlendState.UNKNOWN, ledger.inputs().get(0).gameBlend(),
                "a reused slot does not keep the last frame's state");
    }
}

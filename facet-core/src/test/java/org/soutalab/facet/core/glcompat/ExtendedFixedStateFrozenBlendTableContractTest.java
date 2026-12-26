package org.soutalab.facet.core.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.ExtendedFixedState;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.ExtendedFixedState.AttachmentBlend;

/**
 * {@code hash} folds every entry of the per-attachment blend table and the
 * sink keys its pipeline cache on that hash while reading the table itself,
 * so the table must freeze where the state is built. {@code of()} already
 * copied it, but a directly built state retained the producer's live list:
 * mutating that list afterwards moved the blend state under a hash folded
 * over the old table, and a null table froze only to die unnamed where the
 * sink first asked whether it was empty. The freeze is now the record's
 * contract; the empty uniform form and the {@code of()} path are unchanged.
 */
class ExtendedFixedStateFrozenBlendTableContractTest {

    private static final AttachmentBlend SLOT = new AttachmentBlend(true, 1, 0, 1, 0, 0, 0, 0xF);

    /** A directly built state: DEFAULT's fields, the given table, DEFAULT's hash. */
    private static ExtendedFixedState direct(List<AttachmentBlend> perAttachmentBlend) {
        ExtendedFixedState d = ExtendedFixedState.DEFAULT;
        return new ExtendedFixedState(
                d.srcRgb(), d.dstRgb(), d.srcAlpha(), d.dstAlpha(),
                d.blendEquationRgb(), d.blendEquationAlpha(),
                d.blendConstantR(), d.blendConstantG(), d.blendConstantB(), d.blendConstantA(),
                d.depthFunc(), d.logicOp(),
                d.stencilFunc(), d.stencilRef(), d.stencilFuncMask(), d.stencilWriteMask(),
                d.stencilFail(), d.stencilDepthFail(), d.stencilPass(),
                d.backStencilFunc(), d.backStencilRef(), d.backStencilFuncMask(),
                d.backStencilWriteMask(),
                d.backStencilFail(), d.backStencilDepthFail(), d.backStencilPass(),
                d.frontFaceCcw(), d.polygonOffsetFillEnabled(),
                d.polygonOffsetLineEnabled(), d.polygonOffsetPointEnabled(),
                d.polygonOffsetFactor(), d.polygonOffsetUnits(),
                d.viewportX(), d.viewportY(), d.viewportWidth(), d.viewportHeight(),
                d.scissorTestEnabled(),
                d.scissorX(), d.scissorY(), d.scissorWidth(), d.scissorHeight(),
                d.lineWidth(), d.depthRangeNear(), d.depthRangeFar(), d.pointSize(),
                perAttachmentBlend, d.hash());
    }

    @Test
    void producerMutationDoesNotMoveADirectlyBuiltState() {
        List<AttachmentBlend> table = new ArrayList<>(List.of(SLOT));
        ExtendedFixedState state = direct(table);

        table.set(0, new AttachmentBlend(false, 0, 1, 0, 1, 0, 0, 0));
        table.add(SLOT);

        assertEquals(List.of(SLOT), state.perAttachmentBlend());
        assertThrows(UnsupportedOperationException.class,
                () -> state.perAttachmentBlend().add(SLOT));
    }

    @Test
    void nullTableIsRefusedWhereTheStateFreezes() {
        assertThrows(NullPointerException.class, () -> direct(null));
    }

    @Test
    void emptyUniformFormAndWithDynamicAreUnchanged() {
        assertEquals(List.of(), ExtendedFixedState.DEFAULT.perAttachmentBlend());
        ExtendedFixedState direct = direct(List.of(SLOT, SLOT));
        assertEquals(List.of(SLOT, SLOT),
                direct.withDynamic(0, 0, 16, 16, 0, 0, -1, -1, 1.0f, 0.0f, 1.0f)
                        .perAttachmentBlend());
        assertEquals(ExtendedFixedState.DEFAULT.hash(), direct.hash());
    }
}

package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822 next26: the constant factory contract of {@link AttachmentBlendSpec}.
 *
 * <p>The three factories ({@code opaque()}, {@code noWrite()},
 * {@code alphaBlend()}) return pure-constant values of an immutable record.
 * The per-frame target optimizers in PackFrameExecutor ask for
 * {@code opaque()} on every fullscreen and swapchain pass whose program
 * declares no blend spec, and {@code BlendStateSpec} widening fills with
 * {@code noWrite()}; the old factories allocated a fresh record on every
 * call. The factories now share one instance each. These tests execute the
 * production factories and pin: same-instance return across calls (the
 * no-reallocation check), the exact field values of each constant, and
 * value equality with a freshly constructed equal spec.
 */
class AttachmentBlendSpec1822Next26ContractTest {

    @Test
    void factoriesReturnTheSharedInstanceOnEveryCall() {
        assertSame(AttachmentBlendSpec.opaque(), AttachmentBlendSpec.opaque());
        assertSame(AttachmentBlendSpec.noWrite(), AttachmentBlendSpec.noWrite());
        assertSame(AttachmentBlendSpec.alphaBlend(), AttachmentBlendSpec.alphaBlend());
    }

    @Test
    void opaqueValueIsUnchanged() {
        AttachmentBlendSpec spec = AttachmentBlendSpec.opaque();
        assertFalse(spec.blendEnabled());
        assertEquals(BlendFactor.ONE, spec.srcColorFactor());
        assertEquals(BlendFactor.ZERO, spec.dstColorFactor());
        assertEquals(BlendOp.ADD, spec.colorOp());
        assertEquals(BlendFactor.ONE, spec.srcAlphaFactor());
        assertEquals(BlendFactor.ZERO, spec.dstAlphaFactor());
        assertEquals(BlendOp.ADD, spec.alphaOp());
        assertEquals(AttachmentBlendSpec.WRITE_RGBA, spec.colorWriteMask());
    }

    @Test
    void noWriteValueIsUnchanged() {
        AttachmentBlendSpec spec = AttachmentBlendSpec.noWrite();
        assertFalse(spec.blendEnabled());
        assertEquals(BlendFactor.ONE, spec.srcColorFactor());
        assertEquals(BlendFactor.ZERO, spec.dstColorFactor());
        assertEquals(BlendOp.ADD, spec.colorOp());
        assertEquals(0, spec.colorWriteMask());
    }

    @Test
    void alphaBlendValueIsUnchanged() {
        AttachmentBlendSpec spec = AttachmentBlendSpec.alphaBlend();
        assertTrue(spec.blendEnabled());
        assertEquals(BlendFactor.SRC_ALPHA, spec.srcColorFactor());
        assertEquals(BlendFactor.ONE_MINUS_SRC_ALPHA, spec.dstColorFactor());
        assertEquals(BlendOp.ADD, spec.colorOp());
        assertEquals(BlendFactor.ONE, spec.srcAlphaFactor());
        assertEquals(BlendFactor.ONE_MINUS_SRC_ALPHA, spec.dstAlphaFactor());
        assertEquals(BlendOp.ADD, spec.alphaOp());
        assertEquals(AttachmentBlendSpec.WRITE_RGBA, spec.colorWriteMask());
    }

    @Test
    void sharedInstancesEqualFreshlyConstructedSpecs() {
        AttachmentBlendSpec freshOpaque = new AttachmentBlendSpec(false,
                BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD,
                BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD,
                AttachmentBlendSpec.WRITE_RGBA);
        assertEquals(freshOpaque, AttachmentBlendSpec.opaque());
        assertEquals(freshOpaque.hashCode(), AttachmentBlendSpec.opaque().hashCode());
    }
}

package org.soutalab.celtium.core.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The blend-spec widening contract (pack shadow generation fix, 2026-11-29): a
 * program's blend spec is sized by its declared draw buffers, a rendering scope by
 * its attached colours, and {@link BlendStateSpec#covering(int)} is the one place
 * the two counts are reconciled - declared slots keep their spec, undeclared slots
 * become no-write, in the sense of GL's draw-buffer selection. Before this contract
 * existed the counts met unchecked inside the pipeline factory, and a 1-entry spec
 * against the shadow scope's 2 colours was BSL's IndexOutOfBounds at
 * BlendStateSpec.forAttachment (PACK-CONFIRM-LEG-VERDICTS-2026-11-29).
 */
class BlendStateSpecTest {

    @Test
    void noWriteSpecWritesNothing() {
        AttachmentBlendSpec spec = AttachmentBlendSpec.noWrite();
        assertEquals(0, spec.colorWriteMask(), "no-write means an empty colour write mask");
        assertFalse(spec.blendEnabled(), "no-write carries no blending");
    }

    @Test
    void coveringPadsUndeclaredSlotsWithNoWrite() {
        BlendStateSpec declared = BlendStateSpec.opaque(1);
        BlendStateSpec widened = declared.covering(3);
        assertEquals(3, widened.attachmentCount());
        assertEquals(AttachmentBlendSpec.opaque(), widened.forAttachment(0),
                "the declared slot keeps its spec");
        assertEquals(0, widened.forAttachment(1).colorWriteMask(),
                "the first undeclared slot is no-write");
        assertEquals(0, widened.forAttachment(2).colorWriteMask(),
                "every undeclared slot is no-write");
        assertEquals(1, declared.attachmentCount(), "covering does not mutate the original");
    }

    @Test
    void coveringKeepsPerAttachmentEntriesInOrder() {
        BlendStateSpec declared = new BlendStateSpec(java.util.List.of(
                AttachmentBlendSpec.opaque(), AttachmentBlendSpec.alphaBlend()));
        BlendStateSpec widened = declared.covering(3);
        assertEquals(AttachmentBlendSpec.opaque(), widened.forAttachment(0));
        assertEquals(AttachmentBlendSpec.alphaBlend(), widened.forAttachment(1));
        assertEquals(AttachmentBlendSpec.noWrite(), widened.forAttachment(2));
    }

    @Test
    void coveringReturnsTheSameSpecWhenAlreadyWideEnough() {
        BlendStateSpec declared = BlendStateSpec.opaque(2);
        assertSame(declared, declared.covering(2), "exact width is unchanged");
        assertSame(declared, declared.covering(1), "a wider spec is unchanged");
        assertSame(declared, declared.covering(0), "covering zero is unchanged");
    }

    @Test
    void coveringRejectsNegativeCounts() {
        assertThrows(IllegalArgumentException.class,
                () -> BlendStateSpec.opaque(1).covering(-1));
    }

    @Test
    void uniformAcrossAttachmentsReadsValueEquality() {
        assertTrue(BlendStateSpec.opaque(3).uniformAcrossAttachments(),
                "a uniform spec is uniform");
        assertTrue(new BlendStateSpec(java.util.List.of(AttachmentBlendSpec.opaque()))
                        .uniformAcrossAttachments(),
                "a single attachment is trivially uniform");
        assertFalse(new BlendStateSpec(java.util.List.of(
                        AttachmentBlendSpec.alphaBlend(), AttachmentBlendSpec.opaque()))
                        .uniformAcrossAttachments(),
                "a per-buffer override breaks uniformity");
    }

    @Test
    void flattenedToFirstSharesAttachmentZeroWithEverySlot() {
        BlendStateSpec declared = new BlendStateSpec(java.util.List.of(
                AttachmentBlendSpec.alphaBlend(), AttachmentBlendSpec.opaque(),
                AttachmentBlendSpec.noWrite()));
        BlendStateSpec flattened = declared.flattenedToFirst();
        assertEquals(3, flattened.attachmentCount(), "flattening keeps the attachment count");
        for (int i = 0; i < 3; i++) {
            assertEquals(AttachmentBlendSpec.alphaBlend(), flattened.forAttachment(i),
                    "every slot takes attachment 0's state");
        }
        assertEquals(AttachmentBlendSpec.opaque(), declared.forAttachment(1),
                "flattening does not mutate the original");
    }

    @Test
    void flattenedToFirstReturnsTheSameSpecWhenAlreadyUniform() {
        BlendStateSpec declared = BlendStateSpec.opaque(2);
        assertSame(declared, declared.flattenedToFirst(),
                "a uniform spec needs no flattening");
    }
}

/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 */
package org.soutalab.facet.shader.model;

import org.jetbrains.annotations.Nullable;
import org.soutalab.facet.core.shader.AttachmentBlendSpec;

public class BufferBlendOverride {
    private final int index;
    @Nullable
    private final GlBlendState blendMode;

    public BufferBlendOverride(int index, @Nullable GlBlendState blendMode) {
        // The index is a colortex number: the directive parser only ever
        // produces 0..MAX_COLOR_BUFFERS-1, and consumers match it against
        // the program's (non-negative) draw buffers, so a negative index
        // would freeze an override that silently matches no buffer.
        if (index < 0) {
            throw new IllegalArgumentException("index must not be negative: " + index);
        }
        this.index = index;
        this.blendMode = blendMode;
    }

    public int getIndex() {
        return index;
    }

    @Nullable
    public GlBlendState getBlendMode() {
        return blendMode;
    }

    public AttachmentBlendSpec toAttachmentBlendSpec() {
        return blendMode == null ? AttachmentBlendSpec.opaque() : blendMode.toAttachmentBlendSpec();
    }
}

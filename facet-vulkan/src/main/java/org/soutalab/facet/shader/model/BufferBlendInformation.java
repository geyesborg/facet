/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 */
package org.soutalab.facet.shader.model;

import org.jetbrains.annotations.Nullable;

public class BufferBlendInformation {
    private final int index;
    @Nullable
    private final GlBlendState blendMode;

    public BufferBlendInformation(int index, @Nullable GlBlendState blendMode) {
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
}

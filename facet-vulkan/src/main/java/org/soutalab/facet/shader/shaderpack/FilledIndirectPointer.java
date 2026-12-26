package org.soutalab.facet.shader.shaderpack;

/**
 * An {@link IndirectPointer} resolved against the renderer's actual storage-buffer
 * allocation. The resolution factory is deliberately absent here: it bound an
 * {@code IndirectPointer} through the GL-side storage buffer holder, which was not
 * absorbed. Resolution returns in S5-b against facet's own buffer allocation,
 * which is where the pack-declared index becomes a real binding.
 */
public record FilledIndirectPointer(int buffer, long offset) {

    public FilledIndirectPointer {
        // Same shape as the declared pointer it resolves: the arena slot
        // index is the pack-declared SSBO index and the offset rides
        // through unchanged, so refuse anything IndirectPointer refuses
        // instead of freezing a resolved pointer no declaration could
        // have produced.
        IndirectPointer.requireValid(buffer, offset);
    }
}

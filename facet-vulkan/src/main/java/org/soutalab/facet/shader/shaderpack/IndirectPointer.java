package org.soutalab.facet.shader.shaderpack;

/**
 * A pack's {@code indirect.<pass>} pointer: the storage buffer whose contents
 * {@code vkCmdDispatchIndirect} reads its dispatch dimensions from, and the
 * byte offset of the {@code VkDispatchIndirectCommand} inside it.
 */
public record IndirectPointer(int buffer, long offset) {

    public IndirectPointer {
        requireValid(buffer, offset);
    }

    /**
     * The one shape both pointer records accept, shared with
     * {@link FilledIndirectPointer} so the resolved pointer cannot drift
     * from the declared one. The {@code shaders.properties} parser already
     * log-and-drops anything else before constructing (buffer 0-8, the
     * SSBO range {@code parseBufferObject} accepts with 9+ reserved; a
     * non-negative, 4-byte aligned offset, since the command is three
     * {@code uint32}s), and downstream nothing re-checks: the arena passes
     * the offset through to the dispatch and even creates a scratch slot
     * for an undeclared index. Refuse it here too, naming the field, so
     * direct construction cannot freeze a reserved buffer or an offset
     * the parser would never have stored.
     */
    static void requireValid(int buffer, long offset) {
        if (buffer < 0 || buffer > 8) {
            throw new IllegalArgumentException(
                    "buffer must be an SSBO index in 0-8 (9+ are reserved): " + buffer);
        }
        if (offset < 0 || offset % 4 != 0) {
            throw new IllegalArgumentException(
                    "offset must be non-negative and 4-byte aligned: " + offset);
        }
    }
}

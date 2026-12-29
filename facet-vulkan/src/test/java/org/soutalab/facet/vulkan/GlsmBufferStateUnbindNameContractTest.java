package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The buffer-binding deletion settle ({@link GlsmBufferState#unbindName}).
 * <p>
 * Name 0 is the unbound value every empty target slot already holds, and GL
 * ignores it in a delete list. The capture delete route hands each listed
 * name to the settle without the zero guard the GLSM delete routes and the
 * sibling texture/framebuffer/VAO/renderbuffer settles all have, so a
 * delete list containing 0 swept the flat binding table for the unbound
 * value itself: every empty slot counted as a binding change and the
 * ledger version jumped once per empty slot, although no binding moved.
 * A negative name names no generated buffer and settles nothing either.
 * Deleting a bound name still clears every target naming it, one version
 * step per cleared slot, and leaves other names bound.
 * <p>
 * The ledger is the process-wide current instance, so each test saves the
 * target slots it touches and restores them in {@code finally}; the
 * version is asserted as a delta around the settle, never as an absolute.
 */
class GlsmBufferStateUnbindNameContractTest {

    private static final int UNIFORM = 0x8A11; // GL_UNIFORM_BUFFER
    private static final int SHADER_STORAGE = 0x90D2; // GL_SHADER_STORAGE_BUFFER
    private static final int COPY_READ = 0x8F36; // GL_COPY_READ_BUFFER
    private static final int NAME = 0x5EED_0011;
    private static final int OTHER = 0x5EED_0012;
    private static final int UNREFERENCED = 0x5EED_0013;

    @Test
    void deletingZeroSettlesNothing() {
        GlsmBufferState state = GlsmBufferState.current();
        int savedUniform = state.bound(UNIFORM);
        int savedStorage = state.bound(SHADER_STORAGE);
        try {
            state.bind(UNIFORM, NAME);
            state.bind(SHADER_STORAGE, NAME);
            long version = state.version();

            state.unbindName(0);

            assertEquals(NAME, state.bound(UNIFORM), "a zero delete leaves the uniform binding");
            assertEquals(NAME, state.bound(SHADER_STORAGE), "a zero delete leaves the storage binding");
            assertEquals(version, state.version(),
                    "a zero delete moves no binding, so the version must not move either");
        } finally {
            state.bind(UNIFORM, savedUniform);
            state.bind(SHADER_STORAGE, savedStorage);
        }
    }

    @Test
    void deletingNegativeOrUnreferencedSettlesNothing() {
        GlsmBufferState state = GlsmBufferState.current();
        int savedUniform = state.bound(UNIFORM);
        try {
            state.bind(UNIFORM, NAME);
            long version = state.version();

            state.unbindName(-1);
            state.unbindName(UNREFERENCED);

            assertEquals(NAME, state.bound(UNIFORM));
            assertEquals(version, state.version(),
                    "neither a negative nor an unreferenced name moves a binding or the version");
        } finally {
            state.bind(UNIFORM, savedUniform);
        }
    }

    @Test
    void deletingBoundNameClearsEveryTargetNamingIt() {
        GlsmBufferState state = GlsmBufferState.current();
        int savedUniform = state.bound(UNIFORM);
        int savedStorage = state.bound(SHADER_STORAGE);
        int savedCopyRead = state.bound(COPY_READ);
        try {
            state.bind(UNIFORM, NAME);
            state.bind(SHADER_STORAGE, NAME);
            state.bind(COPY_READ, OTHER);
            long version = state.version();

            state.unbindName(NAME);

            assertEquals(0, state.bound(UNIFORM), "the uniform target returns to unbound");
            assertEquals(0, state.bound(SHADER_STORAGE), "the storage target returns to unbound");
            assertEquals(OTHER, state.bound(COPY_READ), "another name's binding is untouched");
            assertEquals(version + 2, state.version(),
                    "one version step per cleared slot, no step for slots that did not move");
        } finally {
            state.bind(UNIFORM, savedUniform);
            state.bind(SHADER_STORAGE, savedStorage);
            state.bind(COPY_READ, savedCopyRead);
        }
    }
}

package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;

/**
 * The shader/program record stores are primitive-keyed, like the neighbouring
 * texture/buffer/vertex-array stores: {@code programs.get(currentProgram)}
 * runs on every direct-GL draw and on every uniform write, and the shared
 * monotonic id namespace quickly passes the {@code Integer} cache, so the
 * boxed form allocated a key object per lookup. These tests execute the
 * production store past the cache boundary: the shared-namespace identity
 * semantics answer exactly as before, and the per-draw lookup stays inside a
 * tight allocation bound.
 */
final class DirectGlProgramStorePrimitiveMapTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;

    @Test
    void sharedNamespaceSemanticsAreUnchangedPastTheIntegerCache() {
        DirectGlProgramStore store = new DirectGlRuntime().programStore;

        // Push the shared id namespace well past the Integer cache (127),
        // alternating kinds so both stores hold high ids.
        int shader = 0;
        int program = 0;
        for (int i = 0; i < 200; i++) {
            shader = store.createShader(GL_VERTEX_SHADER);
            program = store.createProgram();
        }
        assertTrue(shader > 127 && program > 127, "ids must pass the Integer cache");
        assertTrue(store.isShader(shader));
        assertFalse(store.isProgram(shader));
        assertTrue(store.isProgram(program));
        assertFalse(store.isShader(program));
        assertNotNull(store.shaders.get(shader));
        assertNotNull(store.programs.get(program));
        assertNull(store.shaders.get(program));
        assertNull(store.programs.get(shader));
        assertNull(store.programs.get(0));
        assertFalse(store.isProgram(0));
        assertFalse(store.isShader(0));

        // Attach/delete-flag/release still resolves through both stores.
        store.attachShader(program, shader);
        store.deleteShader(shader);
        assertTrue(store.isShader(shader),
                "delete-flagged attached shader stays until detached");
        store.detachShader(program, shader);
        assertFalse(store.isShader(shader));
        assertNull(store.shaders.get(shader));

        // Deleting the current program clears the selection; a second delete
        // and deletes of unknown ids are no-ops.
        store.useProgram(program);
        assertEquals(program, store.currentProgram);
        store.deleteProgram(program);
        assertEquals(0, store.currentProgram);
        assertFalse(store.isProgram(program));
        assertNull(store.programs.get(program));
        store.deleteProgram(program);
        store.deleteShader(shader);
        store.deleteProgram(999_999);
        store.deleteShader(999_999);
    }

    @Test
    void perDrawProgramLookupStaysInsideTheAllocationBound() {
        DirectGlProgramStore store = new DirectGlRuntime().programStore;
        int[] programs = new int[64];
        for (int i = 0; i < 200; i++) {
            store.createShader(GL_FRAGMENT_SHADER);
        }
        for (int i = 0; i < programs.length; i++) {
            programs[i] = store.createProgram();
        }
        assertTrue(programs[0] > 127, "ids must pass the Integer cache");

        // Warm the JIT and the map internals before measuring.
        long warm = 0;
        for (int i = 0; i < 20_000; i++) {
            warm += lookupRound(store, programs, i);
        }
        assertTrue(warm > 0);

        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long tid = Thread.currentThread().threadId();
        long before = mx.getThreadAllocatedBytes(tid);
        long sum = 0;
        int rounds = 100_000;
        for (int i = 0; i < rounds; i++) {
            sum += lookupRound(store, programs, i);
        }
        long allocated = mx.getThreadAllocatedBytes(tid) - before;

        // Every round resolves a live program record plus the isProgram probe.
        assertEquals((long) rounds * 2, sum);
        assertTrue(allocated < 64 * 1024,
                "per-draw program lookups allocated " + allocated + " bytes over "
                        + rounds + " rounds");
    }

    private static int lookupRound(DirectGlProgramStore store, int[] programs, int i) {
        // The lookup the draw assembler and every uniform write make, with a
        // varying id so the probe cannot be hoisted.
        int id = programs[i & (programs.length - 1)];
        return (store.programs.get(id) != null ? 1 : 0)
                + (store.isProgram(id) ? 1 : 0);
    }
}

package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 68 under #1822: {@link PixelUnpackState}'s fallback byte store was a boxed
 * {@code HashMap<Integer, ByteBuffer>} even though every key is a GL buffer name, minted
 * past the Integer cache within a session. {@code storage()} reads it on every
 * pixel-unpack upload that reaches the fallback - the shipped path installs no supplier,
 * so that is every read - and the filing and deletion-settle seats paid the same boxing.
 * The store is now the primitive fastutil shape {@link GlsmBufferState}'s byte store
 * beside it already uses. The answers that must not move: a filed buffer reads back as
 * itself, an absent name falls through (to the buffer state's store, empty here), filing
 * null answers as filing nothing, forgetting drops the filing, and a registered supplier
 * still wins over the fallback while a supplier answering null still falls to it.
 */
class PixelUnpackFallbackStoragePrimitiveContractTest {

    // Names far past the Integer cache and past anything a test session mints, so the
    // shared singleton's other tenants cannot collide with this suite.
    private static final int BUFFER = 0x5EED_6801;
    private static final int OTHER = 0x5EED_6802;
    private static final int ABSENT = 0x5EED_6803;

    @Test
    void fallbackStoreIsPrimitiveAndAnswersAreUnchanged() throws Exception {
        PixelUnpackState state = PixelUnpackState.current();
        Field field = PixelUnpackState.class.getDeclaredField("fallbackStorage");
        field.setAccessible(true);
        Object ledger = field.get(state);
        assertTrue(ledger instanceof Int2ObjectOpenHashMap,
                "fallbackStorage must be a primitive int-to-object map, got " + ledger.getClass());

        ByteBuffer filed = ByteBuffer.allocate(16);
        ByteBuffer replacement = ByteBuffer.allocate(8);
        ByteBuffer supplied = ByteBuffer.allocate(4);
        try {
            // Absent falls through; nothing is filed under these names anywhere.
            assertNull(state.storage(ABSENT));

            // A filing reads back as itself, and re-filing replaces it.
            state.fileFallbackStorage(BUFFER, filed);
            assertSame(filed, state.storage(BUFFER));
            state.fileFallbackStorage(BUFFER, replacement);
            assertSame(replacement, state.storage(BUFFER));
            assertNull(state.storage(OTHER), "a neighbouring name stays absent");

            // Filing null answers as filing nothing: the fall-through, not the old bytes.
            state.fileFallbackStorage(BUFFER, null);
            assertNull(state.storage(BUFFER));

            // Forgetting drops the filing (the deletion settle).
            state.fileFallbackStorage(BUFFER, filed);
            state.forgetFallbackStorage(BUFFER);
            assertNull(state.storage(BUFFER));
            state.forgetFallbackStorage(BUFFER);
            assertNull(state.storage(BUFFER), "forgetting an absent name is a no-op");

            // A registered supplier wins over the fallback; one answering null falls to it.
            state.fileFallbackStorage(BUFFER, filed);
            state.storageSupplier(name -> supplied);
            assertSame(supplied, state.storage(BUFFER));
            state.storageSupplier(name -> null);
            assertSame(filed, state.storage(BUFFER));
        } finally {
            state.storageSupplier(null);
            state.forgetFallbackStorage(BUFFER);
            state.forgetFallbackStorage(OTHER);
            state.forgetFallbackStorage(ABSENT);
        }
    }
}

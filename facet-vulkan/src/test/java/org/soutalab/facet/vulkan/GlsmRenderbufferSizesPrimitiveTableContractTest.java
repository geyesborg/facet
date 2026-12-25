package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;

/**
 * The renderbuffer size records ({@link GlsmClientArrayState#renderbufferStorage},
 * {@link GlsmClientArrayState#renderbufferSize} and
 * {@link GlsmClientArrayState#removeRenderbufferSize}) are keyed by the renderbuffer name.
 * Names sit outside the Integer cache, so the records are held in a primitive int map like
 * the client-pointer and VAO attribute tables in the same owner; these tests execute the
 * real owner and check the storage/query/delete semantics on both sides of the cache
 * boundary. Stored arrays are never null, so a null answer still means the name never got
 * storage.
 * <p>
 * The owner is a process-wide singleton, so the tests only use synthetic names no
 * production caller touches and remove every record they file.
 */
class GlsmRenderbufferSizesPrimitiveTableContractTest {

    @Test
    void theSizeTableIsKeyedPrimitivelyLikeItsSiblingTables() throws Exception {
        Field field = GlsmClientArrayState.class.getDeclaredField("renderbufferSizes");
        assertEquals(it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap.class, field.getType(),
                "renderbuffer sizes must not box the name on every storage write, query or delete");
    }

    @Test
    void storageQueryAndDeleteAnswerExactlyAcrossTheIntegerCacheBoundary() {
        GlsmClientArrayState owner = GlsmClientArrayState.current();
        int[] names = {0x7B21_0000 + 127, 0x7B21_0000 + 128, -0x7B21_0080, -0x7B21_0081,
                Integer.MAX_VALUE - 11, Integer.MIN_VALUE + 11};
        try {
            for (int name : names) {
                assertNull(owner.renderbufferSize(name), "no storage yet answers null");
            }
            long version = owner.version();
            for (int i = 0; i < names.length; i++) {
                owner.renderbufferStorage(names[i], 100 + i, 200 + i);
            }
            assertTrue(owner.version() > version, "a storage write bumps the owner version");
            for (int i = 0; i < names.length; i++) {
                int sameValue = Integer.parseInt(Integer.toString(names[i]));
                assertArrayEquals(new int[] {100 + i, 200 + i}, owner.renderbufferSize(sameValue),
                        "each name answers its own {width, height}");
            }
            int[] before = owner.renderbufferSize(names[0]);
            owner.renderbufferStorage(names[0], 640, 480);
            assertArrayEquals(new int[] {640, 480}, owner.renderbufferSize(names[0]),
                    "re-storage replaces the size");
            assertNotSame(before, owner.renderbufferSize(names[0]),
                    "re-storage files a fresh array, as before");
            assertSame(owner.renderbufferSize(names[1]), owner.renderbufferSize(names[1]),
                    "a query hands back the filed array itself, as before");
            owner.removeRenderbufferSize(names[0]);
            assertNull(owner.renderbufferSize(names[0]), "a deleted name answers null again");
            owner.removeRenderbufferSize(names[0]);
            assertNull(owner.renderbufferSize(names[0]), "deleting an absent name is a no-op");
            assertArrayEquals(new int[] {101, 201}, owner.renderbufferSize(names[1]),
                    "deleting one name leaves its neighbours filed");
        } finally {
            for (int name : names) {
                owner.removeRenderbufferSize(name);
            }
        }
    }

    @Test
    void zeroSizedStorageIsFiledNotAbsent() {
        GlsmClientArrayState owner = GlsmClientArrayState.current();
        int name = 0x7B22_0001;
        try {
            owner.renderbufferStorage(name, 0, 0);
            assertArrayEquals(new int[] {0, 0}, owner.renderbufferSize(name),
                    "a stored {0, 0} is a record, distinct from never-stored null");
        } finally {
            owner.removeRenderbufferSize(name);
        }
        assertNull(owner.renderbufferSize(name));
    }
}

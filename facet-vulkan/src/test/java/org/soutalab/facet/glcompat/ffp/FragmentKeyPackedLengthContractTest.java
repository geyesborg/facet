package org.soutalab.facet.glcompat.ffp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link FragmentKey#fromPacked(long[], int)} is the only way to build a key, and every
 * accessor reads {@code packed[0]} or counts units from the packed length. The producer
 * contract is 1..4 significant longs ({@code packFromState} returns
 * {@code max(1, nrEnabled)}, {@code ShaderCache} documents {@code fkLen} 1..4), but the
 * factory accepted any length: 0 built a key whose accessors throw
 * {@link ArrayIndexOutOfBoundsException}, a length past {@code MAX_UNITS} invented extra
 * texture units, and a length past the scratch array zero-padded invented disabled units
 * instead of naming the desync.
 */
class FragmentKeyPackedLengthContractTest {

    @Test
    void validLengthsBuildTheSameKeyAsBefore() {
        final long[] scratch = {1L << 14, 1L, 0L, 1L};
        for (int len = 1; len <= FragmentKey.MAX_UNITS; len++) {
            final FragmentKey key = FragmentKey.fromPacked(scratch, len);
            assertEquals(len, key.nrEnabledUnits(), "len " + len);
            assertTrue(key.unitEnabled(0), "unit 0 enabled at len " + len);
            assertEquals(key, FragmentKey.fromPacked(scratch.clone(), len), "equality at len " + len);
            assertEquals(key.hashCode(), FragmentKey.fromPacked(scratch.clone(), len).hashCode(),
                    "hash at len " + len);
            assertNotNull(key.toString(), "toString at len " + len);
        }
        assertEquals(0, FragmentKey.fromPacked(new long[]{0L}, 1).nrEnabledUnits(),
                "a single disabled unit still counts as no enabled units");
    }

    @Test
    void emptyAndNegativeLengthsAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> FragmentKey.fromPacked(new long[FragmentKey.MAX_UNITS], 0));
        assertThrows(IllegalArgumentException.class,
                () -> FragmentKey.fromPacked(new long[FragmentKey.MAX_UNITS], -1));
    }

    @Test
    void lengthsPastTheUnitTableAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> FragmentKey.fromPacked(new long[FragmentKey.MAX_UNITS + 1], FragmentKey.MAX_UNITS + 1));
    }

    @Test
    void lengthsPastTheScratchArrayAreRefusedInsteadOfZeroPadded() {
        assertThrows(IllegalArgumentException.class,
                () -> FragmentKey.fromPacked(new long[]{1L << 14, 1L}, 3));
        assertThrows(NullPointerException.class, () -> FragmentKey.fromPacked(null, 1));
    }
}

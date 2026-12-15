package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

/**
 * perfnext12: {@link DirectGlCaptureEntry}'s {@code attribMasks} census map was
 * boxed ({@code Map<Integer, Long>} backed by {@code HashMap}), so every
 * {@code glPushAttrib} mask note boxed both the mask and its count. It is now a
 * fastutil primitive map ({@code Int2LongOpenHashMap}).
 * <p>
 * This contract pins the primitive field type and the counting semantics:
 * stored counts are always {@code >= 1}, so the primitive map's absent default
 * of {@code 0} keeps "not seen yet" distinct exactly like the boxed map's
 * {@code null} did. Mask key {@code 0} and negative masks (for example
 * {@code GL_ALL_ATTRIB_BITS == -1} as an {@code int}) stay legitimate keys, and
 * the {@code MAX_ATTRIB_MASKS} cap still refuses new keys once full while
 * existing keys keep counting.
 */
class AttribMasksPrimitiveContractTest {

    private static DirectGlCaptureEntry newEntry() throws Exception {
        Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Unsafe unsafe = (Unsafe) unsafeField.get(null);
        // allocateInstance skips the constructor (which would need a live GL
        // context), so the field initializer is replayed by hand here.
        DirectGlCaptureEntry entry = (DirectGlCaptureEntry) unsafe.allocateInstance(DirectGlCaptureEntry.class);
        Field field = DirectGlCaptureEntry.class.getDeclaredField("attribMasks");
        field.setAccessible(true);
        field.set(entry, new Int2LongOpenHashMap());
        return entry;
    }

    private static Int2LongOpenHashMap masksOf(DirectGlCaptureEntry entry) throws Exception {
        Field field = DirectGlCaptureEntry.class.getDeclaredField("attribMasks");
        field.setAccessible(true);
        Object value = field.get(entry);
        assertTrue(value instanceof Int2LongOpenHashMap, "attribMasks is a fastutil Int2LongOpenHashMap");
        return (Int2LongOpenHashMap) value;
    }

    private static void note(DirectGlCaptureEntry entry, int mask) throws Exception {
        Method method = DirectGlCaptureEntry.class.getDeclaredMethod("noteAttribMask", int.class);
        method.setAccessible(true);
        method.invoke(entry, mask);
    }

    @Test
    void countsStartAtOneAndIncrementPerMask() throws Exception {
        DirectGlCaptureEntry entry = newEntry();
        Int2LongOpenHashMap masks = masksOf(entry);

        note(entry, 0x0001);
        assertEquals(1L, masks.get(0x0001));
        note(entry, 0x0001);
        note(entry, 0x0001);
        assertEquals(3L, masks.get(0x0001));
        assertEquals(1, masks.size());
        assertEquals(0L, masks.get(0x0002), "unseen mask reads as the absent default");
    }

    @Test
    void maskZeroAndNegativeMasksAreLegitimateKeys() throws Exception {
        DirectGlCaptureEntry entry = newEntry();
        Int2LongOpenHashMap masks = masksOf(entry);

        note(entry, 0);
        note(entry, 0);
        assertEquals(2L, masks.get(0), "mask 0 is a stored key, not the absent default");

        note(entry, -1);
        assertEquals(1L, masks.get(-1), "GL_ALL_ATTRIB_BITS (-1) counts under its own key");
        assertEquals(2, masks.size());
    }

    @Test
    void capRefusesNewKeysButExistingKeysKeepCounting() throws Exception {
        DirectGlCaptureEntry entry = newEntry();
        Int2LongOpenHashMap masks = masksOf(entry);

        for (int mask = 1; mask <= 64; mask++) {
            note(entry, mask);
        }
        assertEquals(64, masks.size());

        note(entry, 65);
        assertEquals(64, masks.size(), "65th distinct mask is refused at the cap");
        assertEquals(0L, masks.get(65));

        note(entry, 64);
        assertEquals(2L, masks.get(64), "an already-seated mask still increments at the cap");
    }
}

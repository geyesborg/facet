package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;

/**
 * perfnext10: the per-program GL-less hash table ({@code Program.gllessHashLocations})
 * was a boxed {@code HashMap<Integer, Integer>} even though both sides are plain
 * ints: the name hash at link time and the canonical location it resolves to on
 * the defensive fallback read in {@code DirectGlProgramStore.resolveLocation}.
 * It is now a fastutil primitive map. The semantics that must not move: a stored
 * canonical location 0 is a real answer, so absence reads -1 through the map's
 * default return value (the boxed form answered {@code null}, which the reader
 * translated to -1), and the link-time build keeps the first name on a hash
 * collision ({@code putIfAbsent}).
 */
class ProgramGllessHashLocationsPrimitiveContractTest {

    @Test
    void gllessHashLocationsIsPrimitiveWithMinusOneDefault() throws Exception {
        DirectGlRecords.Program rec = new DirectGlRecords.Program();
        Field field = DirectGlRecords.Program.class.getDeclaredField("gllessHashLocations");
        field.setAccessible(true);
        Object value = field.get(rec);
        assertTrue(value instanceof Int2IntOpenHashMap);
        Int2IntOpenHashMap map = (Int2IntOpenHashMap) value;
        assertEquals(-1, map.defaultReturnValue());
    }

    @Test
    void storedZeroIsLegitimateAndAbsentReadsMinusOne() {
        DirectGlRecords.Program rec = new DirectGlRecords.Program();
        Int2IntOpenHashMap map = rec.gllessHashLocations;

        assertEquals(-1, map.get(123456789));
        map.putIfAbsent(123456789, 0);
        assertEquals(0, map.get(123456789), "canonical location 0 must survive as a stored value");
        map.putIfAbsent(123456789, 7);
        assertEquals(0, map.get(123456789), "putIfAbsent keeps the first name's location");
        map.clear();
        assertEquals(-1, map.get(123456789));
    }
}

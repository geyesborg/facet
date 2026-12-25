package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Perf seat 104 (#1822): VanillaPostExecutor's two int-keyed tables were boxed
 * {@code HashMap<Integer, ...>}. {@code runSupplied} is probed/put per pass
 * input and output by framebuffer id during resolve, and {@code slabs} is
 * probed per scratch target through a capturing {@code computeIfAbsent}
 * lambda, so every post run boxed ids and allocated the lambda on hits too.
 * Both are now primitive-keyed {@link Int2ObjectOpenHashMap}; absent still
 * answers null, which is what every consumer already checks.
 */
class VanillaPostPrimitiveTablesContractTest {

    @Test
    void intKeyedTablesArePrimitiveKeyed() throws Exception {
        Field slabs = VanillaPostExecutor.class.getDeclaredField("slabs");
        assertEquals(Int2ObjectOpenHashMap.class, slabs.getType(),
                "slabs probes by primitive memory-type index, no boxed Integer or lambda");
        Field supplied = VanillaPostExecutor.class.getDeclaredField("runSupplied");
        assertEquals(Int2ObjectOpenHashMap.class, supplied.getType(),
                "runSupplied probes by primitive framebuffer id, no boxed Integer per pass");
    }

    @Test
    void suppliedSemanticsAreExact() {
        Int2ObjectOpenHashMap<String> table = new Int2ObjectOpenHashMap<>();
        assertNull(table.get(10), "absent answers null, as the boxed map did");
        table.put(10, "outline");
        table.put(-1, "negative");
        table.put(Integer.MAX_VALUE, "large");
        assertEquals("outline", table.get(10));
        assertEquals("negative", table.get(-1), "negative ids stay distinct keys");
        assertEquals("large", table.get(Integer.MAX_VALUE), "ids past the Integer cache stay exact");
        assertNull(table.get(11));
        String replacement = "replaced";
        table.put(10, replacement);
        assertSame(replacement, table.get(10), "re-put replaces, as HashMap.put did");
        table.clear();
        assertNull(table.get(10), "clear drops every supplied target between runs");
        assertEquals(0, table.size());
    }
}

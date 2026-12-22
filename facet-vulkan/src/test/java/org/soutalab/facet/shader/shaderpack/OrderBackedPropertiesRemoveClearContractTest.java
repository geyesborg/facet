package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Ordered iteration must agree with the map itself: remove and clear
 * used to update only the Properties store, so forEach kept yielding
 * removed entries (and a cleared-then-reloaded map yielded the old
 * entries alongside the new) while getProperty and size said they
 * were gone.
 */
class OrderBackedPropertiesRemoveClearContractTest {

    private static List<String> orderedKeys(OrderBackedProperties properties) {
        List<String> keys = new ArrayList<>();
        properties.forEach((key, value) -> keys.add(key + "=" + value));
        return keys;
    }

    @Test
    void removeDropsTheEntryFromOrderedIteration() throws IOException {
        OrderBackedProperties properties = new OrderBackedProperties();
        properties.load(new StringReader("a=1\nb=2\nc=3\n"));

        assertEquals("2", properties.remove("b"));
        assertNull(properties.getProperty("b"));
        assertEquals(List.of("a=1", "c=3"), orderedKeys(properties));

        // Removing an absent key changes nothing.
        assertNull(properties.remove("missing"));
        assertEquals(List.of("a=1", "c=3"), orderedKeys(properties));
    }

    @Test
    void clearThenReloadYieldsOnlyTheNewEntries() throws IOException {
        OrderBackedProperties properties = new OrderBackedProperties();
        properties.load(new StringReader("a=1\nb=2\n"));

        properties.clear();
        assertEquals(0, properties.size());
        assertEquals(List.of(), orderedKeys(properties));

        properties.load(new StringReader("c=3\n"));
        assertEquals(List.of("c=3"), orderedKeys(properties));
    }

    @Test
    void loadPutAndDuplicateOrderAreUnchanged() throws IOException {
        OrderBackedProperties properties = new OrderBackedProperties();
        properties.load(new StringReader("a=1\nb=2\na=3\n"));
        properties.put("c", "4");

        assertEquals("3", properties.getProperty("a"));
        assertEquals(List.of("a=3", "b=2", "c=4"), orderedKeys(properties));
    }
}

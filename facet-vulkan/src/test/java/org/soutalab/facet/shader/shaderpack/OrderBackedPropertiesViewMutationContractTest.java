package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Ordered iteration must agree with the map itself on every mutation
 * path, not only remove/clear: the collection views and replaceAll
 * write only the Properties store, so forEach used to resurrect
 * view-removed entries and yield stale values, a clone shared the
 * ordered table with its original, and a deserialized instance threw
 * NullPointerException on first touch because the table is transient.
 */
class OrderBackedPropertiesViewMutationContractTest {

    private static List<String> orderedKeys(OrderBackedProperties properties) {
        List<String> keys = new ArrayList<>();
        properties.forEach((key, value) -> keys.add(key + "=" + value));
        return keys;
    }

    private static OrderBackedProperties loaded() throws IOException {
        OrderBackedProperties properties = new OrderBackedProperties();
        properties.load(new StringReader("a=1\nb=2\nc=3\n"));
        return properties;
    }

    @Test
    void viewRemovalsDropTheEntryFromOrderedIteration() throws IOException {
        OrderBackedProperties properties = loaded();

        Iterator<Map.Entry<Object, Object>> it = properties.entrySet().iterator();
        while (it.hasNext()) {
            if ("b".equals(it.next().getKey())) {
                it.remove();
            }
        }
        assertNull(properties.getProperty("b"));
        assertEquals(List.of("a=1", "c=3"), orderedKeys(properties));

        properties.keySet().remove("a");
        assertEquals(List.of("c=3"), orderedKeys(properties));

        // Re-putting a view-removed key appends, as remove-then-put does,
        // instead of resurrecting its old slot.
        properties.put("a", "9");
        assertEquals(List.of("c=3", "a=9"), orderedKeys(properties));
    }

    @Test
    void replaceAllValuesReachOrderedIteration() throws IOException {
        OrderBackedProperties properties = loaded();

        properties.replaceAll((key, value) -> value + "x");

        assertEquals("2x", properties.getProperty("b"));
        assertEquals(List.of("a=1x", "b=2x", "c=3x"), orderedKeys(properties));
    }

    @Test
    void cloneHasItsOwnOrderedTable() throws IOException {
        OrderBackedProperties properties = loaded();
        OrderBackedProperties copy = (OrderBackedProperties) properties.clone();

        copy.remove("b");
        copy.put("d", "4");

        assertEquals(List.of("a=1", "b=2", "c=3"), orderedKeys(properties));
        assertEquals(List.of("a=1", "c=3", "d=4"), orderedKeys(copy));
    }

    @Test
    void deserializedInstanceStillIteratesAndAcceptsPuts() throws Exception {
        OrderBackedProperties properties = loaded();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(properties);
        }
        OrderBackedProperties restored;
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            restored = (OrderBackedProperties) in.readObject();
        }

        assertEquals(3, restored.size());
        assertEquals("2", restored.getProperty("b"));
        // Order is the store's own after a round trip; membership and
        // values are exact, and new puts append after the restored keys.
        List<String> keys = orderedKeys(restored);
        assertEquals(3, keys.size());
        org.junit.jupiter.api.Assertions.assertTrue(
                keys.containsAll(List.of("a=1", "b=2", "c=3")), keys.toString());

        restored.put("d", "4");
        keys = orderedKeys(restored);
        assertEquals("d=4", keys.get(keys.size() - 1));
    }
}

package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SEM_* ids are the dispatch key between the capture table and the executor switch.
 * Parallel lanes allocate new ids from the same main tip, so two branches can pick
 * the same number for different seats (2026-12-11: #983/#984 both took 85,
 * #989/#990 both took 92, #990/#991 both took 95-96). A collision that survives
 * a merge silently routes one seat's calls into the other seat. This pins the
 * invariant mechanically: every SEM_* constant owns a distinct value, so the
 * second branch to land fails CI until it renumbers.
 */
class SemanticsIdUniquenessContractTest {

    @Test
    void everySemanticsIdIsUnique() throws Exception {
        Map<Integer, String> byValue = new HashMap<>();
        StringBuilder collisions = new StringBuilder();
        for (Field field : DirectGlCaptureEntry.class.getDeclaredFields()) {
            if (!field.getName().startsWith("SEM_")
                    || field.getType() != int.class
                    || !Modifier.isStatic(field.getModifiers())
                    || !Modifier.isFinal(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            int value = field.getInt(null);
            String previous = byValue.putIfAbsent(value, field.getName());
            if (previous != null) {
                collisions.append(value).append(": ").append(previous)
                        .append(" vs ").append(field.getName()).append("; ");
            }
        }
        assertTrue(byValue.size() > 50, "expected the SEM_* table, found " + byValue.size());
        assertTrue(collisions.isEmpty(), "SEM_* id collisions: " + collisions);
    }
}

package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * McPatcherProperties is a pure value type, but asMap() wrapped only the
 * outer map: its inner lists stayed the parser's live ArrayLists, so a
 * caller could add, clear or reorder one through asMap().get(key) and
 * rewrite get()/getAll()/tokens() - and every rule built from the same
 * instance afterwards - while getAll() refused the same write. The table
 * is frozen at construction instead, keeping file order and contents.
 */
class McPatcherPropertiesFrozenTableContractTest {

    @Test
    void asMapInnerListsRefuseWrites() {
        McPatcherProperties props = McPatcherProperties.parse(
                "method=ctm\ntiles=0-3\nmethod=horizontal\n");

        assertThrows(UnsupportedOperationException.class,
                () -> props.asMap().get("method").add("vertical"));
        assertThrows(UnsupportedOperationException.class,
                () -> props.asMap().get("method").clear());
        assertThrows(UnsupportedOperationException.class,
                () -> props.asMap().get("tiles").set(0, "9"));
        assertThrows(UnsupportedOperationException.class,
                () -> props.asMap().put("extra", List.of("x")));
        assertThrows(UnsupportedOperationException.class,
                () -> props.getAll("method").add("vertical"));

        assertEquals("horizontal", props.get("method"),
                "last duplicate still wins for single reads");
        assertEquals(List.of("ctm", "horizontal"), props.getAll("method"),
                "every duplicate value stays reachable, in file order");
        assertEquals(List.of("0-3"), props.tokens("tiles"));
    }

    @Test
    void fileOrderAndContentsSurviveTheFreeze() {
        McPatcherProperties props = McPatcherProperties.parse(
                "zeta=1\nalpha=2\nzeta=3\nmid=4 5\n");

        assertEquals(List.of("zeta", "alpha", "mid"),
                new ArrayList<>(props.asMap().keySet()));
        assertEquals(Map.of(
                        "zeta", List.of("1", "3"),
                        "alpha", List.of("2"),
                        "mid", List.of("4 5")),
                props.asMap());
        assertEquals(List.of("4", "5"), props.tokens("mid"));
        assertTrue(props.asMap().get("absent") == null);
        assertEquals(List.of(), props.getAll("absent"));
    }

    @Test
    void emptyAndCommentOnlyFilesStayEmpty() {
        for (String text : List.of("", "\n\n", "# only a comment\n! another\n")) {
            McPatcherProperties props = McPatcherProperties.parse(text);
            assertTrue(props.asMap().isEmpty());
            assertThrows(UnsupportedOperationException.class,
                    () -> props.asMap().put("k", List.of("v")));
        }
    }

    @Test
    void randomTablesReadBackExactlyAndRefuseEveryInnerWrite() {
        Random random = new Random(0x5EED_0252L);
        for (int trial = 0; trial < 2000; trial++) {
            int keys = random.nextInt(9);
            StringBuilder text = new StringBuilder();
            Map<String, List<String>> expected = new java.util.LinkedHashMap<>();
            for (int i = 0; i < keys; i++) {
                String key = "k" + random.nextInt(5);
                String value = "v" + random.nextInt(1000);
                text.append(key).append('=').append(value).append('\n');
                expected.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
            }
            McPatcherProperties props = McPatcherProperties.parse(text.toString());

            assertEquals(new ArrayList<>(expected.keySet()),
                    new ArrayList<>(props.asMap().keySet()), "trial " + trial);
            assertEquals(expected, props.asMap(), "trial " + trial);
            for (Map.Entry<String, List<String>> e : expected.entrySet()) {
                assertEquals(e.getValue(), props.getAll(e.getKey()));
                assertEquals(e.getValue().get(e.getValue().size() - 1), props.get(e.getKey()));
                assertThrows(UnsupportedOperationException.class,
                        () -> props.asMap().get(e.getKey()).add("mutated"));
            }
            assertEquals(expected, props.asMap(),
                    "refused writes changed nothing, trial " + trial);
        }
    }
}

package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.OptionalInt;

import org.junit.jupiter.api.Test;

class McVersionDefinesFrozenEntryContractTest {
    @Test
    void nullDefinesOrElementRefusedByName() {
        NullPointerException table = assertThrows(NullPointerException.class,
            () -> McVersionDefines.withMcVersion(null, 11800));
        assertTrue(table.getMessage().contains("defines"), table.getMessage());
        NullPointerException lookup = assertThrows(NullPointerException.class,
            () -> McVersionDefines.mcVersionOf(null));
        assertTrue(lookup.getMessage().contains("defines"), lookup.getMessage());
        NullPointerException element = assertThrows(NullPointerException.class,
            () -> McVersionDefines.withMcVersion(Arrays.asList(new StringPair("A", "1"), null), 11800));
        assertTrue(element.getMessage().contains("defines[1]"), element.getMessage());
        NullPointerException lookupElement = assertThrows(NullPointerException.class,
            () -> McVersionDefines.mcVersionOf(Arrays.asList((StringPair) null)));
        assertTrue(lookupElement.getMessage().contains("defines[0]"), lookupElement.getMessage());
    }

    @Test
    void replacedDefinesTableIsFrozenAndOrdinaryDefinesUnchanged() {
        List<StringPair> replaced = McVersionDefines.withMcVersion(
            List.of(new StringPair("A", "1"), new StringPair("MC_VERSION", "11202")), 11800);

        assertEquals(List.of("A=1", "MC_VERSION=11800"),
            replaced.stream().map(pair -> pair.getKey() + "=" + pair.getValue()).toList());
        assertThrows(UnsupportedOperationException.class,
            () -> replaced.add(new StringPair("B", "2")));
        assertEquals(OptionalInt.of(11800), McVersionDefines.mcVersionOf(replaced));
    }
}

package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.OptionalInt;

import org.junit.jupiter.api.Test;

class McVersionDefinesContractTest {
    @Test
    void replacementRemovesAllVersionDefinesAndAppendsAfterOtherDefines() {
        List<StringPair> defines = List.of(new StringPair("MC_VERSION", "11202"),
            new StringPair("A", "1"), new StringPair("MC_VERSION", "ignored"),
            new StringPair("B", "2"), new StringPair("A", "3"));

        List<StringPair> replaced = McVersionDefines.withMcVersion(defines, 11800);

        assertEquals(List.of("A=1", "B=2", "A=3", "MC_VERSION=11800"),
            replaced.stream().map(pair -> pair.getKey() + "=" + pair.getValue()).toList());
    }

    @Test
    void lastVersionWinsEvenIfAnEarlierVersionWasInvalid() {
        assertEquals(OptionalInt.of(11800), McVersionDefines.mcVersionOf(List.of(
            new StringPair("MC_VERSION", "invalid"), new StringPair("MC_VERSION", "11800"),
            new StringPair("OTHER", "11202"))));
    }

    @Test
    void absentVersionIsEmpty() {
        assertEquals(OptionalInt.empty(), McVersionDefines.mcVersionOf(List.of(new StringPair("OTHER", "1"))));
    }

    @Test
    void nonIntegerEffectiveVersionIsRejected() {
        assertThrows(IllegalStateException.class, () -> McVersionDefines.mcVersionOf(List.of(
            new StringPair("MC_VERSION", "11202"), new StringPair("MC_VERSION", "118.00"))));
    }
}

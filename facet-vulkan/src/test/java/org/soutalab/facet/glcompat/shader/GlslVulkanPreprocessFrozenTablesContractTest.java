package org.soutalab.facet.glcompat.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * {@code GlslVulkanPreprocess.Result} and {@code Metadata} retained the
 * caller's sets and handed them out live. {@code run()} caches each
 * {@code Result} and returns the same instance to every later caller, so
 * one holder clearing or adding a name would poison the cached entry for
 * every shader compiled after it; {@code collectEdits} handed over its
 * working {@code HashSet}s the same way. The sibling
 * {@code ShaderIndex.Directives} in this package already freezes its
 * tables; these records now do the same.
 */
class GlslVulkanPreprocessFrozenTablesContractTest {

    @Test
    void resultTablesRefuseMutationAndIgnoreProducerWrites() {
        Set<String> bools = new HashSet<>(Set.of("flagA", "flagB"));
        Set<String> inputs = new HashSet<>(Set.of("inPosition"));
        GlslVulkanPreprocess.Result result =
                new GlslVulkanPreprocess.Result("void main() {}", bools, inputs);

        bools.add("flagC");
        bools.remove("flagA");
        inputs.clear();
        assertEquals(Set.of("flagA", "flagB"), result.boolUniforms());
        assertEquals(Set.of("inPosition"), result.explicitVsInputs());

        assertThrows(UnsupportedOperationException.class,
                () -> result.boolUniforms().add("sentinel"));
        assertThrows(UnsupportedOperationException.class,
                () -> result.boolUniforms().remove("flagA"));
        assertThrows(UnsupportedOperationException.class,
                () -> result.explicitVsInputs().clear());
        assertFalse(result.boolUniforms().contains("sentinel"));
        assertEquals("void main() {}", result.rewrittenSource());
    }

    @Test
    void metadataTablesRefuseMutationAndIgnoreProducerWrites() {
        Set<String> bools = new HashSet<>(Set.of("flagA"));
        Set<String> inputs = new HashSet<>(Set.of("inNormal", "inUv"));
        GlslVulkanPreprocess.Metadata meta =
                new GlslVulkanPreprocess.Metadata(bools, inputs, true);

        bools.clear();
        inputs.add("inColor");
        assertEquals(Set.of("flagA"), meta.boolUniforms());
        assertEquals(Set.of("inNormal", "inUv"), meta.explicitVsInputs());
        assertTrue(meta.needsSamplerless());

        assertThrows(UnsupportedOperationException.class,
                () -> meta.boolUniforms().add("sentinel"));
        assertThrows(UnsupportedOperationException.class,
                () -> meta.explicitVsInputs().remove("inNormal"));
        assertFalse(meta.explicitVsInputs().contains("sentinel"));
    }

    @Test
    void emptyTablesStayEmptyAndFrozen() {
        GlslVulkanPreprocess.Result result =
                new GlslVulkanPreprocess.Result("", Set.of(), Set.of());
        assertTrue(result.boolUniforms().isEmpty());
        assertTrue(result.explicitVsInputs().isEmpty());
        assertThrows(UnsupportedOperationException.class,
                () -> result.boolUniforms().add("sentinel"));
    }
}

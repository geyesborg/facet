package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlShaderCompiler.CompiledProgram;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator;

/**
 * A compiled program's layout tables are frozen at construction. The
 * program store caches the record and answers GL queries (active
 * uniforms/attributes, sampler units, block bindings) from these tables
 * for the program's whole life, so neither the caller's lists nor a
 * holder of an accessor result may move the layout afterwards.
 */
final class DirectGlShaderCompilerCompiledProgramFrozenTablesContractTest {

    private static ModGlslTranslator.Attribute attribute(String name, int location) {
        return new ModGlslTranslator.Attribute(name, "vec3", location);
    }

    private static ModGlslTranslator.UniformMember uniform(String name, int offset) {
        return new ModGlslTranslator.UniformMember(name, "float", 0, offset, 4);
    }

    private static ModGlslTranslator.SamplerBinding sampler(String name, int binding) {
        return new ModGlslTranslator.SamplerBinding(name, "sampler2D", binding);
    }

    private static ModGlslTranslator.BlockBinding block(String name, int binding) {
        return new ModGlslTranslator.BlockBinding(name, "uniform", 0, binding, binding);
    }

    @Test
    void producerMutationAfterConstructionDoesNotMoveTheLayout() {
        List<ModGlslTranslator.Attribute> attributes = new ArrayList<>(List.of(attribute("pos", 0)));
        List<ModGlslTranslator.UniformMember> uniforms = new ArrayList<>(List.of(uniform("gain", 0)));
        List<ModGlslTranslator.SamplerBinding> samplers = new ArrayList<>(List.of(sampler("tex", 0)));
        List<ModGlslTranslator.BlockBinding> blocks = new ArrayList<>(List.of(block("ubo", 0)));

        CompiledProgram compiled = new CompiledProgram(
                null, attributes, uniforms, 4, samplers, 1, blocks, null);

        attributes.add(attribute("normal", 1));
        uniforms.clear();
        samplers.set(0, sampler("other", 3));
        blocks.remove(0);

        assertEquals(List.of(attribute("pos", 0)), compiled.attributes());
        assertEquals(List.of(uniform("gain", 0)), compiled.uniforms());
        assertEquals(List.of(sampler("tex", 0)), compiled.samplers());
        assertEquals(List.of(block("ubo", 0)), compiled.blocks());
    }

    @Test
    void accessorTablesRefuseMutationAndKeepBuiltOrder() {
        CompiledProgram compiled = new CompiledProgram(
                null,
                List.of(attribute("pos", 0), attribute("uv", 1)),
                List.of(uniform("gain", 0), uniform("tint", 4)),
                8,
                List.of(sampler("tex", 0), sampler("mask", 1)),
                1,
                List.of(block("ubo", 0), block("ssbo", 1)),
                null);

        assertThrows(UnsupportedOperationException.class,
                () -> compiled.attributes().add(attribute("normal", 2)));
        assertThrows(UnsupportedOperationException.class,
                () -> compiled.uniforms().remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> compiled.samplers().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> compiled.blocks().set(0, block("other", 9)));

        assertEquals(List.of("pos", "uv"),
                compiled.attributes().stream().map(ModGlslTranslator.Attribute::name).toList());
        assertEquals(List.of("gain", "tint"),
                compiled.uniforms().stream().map(ModGlslTranslator.UniformMember::name).toList());
        assertEquals(List.of("tex", "mask"),
                compiled.samplers().stream().map(ModGlslTranslator.SamplerBinding::name).toList());
        assertEquals(List.of("ubo", "ssbo"),
                compiled.blocks().stream().map(ModGlslTranslator.BlockBinding::name).toList());
    }

    @Test
    void refusedShapeStillConstructsAndNullTablesAreRefused() {
        CompiledProgram refused = new CompiledProgram(
                null, List.of(), List.of(), 0, List.of(), 0, List.of(), "boom");
        assertTrue(refused.attributes().isEmpty());
        assertTrue(refused.uniforms().isEmpty());
        assertTrue(refused.samplers().isEmpty());
        assertTrue(refused.blocks().isEmpty());
        assertEquals("boom", refused.failure());

        assertThrows(NullPointerException.class, () -> new CompiledProgram(
                null, null, List.of(), 0, List.of(), 0, List.of(), null));
        assertThrows(NullPointerException.class, () -> new CompiledProgram(
                null, List.of(), null, 0, List.of(), 0, List.of(), null));
        assertThrows(NullPointerException.class, () -> new CompiledProgram(
                null, List.of(), List.of(), 0, null, 0, List.of(), null));
        assertThrows(NullPointerException.class, () -> new CompiledProgram(
                null, List.of(), List.of(), 0, List.of(), 0, null, null));
    }
}

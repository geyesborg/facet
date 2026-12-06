/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.core.shader.SpirvModuleBundle;
import org.soutalab.facet.shader.uniforms.PackStateBucket;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Executor-wiring carriage for state-bucket variants (q-facet-v040-0487,
 * SPEC-CONST-FULL section 4 item 1): the {@link PackSpirvCompiler.CompiledProgram}
 * compiler-boundary mouth that carries base fragment words + lowered source
 * from the compiler to {@code FacetPackCompiler}'s registry, and the
 * registry's overwrite semantics the half-res recompile seat relies on.
 */
class PackStateExecutorWiringTest {

    private static final String LOWERED = """
            layout(binding = 0, std140) uniform FacetModUniforms {
                float rainStrength;
                float wetness;
            };
            void main() {}
            """;

    private static PackSpirvCompiler.CompiledProgram program(int[] base, String lowered) {
        SpirvModuleBundle bundle = SpirvModuleBundle.of(
                new int[]{SpirvModuleBundle.SPIRV_MAGIC}, base);
        return new PackSpirvCompiler.CompiledProgram(bundle, DescriptorBindingPlan.empty(),
                java.util.List.of(), null, null, base, lowered);
    }

    @Test
    void variantCarriageRoundTripsAndIsCloneIsolated() {
        int[] base = {SpirvModuleBundle.SPIRV_MAGIC, 7, 8, 9};
        PackSpirvCompiler.CompiledProgram compiled = program(base, LOWERED);
        assertArrayEquals(base, compiled.stateVariantBaseFragmentWords());
        assertEquals(LOWERED, compiled.stateVariantLoweredFragment());
        int[] leaked = compiled.stateVariantBaseFragmentWords();
        leaked[1] = -1;
        assertArrayEquals(base, compiled.stateVariantBaseFragmentWords(),
                "the accessor must hand out a clone, as the depth-prepass accessors do");
    }

    @Test
    void legacyConstructorsCarryNoVariantBase() {
        SpirvModuleBundle bundle = SpirvModuleBundle.of(
                new int[]{SpirvModuleBundle.SPIRV_MAGIC}, new int[]{SpirvModuleBundle.SPIRV_MAGIC});
        PackSpirvCompiler.CompiledProgram compiled = new PackSpirvCompiler.CompiledProgram(
                bundle, DescriptorBindingPlan.empty());
        assertNull(compiled.stateVariantBaseFragmentWords());
        assertNull(compiled.stateVariantLoweredFragment());
    }

    @Test
    void registryOverwriteByKeyReplacesTheBase() {
        // The half-res recompile seat re-registers its pass key with the
        // recompiled program; the later registration must win.
        PackStateVariants variants = new PackStateVariants();
        int[] first = {SpirvModuleBundle.SPIRV_MAGIC, 1};
        int[] second = {SpirvModuleBundle.SPIRV_MAGIC, 2};
        // A lowered source with no foldable block: wordsFor returns the base
        // itself, which is exactly the registered array under test.
        String noBlock = "void main() {}";
        variants.register("pass:composite", first, noBlock);
        variants.register("pass:composite", second, noBlock);
        assertArrayEquals(second, variants.wordsFor("pass:composite", PackStateBucket.CLEAR));
    }
}

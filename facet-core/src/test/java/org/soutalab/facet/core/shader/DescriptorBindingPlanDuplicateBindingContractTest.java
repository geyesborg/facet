package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One binding index names one descriptor slot in the set layout built from a
 * plan, so a plan carrying the same index twice cannot be honoured as
 * written: {@code find} answers with the first entry and the layout would
 * carry the slot twice. The plan refuses the duplicate where it freezes,
 * the same loud refusal the fetch-binding merge already applies to an
 * occupied index.
 */
class DescriptorBindingPlanDuplicateBindingContractTest {

    private static DescriptorBindingPlan.Binding binding(int index, DescriptorBindingPlan.Kind kind) {
        return new DescriptorBindingPlan.Binding(
                index, kind, EnumSet.of(ShaderStage.VERTEX, ShaderStage.FRAGMENT), 1);
    }

    @Test
    void aDuplicateBindingIndexIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new DescriptorBindingPlan(List.of(
                binding(0, DescriptorBindingPlan.Kind.UNIFORM_BUFFER),
                binding(0, DescriptorBindingPlan.Kind.UNIFORM_BUFFER))));
    }

    @Test
    void aDuplicateIndexAcrossKindsIsRefused() {
        // The collision shape the producers can actually build: a sampler or
        // image walk reaching the fixed draw-data seat, or the UBO seat
        // landing on a sampler's index. Neither entry may silently win.
        assertThrows(IllegalArgumentException.class, () -> new DescriptorBindingPlan(List.of(
                binding(47, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER),
                binding(47, DescriptorBindingPlan.Kind.STORAGE_BUFFER))));
        assertThrows(IllegalArgumentException.class, () -> new DescriptorBindingPlan(List.of(
                binding(2, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER),
                binding(5, DescriptorBindingPlan.Kind.STORAGE_IMAGE),
                binding(2, DescriptorBindingPlan.Kind.UNIFORM_BUFFER))));
    }

    @Test
    void distinctBindingsFreezeAndFindAsBefore() {
        DescriptorBindingPlan.Binding ubo = binding(0, DescriptorBindingPlan.Kind.UNIFORM_BUFFER);
        DescriptorBindingPlan.Binding sampler = binding(1, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER);
        DescriptorBindingPlan.Binding image = binding(2, DescriptorBindingPlan.Kind.STORAGE_IMAGE);
        DescriptorBindingPlan plan = new DescriptorBindingPlan(List.of(ubo, sampler, image));
        assertEquals(List.of(ubo, sampler, image), plan.bindings());
        assertEquals(ubo, plan.find(0).orElseThrow());
        assertEquals(sampler, plan.find(1).orElseThrow());
        assertEquals(image, plan.find(2).orElseThrow());
        assertTrue(plan.find(3).isEmpty());
    }

    @Test
    void emptyAndSingleBindingPlansAreUnchanged() {
        assertTrue(DescriptorBindingPlan.empty().bindings().isEmpty());
        DescriptorBindingPlan.Binding only = binding(47, DescriptorBindingPlan.Kind.STORAGE_BUFFER);
        DescriptorBindingPlan plan = new DescriptorBindingPlan(List.of(only));
        assertEquals(only, plan.find(47).orElseThrow());
    }
}

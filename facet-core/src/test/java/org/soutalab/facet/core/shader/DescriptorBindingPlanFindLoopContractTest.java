package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code find} answers with the first binding carrying the probed index, or
 * empty when no binding does. It walks the frozen list with a plain loop
 * instead of building a stream pipeline per lookup; the answers — hit,
 * miss, gap, negative probe and empty plan — are exactly the ones the
 * stream form gave.
 */
class DescriptorBindingPlanFindLoopContractTest {

    private static DescriptorBindingPlan.Binding binding(int index, DescriptorBindingPlan.Kind kind) {
        return new DescriptorBindingPlan.Binding(
                index, kind, EnumSet.of(ShaderStage.VERTEX, ShaderStage.FRAGMENT), 1);
    }

    private static Optional<DescriptorBindingPlan.Binding> streamOracle(
            DescriptorBindingPlan plan, int binding) {
        return plan.bindings().stream()
                .filter(candidate -> candidate.binding() == binding)
                .findFirst();
    }

    @Test
    void findMatchesTheStreamOracleAcrossProbes() {
        DescriptorBindingPlan plan = new DescriptorBindingPlan(List.of(
                binding(0, DescriptorBindingPlan.Kind.UNIFORM_BUFFER),
                binding(2, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER),
                binding(5, DescriptorBindingPlan.Kind.STORAGE_IMAGE),
                binding(47, DescriptorBindingPlan.Kind.STORAGE_BUFFER)));
        for (int probe = -2; probe <= 50; probe++) {
            assertEquals(streamOracle(plan, probe), plan.find(probe), "probe " + probe);
        }
    }

    @Test
    void emptyAndSingleBindingPlansAnswerAsBefore() {
        assertTrue(DescriptorBindingPlan.empty().find(0).isEmpty());
        assertTrue(DescriptorBindingPlan.empty().find(-1).isEmpty());
        DescriptorBindingPlan.Binding only = binding(47, DescriptorBindingPlan.Kind.STORAGE_BUFFER);
        DescriptorBindingPlan plan = new DescriptorBindingPlan(List.of(only));
        assertEquals(only, plan.find(47).orElseThrow());
        assertTrue(plan.find(46).isEmpty());
        assertTrue(plan.find(48).isEmpty());
    }

    @Test
    void unorderedBindingsAreFoundByIndexNotPosition() {
        DescriptorBindingPlan.Binding high = binding(47, DescriptorBindingPlan.Kind.STORAGE_BUFFER);
        DescriptorBindingPlan.Binding low = binding(0, DescriptorBindingPlan.Kind.UNIFORM_BUFFER);
        DescriptorBindingPlan.Binding mid = binding(5, DescriptorBindingPlan.Kind.STORAGE_IMAGE);
        DescriptorBindingPlan plan = new DescriptorBindingPlan(List.of(high, low, mid));
        assertEquals(high, plan.find(47).orElseThrow());
        assertEquals(low, plan.find(0).orElseThrow());
        assertEquals(mid, plan.find(5).orElseThrow());
        assertEquals(List.of(high, low, mid), plan.bindings());
    }
}

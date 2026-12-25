package org.soutalab.facet.core.shader;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Which descriptors a terrain stage program binds, stated declaratively at pack-compile time: the
 * pack uniform UBO, its sampler bindings and its storage-image bindings, each with the stages that
 * may read it. The HAL turns a plan into descriptor set layouts and pipeline layouts; the plan
 * itself carries no Vulkan handle.
 */
public record DescriptorBindingPlan(List<Binding> bindings) {

    public DescriptorBindingPlan {
        bindings = List.copyOf(Objects.requireNonNull(bindings, "bindings"));
        // One binding index names one descriptor slot in the set layout the
        // HAL builds from this plan, so two entries for the same index
        // cannot both be honoured: find() would answer with the first and
        // the layout would carry the slot twice, silently re-pointing one
        // of the two at the other's descriptor. The producers already
        // assume uniqueness (the fetch-binding merge refuses an occupied
        // index loudly); refuse a duplicate here, where the plan freezes,
        // instead of at layout creation.
        for (int i = 0; i < bindings.size(); i++) {
            for (int j = i + 1; j < bindings.size(); j++) {
                if (bindings.get(i).binding() == bindings.get(j).binding()) {
                    throw new IllegalArgumentException(
                            "duplicate descriptor binding " + bindings.get(i).binding()
                                    + " (" + bindings.get(i).kind() + " and "
                                    + bindings.get(j).kind() + ")");
                }
            }
        }
    }

    public static DescriptorBindingPlan empty() {
        return new DescriptorBindingPlan(List.of());
    }

    public Optional<Binding> find(int binding) {
        // Plain loop instead of a stream pipeline per lookup: find() is
        // probed while pack plans are built and checked, and the frozen
        // list is short, so the stream machinery was pure allocation.
        // First match wins, exactly as findFirst() answered.
        for (Binding candidate : bindings) {
            if (candidate.binding() == binding) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    /** One descriptor binding slot: its index, what kind of descriptor lives there, and its visibility. */
    public record Binding(int binding, Kind kind, EnumSet<ShaderStage> stages, int descriptorCount) {

        public Binding {
            if (binding < 0) {
                throw new IllegalArgumentException("binding must not be negative");
            }
            Objects.requireNonNull(kind, "kind");
            stages = EnumSet.copyOf(Objects.requireNonNull(stages, "stages"));
            if (stages.isEmpty()) {
                throw new IllegalArgumentException("a binding must be visible to at least one stage");
            }
            if (descriptorCount <= 0) {
                throw new IllegalArgumentException("descriptorCount must be positive");
            }
        }

        @Override
        public EnumSet<ShaderStage> stages() {
            return EnumSet.copyOf(stages);
        }
    }

    public enum Kind {
        UNIFORM_BUFFER,
        SAMPLER,
        SAMPLED_IMAGE,
        COMBINED_IMAGE_SAMPLER,
        STORAGE_IMAGE,
        STORAGE_BUFFER
    }
}

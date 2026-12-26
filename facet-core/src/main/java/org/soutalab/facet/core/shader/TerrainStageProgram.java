package org.soutalab.facet.core.shader;

import java.util.Objects;

/**
 * One terrain pass's fully-resolved program (design V040-FINAL-PLAN section 2.3, interface 1): the
 * native replacement for the old supplier-shaped {@code PassInfo} + {@code GlProgram} pair. By the
 * time a program exists in this form, every decision the pack left open has been taken - the SPIR-V
 * is already translated to facet's 16 B / 64 B (+ mc_Entity) vertex inputs, the blend state already
 * reflects the pack's stained-glass depth rule, the alpha threshold already carries the pass
 * default (solid 0.0, cutout 0.1, translucent 0.0001) or the pack's override, and the depth
 * comparison already carries the resolved value ({@link DepthCompareOp#LESS_OR_EQUAL} for
 * pack terrain programs - the vanilla GL_LEQUAL terrain state, carried explicitly so the
 * {@link DepthCompareOp#DEFAULT} shared with non-terrain programs stays untouched). The
 * HAL only builds pipelines from it; it decides nothing.
 */
public record TerrainStageProgram(
        TerrainPassKind passKind,
        SpirvModuleBundle spirv,
        AttachmentFormatKey targetFormats,
        BlendStateSpec blendSpec,
        float alphaDiscardThreshold,
        boolean depthWrite,
        boolean faceCullEnabled,
        DescriptorBindingPlan bindings,
        boolean generalStream,
        TerrainStageProgram generalStreamVariant,
        DepthCompareOp depthCompareOp,
        int[] depthPrepassFragmentWords,
        int[] depthPrepassVertexWords) {

    public TerrainStageProgram {
        Objects.requireNonNull(passKind, "passKind");
        Objects.requireNonNull(spirv, "spirv");
        Objects.requireNonNull(targetFormats, "targetFormats");
        Objects.requireNonNull(blendSpec, "blendSpec");
        Objects.requireNonNull(bindings, "bindings");
        Objects.requireNonNull(depthCompareOp, "depthCompareOp");
        // The threshold is already resolved by the time a program exists in
        // this form: a pass default or the pack's alpha-test override, and
        // AlphaTest refuses a non-finite reference where the override is
        // parsed. A NaN or infinite threshold therefore only arrives by
        // direct construction, and freezing it would carry a discard
        // comparison no fragment alpha can satisfy or fail consistently
        // (every comparison against NaN is false) in a record whose other
        // desyncs are refused here. Finite values stay unclamped, as the
        // override contract pins.
        if (!Float.isFinite(alphaDiscardThreshold)) {
            throw new IllegalArgumentException(
                    "alphaDiscardThreshold must be finite: " + alphaDiscardThreshold);
        }
        if (depthPrepassFragmentWords != null) {
            if (depthPrepassFragmentWords.length == 0
                    || depthPrepassFragmentWords[0] != SpirvModuleBundle.SPIRV_MAGIC) {
                throw new IllegalArgumentException(
                        "depthPrepassFragmentWords is not a SPIR-V module (bad magic or empty)");
            }
            depthPrepassFragmentWords = depthPrepassFragmentWords.clone();
        }
        if (depthPrepassVertexWords != null) {
            if (depthPrepassVertexWords.length == 0
                    || depthPrepassVertexWords[0] != SpirvModuleBundle.SPIRV_MAGIC) {
                throw new IllegalArgumentException(
                        "depthPrepassVertexWords is not a SPIR-V module (bad magic or empty)");
            }
            depthPrepassVertexWords = depthPrepassVertexWords.clone();
        }
        if (blendSpec.attachments().size() != targetFormats.colorAttachmentCount()) {
            throw new IllegalArgumentException("blend spec covers " + blendSpec.attachments().size()
                    + " attachments but the target formats declare "
                    + targetFormats.colorAttachmentCount());
        }
        if (generalStreamVariant != null) {
            if (generalStream) {
                throw new IllegalArgumentException(
                        "a general-stream program cannot itself carry a general-stream variant");
            }
            if (generalStreamVariant.passKind != passKind || !generalStreamVariant.generalStream) {
                throw new IllegalArgumentException(
                        "the general-stream variant must be the general-stream program of the same kind");
            }
        }
    }

    public TerrainStageProgram(
            TerrainPassKind passKind,
            SpirvModuleBundle spirv,
            AttachmentFormatKey targetFormats,
            BlendStateSpec blendSpec,
            float alphaDiscardThreshold,
            boolean depthWrite,
            boolean faceCullEnabled,
            DescriptorBindingPlan bindings,
            boolean generalStream,
            TerrainStageProgram generalStreamVariant,
            DepthCompareOp depthCompareOp) {
        this(passKind, spirv, targetFormats, blendSpec, alphaDiscardThreshold, depthWrite,
                faceCullEnabled, bindings, generalStream, generalStreamVariant, depthCompareOp, null, null);
    }

    public TerrainStageProgram(
            TerrainPassKind passKind,
            SpirvModuleBundle spirv,
            AttachmentFormatKey targetFormats,
            BlendStateSpec blendSpec,
            float alphaDiscardThreshold,
            boolean depthWrite,
            boolean faceCullEnabled,
            DescriptorBindingPlan bindings,
            boolean generalStream,
            TerrainStageProgram generalStreamVariant,
            DepthCompareOp depthCompareOp,
            int[] depthPrepassFragmentWords) {
        this(passKind, spirv, targetFormats, blendSpec, alphaDiscardThreshold, depthWrite,
                faceCullEnabled, bindings, generalStream, generalStreamVariant, depthCompareOp,
                depthPrepassFragmentWords, null);
    }

    @Override
    public int[] depthPrepassFragmentWords() {
        return depthPrepassFragmentWords == null ? null : depthPrepassFragmentWords.clone();
    }

    @Override
    public int[] depthPrepassVertexWords() {
        return depthPrepassVertexWords == null ? null : depthPrepassVertexWords.clone();
    }

    /** The pre-Method-A shape: one program serving both quad streams, no variant link. */
    public TerrainStageProgram(
            TerrainPassKind passKind,
            SpirvModuleBundle spirv,
            AttachmentFormatKey targetFormats,
            BlendStateSpec blendSpec,
            float alphaDiscardThreshold,
            boolean depthWrite,
            boolean faceCullEnabled,
            DescriptorBindingPlan bindings) {
        this(passKind, spirv, targetFormats, blendSpec, alphaDiscardThreshold, depthWrite,
                faceCullEnabled, bindings, false, null, DepthCompareOp.DEFAULT);
    }

    /** A stream-specific program with no further variant (the general-stream half of a pair). */
    public TerrainStageProgram(
            TerrainPassKind passKind,
            SpirvModuleBundle spirv,
            AttachmentFormatKey targetFormats,
            BlendStateSpec blendSpec,
            float alphaDiscardThreshold,
            boolean depthWrite,
            boolean faceCullEnabled,
            DescriptorBindingPlan bindings,
            boolean generalStream) {
        this(passKind, spirv, targetFormats, blendSpec, alphaDiscardThreshold, depthWrite,
                faceCullEnabled, bindings, generalStream, null, DepthCompareOp.DEFAULT);
    }
}

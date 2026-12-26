/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.shader.AttachmentFormatKey;
import org.soutalab.facet.core.shader.BlendStateSpec;
import org.soutalab.facet.core.shader.DepthCompareOp;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.core.shader.NonTerrainPackTarget;
import org.soutalab.facet.core.shader.SpirvModuleBundle;

import java.lang.foreign.MemorySegment;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Compiled non-terrain programs of a shader pack ({@code gbuffers_entities}, {@code gbuffers_block},
 * {@code gbuffers_skybasic}, {@code gbuffers_clouds}, {@code gbuffers_water}, {@code gbuffers_hand},
 * {@code shadow}, etc.) and factory for runtime {@link NonTerrainPackTarget} views (V040-FINAL-PLAN
 * section 2.3, interface 2).
 */
public final class NonTerrainProgramCatalog {

    /**
     * One compiled program and its fixed-function state. {@code gameBlendSlots} is the bit set of
     * attachments that declare no blend rule of their own and so take the game's, draw by draw
     * (see {@link BlendStateSpec#underGameState}).
     */
    public record ProgramSpec(
            String programName,
            SpirvModuleBundle spirv,
            AttachmentFormatKey targetFormats,
            BlendStateSpec blendSpec,
            float alphaDiscardThreshold,
            DescriptorBindingPlan bindings,
            boolean depthWrite,
            boolean faceCullEnabled,
            DepthCompareOp depthCompareOp,
            int gameBlendSlots) {
        public ProgramSpec {
            Objects.requireNonNull(programName, "programName");
            Objects.requireNonNull(spirv, "spirv");
            Objects.requireNonNull(targetFormats, "targetFormats");
            Objects.requireNonNull(blendSpec, "blendSpec");
            Objects.requireNonNull(bindings, "bindings");
            Objects.requireNonNull(depthCompareOp, "depthCompareOp");
            // The threshold is already resolved by the time a spec exists:
            // a program default or the pack's alpha-test override, and
            // AlphaTest already refuses a non-finite reference where the
            // override is parsed. A NaN or infinite threshold can therefore
            // only arrive by direct construction, and it would freeze
            // silently into the spec: a discard comparison no fragment
            // alpha can answer consistently (every comparison against NaN
            // is false). TerrainStageProgram refuses the same desync, so
            // refuse it here by name; finite values stay unclamped, as
            // the override contract pins.
            if (!Float.isFinite(alphaDiscardThreshold)) {
                throw new IllegalArgumentException(
                        "program '" + programName + "' alphaDiscardThreshold must be finite, got "
                                + alphaDiscardThreshold);
            }
            // BlendStateSpec carries one entry per colour attachment of the
            // program's AttachmentFormatKey, and the pipeline factory reads
            // entry i for colour attachment i. A spec covering fewer (or
            // more) attachments than targetFormats declares therefore
            // desyncs blend state from the formats it is keyed beside:
            // short reads past the spec, long carries entries no attachment
            // answers for. The one producer scatters the spec over the
            // stage union whose size also sizes targetFormats, and
            // TerrainStageProgram already refuses the same mismatch, so
            // refuse it here instead of at pipeline creation.
            if (blendSpec.attachmentCount() != targetFormats.colorAttachmentCount()) {
                throw new IllegalArgumentException(
                        "program '" + programName + "' blend spec covers "
                                + blendSpec.attachmentCount() + " attachments but its target formats declare "
                                + targetFormats.colorAttachmentCount());
            }
            // gameBlendSlots is a bit set over those same attachments: bit i
            // marks attachment i as taking the game's blend state, and
            // BlendStateSpec.underGameState only ever reads bits below the
            // attachment count. A bit at or above the count (a negative mask
            // included) therefore names an attachment the program does not
            // have: it is silently inert at draw time yet still splits spec
            // equality, so refuse the desync here. The one producer sets
            // only bits at stage-union indices, and the union sizes
            // targetFormats, so its masks always agree. At 32 or more
            // attachments every int bit names a real attachment.
            int attachments = targetFormats.colorAttachmentCount();
            if (attachments < Integer.SIZE && (gameBlendSlots >>> attachments) != 0) {
                throw new IllegalArgumentException(
                        "program '" + programName + "' gameBlendSlots 0x"
                                + Integer.toHexString(gameBlendSlots)
                                + " names attachments beyond its " + attachments
                                + " target formats");
            }
        }
    }

    private final Map<String, ProgramSpec> programs;

    public NonTerrainProgramCatalog(Map<String, ProgramSpec> programs) {
        Objects.requireNonNull(programs, "programs");
        // Readers trust both halves of every entry: they switch on the key
        // as the program's name and dereference the spec under it, while
        // program(name) answers by key alone. A null key or spec, a blank
        // name, or a key that disagrees with spec.programName() therefore
        // files a row no lookup can answer consistently, so refuse it here
        // instead of at the first reader. The one producer keys each spec
        // by the same source name it stamps into the spec.
        Map<String, ProgramSpec> copy = new LinkedHashMap<>();
        for (Map.Entry<String, ProgramSpec> entry : programs.entrySet()) {
            String name = Objects.requireNonNull(entry.getKey(), "program name");
            ProgramSpec spec = Objects.requireNonNull(entry.getValue(), "program spec for " + name);
            if (name.isBlank() || !name.equals(spec.programName())) {
                throw new IllegalArgumentException(
                        "catalog key '" + name + "' does not match spec programName '" + spec.programName() + "'");
            }
            copy.put(name, spec);
        }
        this.programs = Collections.unmodifiableMap(copy);
    }

    public Optional<ProgramSpec> program(String programName) {
        return Optional.ofNullable(programs.get(programName));
    }

    public Set<String> programNames() {
        return programs.keySet();
    }

    public Map<String, ProgramSpec> allPrograms() {
        return programs;
    }

    /**
     * Binds HAL-created {@code VkPipeline} handles to an active stage's render targets and uniform
     * block, producing the {@link NonTerrainPackTarget} consumed directly by Lane 2.
     */
    public NonTerrainPackTarget bindStageTarget(
            String passName,
            ActiveRenderTargets renderTargets,
            MemorySegment uniformBuffer,
            Map<String, Long> pipelineHandles) {
        Objects.requireNonNull(passName, "passName");
        Objects.requireNonNull(renderTargets, "renderTargets");
        Objects.requireNonNull(uniformBuffer, "uniformBuffer");
        Map<String, Long> handlesCopy = Map.copyOf(Objects.requireNonNull(pipelineHandles, "pipelineHandles"));

        return new NonTerrainPackTarget() {
            @Override
            public String passName() {
                return passName;
            }

            @Override
            public ActiveRenderTargets renderTargets() {
                return renderTargets;
            }

            @Override
            public MemorySegment uniformBuffer() {
                return uniformBuffer;
            }

            @Override
            public long pipelineHandle(String programName) {
                return handlesCopy.getOrDefault(programName, NO_PIPELINE);
            }
        };
    }
}

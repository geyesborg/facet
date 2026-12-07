package org.soutalab.facet.core.shader;

import java.lang.foreign.MemorySegment;
import java.util.Optional;

import org.soutalab.facet.core.frame.FrameContext;

/**
 * Interface 1, the interpreter's side (design V040-FINAL-PLAN section 2.3): everything the terrain
 * lane may know about a loaded shader pack. The pack compiler produces one program set per loaded
 * pack; the terrain driver consumes it through {@link PackTerrainDriver} without ever seeing a GL
 * program name, a GLSM framebuffer or a supplier-side callback shape.
 */
public interface TerrainPackProgramSet extends AutoCloseable {

    /** Whether the pack defines any shadow programs (and so a shadow stage exists at all). */
    boolean hasShadowPass();

    /** The program for a pass kind, or empty when the pack does not define that pass. */
    Optional<TerrainStageProgram> programFor(TerrainPassKind kind);

    /**
     * The program for a pass kind, or null when the pack does not define that pass:
     * the allocation-free form of {@link #programFor(TerrainPassKind)} for per-frame
     * call sites. The default derives it from {@code programFor}; program sets with a
     * direct map override it.
     */
    default TerrainStageProgram programOrNull(TerrainPassKind kind) {
        return programFor(kind).orElse(null);
    }

    /**
     * The program serving the kind's general quad stream, when it differs from
     * {@link #programFor(TerrainPassKind)}: under the Method A vertex-pulling ABI the axis
     * and general streams unpack through different fetch code, so a pack kind is a pair of
     * programs and the draw stage binds the variant matching each run's stream. The
     * default reads the link the axis program itself carries.
     */
    default Optional<TerrainStageProgram> generalProgramFor(TerrainPassKind kind) {
        return programFor(kind).map(TerrainStageProgram::generalStreamVariant)
                .filter(java.util.Objects::nonNull);
    }

    /** What the pack's terrain programs read per vertex; drives auxiliary-column generation. */
    TerrainVertexRequirements vertexRequirements();

    /**
     * Fills this frame's pack uniform block: the built-in uniforms and the pack's custom
     * ({@code stareval}) uniforms, packed once into the single std140 block the plan laid out.
     * Called once per frame by the frame executor - the per-draw {@code glUniform*} stream of the
     * GL-shaped design does not exist here.
     *
     * @param packUniformUbo the writable block, sized by the plan's {@code PackUniformLayout}
     * @param ctx            the frame being prepared
     */
    void updateFrameUniforms(MemorySegment packUniformUbo, FrameContext ctx);

    /**
     * The stage-sliced form of {@link #updateFrameUniforms(MemorySegment, FrameContext)}:
     * fills the block as the given stage must read it (see {@link PackStageSlice}). The
     * default writes the {@link PackStageSlice#GBUFFER} view, which is what the two-argument
     * form has always written; program sets whose packer is slice-aware override it.
     *
     * @param packUniformUbo the writable block of the stage's slice, sized by the layout
     * @param ctx            the frame being prepared
     * @param slice          the stage the block is written for
     */
    default void updateFrameUniforms(MemorySegment packUniformUbo, FrameContext ctx,
                                     PackStageSlice slice) {
        updateFrameUniforms(packUniformUbo, ctx);
    }

    /**
     * Populates a non-gbuffer stage slice ({@link PackStageSlice#SHADOW} or
     * {@link PackStageSlice#FULLSCREEN}) from an already-packed {@link PackStageSlice#GBUFFER}
     * slice (V040-FINAL-PLAN §2.2 P0: pack frame uniforms once per frame, then patch only the
     * stage-relative matrix/vector aliases for secondary slices). Defaults to a full slice write.
     */
    default void patchStageUniforms(MemorySegment targetSliceUbo, MemorySegment baseGbufferUbo,
                                    FrameContext ctx, PackStageSlice slice) {
        updateFrameUniforms(targetSliceUbo, ctx, slice);
    }

    @Override
    void close();
}

/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.PackStageSlice;
import org.soutalab.facet.core.shader.TerrainPackProgramSet;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.core.shader.TerrainStageProgram;
import org.soutalab.facet.core.shader.TerrainVertexRequirements;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.shader.uniforms.Std140UniformPacker;

import java.lang.foreign.MemorySegment;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Native Facet implementation of {@link TerrainPackProgramSet} (V040-FINAL-PLAN section 2.3,
 * interface 1). Holds the precompiled SPIR-V programs for the six closed {@link TerrainPassKind}
 * stages and fills the single std140 uniform block directly via Java 25 FFM {@link MemorySegment}.
 */
public final class CompiledTerrainProgramSet implements TerrainPackProgramSet {

    private final Map<TerrainPassKind, TerrainStageProgram> programs;
    private final TerrainVertexRequirements vertexRequirements;
    private final Std140UniformPacker uniformPacker;
    private final ShaderFrameState frameState;
    private final boolean hasShadowPass;
    private volatile boolean closed;

    public CompiledTerrainProgramSet(
            Map<TerrainPassKind, TerrainStageProgram> programs,
            TerrainVertexRequirements vertexRequirements,
            Std140UniformPacker uniformPacker,
            ShaderFrameState frameState) {
        this.programs = new EnumMap<>(TerrainPassKind.class);
        // Copy entry by entry, refusing nulls: EnumMap.putAll admits a null
        // value, and a null-valued shadow entry then made hasShadowPass()
        // (a containsKey answer) claim a shadow stage exists while
        // programFor() for that kind answered empty - the two halves of
        // the TerrainPackProgramSet contract disagreeing about whether
        // the pack defines the pass. A kind the pack does not define is
        // absent from the map, never present with no program.
        for (Map.Entry<TerrainPassKind, TerrainStageProgram> entry
                : Objects.requireNonNull(programs, "programs").entrySet()) {
            this.programs.put(
                    Objects.requireNonNull(entry.getKey(), "programs key"),
                    Objects.requireNonNull(entry.getValue(),
                            () -> "programs[" + entry.getKey() + "]"));
        }
        this.vertexRequirements = Objects.requireNonNull(vertexRequirements, "vertexRequirements");
        this.uniformPacker = Objects.requireNonNull(uniformPacker, "uniformPacker");
        this.frameState = Objects.requireNonNull(frameState, "frameState");
        this.hasShadowPass = this.programs.containsKey(TerrainPassKind.SHADOW_SOLID)
                || this.programs.containsKey(TerrainPassKind.SHADOW_CUTOUT)
                || this.programs.containsKey(TerrainPassKind.SHADOW_TRANSLUCENT);
    }

    @Override
    public boolean hasShadowPass() {
        return hasShadowPass;
    }

    @Override
    public Optional<TerrainStageProgram> programFor(TerrainPassKind kind) {
        return Optional.ofNullable(programOrNull(kind));
    }

    @Override
    public TerrainStageProgram programOrNull(TerrainPassKind kind) {
        Objects.requireNonNull(kind, "kind");
        return programs.get(kind);
    }

    @Override
    public TerrainVertexRequirements vertexRequirements() {
        return vertexRequirements;
    }

    @Override
    public void updateFrameUniforms(MemorySegment packUniformUbo, FrameContext ctx) {
        if (closed) {
            throw new IllegalStateException("TerrainPackProgramSet has been closed");
        }
        uniformPacker.writeFrame(packUniformUbo, ctx, frameState);
    }

    @Override
    public void updateFrameUniforms(MemorySegment packUniformUbo, FrameContext ctx,
                                    PackStageSlice slice) {
        updateFrameUniforms(packUniformUbo, ctx, slice, frameState);
    }

    /**
     * As {@link #updateFrameUniforms(MemorySegment, FrameContext, PackStageSlice)}, reading the
     * built-in uniforms from {@code state} instead of the pack's live frame state. A recording
     * that runs beside the main thread passes its frozen copy: the live state already belongs
     * to the next frame, and values the recording substitutes for its own frame (the rebased
     * shadow matrices, the smoothed centre depth) exist only in that copy.
     */
    public void updateFrameUniforms(MemorySegment packUniformUbo, FrameContext ctx,
                                    PackStageSlice slice, ShaderFrameState state) {
        if (closed) {
            throw new IllegalStateException("TerrainPackProgramSet has been closed");
        }
        uniformPacker.writeFrame(packUniformUbo, ctx, state, slice);
    }

    @Override
    public void patchStageUniforms(MemorySegment targetSliceUbo, MemorySegment baseGbufferUbo,
                                   FrameContext ctx, PackStageSlice slice) {
        patchStageUniforms(targetSliceUbo, baseGbufferUbo, ctx, slice, frameState);
    }

    /** The {@code state}-reading form; {@code state} must be the one the base slice was written from. */
    public void patchStageUniforms(MemorySegment targetSliceUbo, MemorySegment baseGbufferUbo,
                                   FrameContext ctx, PackStageSlice slice, ShaderFrameState state) {
        if (closed) {
            throw new IllegalStateException("TerrainPackProgramSet has been closed");
        }
        uniformPacker.patchStageSlice(targetSliceUbo, baseGbufferUbo, ctx, state, slice);
    }

    @Override
    public void close() {
        closed = true;
    }
}

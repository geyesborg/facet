/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.shader.block_rendering.BlockRenderingSettings;
import org.soutalab.facet.shader.shaderpack.ShaderPack;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;

import java.util.Objects;

/**
 * Complete native output of {@link FacetPackCompiler}: the immutable {@link PackExecutionPlan},
 * the {@link CompiledTerrainProgramSet}, the {@link NonTerrainProgramCatalog}, resolved
 * {@link BlockRenderingSettings}, the mutable {@link ShaderFrameState} fed each frame, and the
 * parsed {@link ShaderPack} metadata (option tree / profiles / language map).
 * {@code unsuppliedUniformCount} is the compiled pack's diagnostic summary of its uniform
 * supply gaps (R-218): how many harvested pack members no writer supplies, each reading the
 * zero writer's defined zeros - the names themselves are on the packer's
 * {@link org.soutalab.facet.shader.uniforms.Std140UniformPacker#unsuppliedUniforms()}.
 */
public record CompiledShaderPack(
        PackExecutionPlan executionPlan,
        CompiledTerrainProgramSet terrainPrograms,
        NonTerrainProgramCatalog nonTerrainPrograms,
        BlockRenderingSettings blockSettings,
        ShaderFrameState frameState,
        ShaderPack sourcePack,
        java.util.Map<String, java.util.List<NamedDescriptorBinding>> namedBindings,
        java.util.Map<String, int[]> computeModules,
        java.util.Map<String, org.soutalab.facet.shader.shaderpack.IndirectPointer> computeIndirectPointers,
        int noiseTextureResolution,
        String dimensionName,
        int unsuppliedUniformCount,
        boolean usesCenterDepthSmooth,
        PackStateVariants stateVariants)
        implements AutoCloseable {

    public CompiledShaderPack(
            PackExecutionPlan executionPlan,
            CompiledTerrainProgramSet terrainPrograms,
            NonTerrainProgramCatalog nonTerrainPrograms,
            BlockRenderingSettings blockSettings,
            ShaderFrameState frameState,
            ShaderPack sourcePack,
            java.util.Map<String, java.util.List<NamedDescriptorBinding>> namedBindings,
            java.util.Map<String, int[]> computeModules,
            java.util.Map<String, org.soutalab.facet.shader.shaderpack.IndirectPointer> computeIndirectPointers,
            int noiseTextureResolution,
            String dimensionName,
            int unsuppliedUniformCount,
            boolean usesCenterDepthSmooth) {
        this(executionPlan, terrainPrograms, nonTerrainPrograms, blockSettings, frameState,
                sourcePack, namedBindings, computeModules, computeIndirectPointers,
                noiseTextureResolution, dimensionName, unsuppliedUniformCount,
                usesCenterDepthSmooth, null);
    }

    public CompiledShaderPack(
            PackExecutionPlan executionPlan,
            CompiledTerrainProgramSet terrainPrograms,
            NonTerrainProgramCatalog nonTerrainPrograms,
            BlockRenderingSettings blockSettings,
            ShaderFrameState frameState,
            ShaderPack sourcePack,
            java.util.Map<String, java.util.List<NamedDescriptorBinding>> namedBindings,
            java.util.Map<String, int[]> computeModules,
            java.util.Map<String, org.soutalab.facet.shader.shaderpack.IndirectPointer> computeIndirectPointers,
            int noiseTextureResolution,
            String dimensionName,
            int unsuppliedUniformCount) {
        this(executionPlan, terrainPrograms, nonTerrainPrograms, blockSettings, frameState,
                sourcePack, namedBindings, computeModules, computeIndirectPointers,
                noiseTextureResolution, dimensionName, unsuppliedUniformCount, true, null);
    }

    /** The pack's centre-depth half-life in seconds (the directive is deciseconds). */
    public float centerDepthHalfLifeSeconds() {
        return sourcePack.getProgramSet(dimensionName).getPackDirectives().centerDepthHalfLifeSeconds();
    }

    public CompiledShaderPack {
        Objects.requireNonNull(executionPlan, "executionPlan");
        Objects.requireNonNull(terrainPrograms, "terrainPrograms");
        Objects.requireNonNull(nonTerrainPrograms, "nonTerrainPrograms");
        Objects.requireNonNull(blockSettings, "blockSettings");
        Objects.requireNonNull(frameState, "frameState");
        Objects.requireNonNull(sourcePack, "sourcePack");
        // The dimension this pack was compiled for; the runtime's per-dimension
        // readers (shadow extent, shadow constants) resolve the source pack's
        // program set through it instead of assuming the overworld (R-203).
        dimensionName = dimensionName == null ? "overworld" : dimensionName;
        // Map.copyOf alone froze only the outer maps: the inner binding lists
        // and SPIR-V word arrays stayed the producer's live objects, so a
        // later producer mutation (or a reader mutating what an accessor
        // handed it) rewrote the compiled pack. Freeze the inner values too.
        // IndirectPointer is an immutable record, so its map needs no more.
        namedBindings = freezeNamedBindings(namedBindings);
        computeModules = freezeComputeModules(computeModules);
        computeIndirectPointers = computeIndirectPointers == null
                ? java.util.Map.of() : java.util.Map.copyOf(computeIndirectPointers);
    }

    /** Deep-freeze: unmodifiable map of unmodifiable binding lists; null reads as empty. */
    static java.util.Map<String, java.util.List<NamedDescriptorBinding>> freezeNamedBindings(
            java.util.Map<String, java.util.List<NamedDescriptorBinding>> namedBindings) {
        if (namedBindings == null) {
            return java.util.Map.of();
        }
        java.util.Map<String, java.util.List<NamedDescriptorBinding>> frozen =
                new java.util.LinkedHashMap<>();
        for (java.util.Map.Entry<String, java.util.List<NamedDescriptorBinding>> entry
                : namedBindings.entrySet()) {
            // List.copyOf also rejects a null list or element, as Map.copyOf
            // rejected a null value before.
            frozen.put(entry.getKey(), java.util.List.copyOf(entry.getValue()));
        }
        return java.util.Map.copyOf(frozen);
    }

    /** Deep copy: unmodifiable map of cloned word arrays; null reads as empty. */
    static java.util.Map<String, int[]> freezeComputeModules(
            java.util.Map<String, int[]> computeModules) {
        if (computeModules == null) {
            return java.util.Map.of();
        }
        java.util.Map<String, int[]> frozen = new java.util.LinkedHashMap<>();
        for (java.util.Map.Entry<String, int[]> entry : computeModules.entrySet()) {
            frozen.put(entry.getKey(), entry.getValue().clone());
        }
        return java.util.Map.copyOf(frozen);
    }

    /**
     * The compute programs' SPIR-V words, deep-copied per call: an
     * {@code int[]} cannot be frozen in place, so handing out the stored
     * arrays would let one reader rewrite the module every other reader
     * sees. No production caller reads this today (tests check key sets),
     * so the copy is off every hot path.
     */
    public java.util.Map<String, int[]> computeModules() {
        return freezeComputeModules(computeModules);
    }

    /** The named descriptor bindings of one program (terrain kind key, program name or pass name). */
    public java.util.List<NamedDescriptorBinding> namedBindingsFor(String programKey) {
        return namedBindings.getOrDefault(programKey, java.util.List.of());
    }

    @Override
    public void close() {
        terrainPrograms.close();
    }
}

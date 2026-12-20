/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.core.shader.TerrainPackProgramSet;
import org.soutalab.facet.shader.block_rendering.BlockRenderingSettings;
import org.soutalab.facet.shader.shaderpack.ShaderPack;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;

import java.util.Objects;

/**
 * Complete native output of {@link FacetPackCompiler}: the immutable {@link PackExecutionPlan},
 * the {@link TerrainPackProgramSet}, the {@link NonTerrainProgramCatalog}, resolved
 * {@link BlockRenderingSettings}, the mutable {@link ShaderFrameState} fed each frame, and the
 * parsed {@link ShaderPack} metadata (option tree / profiles / language map).
 * {@code unsuppliedUniformCount} is the compiled pack's diagnostic summary of its uniform
 * supply gaps (R-218): how many harvested pack members no writer supplies, each reading the
 * zero writer's defined zeros - the names themselves are on the packer's
 * {@link org.soutalab.facet.shader.uniforms.Std140UniformPacker#unsuppliedUniforms()}.
 */
public record CompiledShaderPack(
        PackExecutionPlan executionPlan,
        TerrainPackProgramSet terrainPrograms,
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
            TerrainPackProgramSet terrainPrograms,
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
            TerrainPackProgramSet terrainPrograms,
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
        namedBindings = namedBindings == null ? java.util.Map.of() : java.util.Map.copyOf(namedBindings);
        computeModules = computeModules == null ? java.util.Map.of() : java.util.Map.copyOf(computeModules);
        computeIndirectPointers = computeIndirectPointers == null
                ? java.util.Map.of() : java.util.Map.copyOf(computeIndirectPointers);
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

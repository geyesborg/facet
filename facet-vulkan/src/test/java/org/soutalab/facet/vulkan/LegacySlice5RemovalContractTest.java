package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Slice 5 of the legacy-zero refactor lane (REFACTOR-LEGACY-ZERO-2026-12-01 §8): the
 * §1-4 candidates that re-collation on main 721186432 showed to have zero references
 * anywhere in the tree (production, tests, resources, documents, strings) are gone,
 * and the live neighbours they sat next to are still there. MeshUploadBudget retired
 * with the old terrain path (S2-b) - BackendDiagnostics already names the retirement
 * and reports its counters as zero, so it goes with the zero-reference set.
 * TextureFormat was in the set on the same evidence, but pack-pbr-atlas brought a
 * live production consumer (AtlasPbrCompanionComposer), so it is restored and
 * pinned as a survivor below instead.
 * HostSlabSpace deliberately survives: production drives TerrainSectionStore through
 * VulkanSlabSpace, but the forge122 suite reaches HostSlabSpace through the embedded
 * facet-vulkan jar, so removing it from the production tree is a build change, not a
 * deletion.
 */
final class LegacySlice5RemovalContractTest {

    private static final List<String> REMOVED = List.of(
            "org.soutalab.facet.shader.stareval.function.BasicFunctionContext",
            "org.soutalab.facet.shader.stareval.expression.BasicVariableExpression",
            "org.soutalab.facet.shader.shaderpack.materialmap.BlockMatch",
            "org.soutalab.facet.shader.shaderpack.materialmap.LegacyBlockTags",
            "org.soutalab.facet.shader.model.DynamicUniformHolder",
            "org.soutalab.facet.shader.stareval.function.I2FFunction",
            "org.soutalab.facet.shader.transform.LocalZeroInitTransformer",
            "org.soutalab.facet.shader.uniforms.transforms.SmoothedVec2f",
            "org.soutalab.facet.shader.shaderpack.loading.SourceSet",
            "org.soutalab.facet.shader.shaderpack.transform.StringTransformations",
            "org.soutalab.facet.vulkan.MeshUploadBudget",
            "org.soutalab.facet.vulkan.ReusableDuplicate");

    private static final List<String> SURVIVORS = List.of(
            // BiomeCategories was in this slice's original removal set, but it is
            // not unreferenced on current main: Std140UniformPacker's biome supply
            // (pinned by FeederSupplyStarevalContractTest) consumes it, so it stays
            // and is pinned here as a survivor instead (landing composition).
            // TextureFormat was in this slice's removal set (its only consumer at
            // census time was its own pin test), but pack-pbr-atlas's
            // AtlasPbrCompanionComposer is a live production consumer of the
            // LabPBR registry (generatorFor), so the interface is restored and
            // pinned here as a survivor instead (landing composition).
            "org.soutalab.facet.shader.texture.format.TextureFormat",
            "org.soutalab.facet.shader.texture.format.TextureFormat$LabPBR",
            "org.soutalab.facet.shader.texture.format.TextureFormat$Registry",
            "org.soutalab.facet.shader.parsing.BiomeCategories",
            "org.soutalab.facet.vulkan.UploadBudgetLedger",
            "org.soutalab.facet.vulkan.terrain.lane1.HostSlabSpace",
            "org.soutalab.facet.vulkan.terrain.lane1.VulkanSlabSpace",
            "org.soutalab.facet.vulkan.terrain.lane1.SlabSpace",
            "org.soutalab.facet.shader.texture.PBRType",
            "org.soutalab.facet.shader.texture.mipmap.CustomMipmapGenerator");

    @Test
    void removedClassesDoNotResolve() {
        for (String name : REMOVED) {
            assertThrows(ClassNotFoundException.class, () -> Class.forName(name),
                    name + " must stay removed");
        }
    }

    @Test
    void survivingNeighboursStillResolve() {
        for (String name : SURVIVORS) {
            try {
                Class.forName(name);
            } catch (ClassNotFoundException e) {
                fail(name + " is live and must still resolve", e);
            }
        }
    }

    @Test
    void removedAndSurvivingSetsAreDisjoint() {
        for (String name : REMOVED) {
            assertTrue(!SURVIVORS.contains(name), name + " is in both sets");
        }
    }
}
